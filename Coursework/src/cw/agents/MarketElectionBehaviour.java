package cw.agents;

import cw.util.Discovery;
import cw.util.Log;
import cw.util.Proto;
import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.Behaviour;
import jade.core.behaviours.WakerBehaviour;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Выборы нового агента-рынка среди участников.
 *
 * Алгоритм: случайный приоритет + выбор максимума (top-1).
 *
 * ВАЖНО:
 *  - owner: собственная final-ссылка на агента. JADE обнуляет Behaviour.myAgent
 *    при удалении поведения, поэтому отложенные действия должны опираться
 *    на owner, а не на myAgent (иначе NPE и гибель агента).
 *  - electionId = "E" + startTick: старое ELECTED не завершает новые выборы.
 *  - Победитель создаёт MarketAgent с autoStart=true, чтобы новый рынок
 *    сам продолжил сутки с прерванного такта.
 *  - Дополнительно отправляется START — страховка для рынка, который уже
 *    зарегистрирован в DF, но молчит.
 *
 * Состояния: COLLECT -> WAIT -> DONE.
 */
public class MarketElectionBehaviour extends Behaviour {

    private static final int COLLECT = 0;
    private static final int WAIT = 1;
    private static final int DONE = 2;

    /** Собственная ссылка на агента — не обнуляется JADE. */
    private final Agent owner;

    private final int totalTicks;
    private final long tickMs;
    private final long collectMs;
    private final int startTick;
    private final String electionId;

    private final String myName;
    private final Random rnd = new Random();
    private final Map<String, Candidate> candidates = new HashMap<>();
    private final MessageTemplate mt = MessageTemplate.MatchLanguage(Proto.ELECTION);

    private List<AID> peers = new ArrayList<>();
    private long priority;
    private int state = COLLECT;
    private long deadline;
    private boolean finished = false;
    private boolean spawned = false;

    private static class Candidate {
        final String name;
        final AID aid;
        final long priority;

        Candidate(String name, AID aid, long priority) {
            this.name = name;
            this.aid = aid;
            this.priority = priority;
        }
    }

    public MarketElectionBehaviour(Agent a, int totalTicks, long tickMs, long collectMs, int startTick) {
        super(a);
        this.owner = a;
        this.totalTicks = totalTicks;
        this.tickMs = tickMs;
        this.collectMs = collectMs;
        this.startTick = Math.max(0, startTick);
        this.myName = a.getLocalName();
        this.electionId = "E" + this.startTick;
    }

    @Override
    public void onStart() {
        priority = ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_000_000_000L);
        candidates.put(myName, new Candidate(myName, owner.getAID(), priority));

        peers = new ArrayList<>();
        for (AID aid : Discovery.search(owner, Proto.SVC_PROSUMER)) {
            if (!myName.equals(aid.getLocalName())) {
                peers.add(aid);
            }
        }

        state = COLLECT;
        deadline = System.currentTimeMillis() + 1500 + rnd.nextInt(700);

        broadcastHello();

        Log.net(myName.toUpperCase(),
                "ELECTION START id=" + electionId + " priority=" + priority
                        + " peers=" + peers.size() + " resumeFromTick=" + startTick);
    }

    @Override
    public void action() {
        ACLMessage msg = owner.receive(mt);
        if (msg != null) {
            handle(msg);
        }

        if (finished) {
            return;
        }

        long now = System.currentTimeMillis();

        if (state == COLLECT) {
            if (now >= deadline) {
                decide();
            } else {
                block(deadline - now);
            }
        } else if (state == WAIT) {
            if (now >= deadline) {
                fallback();
            } else {
                block(deadline - now);
            }
        }
    }

    @Override
    public boolean done() {
        return finished;
    }

    // ================================================================
    // Сообщения
    // ================================================================

    private void handle(ACLMessage msg) {
        String[] p = msg.getContent().split(";");
        if (p.length < 3) {
            return;
        }

        String type = p[0].toUpperCase();
        String id = p[1].trim();

        if (!electionId.equals(id)) {
            Log.debug(myName.toUpperCase(),
                    "ELECTION stale message ignored (id=" + id + ", mine=" + electionId + ")");
            return;
        }

        if ("HELLO".equals(type) && p.length >= 4) {
            long pr = Long.parseLong(p[2].trim());
            String name = p[3].trim();

            if (!candidates.containsKey(name)) {
                candidates.put(name, new Candidate(name, msg.getSender(), pr));
                Log.debug(myName.toUpperCase(),
                        "ELECTION HELLO from " + name + " priority=" + pr);
            }

            if (state != DONE) {
                sendHello(msg.getSender());
            }
            return;
        }

        if ("ELECTED".equals(type)) {
            String winner = p[2].trim();

            if (myName.equalsIgnoreCase(winner) && !spawned) {
                spawnMarket();
            }

            nudgeMarket();

            Log.net(myName.toUpperCase(),
                    "ELECTION ELECTED received: " + winner.toUpperCase() + " (id=" + id + ")");
            state = DONE;
            finished = true;
        }
    }

    private void decide() {
        List<Candidate> list = new ArrayList<>(candidates.values());
        Collections.shuffle(list, rnd);
        list.sort((a, b) -> Long.compare(b.priority, a.priority));

        Candidate winner = list.isEmpty() ? null : list.get(0);

        if (winner == null || myName.equals(winner.name)) {
            if (spawnMarket()) {
                broadcastElected();
                nudgeMarket();
                scheduleDelayedNudge();
                state = DONE;
                finished = true;
            } else {
                state = WAIT;
                deadline = System.currentTimeMillis() + 2500 + rnd.nextInt(800);
            }
        } else {
            Log.net(myName.toUpperCase(),
                    "ELECTION waiting for winner " + winner.name.toUpperCase());
            state = WAIT;
            deadline = System.currentTimeMillis() + 2500 + rnd.nextInt(800);
        }
    }

    private void fallback() {
        if (Discovery.exists(owner, Proto.SVC_MARKET)) {
            Log.net(myName.toUpperCase(), "ELECTION timeout, market in DF. Nudging START.");
            nudgeMarket();
            scheduleDelayedNudge();
            state = DONE;
            finished = true;
            return;
        }

        Log.net(myName.toUpperCase(), "ELECTION timeout, no market in DF. Self-appointment.");
        spawnMarket();
        broadcastElected();
        nudgeMarket();
        scheduleDelayedNudge();
        state = DONE;
        finished = true;
    }

    // ================================================================
    // Создание рынка и «пинок»
    // ================================================================

    private boolean spawnMarket() {
        if (spawned) {
            return true;
        }

        if (Discovery.exists(owner, Proto.SVC_MARKET)) {
            spawned = true;
            Log.net(myName.toUpperCase(), "ELECTION market already registered. Skip spawn.");
            nudgeMarket();
            return true;
        }

        String name = "market-" + myName;

        try {
            owner.getContainerController()
                    .createNewAgent(name, "cw.agents.MarketAgent",
                            new Object[]{
                                    String.valueOf(totalTicks),
                                    String.valueOf(tickMs),
                                    String.valueOf(collectMs),
                                    String.valueOf(startTick),
                                    "true"})
                    .start();

            spawned = true;
            Log.market("ELECTION WON by " + myName.toUpperCase()
                    + " -> spawned " + name.toUpperCase()
                    + " (auto-resume from t=" + startTick + ")");
            return true;

        } catch (Exception e) {
            Log.err(myName.toUpperCase(), "ELECTION spawn failed: " + e.getMessage());
            return false;
        }
    }

    /** START текущему рынку. Использует owner, а не myAgent. */
    private void nudgeMarket() {
        Agent a = owner;
        if (a == null) {
            return;
        }

        AID m = Discovery.first(a, Proto.SVC_MARKET);
        if (m == null) {
            return;
        }

        ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
        req.setLanguage(Proto.MARKET_CONTROL);
        req.addReceiver(m);
        req.setContent("START");
        a.send(req);

        Log.net(myName.toUpperCase(),
                "ELECTION sent START to " + m.getLocalName().toUpperCase());
    }

    /**
     * Повторный START через 1.5 с.
     * Ссылка на агента захватывается в final-переменную: к моменту срабатывания
     * это поведение уже удалено и Behaviour.myAgent == null.
     */
    private void scheduleDelayedNudge() {
        final Agent a = owner;
        final String who = myName;
        if (a == null) {
            return;
        }

        a.addBehaviour(new WakerBehaviour(a, 1500) {
            @Override
            protected void onWake() {
                AID m = Discovery.first(a, Proto.SVC_MARKET);
                if (m == null) {
                    return;
                }
                ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
                req.setLanguage(Proto.MARKET_CONTROL);
                req.addReceiver(m);
                req.setContent("START");
                a.send(req);

                Log.debug(who.toUpperCase(),
                        "ELECTION delayed START to " + m.getLocalName().toUpperCase());
            }
        });
    }

    // ================================================================
    // Рассылки
    // ================================================================

    private void broadcastHello() {
        if (peers.isEmpty()) {
            return;
        }
        ACLMessage msg = new ACLMessage(ACLMessage.INFORM);
        msg.setLanguage(Proto.ELECTION);
        msg.setContent("HELLO;" + electionId + ";" + priority + ";" + myName);
        for (AID p : peers) {
            msg.addReceiver(p);
        }
        owner.send(msg);
    }

    private void sendHello(AID target) {
        if (target == null || myName.equals(target.getLocalName())) {
            return;
        }
        ACLMessage msg = new ACLMessage(ACLMessage.INFORM);
        msg.setLanguage(Proto.ELECTION);
        msg.setContent("HELLO;" + electionId + ";" + priority + ";" + myName);
        msg.addReceiver(target);
        owner.send(msg);
    }

    private void broadcastElected() {
        ACLMessage msg = new ACLMessage(ACLMessage.INFORM);
        msg.setLanguage(Proto.ELECTION);
        msg.setContent("ELECTED;" + electionId + ";" + myName);

        boolean any = false;
        for (Candidate c : candidates.values()) {
            if (!myName.equals(c.name)) {
                msg.addReceiver(c.aid);
                any = true;
            }
        }
        if (any) {
            owner.send(msg);
            Log.net(myName.toUpperCase(), "ELECTION ELECTED sent: " + myName.toUpperCase());
        }
    }
}