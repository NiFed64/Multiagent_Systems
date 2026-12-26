package cw.util;

/**
 * Соглашение о протоколе курсовой работы.
 * Все языки ACL, типы услуг DF и фиксированные имена агентов собраны здесь,
 * чтобы исключить рассогласование между агентами.
 */
public final class Proto {

    // ---------- Языки сообщений (ACL :language) ----------

    /** Аукцион: CFP / PROPOSE / REFUSE / INFORM (результат клиринга). */
    public static final String MARKET = "energy-market";

    /** Балансировка остатков с внешней сетью: REQUEST / INFORM. */
    public static final String GRID = "energy-grid";

    /** Отчёты метрик: INFORM (ROUND / REPORT / FINISH / RESET), REQUEST (METRICS / RESET). */
    public static final String REPORT = "energy-report";

    /** Прогноз: INFORM (OBS), REQUEST (PRED), INFORM (PRED). */
    public static final String FORECAST = "energy-forecast";

    /** Управление рынком: START / RESET / RESTART / PAUSE / RESUME / SPEED / KILL / STATUS. */
    public static final String MARKET_CONTROL = "market-control";

    /** Управление сетью: ISLAND / CAP / RESET / STATUS. */
    public static final String GRID_CONTROL = "grid-control";

    /** Выборы нового рынка среди участников. */
    public static final String ELECTION = "market-election";

    /** Сценарный агент <-> клиент: DONE / FAILED. */
    public static final String SCENARIO = "scenario-control";

    // ---------- Типы услуг в DF ----------

    public static final String SVC_MARKET = "energy-market";
    public static final String SVC_PROSUMER = "energy-prosumer";
    public static final String SVC_GRID = "energy-grid";
    public static final String SVC_FORECAST = "energy-forecast";
    public static final String SVC_METRICS = "energy-metrics";

    // ---------- Фиксированные локальные имена ----------

    public static final String GRID_AGENT = "grid";
    public static final String FORECAST_AGENT = "forecast";
    public static final String METRICS_AGENT = "metrics";
    public static final String CLIENT_AGENT = "client";

    /** Порог значимости энергии, кВт·ч (ниже считаем нулём). */
    public static final double EPS = 1e-3;

    private Proto() {
    }
}