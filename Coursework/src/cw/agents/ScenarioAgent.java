package cw.agents;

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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Сценарный агент: исполняет текстовый скрипт ВНУТРИ работающей платформы.
 *
 * Аргументы: { scriptPath, "stay"|"exit" }
 *   stay — по завершении сообщить клиенту DONE и завершиться (обычный режим);
 *   exit — завершить JVM (пакетный режим BatchRunCW).
 *
 * Шаги (по одному на строку, '#' — комментарий):
 *   log <текст>          маркер в консоль
 *   monitor on|off       системные логи
 *   verbose on|off       подробные логи
 *   reset                сброс рынка, сети, метрик, батарей
 *   start                запуск суток
 *   speed <ms>           длительность такта
 *   pause | resume       остановка/продолжение часов
 *   island on|off        обрыв/восстановление фидера
 *   cap <kW>             лимит фидера
 *   kill [silent]        kill-switch рынка
 *   metrics              печать отчёта метрик
 *   wait <ms>            фиксированная пауза
 *   wait-tick <n>        ждать такта n
 *   wait-finish          ждать конца суток
 *   wait-market          ждать рынка в DF (после перевыборов)
 *   end                  завершить сценарий
 */
public class ScenarioAgent extends Agent {

    private static final long POLL_PERIOD = 200;
    private static final long STEP_TIMEOUT = 120_000;

    private final List<String[]> steps = new ArrayList<>();

    private int pc = 0;
    private boolean done = false;
    private boolean exitOnEnd = false;

    private long waitUntil = 0;
    private long stepDeadline = 0;
    private long lastPoll = 0;

    private int obsTick = -1;
    private boolean obsFinished = false;

    private String scriptName = "";

    @Override
    protected void setup() {
        Object[] args = getArguments();
        String path = null;

        if (args != null && args.length > 0 && args[0] != null) {
            path = args[0].toString();
        }
        if (args != null && args.length > 1 && args[1] != null) {
            exitOnEnd = "exit".equalsIgnoreCase(args[1].toString().trim());
        }

        if (path == null) {
            Log.err("SCENARIO", "No script path. Usage: ScenarioAgent {scriptPath, stay|exit}");
            notifyClient("FAILED;no-script");
            done = true;
            return;
        }

        scriptName = path;

        if (!loadScript(path)) {
            notifyClient("FAILED;" + scriptName);
            done = true;
            return;
        }

        Log.raw("");
        Log.raw("################################################################");
        Log.raw("# SCENARIO START: " + scriptName + "  (" + steps.size() + " steps)");
        Log.raw("################################################################");

        addBehaviour(new Engine());
    }

    private boolean loadScript(String path) {
        try {
            Path p = Paths.get(path);
            List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);

            for (String raw : lines) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                int sp = line.indexOf(' ');
                if (sp < 0) {
                    steps.add(new String[]{line.toLowerCase(), ""});
                } else {
                    steps.add(new String[]{
                            line.substring(0, sp).toLowerCase(),
                            line.substring(sp + 1).trim()});
                }
            }

            if (steps.isEmpty()) {
                Log.err("SCENARIO", "Script is empty: " + path);
                return false;
            }
            return true;

        } catch (Exception e) {
            Log.err("SCENARIO", "Cannot read script '" + path + "': " + e.getMessage());
            return false;
        }
    }

    // ================================================================
    // Движок
    // ================================================================

    private class Engine extends CyclicBehaviour {
        private final MessageTemplate mt = MessageTemplate.and(
                MessageTemplate.MatchLanguage(Proto.MARKET_CONTROL),
                MessageTemplate.MatchPerformative(ACLMessage.INFORM));

        @Override
        public void action() {
            drainStatus(mt);

            if (done) {
                block(500);
                return;
            }

            if (pc >= steps.size()) {
                finishScenario("reached end of script");
                return;
            }

            String[] step = steps.get(pc);
            String cmd = step[0];
            String arg = step[1];

            long now = System.currentTimeMillis();
            boolean firstEntry = (stepDeadline == 0);
            if (firstEntry) {
                stepDeadline = now + STEP_TIMEOUT;
            }

            switch (cmd) {
                case "log":
                    Log.raw("[SCENARIO] " + arg);
                    advance();
                    break;

                case "monitor":
                    Log.monitorMode = isOn(arg);
                    Log.raw("[SCENARIO] monitorMode = " + Log.monitorMode);
                    advance();
                    break;

                case "verbose":
                    Log.verbose = isOn(arg);
                    Log.raw("[SCENARIO] verbose = " + Log.verbose);
                    advance();
                    break;

                case "reset":
                    resetAll();
                    advance();
                    break;

                case "start":
                    marketControl("START");
                    advance();
                    break;

                case "speed":
                    marketControl("SPEED;" + Num.l(arg));
                    advance();
                    break;

                case "pause":
                    marketControl("PAUSE");
                    advance();
                    break;

                case "resume":
                    marketControl("RESUME");
                    advance();
                    break;

                case "island":
                    gridControl("ISLAND;" + (isOn(arg) ? "ON" : "OFF"));
                    advance();
                    break;

                case "cap":
                    gridControl("CAP;" + Num.d(arg));
                    advance();
                    break;

                case "kill":
                    marketControl("silent".equalsIgnoreCase(arg) ? "KILL;SILENT" : "KILL");
                    advance();
                    break;

                case "metrics":
                    requestMetrics("METRICS");
                    advance();
                    break;

                case "end":
                    finishScenario("'end' step");
                    break;

                case "wait":
                    if (waitUntil == 0) {
                        waitUntil = now + Num.l(arg);
                    }
                    if (now >= waitUntil) {
                        advance();
                    } else {
                        block(Math.min(100, waitUntil - now));
                    }
                    break;

                case "wait-tick":
                    if (firstEntry) {
                        obsTick = -1;
                    }
                    pollStatus(now);
                    if (obsTick >= Num.i(arg)) {
                        Log.raw("[SCENARIO] reached tick " + obsTick);
                        advance();
                    } else if (now > stepDeadline) {
                        timeout("wait-tick " + arg + " (observed " + obsTick + ")");
                    } else {
                        block(100);
                    }
                    break;

                case "wait-finish":
                    if (firstEntry) {
                        obsFinished = false;
                    }
                    pollStatus(now);
                    if (obsFinished) {
                        Log.raw("[SCENARIO] simulation finished");
                        advance();
                    } else if (now > stepDeadline) {
                        timeout("wait-finish (tick=" + obsTick + ")");
                    } else {
                        block(150);
                    }
                    break;

                case "wait-market":
                    AID m = Discovery.first(ScenarioAgent.this, Proto.SVC_MARKET);
                    if (m != null) {
                        Log.raw("[SCENARIO] market present: " + m.getLocalName().toUpperCase());
                        obsTick = -1;
                        obsFinished = false;
                        advance();
                    } else if (now > stepDeadline) {
                        timeout("wait-market");
                    } else {
                        block(200);
                    }
                    break;

                default:
                    Log.err("SCENARIO", "Unknown step '" + cmd + "' — skipped.");
                    advance();
                    break;
            }
        }

        private void drainStatus(MessageTemplate mt) {
            ACLMessage msg;
            while ((msg = receive(mt)) != null) {
                String[] p = msg.getContent().split(";");
                if (p.length >= 9 && "STATUS".equals(p[0])) {
                    obsTick = Num.i(p[2]);
                    obsFinished = Boolean.parseBoolean(p[5]);
                }
            }
        }
    }

    private void advance() {
        pc++;
        waitUntil = 0;
        stepDeadline = 0;
    }

    private void timeout(String what) {
        Log.err("SCENARIO", "TIMEOUT on step " + pc + ": " + what + " — continuing.");
        advance();
    }

    private void finishScenario(String reason) {
        if (done) {
            return;
        }
        done = true;

        Log.raw("################################################################");
        Log.raw("# SCENARIO DONE: " + scriptName + "  (" + reason + ")");
        Log.raw("################################################################");

        notifyClient("DONE;" + scriptName + ";" + reason);

        if (exitOnEnd) {
            Log.raw("[SCENARIO] JVM shutdown in 2000 ms (batch mode).");
            addBehaviour(new WakerBehaviour(this, 2000) {
                @Override
                protected void onWake() {
                    System.exit(0);
                }
            });
        } else {
            addBehaviour(new WakerBehaviour(this, 600) {
                @Override
                protected void onWake() {
                    doDelete();
                }
            });
        }
    }

    private void notifyClient(String payload) {
        ACLMessage inf = new ACLMessage(ACLMessage.INFORM);
        inf.setLanguage(Proto.SCENARIO);
        inf.addReceiver(new AID(Proto.CLIENT_AGENT, AID.ISLOCALNAME));
        inf.setContent(payload);
        send(inf);
    }

    // ================================================================
    // Команды
    // ================================================================

    private void resetAll() {
        marketControl("RESET");
        gridControl("RESET");
        requestMetrics("RESET");
        Log.raw("[SCENARIO] full reset issued (market / grid / metrics / prosumers)");
    }

    private void pollStatus(long now) {
        if (now - lastPoll < POLL_PERIOD) {
            return;
        }
        lastPoll = now;
        marketControl("STATUS");
    }

    private void marketControl(String content) {
        AID market = Discovery.first(this, Proto.SVC_MARKET);
        if (market == null) {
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

    private void requestMetrics(String content) {
        ACLMessage req = new ACLMessage(ACLMessage.REQUEST);
        req.setLanguage(Proto.REPORT);
        req.addReceiver(new AID(Proto.METRICS_AGENT, AID.ISLOCALNAME));
        req.setContent(content);
        send(req);
    }

    private boolean isOn(String arg) {
        return "on".equalsIgnoreCase(arg) || "true".equalsIgnoreCase(arg) || "1".equals(arg);
    }

    @Override
    protected void takeDown() {
        Log.debug("SCENARIO", getLocalName() + " terminated.");
    }
}