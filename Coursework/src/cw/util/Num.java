package cw.util;

import java.util.Locale;

/** Форматирование и разбор чисел в полезной нагрузке ACL (единый формат, локаль US). */
public final class Num {

    public static String f(double v) {
        return String.format(Locale.US, "%.4f", v);
    }

    public static double d(String s) {
        return Double.parseDouble(s.trim());
    }

    public static int i(String s) {
        return Integer.parseInt(s.trim());
    }

    public static long l(String s) {
        return Long.parseLong(s.trim());
    }

    private Num() {
    }
}