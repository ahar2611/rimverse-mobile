package com.rimdroid;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Which RimWorld 1.7 build Rimverse installs, and what Steam has now. Both come from one file in
 * this app's own repository, downloads/known_good.json:
 * <pre>
 * { "rimworld17": { "version": "1.7.5028", "build": 27117547, "manifest": "…",
 *                   "dlc": { "&lt;expansion depot&gt;": "&lt;manifest&gt;", … } },
 *   "steam":      { "version": "1.7.5028", "build": 27117547, "updated": "2026-12-03" } }
 * </pre>
 * "rimworld17" is the build we tested: setup installs it and Home offers it as a game update once it
 * is newer than the installed game. It moves up only by hand, after a new Steam build was tried on a
 * phone. "steam" is kept current by the known-good-sync workflow; its version can be missing when
 * Ludeon's news did not name it. The last list read is kept, so the screens show it offline too.
 */
public final class GameBuilds {
    private static final String TAG = "RimDroid/GameBuilds";
    private static final String URL =
            "https://raw.githubusercontent.com/ahar2611/rimverse-mobile/master/downloads/known_good.json";
    private static final String PREFS = "rimverse_game_builds";
    private static final long EVERY = 6 * 60 * 60 * 1000L;

    /** A build of the game: its version (may be null for Steam's), Steam build id, manifest ids. */
    public static final class Build {
        public final String version;
        public final long build;
        public final long manifest;
        /** Expansion depot → manifest, for the expansions that match this build. May be empty. */
        public final Map<Integer, Long> dlc;

        Build(String version, long build, long manifest, Map<Integer, Long> dlc) {
            this.version = version;
            this.build = build;
            this.manifest = manifest;
            this.dlc = dlc;
        }
    }

    /** The list as last read: the tested build, and Steam's newest (null when not known). */
    public static final class Snapshot {
        public final Build tested;
        public final Build steam;
        /** Steam's build date as the list gives it (yyyy-mm-dd), or null. */
        public final String steamUpdated;

        Snapshot(Build tested, Build steam, String steamUpdated) {
            this.tested = tested;
            this.steam = steam;
            this.steamUpdated = steamUpdated;
        }

        /** Steam serves the very build we tested. */
        public boolean steamSame() { return steam != null && steam.build == tested.build; }
    }

    // Built in, for a first start without a connection: RimWorld 1.7.5028 (rev893), Steam's main
    // branch from 2026-12-03, the build the phone tests ran (manifests as Steam's app info lists them).
    private static final Build BUILT_IN;
    static {
        Map<Integer, Long> dlc = new HashMap<>();
        dlc.put(1149643, 2561294860980487848L);   // Royalty
        dlc.put(294108, 6298540959522141639L);    // Ideology
        dlc.put(367686, 4177016227117749801L);    // Biotech
        dlc.put(294112, 2623168977135196706L);    // Anomaly
        dlc.put(294116, 2016730786557983105L);    // Odyssey
        BUILT_IN = new Build("1.7.5028", 27117547L, 6681113121837779364L, Collections.unmodifiableMap(dlc));
    }

    private static volatile Snapshot memory;
    /** The app, once any screen has asked: lets the downloader (which has no Context) keep the list. */
    private static volatile Context appContext;
    private static volatile boolean fetching;
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private GameBuilds() { }

    /** The list as last read (or the built-in build). Never null; quick, no network. */
    public static Snapshot cached(Context c) {
        if (c != null) appContext = c.getApplicationContext();
        Snapshot s = memory;
        if (s != null) return s;
        String json = c == null ? null : prefs(c).getString("json", null);
        s = json != null ? parse(json) : null;
        if (s == null) s = new Snapshot(BUILT_IN, null, null);
        memory = s;
        return s;
    }

    /** Reads the list now (background thread only). Falls back to the cached one. */
    public static Snapshot fetch(Context c) {
        if (c == null) c = appContext;
        else appContext = c.getApplicationContext();
        String json = testList(c);
        if (json == null) json = download();
        Snapshot s = json != null ? parse(json) : null;
        if (s == null) return cached(c);
        memory = s;
        if (c != null) prefs(c).edit().putString("json", json).putLong("at", System.currentTimeMillis()).apply();
        return s;
    }

    /** Reads the list in the background if 6 hours have passed (or {@code force}), then calls
     *  {@code changed} on the main thread. */
    public static void refreshIfDue(Context context, boolean force, Runnable changed) {
        Context app = context.getApplicationContext();
        if (fetching) return;
        boolean due = force || testList(app) != null
                || System.currentTimeMillis() - prefs(app).getLong("at", 0L) >= EVERY;
        if (!due) return;
        fetching = true;
        new Thread(() -> {
            try {
                fetch(app);
            } finally {
                fetching = false;
                if (changed != null) UI.post(changed);
            }
        }, "rd-game-builds").start();
    }

    /** The installed game's version, from its Version.txt ("1.7.5028 rev893" → "1.7.5028"), or null. */
    public static String installedVersion(File gameDir) {
        File f = new File(gameDir, "Version.txt");
        if (!f.isFile()) return null;
        try {
            String raw = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
            int sp = raw.indexOf(' ');
            String v = sp > 0 ? raw.substring(0, sp) : raw;
            return v.isEmpty() ? null : v;
        } catch (Exception e) {
            return null;
        }
    }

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

    /**
     * Debug builds only: a list pushed to the app's own external folder (known_good_test.json, via
     * adb) stands in for the published one, to try a game update before a real one exists.
     */
    private static String testList(Context c) {
        if (!BuildConfig.DEBUG || c == null) return null;
        File dir = c.getExternalFilesDir(null);
        File f = dir == null ? null : new File(dir, "known_good_test.json");
        if (f == null || !f.isFile()) return null;
        try {
            Log.i(TAG, "using the test list " + f);
            return new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String download() {
        java.net.HttpURLConnection conn = null;
        try {
            conn = (java.net.HttpURLConnection) new java.net.URL(URL).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setUseCaches(false);
            if (conn.getResponseCode() != java.net.HttpURLConnection.HTTP_OK) return null;
            StringBuilder sb = new StringBuilder();
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                    conn.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) sb.append(line).append('\n');
            }
            return sb.toString();
        } catch (Exception e) {
            Log.w(TAG, "build list not read", e);
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** The list, or null when it does not name a usable tested build. */
    static Snapshot parse(String json) {
        try {
            JSONObject root = new JSONObject(json);
            Build tested = build(root.optJSONObject("rimworld17"), true);
            if (tested == null) return null;
            JSONObject st = root.optJSONObject("steam");
            Build steam = build(st, false);
            String updated = st != null ? st.optString("updated", null) : null;
            return new Snapshot(tested, steam, updated == null || updated.isEmpty() ? null : updated);
        } catch (Exception e) {
            Log.w(TAG, "build list not readable", e);
            return null;
        }
    }

    private static Build build(JSONObject o, boolean needsManifest) {
        if (o == null) return null;
        long build = o.optLong("build", 0L);
        long manifest = 0L;
        String m = o.optString("manifest", "");
        if (!m.isEmpty()) {
            try { manifest = Long.parseUnsignedLong(m); } catch (NumberFormatException ignored) { }
        }
        if (build <= 0 || (needsManifest && manifest == 0L)) return null;
        String version = o.optString("version", "");
        if (version.isEmpty() || "?".equals(version) || "null".equals(version)) version = null;
        Map<Integer, Long> dlc = new HashMap<>();
        JSONObject d = o.optJSONObject("dlc");
        if (d != null) {
            for (Iterator<String> it = d.keys(); it.hasNext(); ) {
                String depot = it.next();
                try {
                    dlc.put(Integer.parseInt(depot), Long.parseUnsignedLong(d.getString(depot)));
                } catch (Exception ignored) { }
            }
        }
        return new Build(version, build, manifest, Collections.unmodifiableMap(dlc));
    }
}
