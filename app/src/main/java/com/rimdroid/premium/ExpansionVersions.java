package com.rimdroid.premium;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * Which game version each installed expansion was put in for (Lanney, Dec 19: "show version under
 * each dlc", and after a game update like 1.8 an expansion added from a ZIP must be easy to put in
 * again). An expansion's own files name no version, so the launcher keeps one line in
 * Data/&lt;Expansion&gt;/.rimverse_version: the game version at the time the expansion went in (a ZIP or
 * GOG install, a Steam download, a game update). An expansion that has none yet gets the game's
 * version the first time it is seen, which is right while game and expansions still match, and
 * before a game update starts, so one that the update leaves alone keeps its old version.
 */
public final class ExpansionVersions {
    static final String FILE = ".rimverse_version";

    private ExpansionVersions() {}

    /** The version {@code name} was put in for, or null. */
    public static String get(File dataDir, String name) {
        if (dataDir == null) return null;
        File f = new File(new File(dataDir, name), FILE);
        if (!f.isFile()) return null;
        try {
            String v = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
            return v.isEmpty() ? null : v;
        } catch (Exception e) {
            return null;
        }
    }

    /** Records that {@code name} (an installed expansion) was put in for {@code version}. */
    public static void mark(File dataDir, String name, String version) {
        if (dataDir == null || name == null || version == null) return;
        File dir = new File(dataDir, name);
        if (!new File(dir, "About/About.xml").isFile()) return;
        try {
            Files.write(new File(dir, FILE).toPath(), version.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { android.util.Log.w("RimDroid", "noting an expansion's version: " + e.getClass().getSimpleName()); }
    }

    /** Gives every installed official expansion without a version {@code version} (the game's, now). */
    public static void baseline(File dataDir, String version) {
        if (dataDir == null || version == null) return;
        for (String name : NAMES) {
            if (get(dataDir, name) == null) mark(dataDir, name, version);
        }
    }

    /** What each expansion's About.xml looks like now, to tell afterwards which ones an install replaced. */
    public static Map<String, String> snapshot(File dataDir) {
        Map<String, String> out = new HashMap<>();
        if (dataDir == null) return out;
        for (String name : NAMES) {
            File about = new File(new File(dataDir, name), "About/About.xml");
            if (about.isFile()) out.put(name, about.lastModified() + ":" + about.length());
        }
        return out;
    }

    /** Marks with {@code version} the expansions that are new or changed since {@code before}. */
    public static void markChanged(File dataDir, Map<String, String> before, String version) {
        Map<String, String> now = snapshot(dataDir);
        for (Map.Entry<String, String> e : now.entrySet()) {
            if (!e.getValue().equals(before.get(e.getKey()))) mark(dataDir, e.getKey(), version);
        }
    }

    /** "1.8" from "1.8.5200"; the whole text when it has fewer parts. */
    public static String minor(String version) {
        if (version == null) return null;
        String[] p = version.split("\\.");
        return p.length >= 2 ? p[0] + "." + p[1] : version;
    }

    /** True when the expansion was put in for another game version line (1.7 under a 1.8 game). */
    public static boolean outOfDate(String expansion, String game) {
        return expansion != null && game != null && !minor(expansion).equals(minor(game));
    }

    /** The official expansions' Data/ folder names. */
    static final String[] NAMES = { "Royalty", "Ideology", "Biotech", "Anomaly", "Odyssey" };
}
