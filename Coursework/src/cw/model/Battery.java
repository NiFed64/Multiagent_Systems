package cw.model;

/**
 * Модель накопителя. Энергия в кВт·ч, мощность в кВт (за такт = 1 час).
 * Заряд увеличивает SOC с учётом КПД, разряд уменьшает SOC с учётом КПД.
 */
public class Battery {

    public final double capacity;   // ёмкость, кВт·ч
    public final double maxPower;   // макс. мощность заряда/разряда, кВт
    public final double effCharge;  // КПД заряда
    public final double effDischarge;

    private double soc;

    public Battery(double capacity, double maxPower, double effCharge, double effDischarge, double initialSoc) {
        this.capacity = Math.max(0.0, capacity);
        this.maxPower = Math.max(0.0, maxPower);
        this.effCharge = effCharge;
        this.effDischarge = effDischarge;
        this.soc = clamp(initialSoc, 0.0, this.capacity);
    }

    public double soc() {
        return soc;
    }

    public double socPercent() {
        return capacity <= 1e-9 ? 0.0 : 100.0 * soc / capacity;
    }

    public boolean isEmpty() {
        return capacity <= 1e-9;
    }

    /** Сколько реально можно запасти в батарею при запросе amount (кВт·ч из шины). */
    public double charge(double amount) {
        if (isEmpty() || amount <= 0) {
            return 0.0;
        }
        double room = (capacity - soc) / effCharge;
        double taken = Math.min(Math.min(amount, maxPower), Math.max(0.0, room));
        soc += taken * effCharge;
        soc = clamp(soc, 0.0, capacity);
        return taken;
    }

    /** Сколько реально можно отдать в шину при запросе amount. */
    public double discharge(double amount) {
        if (isEmpty() || amount <= 0) {
            return 0.0;
        }
        double available = soc * effDischarge;
        double given = Math.min(Math.min(amount, maxPower), Math.max(0.0, available));
        soc -= given / effDischarge;
        soc = clamp(soc, 0.0, capacity);
        return given;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}