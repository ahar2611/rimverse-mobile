package com.rimdroid.premium;

import com.rimdroid.R;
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
    /** The stand-in title for a colony the player never named. */
    static final String UNNAMED = "Your colony";


    /** The expansions in the order the game lists them, with their folder under Data/. */
    public static final String[][] EXPANSIONS = {
            {"Royalty", "Royalty"}, {"Ideology", "Ideology"}, {"Biotech", "Biotech"},
            {"Anomaly", "Anomaly"}, {"Odyssey", "Odyssey"},
    };

    /** The instance Home plays: the last one played, else the first complete one; null if none. */
    public GameInstance instance;
    /** The game copies Home can switch between, this one included (one entry: nothing to switch). */
    final List<GameInstance> copies = new ArrayList<>();
    /** The colony's name from the newest save ("Your colony" if unnamed), or null with no saves yet. */
    public String colonyName;
    /** When that save was written, in ms; 0 when there is none. */
    public long savedAt;
    /** That save's file name without .rws (what Continue loads); null with no saves. */
    public String saveName;
    /** Optional details the Mobile UI mod writes on save / exit (launcher/last-session.properties). */
    public String day;
    public String colonists;

    /** The mod writes the colonist count as a bare number ("3"); shown as "3 colonists". */
    static String colonistsText(android.content.Context c, String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (!t.matches("\\d{1,5}")) return t;
        int n = Integer.parseInt(t);
        return c.getResources().getQuantityString(com.rimdroid.R.plurals.pd_c_colonists, n, n);
    }
    public String biome;
    /** The newest save's own picture (the mod writes one per save), for its Colonies card; null without one. */
    public File snapshot;
    /** Expansion names present in this instance's Data/ folder. */
    public final List<String> expansions = new ArrayList<>();

    /** Whether there is a game to play, without reading any save. */
    public static boolean hasGame() {
        return pickInstance() != null;
    }

    public static HomeModel load() {
        HomeModel m = new HomeModel();
        GameInstance pick = pickInstance();
        m.instance = pick;
        if (pick == null) return m;
        m.copies.addAll(GameCopies.playable(new ArrayList<>(GameInstanceManager.requireSingleton().getInstances()), pick));
        return fill(m, pick);
    }

    /** The game copy Home plays (GameCopies.pick: the last one played, else one that runs), or null. */
    static GameInstance homeInstance() {
        return pickInstance();
    }

    private static GameInstance pickInstance() {
        GameInstanceManager mgr = GameInstanceManager.requireSingleton();
        mgr.reload();
        String last = LauncherPreferences.requireSingleton().getLastInstanceName();
        List<GameInstance> installed = new ArrayList<>(mgr.getInstances());   // reload() keeps installed ones only
        GameInstance played = null;
        for (GameInstance gi : installed) if (gi.getName().equals(last)) played = gi;
        return GameCopies.pick(installed, played, GameCopies::runs);
    }

    private static HomeModel fill(HomeModel m, GameInstance pick) {
        File userData = pick.getUserDataDir();
        File[] saves = new File(userData, "Saves").listFiles((d, n) -> n.endsWith(".rws"));
        File newest = null;
        if (saves != null) {
            for (File f : saves) {
                if (f.lastModified() > m.savedAt && WholeSave.is(f)) {
                    m.savedAt = f.lastModified();
                    newest = f;
                }
            }
        }
        if (newest != null) {
            m.saveName = newest.getName().substring(0, newest.getName().length() - 4);
            String name = colonyNameOf(newest);
            // A colony the player never named: a friendly stand-in, never a save's file name.
            m.colonyName = name != null ? name : UNNAMED;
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
        // Only the save's own picture: the old RimDroid/snapshot.jpg is never read, so it can't turn up anywhere.
        if (m.saveName != null) {
            File pic = new File(userData, "RimDroid/SaveInfo/" + m.saveName + ".jpg");
            if (pic.isFile() && pic.length() > 0) m.snapshot = pic;
        }

        File data = new File(pick.getGamePath(), "Data");
        for (String[] e : EXPANSIONS) {
            if (com.rimdroid.mods.ModList.expansionInstalled(data, e[1])) m.expansions.add(e[0]);
        }
        return m;
    }

    private static String cachedPath;
    private static long cachedStamp;
    private static String cachedName;

    /**
     * The player's faction name in a save, which is the name the player gave the colony (an
     * autosave's file name says nothing). The faction list comes early in the file, so only its
     * start is read; remembered per file and time, so Home does not read the save again on resume.
     */
    static synchronized String colonyNameOf(File save) {
        String path = save.getAbsolutePath();
        long stamp = save.lastModified() ^ save.length();
        if (path.equals(cachedPath) && stamp == cachedStamp) return cachedName;
        String found = null;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                new java.io.FileInputStream(save), java.nio.charset.StandardCharsets.UTF_8), 1 << 16)) {
            boolean inFactions = false, playerFaction = false;
            long read = 0;
            for (String line; (line = r.readLine()) != null && read < 64L * 1024 * 1024; ) {
                read += line.length() + 1;
                if (!inFactions) {
                    if (line.contains("<allFactions>")) inFactions = true;
                    continue;
                }
                if (line.contains("</allFactions>")) break;
                String t = line.trim();
                if (t.equals("<li>")) playerFaction = false;
                else if (t.startsWith("<def>Player")) playerFaction = true;
                else if (playerFaction && t.startsWith("<name>") && t.endsWith("</name>")) {
                    found = unescape(t.substring(6, t.length() - 7)).trim();
                    if (found.isEmpty()) found = null;
                    break;
                }
            }
        } catch (Exception ignored) { /* the file name stands in */ }
        cachedPath = path;
        cachedStamp = stamp;
        cachedName = found;
        return found;
    }

    static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&");
    }

    /** "Day 60" in the app's language (the mod always writes it in English), or null when it isn't known. */
    String dayText(android.content.Context c) {
        int n = ThrumboPet.colonyDay(this);
        return n > 0 ? c.getString(R.string.pd_c_day, n) : null;
    }

    /** The UNNAMED colony in the app's language (UNNAMED itself is only a marker). */
    static String displayName(android.content.Context c, String name) {
        return name == null || UNNAMED.equals(name) ? c.getString(R.string.pd_your_colony) : name;
    }

    /** "12 min ago", "3 h ago", "Yesterday", "4 days ago"; past a month, the date ("3 Mar 2024"). */
    public static String ago(long then, long now) {
        long min = Math.max(0, (now - then) / 60000L);
        android.content.Context c = com.rimdroid.RimDroidApplication.APP;
        if (min < 1) return c.getString(R.string.pd_ago_now);
        if (min < 60) return c.getString(R.string.pd_ago_min, (int) min);
        long h = min / 60;
        if (h < 24) return c.getString(R.string.pd_ago_h, (int) h);
        long d = h / 24;
        if (d == 1) return c.getString(R.string.pd_ago_yesterday);
        if (d < 31) return c.getResources().getQuantityString(R.plurals.pd_ago_days, (int) d, (int) d);
        java.util.Calendar a = java.util.Calendar.getInstance(), b = java.util.Calendar.getInstance();
        a.setTimeInMillis(then);
        b.setTimeInMillis(now);
        String pattern = a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) ? "d MMM" : "d MMM yyyy";
        return new java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault()).format(new java.util.Date(then));
    }
}
