import jade.core.ProfileImpl;
import jade.core.Runtime;
import jade.wrapper.AgentContainer;
import jade.wrapper.AgentController;

/**
 * Периферийный контейнер со всеми агентами симуляции.
 *
 * Системные свойства:
 *   -Dcw.batteries=off   отключить все накопители (сценарий S2)
 *   -Dcw.tickms=1200     длительность такта, мс
 *   -Dcw.ticks=24        число тактов
 *   -Dcw.cap=25          лимит фидера, кВт
 *   -Dcw.port=1100       порт платформы
 *
 * Аргументы ProsumerAgent: { profile, baseKw, genKw, batteryCapacity, batteryPower, seed }
 */
public class AgentContainerCW {
    public static void main(String[] args) {
        boolean batteries = !"off".equalsIgnoreCase(System.getProperty("cw.batteries", "on"));
        long tickMs = Long.parseLong(System.getProperty("cw.tickms", "1200"));
        int ticks = Integer.parseInt(System.getProperty("cw.ticks", "24"));
        double cap = Double.parseDouble(System.getProperty("cw.cap", "25"));
        String port = System.getProperty("cw.port", "1100");

        long collectMs = Math.max(100, tickMs / 2);

        try {
            Runtime runtime = Runtime.instance();

            ProfileImpl profile = new ProfileImpl();
            profile.setParameter(ProfileImpl.MAIN_HOST, "localhost");
            profile.setParameter(ProfileImpl.MAIN_PORT, port);
            profile.setParameter(ProfileImpl.CONTAINER_NAME, "CW-Container");

            AgentContainer container = runtime.createAgentContainer(profile);

            System.out.println("==================================================");
            System.out.println("[AGENT-CW] Container 'CW-Container' joined the platform.");
            System.out.println("[AGENT-CW] batteries = " + (batteries ? "ON" : "OFF"));
            System.out.println("[AGENT-CW] ticks     = " + ticks);
            System.out.println("[AGENT-CW] tickMs    = " + tickMs + " (collect " + collectMs + ")");
            System.out.println("[AGENT-CW] feeder    = " + cap + " kW");
            System.out.println("[AGENT-CW] Simulation is IDLE until 'start' / 'scenario ...'");
            System.out.println("==================================================");

            // ---- инфраструктура ----
            container.createNewAgent("grid", "cw.agents.GridAgent",
                    new Object[]{String.valueOf(cap)}).start();

            container.createNewAgent("forecast", "cw.agents.ForecastAgent",
                    new Object[]{}).start();

            container.createNewAgent("metrics", "cw.agents.MetricsAgent",
                    new Object[]{String.valueOf(ticks)}).start();

            container.createNewAgent("market", "cw.agents.MarketAgent",
                    new Object[]{
                            String.valueOf(ticks),
                            String.valueOf(tickMs),
                            String.valueOf(collectMs)}).start();

            // ---- участники ----
            double b1 = batteries ? 10.0 : 0.0;
            double b2 = batteries ? 8.0 : 0.0;
            double b3 = batteries ? 6.0 : 0.0;
            double b6 = batteries ? 5.0 : 0.0;

            double p1 = batteries ? 3.0 : 0.0;
            double p2 = batteries ? 2.5 : 0.0;
            double p3 = batteries ? 2.0 : 0.0;
            double p6 = batteries ? 2.0 : 0.0;

            container.createNewAgent("house1", "cw.agents.ProsumerAgent",
                    new Object[]{"solar", "1.6", "5.0", s(b1), s(p1), "1"}).start();

            container.createNewAgent("house2", "cw.agents.ProsumerAgent",
                    new Object[]{"solar", "1.4", "4.0", s(b2), s(p2), "2"}).start();

            container.createNewAgent("house3", "cw.agents.ProsumerAgent",
                    new Object[]{"load", "1.8", "0.0", s(b3), s(p3), "3"}).start();

            container.createNewAgent("house4", "cw.agents.ProsumerAgent",
                    new Object[]{"load", "1.5", "0.0", "0.0", "0.0", "4"}).start();

            container.createNewAgent("wind1", "cw.agents.ProsumerAgent",
                    new Object[]{"wind", "0.6", "3.5", "0.0", "0.0", "5"}).start();

            container.createNewAgent("shop1", "cw.agents.ProsumerAgent",
                    new Object[]{"commercial", "4.0", "0.0", s(b6), s(p6), "6"}).start();

            // ---- консоль управления ----
            container.createNewAgent("client", "cw.agents.ClientAgent",
                    new Object[]{}).start();

            System.out.println("[AGENT-CW] All agents launched. Use THIS terminal for commands.");

            Thread.currentThread().join();

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static String s(double v) {
        return String.valueOf(v);
    }
}