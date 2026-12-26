package cw.agents;

import cw.model.ClearingResult;
import cw.model.MarketClearing;
import cw.model.Order;
import cw.model.Profiles;
import cw.model.TradeResult;
import cw.util.Discovery;
import cw.util.Log;
import cw.util.Num;
import cw.util.Proto;
import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.core.behaviours.TickerBehaviour;
import jade.core.behaviours.WakerBehaviour;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Агент локального рынка (организатор двойного аукциона).
 *
 * Роль в протоколе:
 *   1. TickerBehaviour задаёт такт симуляции (1 такт = 1 час модельных суток).
 *   2. В начале такта рассылает CFP всем участникам, найденным в DF.
 *   3. CyclicBehaviour собирает PROPOSE / REFUSE.
 *   4. По истечении окна сбора (WakerBehaviour) или при получении всех ответов
 *      выполняет клиринг и рассылает персональные INFORM.
 *   5. Публикует ROUND-отчёт в MetricsAgent и ForecastAgent.
 *
 * Отказоустойчивость:
 *   KILL         — «graceful»: рассылает MARKET_DIED, дерегистрируется, умирает;
 *   KILL;SILENT  — эмуляция внешнего убийства (RMA): умирает без уведомления,
 *                  участники обнаруживают пропажу CFP по таймауту (watchdog).
 */
public class MarketAgent extends Agent {

    // ---- параметры симуляции ----
    private int totalTicks = 24;
    private long tickMs = 1200;
    private long collectMs = 600;
    private int startTick = 0;

    // ---- состояние ----
    private int tick = -1;
    private boolean running = true;
    private boolean finished = false;
    private boolean started = false;
    private boolean autoStart = false;
    private boolean roundOpen = false;

    private String roundId = "";
    private double tariff;
    private double feedIn;
    private double lastPrice = 0.0;

    private final Map<String, Order> orders = new LinkedHashMap<>();
    private final Set<String> responders = new HashSet<>();
    private int expected = 0;

    private List<AID> prosumers = new ArrayList<>();
    private TickerBehaviour clock;

    @Override
    protected void setup() {
        Object[] args = getArguments();
        if (args != null) {
            if (args.length > 0 && args[0] != null) totalTicks = Num.i(args[0].toString());
            if (args.length > 1 && args[1] != null) tickMs = Num.l(args[1].toString());
            if (args.length > 2 && args[2] != null) collectMs = Num.l(args[2].toString());
            if (args.length > 3 && args[3] != null) startTick = Num.i(args[3].toString());
        }

        if (collectMs >= tickMs) {
            collectMs = Math.max(100, tickMs / 2);
        }

        Discovery.register(this, Proto.SVC_MARKET, getLocalName() + "-market");
        Log.sys(getLocalName().toUpperCase(),
                "Market up. ticks=" + totalTicks + " tickMs=" + tickMs + " collectMs=" + collectMs
                        + " startTick=" + startTick);

        addBehaviour(new ControlServer());
        addBehaviour(new ProposalServer());

        // Рынок от лаунчера стоит и ждёт START.
        // Рынок от перевыборов обязан продолжить сутки сам.
        if (args != null && args.length > 4 && args[4] != null) {
            autoStart = Boolean.parseBoolean(args[4].toString().trim());
        }

        if (autoStart) {
            Log.market("Market created by RE-ELECTION: auto-resume from t=" + startTick + ".");
            addBehaviour(new WakerBehaviour(this, 800) {
                @Override
                protected void onWake() {
                    if (!started) {
                        startClock();
                    }
                }
            });
        } else {
            Log.market("Market ready. Simulation is IDLE. Type 'start' in the client console.");
        }
    }

    // ================================================================
    // Такты симуляции
    // ================================================================

    private void startClock() {
        stopClock();
        tick = startTick - 1;
        finished = false;
        running = true;

        clock = new TickerBehaviour(this, tickMs) {
            @Override
            protected void onTick() {
                advance();
            }
        };
        addBehaviour(clock);

        Log.market("Simulation STARTED (ticks=" + totalTicks + ", tick=" + tickMs + "ms)");
        started = true;
    }

    private void stopClock() {
        if (clock != null) {
            clock.stop();
            removeBehaviour(clock);
            clock = null;
        }
    }

        /** Полный сброс рынка: часы стоят, такт -1, участники получают RESET. */
    private void doReset() {
        stopClock();
        started = false;
        tick = -1;
        startTick = 0;
        finished = false;
        running = false;
        roundOpen = false;
        orders.clear();
        responders.clear();
        expected = 0;
        lastPrice = 0.0;

        broadcastControl("RESET");

        Log.market("Market RESET: clock stopped, t=-1. Waiting for START.");
    }

    private void advance() {
        if (!running || finished) {
            return;
        }

        // Страховка: если предыдущий раунд почему-то ещё открыт — закрываем.
        if (roundOpen) {
            closeRound(roundId);
        }

        tick++;

        if (tick >= totalTicks) {
            finishSimulation();
            return;
        }

        openRound();
    }

    private void openRound() {
        prosumers = Discovery.search(this, Proto.SVC_PROSUMER);

        if (prosumers.isEmpty()) {
            Log.err(getLocalName().toUpperCase(), "No prosumers in DF. Round skipped.");
            return;
        }

        tariff = Profiles.tariff(tick);
        feedIn = Profiles.feedIn(tick);

        orders.clear();
        responders.clear();
        expected = prosumers.size();

        roundId = "R" + tick + "-" + UUID.randomUUID().toString().substring(0, 8);

        ACLMessage cfp = new ACLMessage(ACLMessage.CFP);
        cfp.setLanguage(Proto.MARKET);
        cfp.setConversationId(roundId);
        cfp.setContent(tick
                + ";" + Num.f(tariff)
                + ";" + Num.f(feedIn)
                + ";" + Num.f(lastPrice)
                + ";" + tickMs
                + ";" + totalTicks
                + ";" + collectMs);

        for (AID p : prosumers) {
            cfp.addReceiver(p);
        }
        send(cfp);

        roundOpen = true;

        Log.market(String.format("t=%02d CFP -> %d prosumers | tariff=%s feedIn=%s",
                tick, prosumers.size(), Log.n(tariff), Log.n(feedIn)));

        final String myRound = roundId;
        addBehaviour(new WakerBehaviour(this, collectMs) {
            @Override
            protected void onWake() {
                closeRound(myRound);
            }
        });
    }

    private void closeRound(String forRound) {
        if (!roundOpen || !roundId.equals(forRound)) {
            return;
        }
        roundOpen = false;

        ClearingResult cr = MarketClearing.clear(new ArrayList<>(orders.values()));

        if (cr.hasTrades()) {
            lastPrice = cr.price;
        }

        // Персональные результаты. Тем, кто не подавал заявку, отправляем NONE.
        for (AID p : prosumers) {
            String name = p.getLocalName();
            TradeResult tr = cr.get(name);

            String payload;
            if (tr != null) {
                payload = tick + ";" + tr.toPayload();
            } else {
                payload = tick + ";NONE;0;0;" + Num.f(cr.price) + ";0";
            }

            ACLMessage inf = new ACLMessage(ACLMessage.INFORM);
            inf.setLanguage(Proto.MARKET);
            inf.setConversationId(roundId);
            inf.addReceiver(p);
            inf.setContent(payload);
            send(inf);
        }

        publishRound(cr);

        if (cr.hasTrades()) {
            Log.market(String.format("t=%02d CLEAR p*=%s Q*=%s (orders=%d/%d)",
                    tick, Log.n(cr.price), Log.n(cr.volume), orders.size(), expected));
        } else {
            Log.market(String.format("t=%02d CLEAR no trades (orders=%d/%d)",
                    tick, orders.size(), expected));
        }
    }

    private void publishRound(ClearingResult cr) {
        String payload = "ROUND;" + tick
                + ";" + Num.f(cr.price)
                + ";" + Num.f(cr.volume)
                + ";" + Num.f(tariff)
                + ";" + Num.f(feedIn);

        ACLMessage rep = new ACLMessage(ACLMessage.INFORM);
        rep.setLanguage(Proto.REPORT);
        rep.setContent(payload);
        rep.addReceiver(new AID(Proto.METRICS_AGENT, AID.ISLOCALNAME));
        rep.addReceiver(new AID(Proto.FORECAST_AGENT, AID.ISLOCALNAME));
        send(rep);
    }

    private void finishSimulation() {
        finished = true;
        running = false;
        stopClock();

        ACLMessage fin = new ACLMessage(ACLMessage.INFORM);
        fin.setLanguage(Proto.REPORT);
        fin.setContent("FINISH;" + totalTicks);
        fin.addReceiver(new AID(Proto.METRICS_AGENT, AID.ISLOCALNAME));
        send(fin);

        broadcastControl("SIM_FINISHED");

        Log.market("Simulation FINISHED at t=" + tick + ". Use 'metrics' to print the report.");
    }

    // ================================================================
    // Приём заявок
    // ================================================================

    private class ProposalServer extends CyclicBehaviour {
        private final MessageTemplate mt = MessageTemplate.and(
                MessageTemplate.MatchLanguage(Proto.MARKET),
                MessageTemplate.or(
                        MessageTemplate.MatchPerformative(ACLMessage.PROPOSE),
                        MessageTemplate.MatchPerformative(ACLMessage.REFUSE)));

        @Override
        public void action() {
            ACLMessage msg = receive(mt);
            if (msg == null) {
                block();
                return;
            }

            if (!roundOpen || !roundId.equals(msg.getConversationId())) {
                Log.debug(getLocalName().toUpperCase(),
                        "Late proposal ignored from " + msg.getSender().getLocalName());
                return;
            }

            String name = msg.getSender().getLocalName();
            if (!responders.add(name)) {
                return; // дубликат
            }

            if (msg.getPerformative() == ACLMessage.PROPOSE) {
                Order o = Order.parse(name, msg.getContent());
                if (o != null) {
                    orders.put(name, o);
                    Log.debug(getLocalName().toUpperCase(), "ORDER " + o);
                }
            } else {
                Log.debug(getLocalName().toUpperCase(), "REFUSE from " + name);
            }

            if (responders.size() >= expected) {
                closeRound(roundId);
            }
        }
    }

    // ================================================================
    // Управление (kill-switch, pause, speed, status)
    // ================================================================

    private class ControlServer extends CyclicBehaviour {
        private final MessageTemplate mt = MessageTemplate.and(
                MessageTemplate.MatchLanguage(Proto.MARKET_CONTROL),
                MessageTemplate.MatchPerformative(ACLMessage.REQUEST));

        @Override
        public void action() {
            ACLMessage msg = receive(mt);
            if (msg == null) {
                block();
                return;
            }

            String content = msg.getContent() == null ? "" : msg.getContent().trim();
            String[] p = content.split(";");
            String cmd = p[0].toUpperCase();

            switch (cmd) {
                case "START":
                    if (!started || finished) {
                        // startTick НЕ сбрасываем: у рынка от перевыборов он равен
                        // прерванному такту, у рынка от лаунчера — нулю.
                        startClock();
                        Log.market("Simulation STARTED by command (from t=" + startTick + ").");
                    } else if (!running) {
                        running = true;
                        broadcastControl("RESUMED");
                        Log.market("Simulation RESUMED");
                    }
                    // если уже идёт — ничего не делаем (идемпотентно)
                    replyStatus(msg);
                    break;

                case "RESET":
                    doReset();
                    replyStatus(msg);
                    break;

                case "RESTART":
                    doReset();
                    startClock();
                    replyStatus(msg);
                    break;

                case "PAUSE":
                    running = false;
                    broadcastControl("PAUSED");
                    Log.market("Simulation PAUSED at t=" + tick);
                    replyStatus(msg);
                    break;

                case "RESUME":
                    running = true;
                    broadcastControl("RESUMED");
                    Log.market("Simulation RESUMED at t=" + tick);
                    replyStatus(msg);
                    break;

                case "SPEED":
                    if (p.length > 1) {
                        long newTick = Math.max(200, Num.l(p[1]));
                        tickMs = newTick;
                        if (collectMs >= tickMs) {
                            collectMs = Math.max(100, tickMs / 2);
                        }
                        boolean wasRunning = running;
                        stopClock();
                        int savedTick = tick;
                        startClock();
                        tick = savedTick;
                        running = wasRunning;
                        Log.market("Speed changed: tick=" + tickMs + "ms collect=" + collectMs + "ms");
                    }
                    replyStatus(msg);
                    break;

                case "STATUS":
                    replyStatus(msg);
                    break;

                case "KILL":
                    // KILL         -> graceful: уведомляем участников
                    // KILL;SILENT  -> эмуляция внешнего убийства: без уведомления
                    boolean silent = p.length > 1 && "SILENT".equalsIgnoreCase(p[1].trim());

                    Log.market("KILL-SWITCH received from "
                            + msg.getSender().getLocalName().toUpperCase()
                            + (silent ? " (SILENT)" : " (graceful)") + ". Dying.");

                    if (!silent) {
                        broadcastControl("MARKET_DIED");
                    } else {
                        Log.market("SILENT death: no MARKET_DIED signal. Watchdog path expected.");
                    }

                    Discovery.deregister(MarketAgent.this);
                    Log.market("DEREGISTERED from DF. Expect re-election among prosumers.");
                    doDelete();
                    break;

                default:
                    Log.err(getLocalName().toUpperCase(), "Unknown control command: " + content);
                    break;
            }
        }
    }

    private void replyStatus(ACLMessage request) {
        ACLMessage reply = request.createReply();
        reply.setPerformative(ACLMessage.INFORM);
        reply.setLanguage(Proto.MARKET_CONTROL);
        reply.setContent("STATUS;" + getLocalName()
                + ";" + tick
                + ";" + totalTicks
                + ";" + running
                + ";" + finished
                + ";" + Num.f(lastPrice)
                + ";" + prosumers.size()
                + ";" + tickMs);
        send(reply);
    }

    private void broadcastControl(String token) {
        List<AID> targets = Discovery.search(this, Proto.SVC_PROSUMER);
        if (targets.isEmpty()) {
            return;
        }

        ACLMessage inf = new ACLMessage(ACLMessage.INFORM);
        inf.setLanguage(Proto.MARKET_CONTROL);
        inf.setContent(token + ";" + getLocalName());
        for (AID t : targets) {
            inf.addReceiver(t);
        }
        send(inf);
    }

    @Override
    protected void takeDown() {
        Discovery.deregister(this);
        Log.sys(getLocalName().toUpperCase(), "Market terminated.");
    }
}