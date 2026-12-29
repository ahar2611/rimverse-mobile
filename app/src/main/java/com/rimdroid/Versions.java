package com.rimdroid;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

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

    /** Both 1.7, whatever comes after it: a game is never offered the next one's builds. */
    public static boolean sameMajor(String a, String b) {
        if (a == null || b == null) return false;
        String[] x = a.split("\\."), y = b.split("\\.");
        return x.length >= 2 && y.length >= 2 && x[0].equals(y[0]) && x[1].equals(y[1]);
    }

    private static long num(String s) {
        try { return Long.parseLong(s.replaceAll("[^0-9].*$", "")); } catch (Exception e) { return 0; }
    }

    /** RimWorld before 1.7 ("1.6.4633"): Rimverse doesn't run it (Dec 21). An unreadable version is let through. */
    public static boolean tooOld(String version) {
        return version != null && !version.isEmpty() && Character.isDigit(version.charAt(0)) && compare(version, "1.7") < 0;
    }

    /** The version in Version.txt's text ("1.7.5028 rev893" gives "1.7.5028"), or null. */
    public static String parse(String text) {
        String raw = text == null ? "" : text.trim();
        int end = 0;
        while (end < raw.length() && !Character.isWhitespace(raw.charAt(end))) end++;
        return end == 0 ? null : raw.substring(0, end);
    }

    private static final String CORE = "Data/Core/About/About.xml";

    /** The version of the game inside a zip, wherever its folder sits in there; null when it can't be told. */
    public static String inZip(File zip) {
        try (ZipFile z = new ZipFile(zip)) {
            String root = null;
            boolean marked = false;
            for (Enumeration<? extends ZipEntry> all = z.entries(); all.hasMoreElements(); ) {
                String name = Zips.path(all.nextElement());
                // Windows and Mac copies have neither: the folder the game's own content stands in.
                if (!marked && root == null && ("/" + name).endsWith("/" + CORE)) root = name.substring(0, name.length() - CORE.length());
                int slash = name.lastIndexOf('/') + 1;
                String file = name.substring(slash);
                // The game's own folder: RimWorldLinux up to 1.6, the runtimeconfig from 1.7 on.
                if ((file.equals("RimWorldLinux") || file.equals("RimWorld.runtimeconfig.json"))
                        && (!marked || slash < root.length())) { root = name.substring(0, slash); marked = true; }
            }
            ZipEntry version = root == null ? null : z.getEntry(root + "Version.txt");
            if (version == null && root != null) version = z.getEntry((root + "Version.txt").replace('/', '\\'));
            if (version == null) return null;
            byte[] head = new byte[64];
            int n = 0;
            try (InputStream in = z.getInputStream(version)) {
                for (int got; n < head.length && (got = in.read(head, n, head.length - n)) > 0; ) n += got;
            }
            return parse(new String(head, 0, n, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            return null;   // not a zip, or a damaged one: the install says what is wrong with it
        }
    }
}
