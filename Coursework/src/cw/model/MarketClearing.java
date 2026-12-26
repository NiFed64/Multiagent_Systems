package cw.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Двойной аукцион с единой ценой клиринга.
 *
 * Алгоритм:
 *  1) bids сортируются по убыванию цены, asks — по возрастанию;
 *  2) ищется максимальная торгуемая пара (p_bid >= p_ask);
 *  3) Q* = min(накопленный спрос, накопленное предложение);
 *  4) p* = (предельный bid + предельный ask) / 2  — лежит в [p_ask, p_bid],
 *     поэтому все внутримаржинальные участники не в убытке;
 *  5) объём распределяется пропорционально заявкам с "водопадом":
 *     если чья-то доля больше заявки, остаток перераспределяется.
 */
public final class MarketClearing {

    private MarketClearing() {
    }

    public static ClearingResult clear(List<Order> orders) {
        Map<String, TradeResult> results = new LinkedHashMap<>();

        List<Order> bids = new ArrayList<>();
        List<Order> asks = new ArrayList<>();

        if (orders != null) {
            for (Order o : orders) {
                if (o == null || !o.isValid()) {
                    continue;
                }
                if (o.isBuy()) {
                    bids.add(o);
                } else {
                    asks.add(o);
                }
            }
        }

        // Сортировка: покупатели — дороже впереди, продавцы — дешевле впереди.
        bids.sort(Comparator.comparingDouble((Order o) -> o.price).reversed());
        asks.sort(Comparator.comparingDouble(o -> o.price));

        // Все участники по умолчанию получают нулевую сделку и полный остаток.
        for (Order o : bids) {
            results.put(o.agent, new TradeResult(o.agent, Order.Side.BUY, o.quantity, 0.0, 0.0, o.quantity));
        }
        for (Order o : asks) {
            results.put(o.agent, new TradeResult(o.agent, Order.Side.SELL, o.quantity, 0.0, 0.0, o.quantity));
        }

        if (bids.isEmpty() || asks.isEmpty()) {
            return new ClearingResult(0.0, 0.0, results);
        }

        // Поиск точки клиринга по накопленным кривым.
        int k = -1;
        int m = -1;
        double cumB = 0.0;
        double cumS = 0.0;
        int i = 0;
        int j = 0;

        while (i < bids.size() && j < asks.size()) {
            if (bids.get(i).price < asks.get(j).price) {
                break; // предельная пара уже не торгуема
            }
            if (cumB <= cumS) {
                cumB += bids.get(i).quantity;
                k = i;
                i++;
            } else {
                cumS += asks.get(j).quantity;
                m = j;
                j++;
            }
        }

        if (k < 0 || m < 0) {
            return new ClearingResult(0.0, 0.0, results);
        }

        double volume = Math.min(cumB, cumS);
        if (volume <= 1e-6) {
            return new ClearingResult(0.0, 0.0, results);
        }

        double marginalBid = bids.get(k).price;
        double marginalAsk = asks.get(m).price;
        double price = (marginalBid + marginalAsk) / 2.0;

        List<Order> matchedBids = new ArrayList<>(bids.subList(0, k + 1));
        List<Order> matchedAsks = new ArrayList<>(asks.subList(0, m + 1));

        Map<String, Double> buyAlloc = allocate(matchedBids, volume);
        Map<String, Double> sellAlloc = allocate(matchedAsks, volume);

        for (Order o : matchedBids) {
            double got = buyAlloc.getOrDefault(o.agent, 0.0);
            results.put(o.agent, new TradeResult(
                    o.agent, Order.Side.BUY, o.quantity, got, price, Math.max(0.0, o.quantity - got)));
        }
        for (Order o : matchedAsks) {
            double got = sellAlloc.getOrDefault(o.agent, 0.0);
            results.put(o.agent, new TradeResult(
                    o.agent, Order.Side.SELL, o.quantity, got, price, Math.max(0.0, o.quantity - got)));
        }

        return new ClearingResult(price, volume, results);
    }

    /**
     * Пропорциональное распределение объёма с перераспределением остатка.
     * Гарантия: сумма выданных долей == min(total, сумма заявок).
     */
    private static Map<String, Double> allocate(List<Order> side, double total) {
        Map<String, Double> alloc = new LinkedHashMap<>();
        List<Order> active = new ArrayList<>();

        for (Order o : side) {
            alloc.put(o.agent, 0.0);
            active.add(o);
        }

        double remaining = total;

        while (remaining > 1e-9 && !active.isEmpty()) {
            double sum = 0.0;
            for (Order o : active) {
                sum += o.quantity;
            }
            if (sum <= 1e-9) {
                break;
            }

            double given = 0.0;
            List<Order> next = new ArrayList<>();

            for (Order o : active) {
                double share = remaining * (o.quantity / sum);
                double capacity = o.quantity - alloc.get(o.agent);
                double take = Math.min(share, capacity);

                alloc.put(o.agent, alloc.get(o.agent) + take);
                given += take;

                if (o.quantity - alloc.get(o.agent) > 1e-9) {
                    next.add(o);
                }
            }

            remaining -= given;
            if (given <= 1e-9) {
                break; // защита от бесконечного цикла при численных погрешностях
            }
            active = next;
        }

        return alloc;
    }
}