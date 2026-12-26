package cw.agents;

import cw.util.Discovery;
import cw.util.Results;
import cw.util.Log;
import cw.util.Num;
import cw.util.Proto;
import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Scanner;

/**
 * Консоль управления симуляцией.
 *
 * Симуляция НЕ стартует сама: рынок стоит до команды 'start'.
 *
 * Команды:
 *   start / pause / resume      — часы симуляции
 *   reset                       — полный сброс (рынок, сеть, метрики, батареи)
 *   speed <ms>                  — длительность такта
 *   status                      — состояние рынка и сети
 *   metrics                     — печать отчёта
 *   island on|off               — обрыв/восстановление фидера
 *   cap <kW>                    — лимит фидера
 *   kill market [silent]        — kill-switch рынка
 *   scenario list               — список сценариев
 *   scenario <номер|имя>        — прогон одного сценария
 *   scenario all                — прогон всех сценариев подряд
 *   scenario stop               — очистить очередь
 *   verbose | monitor           — переключатели логов
 *   help | exit
 */
public class ClientAgent extends Agent {

    private static final Path SCENARIO_DIR = Paths.get("Coursework", "scenarios");

    private final Deque<Path> queue = new ArrayDeque<>();
    private boolean scenarioRunning = false;
    private int scenarioCounter = 0;
    private int suiteTotal = 0;
    private int suiteDone = 0;

    @Override
    protected void setup() {
        Log.sys(getLocalName().toUpperCase(), "Client up. Simulation is IDLE — type 'start' or 'scenario ...'.");

        addBehaviour(new ReplyServer());

        final Agent self = this;

        Thread console = new Thread(() -> {
            Scanner sc = new Scanner(System.in);
            printBanner();

            while (true) {
                System.out.print("\n[CW] command> ");
                String line;
                try {
                    line = sc.nextLine();
                } catch (Exception e) {
                    return;
                }
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }

                String[] p = line.split("\\s+");
                String cmd = p[0].toLowerCase();

                try {
                    switch (cmd) {
                        case "help":
                            printBanner();
                            break;

                        case "start":
                            marketControl("START");
                            break;

                        case "pause":
                            marketControl("PAUSE");
                            break;

                        case "resume":
                            marketControl("RESUME");
                            break;

                        case "reset":
                            resetAll();
                            break;

                        case "speed":
                            if (p.length < 2) {
                                System.out.println("Usage: speed <ms>");
                            } else {
                                marketControl("SPEED;" + Num.l(p[1]));
                            }
                            break;

                        case "status":
                            marketControl("STATUS");
                            gridControl("STATUS");
                            break;

                        case "metrics":
                            metricsRequest("METRICS");
                            break;

                        case "island":
                            if (p.length < 2) {
                                System.out.println("Usage: island on|off");
                            } else {
                                gridControl("ISLAND;" + p[1].toUpperCase());
                            }
                            break;

                        case "cap":
                            if (p.length < 2) {
                                System.out.println("Usage: cap <kW>");
                            } else {
                                gridControl("CAP;" + Num.d(p[1]));
                            }
                            break;

                        case "kill":
                            if (p.length >= 2 && "market".equalsIgnoreCase(p[1])) {
                                boolean silent = p.length >= 3 && "silent".equalsIgnoreCase(p[2]);
                                marketControl(silent ? "KILL;SILENT" : "KILL");
                                Log.raw("[CLIENT] KILL-SWITCH sent" + (silent ? " (SILENT)" : "") + ".");
                            } else {
                                System.out.println("Usage: kill market [silent]");
                            }
                            break;

                        case "scenario":
                            handleScenario(p);
                            break;

                        case "verbose":
                            Log.verbose = !Log.verbose;
                            System.out.println("verbose = " + Log.verbose);
                            break;

                        case "record":
                            if (p.length >= 2 && "off".equalsIgnoreCase(p[1])) {
                                Results.close();
                                System.out.println("recording OFF");
                            } else {
                                String lbl = p.length >= 2 ? p[1] : "manual";
                                Results.open(lbl);
                                System.out.println("recording ON -> " + Results.path());
                            }
                            break;

                        case "monitor":
                            Log.monitorMode = !Log.monitorMode;
                            System.out.println("monitorMode = " + Log.monitorMode);
                            break;

                        case "exit":
                            Log.raw("[CLIENT] Client agent shutting down (platform stays alive).");
                            self.doDelete();
                            sc.close();
                            return;

                        default:
                            System.out.println("Unknown command. Type 'help'.");
                            break;
                    }
                } catch (Exception e) {
                    System.out.println("[ERROR] " + e.getMessage());
                }
            }
        });

        console.setDaemon(true);
        console.start();
    }

    private void printBanner() {
        System.out.println("==================================================");
        System.out.println(" MICROGRID LOCAL ENERGY MARKET — control console");
        System.out.println(" Simulation is IDLE until you start it.");
        System.out.println("--------------------------------------------------");
        System.out.println(" start | pause | resume        simulation clock");
        System.out.println(" reset                         full reset of state");
        System.out.println(" speed <ms>                    tick duration");
        System.out.println(" status                        market + grid state");
        System.out.println(" metrics                       print metrics report");
        System.out.println(" island on|off                 feeder loss / restore");
        System.out.println(" cap <kW>                      feeder capacity limit");
        System.out.println(" kill market [silent]          kill-switch + re-election");
        System.out.println(" scenario list                 list available scripts");
        System.out.println(" scenario <n|name>             run one scenario");
        System.out.println(" scenario all                  run all scenarios");
        System.out.println(" scenario stop                 clear the queue");
        System.out.println(" verbose | monitor             logging toggles");
        System.out.println(" record [label] | record off   save console output to file");
        System.out.println(" help | exit");
        System.out.println("==================================================");
    }

    // ================================================================
    // Сценарии
    // ================================================================

    private void handleScenario(String[] p) {
        if (p.length < 2) {
            System.out.println("Usage: scenario list | <n|name> | all | stop");
            return;
        }

        String arg = p[1];

        if ("list".equalsIgnoreCase(arg)) {
            List<Path> scripts = discoverScripts();
            if (scripts.isEmpty()) {
                System.out.println("No scripts in " + SCENARIO_DIR);
                return;
            }
            System.out.println("Available scenarios:");
            for (int i = 0; i < scripts.size(); i++) {
                System.out.printf("  %-3d %s%n", i + 1, scripts.get(i).getFileName());
            }
            return;
        }

        if ("stop".equalsIgnoreCase(arg)) {
            queue.clear();
            System.out.println("Queue cleared. Running scenario (if any) will finish.");
            return;
        }

        if (scenarioRunning) {
            System.out.println("A scenario is already running. Use 'scenario stop' to clear the queue.");
            return;
        }

        List<Path> scripts = discoverScripts();
        if (scripts.isEmpty()) {
            System.out.println("No scripts in " + SCENARIO_DIR);
            return;
        }

        if ("all".equalsIgnoreCase(arg)) {
            queue.addAll(scripts);
        } else {
            Path selected = resolve(scripts, arg);
            if (selected == null) {
                System.out.println("Script not found: " + arg + "  (try 'scenario list')");
                return;
            }
            queue.add(selected);
        }

        suiteTotal = queue.size();
        suiteDone = 0;

        Log.raw("[CLIENT] Queued " + suiteTotal + " scenario(s). Starting...");
        nextScenario();
    }

    private void nextScenario() {
        Path next = queue.poll();
        if (next == null) {
            scenarioRunning = false;
            if (suiteTotal > 1) {
                Log.raw("");
                Log.raw("################ SUITE COMPLETE (" + suiteDone + "/" + suiteTotal + ") ################");
            }
            suiteTotal = 0;
            suiteDone = 0;
            return;
        }

        scenarioRunning = true;

        String base = next.getFileName().toString();
        if (base.toLowerCase().endsWith(".txt")) {
            base = base.substring(0, base.length() - 4);
        }
        Results.open(base);

        Log.raw("");
        Log.raw("[CLIENT] === scenario " + (suiteDone + 1) + "/" + suiteTotal
                + ": " + next.getFileName() + " ===");

        // Чистое состояние перед каждым прогоном.
        resetAll();

        Log.raw("");
        Log.raw("[CLIENT] === scenario " + (suiteDone + 1) + "/" + suiteTotal
                + ": " + next.getFileName() + " ===");

        // Чистое состояние перед каждым прогоном.
        resetAll();

        try {
            String name = "scenario-" + (++scenarioCounter);
            getContainerController()
                    .createNewAgent(name, "cw.agents.ScenarioAgent",
                            new Object[]{next.toString(), "stay"})
                    .start();
        } catch (Exception e) {
            Log.err("CLIENT", "Cannot start scenario agent: " + e.getMessage());
            scenarioRunning = false;
            queue.clear();
        }
    }

    private List<Path> discoverScripts() {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(SCENARIO_DIR)) {
            return out;
        }
        try {
            Files.list(SCENARIO_DIR)
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".txt"))
                    .sorted()
                    .forEach(out::add);
        } catch (Exception e) {
            System.out.println("Cannot list scripts: " + e.getMessage());
        }
        return out;
    }

    private Path resolve(List<Path> scripts, String token) {
        try {
            int idx = Integer.parseInt(token);
            if (idx >= 1 && idx <= scripts.size()) {
                return scripts.get(idx - 1);
            }
            return null;
        } catch (NumberFormatException ignored) {
            // не число — ищем по имени
        }

        Path direct = Paths.get(token);
        if (Files.isRegularFile(direct)) {
            return direct;
        }

        for (Path p : scripts) {
            String f = p.getFileName().toString();
            if (f.equalsIgnoreCase(token)
                    || f.toLowerCase().startsWith(token.toLowerCase())) {
                return p;
            }
        }
        return null;
    }

    // ================================================================
    // Сброс
    // ================================================================

    private void resetAll() {
        marketControl("RESET");   // рынок останавливается и рассылает RESET участникам
        gridControl("RESET");
        metricsRequest("RESET");
        Log.raw("[CLIENT] RESET issued: market / grid / metrics / prosumers.");
    }

    // ================================================================
    // Отправка команд
    // ================================================================

    private void marketControl(String content) {
        AID market = Discovery.first(this, Proto.SVC_MARKET);
        if (market == null) {
            System.out.println("[CLIENT] No market in DF (dead or not elected yet).");
            return;
        }
        ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
        req.setLanguage(Proto.MARKET_CONTROL);
        req.addReceiver(market);
        req.setContent(content);
        send(req);
    }

    private void gridControl(String content) {
        ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
        req.setLanguage(Proto.GRID_CONTROL);
        req.addReceiver(new AID(Proto.GRID_AGENT, AID.ISLOCALNAME));
        req.setContent(content);
        send(req);
    }

    private void metricsRequest(String content) {
        ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
        req.setLanguage(Proto.REPORT);
        req.addReceiver(new AID(Proto.METRICS_AGENT, AID.ISLOCALNAME));
        req.setContent(content);
        send(req);
    }

    // ================================================================
    // Приём ответов
    // ================================================================

    private class ReplyServer extends CyclicBehaviour {
        private final MessageTemplate mt = MessageTemplate.and(
                MessageTemplate.or(
                        MessageTemplate.or(
                                MessageTemplate.MatchLanguage(Proto.MARKET_CONTROL),
                                MessageTemplate.MatchLanguage(Proto.GRID_CONTROL)),
                        MessageTemplate.MatchLanguage(Proto.SCENARIO)),
                MessageTemplate.MatchPerformative(ACLMessage.INFORM));

        @Override
        public void action() {
            ACLMessage msg = receive(mt);
            if (msg == null) {
                block();
                return;
            }

            String lang = msg.getLanguage();
            String[] p = msg.getContent().split(";");

            if (Proto.SCENARIO.equals(lang)) {
                String kind = p[0].toUpperCase();
                String script = p.length > 1 ? p[1] : "?";

                suiteDone++;
                scenarioRunning = false;

                Log.raw("[CLIENT] scenario " + kind + ": " + script
                        + "  (" + suiteDone + "/" + Math.max(suiteTotal, 1) + ")");

                Results.close();

                nextScenario();
                return;
            }

            if (Proto.MARKET_CONTROL.equals(lang) && p.length >= 9) {
                Log.raw(String.format(
                        "[MARKET] %s t=%s/%s running=%s finished=%s lastPrice=%s prosumers=%s tick=%sms",
                        p[1], p[2], p[3], p[4], p[5], Log.n(Num.d(p[6])), p[7], p[8]));
            } else if (Proto.GRID_CONTROL.equals(lang) && p.length >= 6) {
                Log.raw(String.format(
                        "[GRID] island=%s capacity=%s kW lastTick=%s import=%s export=%s",
                        p[1], Log.n(Num.d(p[2])), p[3], Log.n(Num.d(p[4])), Log.n(Num.d(p[5]))));
            }
        }
    }

    @Override
    protected void takeDown() {
        Log.sys(getLocalName().toUpperCase(), "Client terminated.");
    }
}