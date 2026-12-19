package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.BuildConfig;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.ModList;

import java.io.File;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;

/**
 * Real-device results (D2): how smoothly the game ran on this phone, shared only when the player
 * says yes (off by default; asked after every 3 games of 5+ minutes until the player says Share
 * or turns it off in Settings). The game process keeps a small
 * record of the session in files/device-results/session.json (frame rate, time played, colony
 * size); once the game has closed, the launcher adds the phone's details and sends it to
 * /api/devices, at most once every 20 hours. Offline, only the latest result waits.
 */
public final class DeviceResults {
    private static final String TAG = "RimDroid/Devices";
    static final String ENDPOINT = "https://rimverse-bot.vercel.app/api/devices";
    private static final String KEY_ON = "pd_share_device_results";
    private static final String KEY_ASKED = "pd_device_results_asked";
    private static final String KEY_SESSIONS = "pd_device_results_sessions";
    private static final String KEY_LAST_SEEN = "pd_device_results_last_session";
    private static final String KEY_LAST_SENT = "pd_device_results_last_sent";
    private static final long MIN_GAP = 20L * 3600_000;
    private static final int MIN_MINUTES = 5;
    /** Games of 5+ minutes before each ask (Lanney, Dec 13: every 3 games). */
    private static final int ASK_AFTER = 3;

    private DeviceResults() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    static boolean switchedOn() { return prefs().getBoolean(KEY_ON, false); }

    static void setSwitchedOn(boolean on) { prefs().edit().putBoolean(KEY_ON, on).putBoolean(KEY_ASKED, true).apply(); }

    /** Whether the player has answered (Share, No thanks, or the Settings switch). */
    static boolean answered() { return prefs().getBoolean(KEY_ASKED, false); }

    private static final String KEY_BETA_WELCOME = "pd_beta_welcome_shown";

    /**
     * The beta welcome (Dec 19, Arsen): once, on a beta install with a game ready, before the
     * player has answered the results question; it asks that question right away instead of after
     * 3 games.
     */
    static boolean betaWelcomeDue() {
        return AppUpdate.beta() && !prefs().getBoolean(KEY_BETA_WELCOME, false) && !answered();
    }

    static void betaWelcomeShown() { prefs().edit().putBoolean(KEY_BETA_WELCOME, true).apply(); }

    /** "Not now": the count starts again, so the question comes back after 3 more games. */
    static void askLater() { prefs().edit().putInt(KEY_SESSIONS, 0).apply(); }

    private static File sessionFile(Context c) { return new File(new File(c.getFilesDir(), "device-results"), "session.json"); }

    // ---- Game side (the :clr process) ----

    /** Frame-rate record of one game session. Fed once a second by ClrActivity while in a colony. */
    public static final class Session {
        private final long id = System.currentTimeMillis();
        private final int[] perSecond = new int[301];   // seconds spent at each frame rate (0..300)
        private int seconds;
        private long frames;
        private long lastFrames = -1, lastMs;
        private long stutters, lastStutters = -1;

        /**
         * Call about once a second with the engine's frame count and its count of frames that took
         * over 100 ms (-1 when unknown); {@code inColony} false skips the menus.
         */
        public void tick(long frameCount, long stutterCount, boolean inColony) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (frameCount >= 0 && lastFrames >= 0 && inColony) {
                double dt = (now - lastMs) / 1000.0;
                if (dt > 0.5 && dt < 3) {
                    long d = frameCount - lastFrames;
                    int fps = (int) Math.max(0, Math.min(300, Math.round(d / dt)));
                    perSecond[fps]++;
                    seconds++;
                    frames += d;
                    if (stutterCount >= 0 && lastStutters >= 0) stutters += Math.max(0, stutterCount - lastStutters);
                }
            }
            lastFrames = frameCount;
            lastStutters = stutterCount;
            lastMs = now;
        }

        /** Stop counting the gap while the game is away (a pause is not slow frames). */
        public void pause() { lastFrames = -1; lastStutters = -1; }

        /**
         * Writes the record so far (overwriting the last one). Call off the UI thread.
         * {@code colonists} / {@code mapSize} are -1 when the mod has not said.
         */
        public void save(Context c, GameInstance gi, int colonists, int mapSize) {
            if (seconds < 30) return;
            JsonObject o = new JsonObject();
            o.addProperty("session", id);
            o.addProperty("fpsAvg", Math.round(frames * 10.0 / seconds) / 10.0);
            o.addProperty("fps1Low", percentile(0.01));
            // Frames of over 100 ms per minute: the hitches a per-second frame rate averages away.
            o.addProperty("stuttersPerMin", Math.round(stutters * 600.0 / seconds) / 10.0);
            // X8: the preset that ran, so the weekly phone ranking compares like with like.
            try { o.addProperty("preset", cap(PerfPreset.effective(c))); } catch (Throwable ignored) { }
            o.addProperty("sessionMin", seconds / 60);
            if (colonists > 0) o.addProperty("colonists", colonists);
            if (mapSize > 0) o.addProperty("mapSize", mapSize);
            if (gi != null) {
                try {
                    File dir = new File(gi.getGamePath());
                    Map<String, ModList.Mod> byId = ModList.byId(ModList.installed(dir));
                    int mods = 0;
                    JsonArray dlc = new JsonArray();
                    for (String pid : ModList.loadedOrder(ModList.activeOrder(dir), byId)) {
                        ModList.Mod m = byId.get(pid);
                        if (m != null && m.official) {
                            if (!ModList.CORE.equals(pid)) dlc.add(m.name != null && !m.name.isEmpty() ? m.name : pid);
                        } else {
                            mods++;
                        }
                    }
                    o.addProperty("modsCount", mods);
                    o.add("dlc", dlc);
                    String mv = ReportSender.modVersion(gi);
                    if (mv != null) o.addProperty("modVersion", mv);
                    // Which RimWorld build ran: beta players' results on a new Steam build are what
                    // tell us it can go to everyone (GameUpdate).
                    String gv = com.rimdroid.GameBuilds.installedVersion(new File(gi.getGamePath()));
                    if (gv != null) o.addProperty("gameVersion", gv);
                } catch (Throwable ignored) { }
            }
            File f = sessionFile(c);
            try {
                File dir = f.getParentFile();
                if (dir != null) dir.mkdirs();
                File tmp = new File(dir, "session.tmp");
                Files.write(tmp.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
                if (!tmp.renameTo(f)) Log.w(TAG, "could not keep the session record");
            } catch (Throwable t) {
                Log.w(TAG, "session record not written", t);
            }
        }

        /** The frame rate the slowest share {@code p} of seconds stayed under (1% low). */
        private double percentile(double p) {
            int target = (int) Math.floor(seconds * p);
            int seen = 0;
            for (int fps = 0; fps < perSecond.length; fps++) {
                seen += perSecond[fps];
                if (seen > target) return fps;
            }
            return 0;
        }
    }

    // ---- Launcher side ----

    /**
     * After a game: counts the session and sends it when the player shares results. Returns true
     * when the one-time question should be shown now. Call off the UI thread.
     */
    static boolean afterGame(Context c) {
        if (InstanceShortcuts.isGameRunning(c)) return false;
        JsonObject s = readSession(c);
        if (s == null) return false;
        SharedPreferences p = prefs();
        long id = s.has("session") ? s.get("session").getAsLong() : 0;
        int minutes = s.has("sessionMin") ? s.get("sessionMin").getAsInt() : 0;
        keepLastGame(s);
        if (id != 0 && id != p.getLong(KEY_LAST_SEEN, 0)) {
            // Only real games count: a quick peek at the menu doesn't bring the question closer.
            p.edit().putLong(KEY_LAST_SEEN, id)
                    .putInt(KEY_SESSIONS, p.getInt(KEY_SESSIONS, 0) + (minutes >= MIN_MINUTES ? 1 : 0)).apply();
        }
        if (switchedOn()) {
            flush(c);
            return false;
        }
        return !p.getBoolean(KEY_ASKED, false) && p.getInt(KEY_SESSIONS, 0) >= ASK_AFTER;
    }

    private static final String KEY_LAST_GAME = "pd_device_results_last_game";

    /** The last colony session's frame rate, kept for "Copy phone + FPS" (the record itself is sent and deleted). */
    private static void keepLastGame(JsonObject s) {
        if (!s.has("fpsAvg")) return;
        StringBuilder sb = new StringBuilder("last game ");
        if (s.has("sessionMin")) sb.append(s.get("sessionMin").getAsInt()).append(" min: ");
        sb.append(Math.round(s.get("fpsAvg").getAsDouble())).append(" fps avg");
        if (s.has("fps1Low")) sb.append(", 1% low ").append(Math.round(s.get("fps1Low").getAsDouble()));
        if (s.has("stuttersPerMin")) sb.append(", ").append(s.get("stuttersPerMin").getAsDouble()).append(" stutters/min");
        if (s.has("colonists")) sb.append(", ").append(s.get("colonists").getAsInt()).append(" colonists");
        if (s.has("modsCount")) sb.append(", ").append(s.get("modsCount").getAsInt()).append(" mods");
        int low = s.has("fps1Low") ? (int) Math.round(s.get("fps1Low").getAsDouble()) : -1;
        prefs().edit().putString(KEY_LAST_GAME, sb.toString())
                .putString(KEY_LAST_FPS, (s.has("session") ? s.get("session").getAsLong() : 0) + ","
                        + Math.round(s.get("fpsAvg").getAsDouble()) + "," + low + ","
                        + (s.has("sessionMin") ? s.get("sessionMin").getAsInt() : 0))
                .apply();
    }

    private static final String KEY_LAST_FPS = "pd_last_game_fps";   // "session,avg,1% low,minutes"
    private static final String KEY_SLOW_TIP_AT = "pd_slow_tip_at";
    private static final String KEY_SLOW_TIP_SESSION = "pd_slow_tip_session";
    private static final String KEY_SLOW_TIP_NO = "pd_slow_tip_declined";
    private static final long SLOW_TIP_GAP = 2L * 24 * 3600_000;

    /**
     * "Running slow? Try Battery mode" (Dec 19, Arsen): the last colony session of 3+ minutes ran
     * below 30 fps on average or dipped under 10 (1% low), and the phone isn't on Battery already.
     * Once per session, at most every 2 days, and never again after two "Not now". Returns
     * {avg, low} of that game, or null when no tip is due. Local only: nothing is sent.
     */
    static int[] slowTipDue() {
        SharedPreferences p = prefs();
        if (PerfPreset.BATTERY.equals(PerfPreset.current())) return null;
        if (p.getInt(KEY_SLOW_TIP_NO, 0) >= 2) return null;
        if (System.currentTimeMillis() - p.getLong(KEY_SLOW_TIP_AT, 0) < SLOW_TIP_GAP) return null;
        String[] f = p.getString(KEY_LAST_FPS, "").split(",");
        if (f.length < 4) return null;
        try {
            long session = Long.parseLong(f[0]);
            int avg = Integer.parseInt(f[1]), low = Integer.parseInt(f[2]), min = Integer.parseInt(f[3]);
            if (session == p.getLong(KEY_SLOW_TIP_SESSION, -1) || min < 3) return null;
            if (avg >= 30 && (low < 0 || low >= 10)) return null;
            return new int[] { avg, low };
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The tip was shown for the last game; {@code declined} counts a "Not now". */
    static void slowTipShown(boolean declined) {
        SharedPreferences p = prefs();
        String[] f = p.getString(KEY_LAST_FPS, "").split(",");
        SharedPreferences.Editor e = p.edit().putLong(KEY_SLOW_TIP_AT, System.currentTimeMillis());
        try { e.putLong(KEY_SLOW_TIP_SESSION, Long.parseLong(f[0])); } catch (NumberFormatException ignored) { }
        if (declined) e.putInt(KEY_SLOW_TIP_NO, p.getInt(KEY_SLOW_TIP_NO, 0) + 1);
        e.apply();
    }

    /** What keepLastGame kept, or null before the first colony session of 30 s or more. */
    static String lastGame() { return prefs().getString(KEY_LAST_GAME, null); }

    /** Sends the waiting result if there is one and it may go. Call off the UI thread. */
    static void flush(Context c) {
        if (!switchedOn() || InstanceShortcuts.isGameRunning(c)) return;
        File f = sessionFile(c);
        JsonObject s = readSession(c);
        if (s == null) return;
        int minutes = s.has("sessionMin") ? s.get("sessionMin").getAsInt() : 0;
        long last = prefs().getLong(KEY_LAST_SENT, 0);
        long now = System.currentTimeMillis();
        if (minutes < MIN_MINUTES || (last > 0 && now - last < MIN_GAP && now > last)) {
            f.delete();   // too short, or one already went today: the server would refuse it
            return;
        }
        JsonObject body = payload(c, s);
        try {
            int code = post(body);
            if (code >= 200 && code < 300) {
                prefs().edit().putLong(KEY_LAST_SENT, now).apply();
                f.delete();
                Log.i(TAG, "device result sent");
            } else if (code >= 400 && code < 500) {   // 400 bad request, 429 one already today
                f.delete();
                Log.i(TAG, "device result refused (" + code + "), dropped");
            } else {
                ReportJob.schedule(c);
                Log.i(TAG, "device result waits (" + code + ")");
            }
        } catch (Throwable t) {
            ReportJob.schedule(c);
            Log.i(TAG, "device result waits (offline)");
        }
    }

    /** True when a result is waiting to go (the job keeps retrying while this holds). */
    static boolean waiting(Context c) { return switchedOn() && sessionFile(c).isFile(); }

    /** What would be sent, phone details included: shown by "What gets shared". */
    static JsonObject payload(Context c, JsonObject session) {
        JsonObject o = new JsonObject();
        o.addProperty("installId", ReportSender.installId());
        o.addProperty("appVersion", BuildConfig.VERSION_NAME.replace("-mobile", "") + " (" + BuildConfig.VERSION_CODE + ")");
        if (session.has("modVersion")) o.add("modVersion", session.get("modVersion"));
        if (session.has("gameVersion")) o.add("gameVersion", session.get("gameVersion"));
        // Beta players' results are the ones that confirm a new game build (rimverse-bot's betaClean).
        if (AppUpdate.beta()) o.addProperty("channel", "beta");
        o.addProperty("device", cap(android.os.Build.MANUFACTURER) + " " + android.os.Build.MODEL);
        o.addProperty("chip", chip());
        String gpu = gpu();
        if (gpu != null) o.addProperty("gpu", gpu);
        int ram = ramGb(c);
        if (ram > 0) o.addProperty("ramGb", ram);
        try {
            o.addProperty("android", Integer.parseInt(android.os.Build.VERSION.RELEASE.split("\\.")[0]));
        } catch (Exception e) {
            o.addProperty("android", android.os.Build.VERSION.RELEASE);
        }
        for (String k : new String[] { "fpsAvg", "fps1Low", "sessionMin", "colonists", "mapSize", "modsCount", "dlc" })
            if (session.has(k)) o.add(k, session.get(k));
        // X8 phone classes: the raw chip id, the class it got and the preset and hitches it ran with,
        // for the weekly ranking that tunes phone-classes.json (contract: discord/data-api.md).
        String soc = android.os.Build.SOC_MODEL;
        if (soc != null && !soc.isEmpty()) o.addProperty("soc", soc);
        try { o.addProperty("deviceClass", DeviceClass.name(DeviceClass.get(c)).toUpperCase(java.util.Locale.ROOT)); }
        catch (Throwable ignored) { }
        for (String k : new String[] { "preset", "stuttersPerMin" })
            if (session.has(k)) o.add(k, session.get(k));
        return o;
    }

    private static JsonObject readSession(Context c) {
        File f = sessionFile(c);
        if (!f.isFile()) return null;
        try {
            return JsonParser.parseString(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Throwable t) {
            f.delete();
            return null;
        }
    }

    private static int post(JsonObject body) throws java.io.IOException {
        byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection h = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        try {
            h.setConnectTimeout(15_000);
            h.setReadTimeout(20_000);
            h.setDoOutput(true);
            h.setRequestMethod("POST");
            h.setRequestProperty("Content-Type", "application/json");
            h.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
            h.setFixedLengthStreamingMode(data.length);
            try (OutputStream out = h.getOutputStream()) { out.write(data); }
            return h.getResponseCode();
        } finally {
            h.disconnect();
        }
    }

    // ---- Phone details ----

    /** Marketing names for the common Snapdragon parts; anything else as Android reports it. */
    private static final String[][] CHIPS = {
            { "SM8850", "Snapdragon 8 Elite Gen 5" }, { "SM8750", "Snapdragon 8 Elite" },
            { "SM8650", "Snapdragon 8 Gen 3" }, { "SM8635", "Snapdragon 8s Gen 3" },
            { "SM8550", "Snapdragon 8 Gen 2" }, { "SM8475", "Snapdragon 8+ Gen 1" },
            { "SM8450", "Snapdragon 8 Gen 1" }, { "SM8350", "Snapdragon 888" },
            { "SM8250", "Snapdragon 865" }, { "SM8150", "Snapdragon 855" },
            { "SM7675", "Snapdragon 7+ Gen 3" }, { "SM7550", "Snapdragon 7 Gen 3" },
    };

    static String chip() {
        String model = null, maker = null;
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            model = android.os.Build.SOC_MODEL;
            maker = android.os.Build.SOC_MANUFACTURER;
        }
        if (model == null || model.isEmpty() || "unknown".equalsIgnoreCase(model)) return android.os.Build.HARDWARE;
        for (String[] k : CHIPS) if (model.toUpperCase(java.util.Locale.ROOT).startsWith(k[0])) return k[1];
        return (maker == null || "unknown".equalsIgnoreCase(maker) ? "" : maker + " ") + model;
    }

    static String gpu() {
        try {
            com.rimdroid.GpuInfo g = com.rimdroid.GpuInfo.query();
            return g != null && g.renderer != null ? g.renderer : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Memory as sold (12 for a phone that reports 11.2 GB): the next common size up. */
    static int ramGb(Context c) {
        try {
            android.app.ActivityManager am = c.getSystemService(android.app.ActivityManager.class);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            double gb = mi.totalMem / 1e9;
            for (int s : new int[] { 2, 3, 4, 6, 8, 10, 12, 16, 18, 24, 32 }) if (gb <= s) return s;
            return (int) Math.ceil(gb);
        } catch (Throwable t) {
            return -1;
        }
    }

    private static String cap(String s) {
        return s == null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
