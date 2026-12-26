package cw.agents;

import cw.model.Battery;
import cw.model.Order;
import cw.model.Profiles;
import cw.util.Discovery;
import cw.util.Log;
import cw.util.Num;
import cw.util.Proto;
import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.core.behaviours.TickerBehaviour;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.Random;

/**
 * Агент-участник (домохозяйство / ветроустановка / коммерческий потребитель).
 *
 * Аргументы: { profile, baseKw, genKw, batteryCapacity, batteryPower, seed }
 *   profile: "solar" | "wind" | "load" | "commercial"
 *
 * Цикл одного такта:
 *   CFP  -> расчёт генерации/потребления -> решение по батарее -> PROPOSE/REFUSE
 *   INFORM(клиринг) -> REQUEST в сеть на остаток
 *   INFORM(сеть)    -> учёт затрат -> REPORT в MetricsAgent
 *
 * Прогноз цены/генерации запрашивается асинхронно и используется в следующем такте,
 * поэтому ожидание прогноза не задерживает подачу заявки.
 *
 * Отказоустойчивость: при MARKET_DIED или отсутствии CFP дольше таймаута
 * агент переходит на прямую работу с сетью и запускает перевыборы рынка.
 */
public class ProsumerAgent extends Agent {

    // ---- конфигурация ----
    private String profile = "load";
    private double baseKw = 1.5;
    private double genKw = 0.0;
    private long seed = 1L;
    private Battery battery;
    private double batteryCapacity = 0.0;
    private double batteryPower = 0.0;
    private Random rnd;

    // ---- параметры симуляции, полученные из CFP ----
    private long tickMs = 1200;
    private int totalTicks = 24;
    private long collectMs = 600;
        private static final long ELECTION_COOLDOWN = 15_000L;

    // ---- связь с рынком ----
    private AID market;
    private long lastCfpTime;
    private long lastElectionAt = 0L;
    private int silentNudges = 0;
    private boolean everSawMarket = false;
    private boolean marketPaused = false;
    private boolean simFinished = false;

    // ---- перевыборы ----
    private boolean electing = false;
    private MarketElectionBehaviour election;

    // ---- прогноз (кэш) ----
    private double priceForecast = -1.0;
    private double genForecast = -1.0;

    // ---- контекст текущего такта ----
    private int rTick = -1;
    private double rGen, rDemand, rTariff, rFeedIn;
    private double rChargeSurplus, rDischarge, rPlannedGridCharge, rBaseDeficit, rNet;
    private double rLocalBuy, rLocalSell, rMarketPrice;
    private boolean rPending = false;

    @Override
    protected void setup() {
        Object[] args = getArguments();
        if (args != null) {
            if (args.length > 0 && args[0] != null) profile = args[0].toString().trim().toLowerCase();
            if (args.length > 1 && args[1] != null) baseKw = Num.d(args[1].toString());
            if (args.length > 2 && args[2] != null) genKw = Num.d(args[2].toString());
        }

        double cap = 0.0;
        double power = 0.0;
        if (args != null) {
            if (args.length > 3 && args[3] != null) cap = Num.d(args[3].toString());
            if (args.length > 4 && args[4] != null) power = Num.d(args[4].toString());
            if (args.length > 5 && args[5] != null) seed = Num.l(args[5].toString());
        }

        this.batteryCapacity = cap;
        this.batteryPower = power;
        battery = new Battery(cap, power, 0.95, 0.95, cap * 0.3);
        rnd = new Random(seed);
        lastCfpTime = System.currentTimeMillis();

        Discovery.register(this, Proto.SVC_PROSUMER, getLocalName() + "-prosumer");

        Log.sys(getLocalName().toUpperCase(),
                "Prosumer up: profile=" + profile + " base=" + Log.n(baseKw)
                        + " gen=" + Log.n(genKw) + " battery=" + Log.n(battery.capacity)
                        + "kWh/" + Log.n(battery.maxPower) + "kW");

        addBehaviour(new MainServer());
        addBehaviour(new MarketWatchdog());
    }

    // ================================================================
    // Основной обработчик сообщений
    // ================================================================

    private class MainServer extends CyclicBehaviour {
        private final MessageTemplate mt = MessageTemplate.or(
                MessageTemplate.or(
                        MessageTemplate.MatchLanguage(Proto.MARKET),
                        MessageTemplate.MatchLanguage(Proto.GRID)),
                MessageTemplate.or(
                        MessageTemplate.MatchLanguage(Proto.FORECAST),
                        MessageTemplate.MatchLanguage(Proto.MARKET_CONTROL)));

        @Override
        public void action() {
            ACLMessage msg = receive(mt);
            if (msg == null) {
                block();
                return;
            }

            String lang = msg.getLanguage();
            if (lang == null) {
                return;
            }

            switch (lang) {
                case Proto.MARKET:
                    if (msg.getPerformative() == ACLMessage.CFP) {
                        handleCfp(msg);
                    } else if (msg.getPerformative() == ACLMessage.INFORM) {
                        handleClearing(msg);
                    }
                    break;

                case Proto.GRID:
                    if (msg.getPerformative() == ACLMessage.INFORM) {
                        handleGrid(msg);
                    }
                    break;

                case Proto.FORECAST:
                    if (msg.getPerformative() == ACLMessage.INFORM) {
                        handleForecast(msg);
                    }
                    break;

                case Proto.MARKET_CONTROL:
                    if (msg.getPerformative() == ACLMessage.INFORM) {
                        handleControl(msg);
                    }
                    break;

                default:
                    break;
            }
        }
    }

    // ================================================================
    // Шаг 1: CFP -> решение по батарее -> заявка
    // ================================================================

    private void handleCfp(ACLMessage cfp) {
        String[] p = cfp.getContent().split(";");
        if (p.length < 7) {
            return;
        }

        int t = Num.i(p[0]);
        rTariff = Num.d(p[1]);
        rFeedIn = Num.d(p[2]);
        double lastPrice = Num.d(p[3]);
        tickMs = Num.l(p[4]);
        totalTicks = Num.i(p[5]);
        collectMs = Num.l(p[6]);

        market = cfp.getSender();
        lastCfpTime = System.currentTimeMillis();
        everSawMarket = true;
        marketPaused = false;
        simFinished = false;

        // Рынок вернулся (например, после перевыборов) — выборы больше не нужны.
        if (electing) {
            cancelElection();
        }

        if (priceForecast <= 0 && lastPrice > 0) {
            priceForecast = lastPrice;
        }

        rTick = t;
        rGen = generation(t);
        rDemand = demand(t);
        rLocalBuy = 0;
        rLocalSell = 0;
        rMarketPrice = 0;
        rPending = true;

        rNet = decideBattery();

        // Заявка
        ACLMessage reply = cfp.createReply();
        reply.setLanguage(Proto.MARKET);
        reply.setConversationId(cfp.getConversationId());

        if (rNet > Proto.EPS) {
            double ask = rFeedIn + (rTariff - rFeedIn) * (0.10 + 0.30 * rnd.nextDouble());
            Order o = new Order(getLocalName(), Order.Side.SELL, rNet, ask);
            reply.setPerformative(ACLMessage.PROPOSE);
            reply.setContent(o.toPayload());
        } else {
            double need = Math.max(0.0, -rNet) + rPlannedGridCharge;
            if (need > Proto.EPS) {
                double bid = rTariff * (0.85 + 0.13 * rnd.nextDouble());
                Order o = new Order(getLocalName(), Order.Side.BUY, need, bid);
                reply.setPerformative(ACLMessage.PROPOSE);
                reply.setContent(o.toPayload());
            } else {
                reply.setPerformative(ACLMessage.REFUSE);
                reply.setContent("SELF_BALANCED");
            }
        }
        send(reply);

        Log.debug(getLocalName().toUpperCase(), String.format(
                "t=%02d g=%s d=%s net=%s chg=%s dis=%s gridChgPlan=%s -> %s",
                t, Log.n(rGen), Log.n(rDemand), Log.n(rNet),
                Log.n(rChargeSurplus), Log.n(rDischarge), Log.n(rPlannedGridCharge),
                reply.getPerformative() == ACLMessage.PROPOSE ? "PROPOSE" : "REFUSE"));

        // Наблюдение и запрос прогноза (асинхронно, не блокирует заявку)
        sendObservation(t);
        requestForecast(t);
    }

    /**
     * Стратегия накопителя. Возвращает net = генерация + разряд − заряд − потребление.
     *
     * Заряд от собственного избытка применяется сразу (энергия своя, гарантирована).
     * Заряд от сети только ПЛАНИРУРУЕТСЯ и применяется после подтверждения сетью.
     */
    private double decideBattery() {
        rChargeSurplus = 0;
        rDischarge = 0;
        rPlannedGridCharge = 0;
        rBaseDeficit = 0;

        double pHat = priceForecast > 0 ? priceForecast : rTariff * 0.70;
        double low = 0.60 * rTariff;
        double high = 0.85 * rTariff;

        double surplus = rGen - rDemand;

        if (surplus > Proto.EPS) {
            if (pHat >= high && !battery.isEmpty()) {
                // Дорого — продаём максимум: и избыток, и запас батареи.
                rDischarge = battery.discharge(battery.maxPower);
            } else {
                // Дёшево/средне — сохраняем бесплатный избыток в батарею.
                rChargeSurplus = battery.charge(surplus);
            }
            return surplus - rChargeSurplus + rDischarge;
        }

        double deficit = -surplus;

        if (pHat >= high && !battery.isEmpty()) {
            rDischarge = battery.discharge(deficit);
        }

        rBaseDeficit = Math.max(0.0, deficit - rDischarge);
        double net = rDischarge - deficit;

        if (pHat <= low && !battery.isEmpty()) {
            double room = (battery.capacity - battery.soc()) / battery.effCharge;
            rPlannedGridCharge = Math.max(0.0, Math.min(battery.maxPower, room));
        }

        return net;
    }

    // ================================================================
    // Шаг 2: результат клиринга -> запрос остатка в сеть
    // ================================================================

    private void handleClearing(ACLMessage inf) {
        String[] p = inf.getContent().split(";");
        if (p.length < 6) {
            return;
        }

        int t = Num.i(p[0]);
        if (t != rTick || !rPending) {
            return;
        }

        String side = p[1].trim().toUpperCase();
        double traded = Num.d(p[3]);
        double price = Num.d(p[4]);
        double residual = Num.d(p[5]);

        rMarketPrice = price;

        double need = 0;
        double surplus = 0;

        if ("BUY".equals(side)) {
            rLocalBuy = traded;
            need = residual;
        } else if ("SELL".equals(side)) {
            rLocalSell = traded;
            surplus = residual;
        } else {
            // NONE: сделки не было — остаток считаем из собственного net.
            if (rNet < -Proto.EPS) {
                need = -rNet + rPlannedGridCharge;
            } else if (rNet > Proto.EPS) {
                surplus = rNet;
            } else {
                need = rPlannedGridCharge;
            }
        }

        if (need > Proto.EPS) {
            sendGridRequest(Order.Side.BUY, need, t);
        } else if (surplus > Proto.EPS) {
            sendGridRequest(Order.Side.SELL, surplus, t);
        } else {
            finalizeReport(0, 0, 0, 0, 0);
        }
    }

    private void sendGridRequest(Order.Side side, double qty, int t) {
        ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
        req.setLanguage(Proto.GRID);
        req.addReceiver(new AID(Proto.GRID_AGENT, AID.ISLOCALNAME));
        req.setContent("RESIDUAL;" + side.name() + ";" + Num.f(qty) + ";" + t);
        send(req);
    }

    // ================================================================
    // Шаг 3: ответ сети -> учёт затрат -> отчёт
    // ================================================================

    private void handleGrid(ACLMessage inf) {
        String[] p = inf.getContent().split(";");
        if (p.length < 6) {
            return;
        }

        int t = Num.i(p[0]);
        if (t != rTick || !rPending) {
            return;
        }

        String side = p[1].trim().toUpperCase();
        double requested = Num.d(p[2]);
        double delivered = Num.d(p[3]);
        double money = Num.d(p[5]);

        double gridImport = 0, gridExport = 0, expense = 0, income = 0, unserved = 0;

        if ("BUY".equals(side)) {
            gridImport = delivered;
            expense = money;

            // Сначала покрываем нагрузку, остатком заряжаем батарею.
            unserved = Math.max(0.0, rBaseDeficit - delivered);
            double leftover = Math.max(0.0, delivered - rBaseDeficit);
            double actualCharge = Math.min(rPlannedGridCharge, leftover);
            if (actualCharge > Proto.EPS) {
                battery.charge(actualCharge);
            }
        } else {
            gridExport = delivered;
            income = money;
        }

        Log.debug(getLocalName().toUpperCase(), String.format(
                "t=%02d GRID %s req=%s got=%s money=%s unserved=%s",
                t, side, Log.n(requested), Log.n(delivered), Log.n(money), Log.n(unserved)));

        finalizeReport(gridImport, gridExport, expense, income, unserved);
    }

    private void finalizeReport(double gridImport, double gridExport,
                                double expense, double income, double unserved) {
        double cost = rLocalBuy * rMarketPrice + expense
                - rLocalSell * rMarketPrice - income;

        double base = Math.max(0.0, rDemand - rGen) * rTariff
                - Math.max(0.0, rGen - rDemand) * rFeedIn;

        String payload = "REPORT;" + getLocalName()
                + ";" + rTick
                + ";" + Num.f(rGen)
                + ";" + Num.f(rDemand)
                + ";" + Num.f(rLocalBuy)
                + ";" + Num.f(rLocalSell)
                + ";" + Num.f(gridImport)
                + ";" + Num.f(gridExport)
                + ";" + Num.f(cost)
                + ";" + Num.f(base)
                + ";" + Num.f(unserved)
                + ";" + Num.f(battery.socPercent());

        ACLMessage rep = new ACLMessage(ACLMessage.INFORM);
        rep.setLanguage(Proto.REPORT);
        rep.addReceiver(new AID(Proto.METRICS_AGENT, AID.ISLOCALNAME));
        rep.setContent(payload);
        send(rep);

        rPending = false;
    }

    // ================================================================
    // Прогноз
    // ================================================================

    private void sendObservation(int t) {
        ACLMessage obs = new ACLMessage(ACLMessage.INFORM);
        obs.setLanguage(Proto.FORECAST);
        obs.addReceiver(new AID(Proto.FORECAST_AGENT, AID.ISLOCALNAME));
        obs.setContent("OBS;" + getLocalName() + ";" + t + ";" + Num.f(rGen) + ";" + Num.f(rDemand));
        send(obs);
    }

    private void requestForecast(int t) {
        ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
        req.setLanguage(Proto.FORECAST);
        req.addReceiver(new AID(Proto.FORECAST_AGENT, AID.ISLOCALNAME));
        req.setContent("PRED;" + getLocalName() + ";" + t);
        send(req);
    }

    private void handleForecast(ACLMessage inf) {
        String[] p = inf.getContent().split(";");
        if (p.length < 3 || !"PRED".equals(p[0])) {
            return;
        }
        double g = Num.d(p[1]);
        double price = Num.d(p[2]);
        if (g >= 0) genForecast = g;
        if (price > 0) priceForecast = price;
    }

    // ================================================================
    // Управление и отказоустойчивость
    // ================================================================

    private void handleControl(ACLMessage inf) {
        String content = inf.getContent() == null ? "" : inf.getContent();
        String token = content.split(";")[0].trim().toUpperCase();

        switch (token) {
            case "PAUSED":
                marketPaused = true;
                break;

            case "RESUMED":
                marketPaused = false;
                lastCfpTime = System.currentTimeMillis();
                break;

            case "RESET":
                resetProsumerState();
                break;

            case "SIM_FINISHED":
                simFinished = true;
                marketPaused = true;
                break;

            case "MARKET_DIED":
                Log.net(getLocalName().toUpperCase(), "MARKET_DIED received. Fallback to grid + re-election.");
                fallbackToGrid();
                triggerElection();
                break;

            default:
                break;
        }
    }

    /** Деградация: без рынка закрываем потребность напрямую через сеть. */
    private void fallbackToGrid() {
        if (!rPending) {
            return;
        }

        rLocalBuy = 0;
        rLocalSell = 0;
        rMarketPrice = 0;

        double need = Math.max(0.0, -rNet) + rPlannedGridCharge;
        double surplus = Math.max(0.0, rNet);

        if (need > Proto.EPS) {
            sendGridRequest(Order.Side.BUY, need, rTick);
        } else if (surplus > Proto.EPS) {
            sendGridRequest(Order.Side.SELL, surplus, rTick);
        } else {
            finalizeReport(0, 0, 0, 0, 0);
        }
    }

    private class MarketWatchdog extends TickerBehaviour {
        MarketWatchdog() {
            super(ProsumerAgent.this, 1000);
        }

        @Override
        protected void onTick() {
            long now = System.currentTimeMillis();

            // Выборы завершились — даём новому рынку время на первый CFP.
            if (electing && election != null && election.done()) {
                electing = false;
                election = null;
                lastCfpTime = now;
                silentNudges = 0;
            }

            if (!everSawMarket || marketPaused || simFinished || electing) {
                return;
            }

            long elapsed = now - lastCfpTime;
            long timeout = 2 * tickMs + 1500;

            if (elapsed <= timeout) {
                silentNudges = 0;
                return;
            }

            AID market = Discovery.first(ProsumerAgent.this, Proto.SVC_MARKET);

            // Случай 1: рынок зарегистрирован, но молчит.
            // Сначала дешёвый «пинок» START, и только потом выборы.
            if (market != null) {
                silentNudges++;
                nudgeMarket(market);
                lastCfpTime = now;

                Log.net(getLocalName().toUpperCase(),
                        "Market silent " + elapsed + "ms -> START nudge #" + silentNudges);

                if (silentNudges >= 3 && (now - lastElectionAt) > ELECTION_COOLDOWN) {
                    Log.net(getLocalName().toUpperCase(),
                            "Market still silent after nudges. Re-election.");
                    fallbackToGrid();
                    triggerElection();
                }
                return;
            }

            // Случай 2: рынка в DF нет вовсе.
            if ((now - lastElectionAt) < ELECTION_COOLDOWN) {
                return;
            }

            Log.net(getLocalName().toUpperCase(),
                    "No CFP for " + elapsed + "ms and no market in DF. Re-election.");
            fallbackToGrid();
            triggerElection();
        }
    }

    private void triggerElection() {
        if (electing) {
            return;
        }
        electing = true;
        lastElectionAt = System.currentTimeMillis();
        silentNudges = 0;

        election = new MarketElectionBehaviour(this, totalTicks, tickMs, collectMs, rTick + 1);
        addBehaviour(election);

        Log.net(getLocalName().toUpperCase(), "Re-election started.");
    }

    /** «Пинок» зарегистрированному, но молчащему рынку. */
    private void nudgeMarket(AID market) {
        ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
        req.setLanguage(Proto.MARKET_CONTROL);
        req.addReceiver(market);
        req.setContent("START");
        send(req);
    }

    private void cancelElection() {
        if (election != null) {
            removeBehaviour(election);
            election = null;
        }
        electing = false;
        Log.net(getLocalName().toUpperCase(), "Re-election cancelled: market is alive.");
    }

        /** Сброс к исходному состоянию: батарея, прогноз, контекст такта, флаги рынка. */
    private void resetProsumerState() {
        battery = new Battery(batteryCapacity, batteryPower, 0.95, 0.95, batteryCapacity * 0.3);

        lastElectionAt = 0L;
        silentNudges = 0;
        
        priceForecast = -1.0;
        genForecast = -1.0;

        rTick = -1;
        rPending = false;
        rGen = rDemand = rTariff = rFeedIn = 0.0;
        rChargeSurplus = rDischarge = rPlannedGridCharge = rBaseDeficit = rNet = 0.0;
        rLocalBuy = rLocalSell = rMarketPrice = 0.0;

        everSawMarket = false;
        marketPaused = false;
        simFinished = false;
        lastCfpTime = System.currentTimeMillis();

        cancelElection();

        Log.sys(getLocalName().toUpperCase(),
                "State RESET (battery SOC = " + Log.n(battery.soc()) + " kWh).");
    }

    // ================================================================
    // Профили
    // ================================================================

    private double generation(int t) {
        switch (profile) {
            case "solar":
                return Profiles.solar(t, genKw, seed);
            case "wind":
                return Profiles.wind(t, genKw, seed);
            default:
                return 0.0;
        }
    }

    private double demand(int t) {
        if ("commercial".equals(profile)) {
            return Profiles.commercial(t, baseKw, seed);
        }
        return Profiles.demand(t, baseKw, seed);
    }

    @Override
    protected void takeDown() {
        Discovery.deregister(this);
        Log.sys(getLocalName().toUpperCase(), "Prosumer terminated.");
    }
}