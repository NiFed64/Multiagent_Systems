package cw.model;

/**
 * Заявка участника локального рынка на один такт.
 * side = BUY  -> quantity = дефицит, price = максимальная приемлемая цена
 * side = SELL -> quantity = избыток, price = минимальная приемлемая цена
 */
public class Order {

    public enum Side { BUY, SELL }

    public final String agent;
    public final Side side;
    public final double quantity;
    public final double price;

    public Order(String agent, Side side, double quantity, double price) {
        this.agent = agent;
        this.side = side;
        this.quantity = Math.max(0.0, quantity);
        this.price = Math.max(0.0, price);
    }

    public boolean isBuy() {
        return side == Side.BUY;
    }

    public boolean isSell() {
        return side == Side.SELL;
    }

    public boolean isValid() {
        return agent != null && !agent.isEmpty() && quantity > 1e-6 && price >= 0.0;
    }

    /** Формат полезной нагрузки ACL: SIDE;quantity;price */
    public String toPayload() {
        return side.name() + ";" + fmt(quantity) + ";" + fmt(price);
    }

    public static Order parse(String agentName, String payload) {
        if (payload == null || payload.isEmpty()) {
            return null;
        }
        String[] p = payload.split(";");
        if (p.length < 3) {
            return null;
        }
        try {
            Side side = Side.valueOf(p[0].trim().toUpperCase());
            double q = Double.parseDouble(p[1].trim());
            double price = Double.parseDouble(p[2].trim());
            Order o = new Order(agentName, side, q, price);
            return o.isValid() ? o : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.US, "%.4f", v);
    }

    @Override
    public String toString() {
        return agent + " " + side + " " + String.format(java.util.Locale.US, "%.2f", quantity)
                + " @ " + String.format(java.util.Locale.US, "%.2f", price);
    }
}