package com.rimdroid.premium;

import com.rimdroid.LauncherPreferences;
import com.rimdroid.game.GameInstance;
import com.rimdroid.game.GameInstanceManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * What the premium Home shows, read from disk off the UI thread: the colony to continue, its
 * snapshot, and the expansions the game has. Nothing here explains internals to the player.
 */
public final class HomeModel {

    /** The expansions in the order the game lists them, with their folder under Data/. */
    public static final String[][] EXPANSIONS = {
            {"Royalty", "Royalty"}, {"Ideology", "Ideology"}, {"Biotech", "Biotech"},
            {"Anomaly", "Anomaly"}, {"Odyssey", "Odyssey"},
    };

    /** The instance Home plays: the last one played, else the first complete one; null if none. */
    public GameInstance instance;
    /** The newest save's name without ".rws", or null when the instance has no saves yet. */
    public String colonyName;
    /** When that save was written, in ms; 0 when there is none. */
    public long savedAt;
    /** Optional details the Mobile UI mod writes on save / exit (launcher/last-session.properties). */
    public String day;
    public String colonists;
    public String biome;
    /** The colony snapshot the mod writes when the player leaves the game; null until the first one. */
    public File snapshot;
    /** Expansion names present in this instance's Data/ folder. */
    public final List<String> expansions = new ArrayList<>();

    public static HomeModel load() {
        HomeModel m = new HomeModel();
        GameInstanceManager mgr = GameInstanceManager.requireSingleton();
        mgr.reload();
        String last = LauncherPreferences.requireSingleton().getLastInstanceName();
        GameInstance pick = null;
        for (GameInstance gi : mgr.getInstances()) {
            if (gi.getName().equals(last) && gi.isInstalled()) { pick = gi; break; }
        }
        if (pick == null) {
            for (GameInstance gi : mgr.getInstances()) {
                if (gi.isInstalled()) { pick = gi; break; }
            }
        }
        m.instance = pick;
        if (pick == null) return m;

        File userData = pick.getUserDataDir();
        File[] saves = new File(userData, "Saves").listFiles((d, n) -> n.endsWith(".rws"));
        if (saves != null) {
            for (File f : saves) {
                if (f.lastModified() > m.savedAt) {
                    m.savedAt = f.lastModified();
                    m.colonyName = f.getName().substring(0, f.getName().length() - 4);
                }
            }
        }

        File session = new File(userData, "RimDroid/last-session.properties");
        if (session.isFile()) {
            java.util.Properties p = new java.util.Properties();
            try (java.io.Reader r = new java.io.InputStreamReader(
                    new java.io.FileInputStream(session), java.nio.charset.StandardCharsets.UTF_8)) {
                p.load(r);
                String name = p.getProperty("colony");
                if (name != null && !name.isEmpty()) m.colonyName = name;
                m.day = p.getProperty("day");
                m.colonists = p.getProperty("colonists");
                m.biome = p.getProperty("biome");
            } catch (Exception ignored) { /* details are optional */ }
        }
        File snap = new File(userData, "RimDroid/snapshot.jpg");
        if (snap.isFile() && snap.length() > 0) m.snapshot = snap;

        File data = new File(pick.getGamePath(), "Data");
        for (String[] e : EXPANSIONS) {
            if (new File(data, e[1]).isDirectory()) m.expansions.add(e[0]);
        }
        return m;
    }

    /** "12 min ago", "3 h ago", "Yesterday", "4 days ago". */
    public static String ago(long then, long now) {
        long min = Math.max(0, (now - then) / 60000L);
        if (min < 1) return "Just now";
        if (min < 60) return min + " min ago";
        long h = min / 60;
        if (h < 24) return h + " h ago";
        long d = h / 24;
        if (d == 1) return "Yesterday";
        return d + " days ago";
    }
}
