package com.rimdroid;

/** RimWorld version numbers, with no Android in sight (unit-tested). */
public final class Versions {
    private Versions() {}

    /** Compares dotted versions number by number ("1.7.5030" &gt; "1.7.5028"). Unreadable parts count as 0. */
    public static int compare(String a, String b) {
        String[] x = a == null ? new String[0] : a.split("\\."), y = b == null ? new String[0] : b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            long p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return p < q ? -1 : 1;
        }
        return 0;
    }

    private static long num(String s) {
        try { return Long.parseLong(s.replaceAll("[^0-9].*$", "")); } catch (Exception e) { return 0; }
    }

    /** RimWorld before 1.7 ("1.6.4633"): Rimverse doesn't run it (Dec 21). An unreadable version is let through. */
    public static boolean tooOld(String version) {
        return version != null && !version.isEmpty() && Character.isDigit(version.charAt(0)) && compare(version, "1.7") < 0;
    }
}
