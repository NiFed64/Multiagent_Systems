package cw.model;

/**
 * Персональный результат клиринга для одного участника.
 * traded   — сколько кВт·ч реально продано/куплено на локальном рынке
 * residual — непокрытый остаток, который надо закрыть внешней сетью
 *            (для покупателя — дефицит, для продавца — избыток)
 */
public class TradeResult {

    public final String agent;
    public final Order.Side side;
    public final double requested;
    public final double traded;
    public final double price;
    public final double residual;

    public TradeResult(String agent, Order.Side side, double requested,
                       double traded, double price, double residual) {
        this.agent = agent;
        this.side = side;
        this.requested = requested;
        this.traded = traded;
        this.price = price;
        this.residual = residual;
    }

    /** Формат ACL: SIDE;requested;traded;price;residual */
    public String toPayload() {
        return side.name() + ";" + f(requested) + ";" + f(traded) + ";" + f(price) + ";" + f(residual);
    }

    private static String f(double v) {
        return String.format(java.util.Locale.US, "%.4f", v);
    }

    @Override
    public String toString() {
        return agent + " " + side
                + " req=" + String.format(java.util.Locale.US, "%.2f", requested)
                + " traded=" + String.format(java.util.Locale.US, "%.2f", traded)
                + " residual=" + String.format(java.util.Locale.US, "%.2f", residual);
    }
}