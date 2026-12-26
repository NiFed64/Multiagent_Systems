package cw.util;

import java.util.Locale;

/**
 * Единая точка логирования курсовой работы.
 *
 * Самодостаточный класс: НЕ зависит от cw.agents.*, поэтому не создаёт
 * циклических зависимостей между пакетами.
 *
 * Уровни:
 *   sys/net/market/cn/agent/grid/work — системный поток, гасится monitorMode
 *   debug                            — дополнительно требует verbose
 *   err/client/result/raw            — печатаются всегда
 *
 * Управление из консоли ClientAgent:
 *   monitor — переключает Log.monitorMode
 *   verbose — переключает Log.verbose
 */
public final class Log {

    /** Подробные отладочные сообщения ([DBG]). */
    public static volatile boolean verbose = false;

    /** Основной поток системных логов. */
    public static volatile boolean monitorMode = true;

    private static final Object LOCK = new Object();

    private Log() {
    }

    // ================================================================
    // Форматирование
    // ================================================================

    public static String shortId(String id) {
        if (id == null || id.isEmpty()) {
            return "null";
        }
        return id.length() <= 8 ? id : id.substring(0, 8);
    }

    public static String n(double v) {
        return String.format(Locale.US, "%.2f", v);
    }

    public static String n1(double v) {
        return String.format(Locale.US, "%.1f", v);
    }

    // ================================================================
    // Системный поток (гасится monitorMode)
    // ================================================================

    public static void sys(String who, String msg) {
        if (monitorMode) {
            println("[SYS] " + who + ": " + msg);
        }
    }

    /** Сетевые/протокольные события: выборы, смерть рынка, отказ сети и т.п. */
    public static void net(String who, String msg) {
        if (monitorMode) {
            println("[NET] " + who + ": " + msg);
        }
    }

    public static void market(String msg) {
        if (monitorMode) {
            println("[MARKET] " + msg);
        }
    }

    public static void market(String who, String msg) {
        if (monitorMode) {
            println("[MARKET] " + who + ": " + msg);
        }
    }

    public static void cn(String who, String msg) {
        if (monitorMode) {
            println("[CN] " + who + ": " + msg);
        }
    }

    public static void agent(String who, String msg) {
        if (monitorMode) {
            println("[AGENT] " + who + ": " + msg);
        }
    }

    public static void grid(String msg) {
        if (monitorMode) {
            println("[GRID] " + msg);
        }
    }

    public static void grid(String who, String msg) {
        if (monitorMode) {
            println("[GRID] " + who + ": " + msg);
        }
    }

    public static void work(String who, String msg) {
        if (monitorMode) {
            println("[WORK] " + who + ": " + msg);
        }
    }

    public static void debug(String who, String msg) {
        if (monitorMode && verbose) {
            println("[DBG] " + who + ": " + msg);
        }
    }

    // ================================================================
    // Всегда видимые сообщения
    // ================================================================

    public static void err(String who, String msg) {
        println("[ERR] " + who + ": " + msg);
    }

    public static void client(String msg) {
        println("[CLIENT] " + msg);
    }

    public static void result(String msg) {
        println(msg);
    }

    public static void raw(String msg) {
        println(msg);
    }

    public static void resultConfirm(String value) {
        println("✅ RESULT: " + value);
    }

    public static void resultRefuse(String value) {
        println("❌ RESULT: " + value);
    }

    // ================================================================
    // Синхронизированный вывод
    // ================================================================

    private static void println(String s) {
        synchronized (LOCK) {
            System.out.println(s);
            Results.write(s);
        }
    }
}