package com.rimdroid.premium;

/** Version order for app releases (no Android here, so plain unit tests can reach it). */
final class AppVersions {
    private AppVersions() {}

    /** True for a pre-release versionName or tag ("0.4.0-beta.1"), false for a release ("0.4.0"). */
    static boolean isPre(String version) { return !pre(version.replace("-mobile", "")).isEmpty(); }

    /**
     * True if release tag {@code tag} is strictly newer than {@code installed} ("0.3.10" > "0.3.4").
     * Pre-releases sort before their release and by their own numbers: 0.4.0-beta.1 < 0.4.0-beta.2 < 0.4.0.
     */
    static boolean newer(String tag, String installed) {
        String[] pa = core(tag), pb = core(installed);
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int x = i < pa.length ? num(pa[i]) : 0, y = i < pb.length ? num(pb[i]) : 0;
            if (x != y) return x > y;
        }
        String qa = pre(tag), qb = pre(installed);
        if (qa.isEmpty() || qb.isEmpty()) return qa.isEmpty() && !qb.isEmpty();
        String[] ia = qa.split("\\."), ib = qb.split("\\.");
        for (int i = 0; i < Math.min(ia.length, ib.length); i++) {
            boolean da = ia[i].matches("\\d+"), db = ib[i].matches("\\d+");
            int c = da && db ? Long.compare(Long.parseLong(ia[i]), Long.parseLong(ib[i]))
                    : da != db ? (da ? -1 : 1) : ia[i].compareTo(ib[i]);
            if (c != 0) return c > 0;
        }
        return ia.length > ib.length;
    }

    private static String[] core(String v) {
        v = v.trim().replaceFirst("^[vV]", "");
        int cut = v.indexOf('-');
        if (cut >= 0) v = v.substring(0, cut);
        return v.split("[.+ ]");
    }

    /** The pre-release part after '-' ("test.1"), without build data after '+'; "" for a release. */
    private static String pre(String v) {
        int cut = v.indexOf('-');
        if (cut < 0) return "";
        String p = v.substring(cut + 1);
        int plus = p.indexOf('+');
        return (plus >= 0 ? p.substring(0, plus) : p).trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static int num(String s) {
        try { return Integer.parseInt(s.replaceAll("\\D.*$", "")); } catch (Exception e) { return 0; }
    }
}
