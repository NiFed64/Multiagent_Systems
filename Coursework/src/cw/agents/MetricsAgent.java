package cw.agents;

import cw.util.Discovery;
import cw.util.Log;
import cw.util.Num;
import cw.util.Proto;
import cw.util.Results;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.Map;
import java.util.TreeMap;

/**
 * Агент метрик. Пассивно собирает отчёты и печатает результаты.
 *
 * Сообщения (язык energy-report):
 *   ROUND;tick;price;volume;tariff;feedIn
 *   REPORT;agent;tick;gen;demand;localBuy;localSell;gridImport;gridExport;cost;base;unserved;socPct
 *   FINISH;totalTicks
 *   REQUEST METRICS  -> печать текущего отчёта
 *
 * Метрики:
 *   Cost_actual   — фактические затраты (локальный рынок + сеть, минус выручка)
 *   Cost_baseline — контрфактические затраты «только сеть, без батарей»
 *   Saving %      = (base − cost) / base · 100
 *   SSR %         = (Σ min(gen,demand) + Σ localBuy) / Σ demand · 100
 *   Unserved      — непокрытая нагрузка (кВт·ч), критична в островном режиме
 */
public class MetricsAgent extends Agent {

    private int totalTicks = 24;
    private int lastReportedTick = -1;

    private static class Agg {
        double gen, demand, localBuy, localSell, gridImport, gridExport, cost, base, unserved;

        void add(double gen, double demand, double lb, double ls,
                 double gi, double ge, double cost, double base, double unserved) {
            this.gen += gen;
            this.demand += demand;
            this.localBuy += lb;
            this.localSell += ls;
            this.gridImport += gi;
            this.gridExport += ge;
            this.cost += cost;
            this.base += base;
            this.unserved += unserved;
        }

        double selfConsumed() {
            return Math.min(gen, demand);
        }

        void clear() {
            gen = demand = localBuy = localSell = 0;
            gridImport = gridExport = cost = base = unserved = 0;
        }
    }

    private static class RoundInfo {
        double price, volume, tariff, feedIn;
    }

    private final Map<Integer, Agg> byTick = new TreeMap<>();
    private final Map<String, Agg> byAgent = new TreeMap<>();
    private final Map<Integer, RoundInfo> rounds = new TreeMap<>();
    private final Agg total = new Agg();

    private double turnover = 0;
    private double priceVolumeSum = 0;

    @Override
    protected void setup() {
        Object[] args = getArguments();
        if (args != null && args.length > 0 && args[0] != null) {
            totalTicks = Num.i(args[0].toString());
        }

        Discovery.register(this, Proto.SVC_METRICS, getLocalName() + "-metrics");
        Log.sys(getLocalName().toUpperCase(), "Metrics up. Waiting for reports...");

        addBehaviour(new ReportServer());
    }

    private class ReportServer extends CyclicBehaviour {
        private final MessageTemplate mt = MessageTemplate.MatchLanguage(Proto.REPORT);

        @Override
        public void action() {
            ACLMessage msg = receive(mt);
            if (msg == null) {
                block();
                return;
            }

            if (msg.getPerformative() == ACLMessage.REQUEST) {
                String c = msg.getContent() == null ? "" : msg.getContent().trim();
                if ("METRICS".equalsIgnoreCase(c)) {
                    printFinal(false);
                } else if ("RESET".equalsIgnoreCase(c)) {
                    resetMetrics();
                }
                return;
            }

            String[] p = msg.getContent().split(";");
            String kind = p[0].toUpperCase();

            switch (kind) {
                case "ROUND":
                    handleRound(p);
                    break;
                case "REPORT":
                    handleReport(p);
                    break;
                case "RESET":
                    resetMetrics();
                    break;
                case "FINISH":
                    if (lastReportedTick >= 0) {
                        printTick(lastReportedTick);
                    }
                    printFinal(true);
                    writeSummaryCsv();
                    break;
                default:
                    break;
            }
        }
    }

    private void resetMetrics() {
        byTick.clear();
        byAgent.clear();
        rounds.clear();
        total.clear();
        turnover = 0;
        priceVolumeSum = 0;
        lastReportedTick = -1;
        Log.result("[METRICS] counters RESET.");
    }

    /** Дописывает итог прогона в Coursework/results/summary.csv. */
    private void writeSummaryCsv() {
        String header = "timestamp;run;ticks;gen;demand;localBuy;localSell;"
                + "gridImport;gridExport;turnover;avgPrice;cost;baseline;savingPct;ssrPct;unserved";

        double avgPrice = turnover > Proto.EPS ? priceVolumeSum / turnover : 0.0;
        double ssr = total.demand > Proto.EPS
                ? 100.0 * (total.selfConsumed() + total.localBuy) / total.demand
                : 0.0;

        String row = String.join(";",
                java.time.LocalDateTime.now().toString(),
                Results.label(),
                String.valueOf(byTick.size()),
                f(total.gen),
                f(total.demand),
                f(total.localBuy),
                f(total.localSell),
                f(total.gridImport),
                f(total.gridExport),
                f(turnover),
                f(avgPrice),
                f(total.cost),
                f(total.base),
                f(saving(total)),
                f(ssr),
                f(total.unserved));

        Results.appendSummary(header, row);
        Log.result("[METRICS] summary appended to Coursework/results/summary.csv");
    }

    private static String f(double v) {
        return String.format(java.util.Locale.US, "%.3f", v);
    }

    private void handleRound(String[] p) {
        if (p.length < 6) {
            return;
        }

        int t = Num.i(p[1]);

        // ROUND(t) приходит до REPORT(t), поэтому предыдущий такт уже полон.
        if (t > 0 && byTick.containsKey(t - 1)) {
            printTick(t - 1);
        }

        RoundInfo ri = new RoundInfo();
        ri.price = Num.d(p[2]);
        ri.volume = Num.d(p[3]);
        ri.tariff = Num.d(p[4]);
        ri.feedIn = Num.d(p[5]);
        rounds.put(t, ri);

        lastReportedTick = t;

        turnover += ri.volume;
        priceVolumeSum += ri.price * ri.volume;
    }

    private void handleReport(String[] p) {
        if (p.length < 13) {
            return;
        }

        String agent = p[1].trim();
        int t = Num.i(p[2]);
        double gen = Num.d(p[3]);
        double demand = Num.d(p[4]);
        double lb = Num.d(p[5]);
        double ls = Num.d(p[6]);
        double gi = Num.d(p[7]);
        double ge = Num.d(p[8]);
        double cost = Num.d(p[9]);
        double base = Num.d(p[10]);
        double unserved = Num.d(p[11]);

        byTick.computeIfAbsent(t, k -> new Agg())
                .add(gen, demand, lb, ls, gi, ge, cost, base, unserved);
        byAgent.computeIfAbsent(agent, k -> new Agg())
                .add(gen, demand, lb, ls, gi, ge, cost, base, unserved);
        total.add(gen, demand, lb, ls, gi, ge, cost, base, unserved);
    }

    // ================================================================
    // Печать
    // ================================================================

    private void printTick(int t) {
        Agg a = byTick.get(t);
        RoundInfo ri = rounds.get(t);
        if (a == null) {
            return;
        }

        String price = ri == null ? "-" : Log.n(ri.price);
        String vol = ri == null ? "-" : Log.n(ri.volume);

        Log.result(String.format(
                "t=%02d | p*=%5s Q*=%5s | local=%5s grid=%5s | cost=%7s base=%7s save=%6s%% | unserved=%s",
                t, price, vol,
                Log.n(a.localBuy), Log.n(a.gridImport),
                Log.n(a.cost), Log.n(a.base),
                Log.n1(saving(a)), Log.n(a.unserved)));
    }

    private void printFinal(boolean finished) {
        Log.result("");
        Log.result("===================== ИТОГИ " + (finished ? "СУТОК" : "(текущие)") + " =====================");
        Log.result("Агент      Ген      Потр     Лок.куп  Лок.прод Импорт   Экспорт  Затраты  Базлайн  Эконом%  Неудовл.");

        for (Map.Entry<String, Agg> e : byAgent.entrySet()) {
            Agg a = e.getValue();
            Log.result(String.format(
                    "%-10s %-8s %-8s %-8s %-8s %-8s %-8s %-8s %-8s %-8s %s",
                    e.getKey(),
                    Log.n(a.gen), Log.n(a.demand),
                    Log.n(a.localBuy), Log.n(a.localSell),
                    Log.n(a.gridImport), Log.n(a.gridExport),
                    Log.n(a.cost), Log.n(a.base),
                    Log.n1(saving(a)), Log.n(a.unserved)));
        }

        Log.result("--------------------------------------------------------------------------------");
        Log.result(String.format(
                "%-10s %-8s %-8s %-8s %-8s %-8s %-8s %-8s %-8s %-8s %s",
                "ИТОГО",
                Log.n(total.gen), Log.n(total.demand),
                Log.n(total.localBuy), Log.n(total.localSell),
                Log.n(total.gridImport), Log.n(total.gridExport),
                Log.n(total.cost), Log.n(total.base),
                Log.n1(saving(total)), Log.n(total.unserved)));

        double avgPrice = turnover > Proto.EPS ? priceVolumeSum / turnover : 0.0;
        double ssr = total.demand > Proto.EPS
                ? 100.0 * (total.selfConsumed() + total.localBuy) / total.demand
                : 0.0;

        Log.result("");
        Log.result("Локальный оборот, кВт·ч      : " + Log.n(turnover));
        Log.result("Средневзвешенная цена клиринга: " + Log.n(avgPrice));
        Log.result("Доля самообеспечения SSR, %   : " + Log.n1(ssr));
        Log.result("Экономия vs базлайн, %        : " + Log.n1(saving(total)));
        Log.result("Непокрытая нагрузка, кВт·ч    : " + Log.n(total.unserved));
        Log.result("Тактов обработано             : " + byTick.size() + " / " + totalTicks);
        Log.result("================================================================================");
        Log.result("");
    }

    private double saving(Agg a) {
        if (Math.abs(a.base) < 1e-6) {
            return 0.0;
        }
        return 100.0 * (a.base - a.cost) / a.base;
    }

    @Override
    protected void takeDown() {
        Discovery.deregister(this);
        Log.sys(getLocalName().toUpperCase(), "Metrics terminated.");
    }
}