package cw.model;

import java.util.LinkedHashMap;
import java.util.Map;

/** Итог одного раунда двойного аукциона. */
public class ClearingResult {

    /** Единая цена клиринга; 0, если сделок не было. */
    public final double price;

    /** Суммарный локально проданный объём, кВт·ч. */
    public final double volume;

    /** Персональные результаты по имени агента. */
    public final Map<String, TradeResult> results;

    public ClearingResult(double price, double volume, Map<String, TradeResult> results) {
        this.price = price;
        this.volume = volume;
        this.results = results == null ? new LinkedHashMap<>() : results;
    }

    public boolean hasTrades() {
        return volume > 1e-6;
    }

    public TradeResult get(String agent) {
        return results.get(agent);
    }
}