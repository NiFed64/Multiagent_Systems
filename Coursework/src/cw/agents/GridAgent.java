package cw.agents;

import cw.model.Order;
import cw.model.Profiles;
import cw.util.Discovery;
import cw.util.Log;
import cw.util.Num;
import cw.util.Proto;
import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.core.behaviours.WakerBehaviour;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Агент внешней сети (балансир последней инстанции).
 *
 * Аргументы: { feederCapacityKw }
 *
 * Заявки на остаток собираются в пакет по такту (окно 250 мс), затем:
 *   - суммарный импорт нормируется пропорционально, если превышает лимит фидера;
 *   - в островном режиме импорт и экспорт равны нулю (нагрузка не покрывается);
 *   - экспорт принимается по feed-in.
 *
 * Управление: ISLAND;ON|OFF, CAP;значение, STATUS.
 */
public class GridAgent extends Agent {

    private static final long SETTLE_WINDOW = 250;

    private double capacity = 25.0;
    private double initialCapacity = 25.0;
    private boolean island = false;

    private int currentTick = -1;
    private final Map<String, Pending> pending = new LinkedHashMap<>();

    private double lastImport = 0;
    private double lastExport = 0;

    private static class Pending {
        final AID who;
        final Order.Side side;
        final double requested;

        Pending(AID who, Order.Side side, double requested) {
            this.who = who;
            this.side = side;
            this.requested = requested;
        }
    }

    @Override
    protected void setup() {
        Object[] args = getArguments();
        if (args != null && args.length > 0 && args[0] != null) {
            capacity = Num.d(args[0].toString());
            initialCapacity = capacity;
        }

        Discovery.register(this, Proto.SVC_GRID, getLocalName() + "-grid");
        Log.sys(getLocalName().toUpperCase(),
                "Grid up. feeder capacity = " + Log.n(capacity) + " kW, island = " + island);

        addBehaviour(new ResidualServer());
        addBehaviour(new ControlServer());
    }

    // ================================================================
    // Балансировка остатков
    // ================================================================

    private class ResidualServer extends CyclicBehaviour {
        private final MessageTemplate mt = MessageTemplate.and(
                MessageTemplate.MatchLanguage(Proto.GRID),
                MessageTemplate.MatchPerformative(ACLMessage.REQUEST));

        @Override
        public void action() {
            ACLMessage msg = receive(mt);
            if (msg == null) {
                block();
                return;
            }

            String[] p = msg.getContent().split(";");
            if (p.length < 4 || !"RESIDUAL".equals(p[0])) {
                return;
            }

            Order.Side side = Order.Side.valueOf(p[1].trim().toUpperCase());
            double qty = Num.d(p[2]);
            int t = Num.i(p[3]);

            if (t < currentTick) {
                // Опоздавшая заявка прошлых тактов — обслуживаем индивидуально.
                settleOne(new Pending(msg.getSender(), side, qty), t, 1.0);
                return;
            }

            if (t != currentTick) {
                currentTick = t;
                pending.clear();
                lastImport = 0;
                lastExport = 0;

                final int batchTick = t;
                addBehaviour(new WakerBehaviour(GridAgent.this, SETTLE_WINDOW) {
                    @Override
                    protected void onWake() {
                        settleBatch(batchTick);
                    }
                });
            }

            pending.put(msg.getSender().getLocalName(), new Pending(msg.getSender(), side, qty));
        }
    }

    private void settleBatch(int t) {
        if (t != currentTick || pending.isEmpty()) {
            return;
        }

        double totalBuy = 0;
        for (Pending p : pending.values()) {
            if (p.side == Order.Side.BUY) {
                totalBuy += p.requested;
            }
        }

        double factor;
        if (island) {
            factor = 0.0;
        } else if (totalBuy > capacity && totalBuy > Proto.EPS) {
            factor = capacity / totalBuy;
        } else {
            factor = 1.0;
        }

        double sumImport = 0;
        double sumExport = 0;

        for (Pending p : pending.values()) {
            double delivered = settleOne(p, t, factor);
            if (p.side == Order.Side.BUY) {
                sumImport += delivered;
            } else {
                sumExport += delivered;
            }
        }

        lastImport = sumImport;
        lastExport = sumExport;

        if (factor < 1.0 && !island) {
            Log.grid(String.format("t=%02d RATIONING import demand=%s > cap=%s -> factor=%.3f",
                    t, Log.n(totalBuy), Log.n(capacity), factor));
        }

        Log.grid(String.format("t=%02d import=%s export=%s island=%s",
                t, Log.n(sumImport), Log.n(sumExport), island));

        pending.clear();
    }

    private double settleOne(Pending p, int t, double factor) {
        double tariff = Profiles.tariff(t);
        double feedIn = Profiles.feedIn(t);

        double delivered;
        double unitPrice;
        double money;

        if (p.side == Order.Side.BUY) {
            delivered = p.requested * factor;
            unitPrice = tariff;
            money = delivered * unitPrice;
        } else {
            delivered = island ? 0.0 : p.requested;
            unitPrice = feedIn;
            money = delivered * unitPrice;
        }

        ACLMessage inf = new ACLMessage(ACLMessage.INFORM);
        inf.setLanguage(Proto.GRID);
        inf.addReceiver(p.who);
        inf.setContent(t
                + ";" + p.side.name()
                + ";" + Num.f(p.requested)
                + ";" + Num.f(delivered)
                + ";" + Num.f(unitPrice)
                + ";" + Num.f(money));
        send(inf);

        return delivered;
    }

    // ================================================================
    // Управление
    // ================================================================

    private class ControlServer extends CyclicBehaviour {
        private final MessageTemplate mt = MessageTemplate.and(
                MessageTemplate.MatchLanguage(Proto.GRID_CONTROL),
                MessageTemplate.MatchPerformative(ACLMessage.REQUEST));

        @Override
        public void action() {
            ACLMessage msg = receive(mt);
            if (msg == null) {
                block();
                return;
            }

            String[] p = msg.getContent().trim().split(";");
            String cmd = p[0].toUpperCase();

            switch (cmd) {
                case "ISLAND":
                    if (p.length > 1) {
                        island = "ON".equalsIgnoreCase(p[1].trim());
                        Log.grid("ISLAND MODE = " + (island ? "ON (feeder lost)" : "OFF (feeder restored)"));
                    }
                    break;

                case "CAP":
                    if (p.length > 1) {
                        capacity = Math.max(0.0, Num.d(p[1]));
                        Log.grid("Feeder capacity set to " + Log.n(capacity) + " kW");
                    }
                    break;

                case "RESET":
                    island = false;
                    capacity = initialCapacity;
                    currentTick = -1;
                    pending.clear();
                    lastImport = 0;
                    lastExport = 0;
                    Log.grid("RESET: island=OFF, capacity=" + Log.n(capacity) + " kW");
                    break;

                case "STATUS":
                default:
                    break;
            }

            ACLMessage reply = msg.createReply();
            reply.setPerformative(ACLMessage.INFORM);
            reply.setLanguage(Proto.GRID_CONTROL);
            reply.setContent("STATUS;" + island
                    + ";" + Num.f(capacity)
                    + ";" + currentTick
                    + ";" + Num.f(lastImport)
                    + ";" + Num.f(lastExport));
            send(reply);
        }
    }

    @Override
    protected void takeDown() {
        Discovery.deregister(this);
        Log.sys(getLocalName().toUpperCase(), "Grid terminated.");
    }
}