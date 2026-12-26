package cw.model;

import java.util.Random;

/**
 * Суточные профили генерации, потребления и тарифа внешней сети.
 * Все значения в кВт·ч за такт (1 такт = 1 час).
 *
 * Профили детерминированы по (seed, tick), чтобы результаты были
 * воспроизводимы, но различались между агентами.
 */
public final class Profiles {

    private Profiles() {
    }

    /** Солнечная генерация: колокол с 6:00 до 18:00, облачность как шум. */
    public static double solar(int tick, double peakKw, long seed) {
        int h = tick % 24;
        if (h < 6 || h > 18) {
            return 0.0;
        }
        double shape = Math.sin(Math.PI * (h - 6) / 12.0);
        Random r = new Random(seed * 31L + tick);
        double cloud = 0.65 + 0.35 * r.nextDouble();
        return Math.max(0.0, peakKw * shape * cloud);
    }

    /** Ветер: базовый уровень плюс медленная суточная волна и шум. */
    public static double wind(int tick, double ratedKw, long seed) {
        Random r = new Random(seed * 17L + tick);
        double base = 0.35 + 0.25 * Math.sin(2 * Math.PI * (tick % 24) / 24.0 + seed);
        double noise = 0.25 * r.nextDouble();
        return Math.max(0.0, ratedKw * Math.min(1.0, base + noise));
    }

    /** Потребление домохозяйства: база + утренний и вечерний пики. */
    public static double demand(int tick, double baseKw, long seed) {
        int h = tick % 24;
        double morning = 1.1 * gauss(h, 8.0, 1.6);
        double evening = 1.7 * gauss(h, 20.0, 2.2);
        Random r = new Random(seed * 7L + tick);
        double noise = 0.18 * r.nextDouble();
        return Math.max(0.05, baseKw * (0.55 + morning + evening + noise));
    }

    /** Промышленный/коммерческий профиль: рабочий день 8..18. */
    public static double commercial(int tick, double baseKw, long seed) {
        int h = tick % 24;
        double work = (h >= 8 && h <= 18) ? 1.0 : 0.25;
        Random r = new Random(seed * 13L + tick);
        return Math.max(0.05, baseKw * work * (0.85 + 0.3 * r.nextDouble()));
    }

    /** Тариф внешней сети (покупка энергии у сети), у.е./кВт·ч. */
    public static double tariff(int tick) {
        int h = tick % 24;
        if ((h >= 7 && h <= 9) || (h >= 18 && h <= 21)) {
            return 9.0;   // пик
        }
        if (h >= 10 && h <= 17) {
            return 6.0;   // день
        }
        return 3.0;       // ночь
    }

    /** Цена приёма избытка внешней сетью (feed-in), у.е./кВт·ч. */
    public static double feedIn(int tick) {
        return 2.0;
    }

    private static double gauss(double x, double mu, double sigma) {
        double d = (x - mu) / sigma;
        return Math.exp(-0.5 * d * d);
    }
}