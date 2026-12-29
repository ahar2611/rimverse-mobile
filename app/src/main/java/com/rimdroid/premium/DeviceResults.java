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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Real-device results (D2): how smoothly the game ran on this phone. Stable installs share only
 * when the player says yes (asked after every 3 games of 5+ minutes until the player says Share or
 * turns it off in Settings); beta installs share by default. The game process keeps a small
 * record of the session in files/device-results/session.json (frame rate, time played, colony
 * size); once the game has closed, the launcher adds the phone's details, whether the game
 * crashed and the player's "How did it run?" answer, and sends it to /api/devices: every game with 30 s+ in a
 * colony, every crash, even one in the menus (Dec 20), and every one with a screen that could not be drawn
 * ({@link UiFault}), at most 8 a day. Offline, only the latest result waits.
 */
public final class DeviceResults {
    private static final String TAG = "RimDroid/Devices";
    static final String ENDPOINT = "https://rimverse-bot.vercel.app/api/devices";
    private static final String KEY_ON = "pd_share_device_results";
    private static final String KEY_ASKED = "pd_device_results_asked";
    private static final String KEY_SESSIONS = "pd_device_results_sessions";
    private static final String KEY_LAST_SEEN = "pd_device_results_last_session";
    private static final String KEY_LAST_SENT = "pd_device_results_last_sent";
    /** Every game sends its summary now (Dec 19, Lanney: "We need data"), with a short gap and a daily cap. */
    private static final long MIN_GAP = 30L * 60_000;
    private static final int MAX_PER_DAY = 8;
    private static final String KEY_SENT_DAY = "pd_device_results_sent_day";   // "day,count"
    private static final String KEY_RATING_AT = "pd_device_results_rating_at";
    private static final String KEY_RATING_SKIPS = "pd_device_results_rating_skips";
    /** "How did it run?" at most once in this long, and never after 3 closes in a row without a face. */
    private static final long RATING_GAP = 20L * 3600_000;
    private static final int MIN_MINUTES = 5;
    /** D17: "What made you stop?" was shown (once per phone, ever), and whether a 5+ minute game was ever counted. */
    private static final String KEY_STOP_ASKED = "pd_why_left_asked";
    private static final String KEY_HAD_LONG = "pd_device_results_had_long";
    private static final int STOP_MINUTES = 3;
    /** Games of 5+ minutes before each ask (Lanney, Dec 13: every 3 games). */
    private static final int ASK_AFTER = 3;

    private DeviceResults() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** On by default for beta installs (Dec 19, Lanney; the beta welcome says so, with a one-tap off). */
    static boolean switchedOn() { return prefs().getBoolean(KEY_ON, AppUpdate.beta() && !TestApp.ON); }

    static void setSwitchedOn(boolean on) {
        prefs().edit().putBoolean(KEY_ON, on).putBoolean(KEY_ASKED, true).apply();
        // Every place that turns it on says that Workshop mods, loading times and setup steps are part of it.
        if (on) PlayedMods.setTold(); else SetupReport.drop();
    }

    /** Whether the player has answered (Share, No thanks, or the Settings switch). */
    static boolean answered() { return TestApp.ON || prefs().getBoolean(KEY_ASKED, false); }

    private static final String KEY_BETA_WELCOME = "pd_beta_welcome_shown";

    /**
     * The beta welcome (Dec 19, Lanney): once on a beta install with a game ready, fresh installs and
     * updates from an earlier beta alike. It says results are shared (on by default for beta) with a
     * one-tap off. Someone who already switched sharing off in Settings keeps it off and isn't asked.
     */
    static boolean betaWelcomeDue() {
        return AppUpdate.beta() && !TestApp.ON && !prefs().getBoolean(KEY_BETA_WELCOME, false) && prefs().getBoolean(KEY_ON, true);
    }

    static void betaWelcomeShown() {
        prefs().edit().putBoolean(KEY_BETA_WELCOME, true).apply();
        PlayedMods.setTold();   // it names them, so no second sheet about it
    }

    /**
     * Whether a result may leave the phone. Sharing starts on in a beta, so nothing goes before the beta
     * welcome, which says so and has the one-tap off, was seen and closed. Until then the result waits:
     * an old one, from before an update, went out while the welcome was still on the screen (Dec 23).
     * The questions after a game, whose answers go to us, wait with it.
     */
    static boolean mayGo(boolean switchedOn, boolean welcomeDue) { return switchedOn && !welcomeDue; }

    private static boolean mayGo() { return mayGo(switchedOn(), betaWelcomeDue()); }

    /** The last game seen by {@link #afterGame}, to tell a later one from it. */
    static long lastSeen() { return prefs().getLong(KEY_LAST_SEEN, 0); }

    /** "Not now": the count starts again, so the question comes back after 3 more games. */
    static void askLater() { prefs().edit().putInt(KEY_SESSIONS, 0).putBoolean(KEY_HAD_LONG, true).apply(); }

    private static File sessionFile(Context c) { return new File(new File(c.getFilesDir(), "device-results"), "session.json"); }

    // ---- Game side (the :clr process) ----

    /** Frame-rate record of one game session. Fed once a second by ClrActivity while in a colony. */
    public static final class Session {
        private final long id = System.currentTimeMillis();
        private final Rate own = new Rate(), eased = new Rate();
        private int seconds;   // all of them, the paused ones too
        private long lastFrames = -1, lastMs, lastDrawn;
        private long stutters, lastStutters = -1;

        /**
         * What the game ran at in the last second: the preset's own frame rate, Battery's because it eased
         * off (battery low, phone hot), or the screen's slowest because it was paused. Only the first says how
         * the phone copes with the preset: a Balanced player who pauses half the time would look like 45 fps.
         */
        public static final int OWN = 0, EASED = 1, PAUSED = 2;

        /** The seconds of one kind, by frame rate. */
        private static final class Rate {
            final int[] perSecond = new int[301];   // seconds spent at each frame rate (0..300)
            int seconds;
            long frames;

            void add(int fps, long drawn) {
                perSecond[Math.max(0, Math.min(300, fps))]++;
                seconds++;
                frames += drawn;
            }

            /** The frame rate the slowest share {@code p} of seconds stayed under (1% low). */
            double percentile(double p) {
                int target = (int) Math.floor(seconds * p);
                int seen = 0;
                for (int fps = 0; fps < perSecond.length; fps++) {
                    seen += perSecond[fps];
                    if (seen > target) return fps;
                }
                return 0;
            }
        }

        void count(int fps, long drawn, int ranAt) {
            seconds++;
            if (ranAt != PAUSED) (ranAt == EASED ? eased : own).add(fps, drawn);
        }

        /**
         * The game's frame rate, from the seconds at the preset's own rate. Were there under 30 of them, from
         * those it eased off in, and then Battery is what ran. Neither (paused nearly all the time): none.
         */
        void rates(JsonObject o, String preset) {
            Rate r = own.seconds >= 30 ? own : eased.seconds >= 30 ? eased : null;
            if (r != null) {
                o.addProperty("fpsAvg", Math.round(r.frames * 10.0 / r.seconds) / 10.0);
                o.addProperty("fps1Low", r.percentile(0.01));
            }
            o.addProperty("preset", cap(r == eased ? PerfPreset.BATTERY : preset));
        }

        /**
         * Call about once a second with the engine's frame count and its count of frames that took
         * over 100 ms (-1 when unknown); {@code inColony} false skips the menus. {@code ranAt} is
         * {@link #OWN}, {@link #EASED} or {@link #PAUSED}.
         */
        public boolean tick(long frameCount, long stutterCount, boolean inColony, int ranAt) {
            long now = android.os.SystemClock.elapsedRealtime();
            boolean counted = false;
            if (frameCount >= 0 && lastFrames >= 0 && inColony) {
                double dt = (now - lastMs) / 1000.0;
                if (dt > 0.5 && dt < 3) {
                    long d = frameCount - lastFrames;
                    count((int) Math.max(0, Math.min(300, Math.round(d / dt))), d, ranAt);
                    drawn(d);
                    if (stutterCount >= 0 && lastStutters >= 0) stutters += Math.max(0, stutterCount - lastStutters);
                    counted = true;
                }
            }
            lastFrames = frameCount;
            lastStutters = stutterCount;
            lastMs = now;
            return counted;
        }

        // What a frame takes, for AutoPreset: the seconds at the preset's own rate by half milliseconds.
        private final int[] byWork = new int[80];
        private int workSeconds, hotSeconds;

        /**
         * Call right after {@link #tick} with its answer. {@code ns}: what the busier of the game's and the
         * drawing thread did since the last call, as time on the fastest core at its highest clock (-1 not known);
         * a capped game runs at low clocks, where the plain time says nothing about what the phone could do.
         * {@code hot}: eased off for heat now.
         */
        public void work(long ns, boolean counted, int ranAt, boolean hot) {
            if (!counted || ranAt == PAUSED) return;
            if (hot) hotSeconds++;
            if (ns < 0 || lastDrawn <= 0 || ranAt != OWN) return;
            byWork[(int) Math.min(byWork.length - 1, ns / lastDrawn / 500_000)]++;
            workSeconds++;
        }

        void drawn(long frames) { lastDrawn = frames; }

        /** For this phone only, never sent: minutes at the preset's own rate, what a frame took in 9 of 10 of its seconds, time spent hot. */
        void forAutoPreset(JsonObject o) {
            o.addProperty("ownMin", own.seconds / 60);
            int played = own.seconds + eased.seconds;
            o.addProperty("playedMin", played / 60);
            if (played > 0) o.addProperty("hotPercent", hotSeconds * 100 / played);
            if (workSeconds < 30) return;
            int seen = 0, i = 0;
            while (i < byWork.length - 1 && (seen += byWork[i]) < workSeconds * 0.9) i++;
            o.addProperty("workMs", (i + 1) / 2.0);
        }

        // X9 stutters by screen: per screen tag the mod names (map, world, trade, window:<class>, ...),
        // the stutters that began there and the time spent there (ns), in the same seconds tick() counts.
        private final Map<String, long[]> screens = new java.util.HashMap<>();
        private String screen;               // the tag now; null before the first (or with an older mod)
        private long screensLastNs = -1, stutterSeen = -1;

        /**
         * Call right after {@link #tick} with its answer. {@code tagNs}/{@code tags}: the screens the mod
         * named since the last call and when (System.nanoTime's clock), oldest first; {@code starts}: when
         * each of the last stutters began (stutter i at i % length) and {@code stutterTotal} their count.
         */
        public void screens(long nowNs, long[] tagNs, String[] tags, long stutterTotal, long[] starts, boolean counted) {
            synchronized (screens) {
                long from = screensLastNs;
                if (counted && from >= 0 && nowNs > from) {
                    String cur = screen;
                    long t = from;
                    for (int i = 0; i < tags.length; i++) {
                        long at = Math.max(t, Math.min(nowNs, tagNs[i]));
                        if (cur != null && at > t) addScreen(cur, 0, at - t);
                        cur = tags[i];
                        t = at;
                    }
                    if (cur != null && nowNs > t) addScreen(cur, 0, nowNs - t);
                    // Each stutter counts against the screen that was up when its slow frame began.
                    long first = stutterSeen < 0 ? stutterTotal : Math.max(stutterSeen, stutterTotal - starts.length);
                    for (long i = first; i < stutterTotal; i++) {
                        long began = starts[(int) (i % starts.length)];
                        String at = screen;
                        for (int j = 0; j < tags.length && tagNs[j] <= began; j++) at = tags[j];
                        if (at != null) addScreen(at, 1, 0);
                    }
                }
                if (tags.length > 0) screen = tags[tags.length - 1];
                screensLastNs = nowNs;
                stutterSeen = stutterTotal;
            }
        }

        private void addScreen(String tag, long stutters, long ns) {
            long[] v = screens.get(tag);
            if (v == null) screens.put(tag, v = new long[2]);
            v[0] += stutters;
            v[1] += ns;
        }

        /** The 6 screens with the most stutters (then the most time): screen, stutters, min. Null with no tags. */
        private JsonArray topScreens() {
            List<Map.Entry<String, long[]>> l;
            synchronized (screens) {
                if (screens.isEmpty()) return null;
                l = new ArrayList<>();
                for (Map.Entry<String, long[]> e : screens.entrySet())
                    l.add(new java.util.AbstractMap.SimpleEntry<>(e.getKey(), e.getValue().clone()));
            }
            l.sort((a, b) -> a.getValue()[0] != b.getValue()[0] ? Long.compare(b.getValue()[0], a.getValue()[0])
                    : Long.compare(b.getValue()[1], a.getValue()[1]));
            JsonArray arr = new JsonArray();
            for (int i = 0; i < l.size() && i < 6; i++) {
                JsonObject e = new JsonObject();
                e.addProperty("screen", l.get(i).getKey());
                e.addProperty("stutters", l.get(i).getValue()[0]);
                e.addProperty("min", Math.round(l.get(i).getValue()[1] / 6e9) / 10.0);
                arr.add(e);
            }
            return arr;
        }

        // How long the start took, in seconds: Play to the main menu, and into the first colony (from Play
        // when it went straight there, else from its loading screen). 0 = not known. Sent only when the
        // player shares loading times (SetupReport).
        private volatile int menuSec, colonySec;

        public void loadTimes(int menuSec, int colonySec) { this.menuSec = menuSec; this.colonySec = colonySec; }

        // X10: this game's turn of a speedup on trial, and how many frames were shown on time.
        private volatile SpeedupTrial.Turn turn;
        private int can;
        private long paced, onBeat;
        private final long[] paceLast = new long[2];

        public void trial(SpeedupTrial.Turn turn) { this.turn = turn; }

        /** Each second: whether the phone can time frames (1, -1, 0 not known) and the two counts so far. */
        public void pacing(long can, long frames, long beats, boolean counted) {
            if (can != 0) this.can = (int) can;
            if (counted) {
                paced += Math.max(0, frames - paceLast[0]);
                onBeat += Math.max(0, beats - paceLast[1]);
            }
            paceLast[0] = frames;
            paceLast[1] = beats;
        }

        /** Stop counting the gap while the game is away (a pause is not slow frames). */
        public void pause() {
            lastFrames = -1;
            lastStutters = -1;
            synchronized (screens) { screensLastNs = -1; stutterSeen = -1; }
        }

        // The warmest the battery got in a colony, in tenths of a degree. 0 = not known.
        private int batteryMax;

        /** Each second: the battery's temperature as Android gives it, in tenths of a degree. */
        public void battery(int tenths, boolean counted) {
            if (counted && tenths < 1000) batteryMax = Math.max(batteryMax, tenths);   // 100 C: not a temperature
        }

        /** What the player holds and how big the colony is: {@code colony} in the order of ClrActivity.colonyInfo. */
        void colony(JsonObject o, int[] colony, String input) {
            String[] names = { "colonists", "mapSize", "colonyDay", "animals", "items", "saveKb", "stepUs" };
            for (int i = 0; i < names.length && i < colony.length; i++) {
                boolean noneIsAnAnswer = i == 3 || i == 4;   // a colony without animals, but none without a day
                if (colony[i] > 0 || noneIsAnAnswer && colony[i] == 0) o.addProperty(names[i], colony[i]);
            }
            if (batteryMax > 0) o.addProperty("batteryMaxC", Math.round(batteryMax / 10f));
            if (input != null) o.addProperty("input", input);
        }

        /**
         * Writes the record so far (overwriting the last one). Call off the UI thread.
         * {@code colony}: what the mod said about it (ClrActivity.colonyInfo), -1 for what it has not.
         * {@code input}: what the game was mostly played with ({@link PlayedWith}), or null.
         */
        public void save(Context c, GameInstance gi, int[] colony, String input) {
            if (seconds < 30) return;
            JsonObject o = new JsonObject();
            o.addProperty("session", id);
            o.addProperty("appVersion", appVersion());
            // X8: with the preset that ran, so the weekly phone ranking compares like with like.
            try {
                rates(o, PerfPreset.effective(c));
                o.addProperty("presetSource", PerfPreset.source(c));
                forAutoPreset(o);
                if (o.has("workMs")) Log.i(TAG, "a frame takes up to " + o.get("workMs") + " ms of the fastest core (9 of 10 seconds), hot "
                        + o.get("hotPercent") + "%, " + own.seconds + " s");
            } catch (Throwable ignored) { }
            // Frames of over 100 ms per minute: the hitches a per-second frame rate averages away.
            o.addProperty("stuttersPerMin", Math.round(stutters * 600.0 / seconds) / 10.0);
            // X9: where they happened (screen tags from the mod; an older mod names none, so no field).
            JsonArray byScreen = topScreens();
            if (byScreen != null) o.add("stuttersByScreen", byScreen);
            o.addProperty("sessionMin", seconds / 60);
            SpeedupTrial.Turn tried = turn;
            if (tried != null) o.add("trial", SpeedupTrial.object(tried, can, paced, onBeat));
            if (menuSec > 0) o.addProperty("menuSec", menuSec);
            if (colonySec > 0) o.addProperty("colonySec", colonySec);
            colony(o, colony, input);
            if (gi != null) {
                try {
                    File dir = new File(gi.getGamePath());
                    Map<String, ModList.Mod> byId = ModList.byId(ModList.installed(dir));
                    int mods = 0;
                    JsonArray dlc = new JsonArray();
                    List<String> ran = CrashWatch.ranWith(gi);   // not what the player picked for the next start
                    for (String pid : ModList.loadedOrder(ran != null ? ran : ModList.activeOrder(dir), byId)) {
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
    }

    // ---- Launcher side ----

    /** What Home shows after a game ({@link #afterGame}). */
    static final int NOTHING = 0, ASK_SHARE = 1, ASK_RATING = 2, ASK_WHY_LEFT = 3;

    /**
     * After a game: counts the session, notes whether it ended in a crash (call
     * {@link CrashWatch#check} first), and sends it when the player shares results. Returns
     * ASK_SHARE when the one-time question should be shown now, ASK_RATING when "How did it run?"
     * should be (answered or not: {@link #rated}), ASK_WHY_LEFT after a very short first game
     * ({@link #whyLeftDue}). Call off the UI thread.
     */
    static synchronized int afterGame(Context c, GameInstance gi) {
        if (InstanceShortcuts.isGameRunning(c)) return NOTHING;
        // L16: whether the phone limited us in the background, to learn if lifting that helps. Taken even
        // when there is no record to put it in, so a later game never gets it.
        String background = CrashWatch.takeBackground();
        // D15: taken even when there is no record to put it in, so a later game never gets it.
        JsonArray mods = PlayedMods.take();
        String fault = UiFault.take(c);
        String end = CrashWatch.lastEnd();
        boolean closed = end != null && !end.isEmpty();
        JsonObject s = readSession(c);
        SharedPreferences p = prefs();
        // No record, or one of an earlier game that hasn't gone yet (no network, not shared): the game
        // that just ended wrote none. If it crashed or left a screen black, that is the newer thing to tell.
        boolean onlyFault = false;
        if ((closed || fault != null) && (s == null || idOf(s) == p.getLong(KEY_LAST_SEEN, 0))) {
            s = withoutColony(c, gi);
            onlyFault = !closed;
        }
        if (s == null) return NOTHING;
        long id = idOf(s);
        int minutes = s.has("sessionMin") ? s.get("sessionMin").getAsInt() : 0;
        keepLastGame(s);
        boolean fresh = id != 0 && id != p.getLong(KEY_LAST_SEEN, 0);
        if (fresh) {
            whyLeft = false;   // an earlier game's question is over
            // Only real games count: a quick peek at the menu doesn't bring the question closer.
            p.edit().putLong(KEY_LAST_SEEN, id)
                    .putInt(KEY_SESSIONS, p.getInt(KEY_SESSIONS, 0) + (minutes >= MIN_MINUTES ? 1 : 0)).apply();
            if (background != null || mods != null || fault != null) {
                if (background != null) s.addProperty("background", background);
                if (mods != null) s.add(PlayedMods.FIELD, mods);
                if (fault != null) s.addProperty(UiFault.FIELD, fault);
                writeSession(c, s);
            }
            if (!onlyFault) {   // that one is no game that ran: it says nothing about speed, and it didn't crash
                if (mods != null && minutes > 0) LooksWrong.played(mods);
                SpeedupTrial.ended(s, minutes, closed);
                if (end != null) {
                    s.addProperty("crashed", closed);
                    if (closed) s.addProperty("exitReason", end.length() > 120 ? end.substring(0, 120) : end);
                    // Its memory each minute; after a crash also what was going on just before.
                    GameTrail.addTo(s, closed ? CrashWatch.trail(c) : GameTrail.read(GameTrail.file(c)), closed);
                    writeSession(c, s);
                }
                AutoPreset.afterGame(c, s);
            }
            if (end != null) CrashWatch.forgetEnd();
        }
        if (switchedOn()) {
            boolean crashed = crashed(s);
            flush(c);
            if (fresh && !crashed && minutes >= MIN_MINUTES && mayGo() && ratingDue()) {
                p.edit().putLong(KEY_RATING_AT, System.currentTimeMillis()).apply();
                return ASK_RATING;
            }
            boolean hadLong = p.getInt(KEY_SESSIONS, 0) > 0 || p.getLong(KEY_RATING_AT, 0) > 0 || p.getBoolean(KEY_HAD_LONG, false);
            if (!onlyFault && whyLeftDue(fresh, crashed, minutes, hadLong, p.getBoolean(KEY_STOP_ASKED, false))) {
                whyLeft = true;
                return ASK_WHY_LEFT;
            }
            return NOTHING;
        }
        return !p.getBoolean(KEY_ASKED, false) && p.getInt(KEY_SESSIONS, 0) >= ASK_AFTER ? ASK_SHARE : NOTHING;
    }

    /**
     * D17: the ones who leave early were never asked anything ("How did it run?" needs 5 minutes): 7 of the
     * first 13 phones on beta.4. So after a game of under 3 minutes in a colony that didn't crash, on a phone
     * that never had one of 5+ minutes, Home asks once why.
     */
    static boolean whyLeftDue(boolean fresh, boolean crashed, int minutes, boolean hadLongGame, boolean asked) {
        return fresh && !crashed && minutes < STOP_MINUTES && !hadLongGame && !asked;
    }

    /** The question is due, or open on a screen that a turn of the phone is just rebuilding. */
    private static volatile boolean whyLeft;

    /** Its answer goes to us, so it too waits until the beta welcome was closed ({@link #mayGo}). */
    static boolean whyLeft() { return whyLeft && mayGo(); }

    /** On the screen now: never again on this phone, answered or not. */
    static void whyLeftShown() { prefs().edit().putBoolean(KEY_STOP_ASKED, true).apply(); }

    static void whyLeftClosed() { whyLeft = false; }

    private static long idOf(JsonObject session) { return session.has("session") ? session.get("session").getAsLong() : 0; }

    /**
     * A game that crashed before 30 s in a colony (in the menus, while loading) leaves no session
     * record, so nothing was sent for it: beta.3 had almost no rows (Discord, Dec 20). Such a crash
     * gets a record of its own (crashed, why, 0 minutes, which build) and goes like any other. So does
     * a game with a black screen before its first colony, without "crashed": it was still open.
     */
    private static JsonObject withoutColony(Context c, GameInstance gi) {
        JsonObject o = new JsonObject();
        o.addProperty("session", System.currentTimeMillis());
        o.addProperty("appVersion", CrashWatch.ranIn());
        o.addProperty("sessionMin", 0);
        try {
            o.addProperty("preset", cap(PerfPreset.effective(c)));
            o.addProperty("presetSource", PerfPreset.source(c));
        } catch (Throwable ignored) { }
        if (gi != null) {
            try {
                String mv = ReportSender.modVersion(gi);
                if (mv != null) o.addProperty("modVersion", mv);
                String gv = com.rimdroid.GameBuilds.installedVersion(new File(gi.getGamePath()));
                if (gv != null) o.addProperty("gameVersion", gv);
            } catch (Throwable ignored) { }
        }
        File dir = sessionFile(c).getParentFile();
        if (dir != null) //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        writeSession(c, o);   // afterGame adds what happened and forgets the end
        return o;
    }

    private static boolean ratingDue() {
        SharedPreferences p = prefs();
        return p.getInt(KEY_RATING_SKIPS, 0) < 3
                && System.currentTimeMillis() - p.getLong(KEY_RATING_AT, 0) >= RATING_GAP;
    }

    /** "How did it run?" got a face (true) or was closed without one: 3 closes in a row end the asking. */
    static void rated(boolean answered) {
        SharedPreferences p = prefs();
        p.edit().putInt(KEY_RATING_SKIPS, answered ? 0 : p.getInt(KEY_RATING_SKIPS, 0) + 1).apply();
    }

    /** What a report says of the last game. Reports can be public: nothing of {@link #COLONY} and no {@link UiFault} goes in here. */
    static final String[] IN_REPORTS = { "fpsAvg", "fps1Low", "stuttersPerMin", "stuttersByScreen", "preset", "presetSource", "trial" };

    /** D20, D21: why a colony gets slower, and what the game is played with. Only in a game's own result. */
    static final String[] COLONY = { "colonyDay", "animals", "items", "saveKb", "stepUs", "batteryMaxC", "input" };

    /**
     * The last colony session, as the report API's "session" object (Send to devs, crash, rating).
     * {@code now} adds the phone's heat and battery at this moment.
     */
    static JsonObject sessionObject(Context c, boolean now) {
        JsonObject o = new JsonObject();
        String last = prefs().getString(KEY_LAST_SESSION, null);
        if (last != null) {
            try {
                JsonObject s = JsonParser.parseString(last).getAsJsonObject();
                if (s.has("sessionMin")) o.add("minutes", s.get("sessionMin"));
                for (String k : IN_REPORTS) if (s.has(k)) o.add(k, s.get(k));
            } catch (Throwable ignored) { }
        }
        if (!o.has("preset")) o.addProperty("preset", PerfPreset.effective(c));   // the one that ran, else now
        // Auto (the phone's class), player or system (Android's game mode); a record from before
        // beta.4 has none, so it's who chose the preset now.
        if (!o.has("presetSource")) o.addProperty("presetSource", PerfPreset.source(c));
        o.addProperty("deviceClass", DeviceClass.name(DeviceClass.get(c)).toUpperCase(java.util.Locale.ROOT));
        if (android.os.Build.VERSION.SDK_INT >= 31 && !"unknown".equalsIgnoreCase(android.os.Build.SOC_MODEL))
            o.addProperty("soc", android.os.Build.SOC_MODEL);
        if (now) {
            try {
                android.os.PowerManager pm = c.getSystemService(android.os.PowerManager.class);
                String[] heat = { "none", "light", "moderate", "severe", "critical", "emergency", "shutdown" };
                int t = pm.getCurrentThermalStatus();
                if (t >= 0 && t < heat.length) o.addProperty("thermal", heat[t]);
            } catch (Throwable ignored) { }
            try {
                android.os.BatteryManager bm = c.getSystemService(android.os.BatteryManager.class);
                int pct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (pct > 0) o.addProperty("batteryPct", pct);
            } catch (Throwable ignored) { }
        }
        return o;
    }

    private static final String KEY_LAST_SESSION = "pd_device_results_last_session_json";

    private static void writeSession(Context c, JsonObject s) {
        File f = sessionFile(c);
        try {
            File tmp = new File(f.getParentFile(), "session.tmp");
            Files.write(tmp.toPath(), s.toString().getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(f)) Log.w(TAG, "could not update the session record");
        } catch (Throwable t) {
            Log.w(TAG, "session record not updated", t);
        }
    }

    private static final String KEY_LAST_GAME = "pd_device_results_last_game";

    /** The last colony session's frame rate, kept for "Copy phone + FPS" (the record itself is sent and deleted). */
    private static void keepLastGame(JsonObject s) {
        boolean timed = s.has("fpsAvg");   // not when it was paused nearly all the time (Session.rates)
        if (!timed && (!s.has("sessionMin") || s.get("sessionMin").getAsInt() == 0)) return;
        StringBuilder sb = new StringBuilder("last game ");
        if (s.has("sessionMin")) sb.append(s.get("sessionMin").getAsInt()).append(" min: ");
        if (timed) sb.append(Math.round(s.get("fpsAvg").getAsDouble())).append(" fps avg");
        else sb.append("mostly paused");
        if (s.has("fps1Low")) sb.append(", 1% low ").append(Math.round(s.get("fps1Low").getAsDouble()));
        if (s.has("stuttersPerMin")) sb.append(", ").append(s.get("stuttersPerMin").getAsDouble()).append(" stutters/min");
        String most = mostStutters(s);
        if (most != null) sb.append(", most stutters: ").append(most);
        if (s.has("colonists")) sb.append(", ").append(s.get("colonists").getAsInt()).append(" colonists");
        if (s.has("modsCount")) sb.append(", ").append(s.get("modsCount").getAsInt()).append(" mods");
        int low = s.has("fps1Low") ? (int) Math.round(s.get("fps1Low").getAsDouble()) : -1;
        prefs().edit().putString(KEY_LAST_GAME, sb.toString()).putString(KEY_LAST_SESSION, s.toString())
                .putString(KEY_LAST_FPS, !timed ? "" : (s.has("session") ? s.get("session").getAsLong() : 0) + ","
                        + Math.round(s.get("fpsAvg").getAsDouble()) + "," + low + ","
                        + (s.has("sessionMin") ? s.get("sessionMin").getAsInt() : 0) + ","
                        + (s.has("preset") ? s.get("preset").getAsString() : ""))
                .apply();
    }

    /**
     * X9: "World map (12/min)": the screen with the most stutters per minute among those the player
     * spent 30 s or more on, or null. "loading" is left out: loads and autosaves always hitch, and
     * there the rate says nothing about a screen (check-1220x9: 6 in 0.1 min = 60/min).
     */
    static String mostStutters(JsonObject s) {
        try {
            if (!s.has("stuttersByScreen")) return null;
            JsonArray a = s.getAsJsonArray("stuttersByScreen");
            String best = null;
            double bestRate = 0;
            for (int i = 0; i < a.size(); i++) {
                JsonObject r = a.get(i).getAsJsonObject();
                String screen = r.get("screen").getAsString();
                long n = r.get("stutters").getAsLong();
                double min = r.get("min").getAsDouble();
                if ("loading".equals(screen) || n < 1 || min < 0.5) continue;
                double rate = n / min;
                if (rate > bestRate) { bestRate = rate; best = screen; }
            }
            if (best == null) return null;
            String rate = bestRate >= 10 ? String.valueOf(Math.round(bestRate))
                    : String.valueOf(Math.round(bestRate * 10) / 10.0);
            return screenName(best) + " (" + rate + "/min)";
        } catch (Throwable t) {
            return null;
        }
    }

    /** A screen tag in words: map -> "Colony map", window:Dialog_Trade -> "Dialog_Trade window". */
    static String screenName(String tag) {
        switch (tag) {
            case "map": return "Colony map";
            case "world": return "World map";
            case "research": return "Research";
            case "trade": return "Trade";
            case "caravan": return "Caravan";
            case "menu": return "Main menu";
            case "newcolony": return "New colony";
            case "loading": return "Loading or saving";
            default:
                if (tag.startsWith("window:")) return tag.substring(7) + " window";
                if (tag.startsWith("mod:")) return "Mod window (" + tag.substring(4) + ")";
                return tag;
        }
    }

    private static final String KEY_LAST_FPS = "pd_last_game_fps";   // "session,avg,1% low,minutes,preset"
    private static final String KEY_SLOW_TIP_AT = "pd_slow_tip_at";
    private static final String KEY_SLOW_TIP_SESSION = "pd_slow_tip_session";
    private static final String KEY_SLOW_TIP_NO = "pd_slow_tip_declined";
    private static final long SLOW_TIP_GAP = 2L * 24 * 3600_000;

    /**
     * "Running slow? Try Battery mode" (Dec 19, Lanney): the last colony session of 3+ minutes ran
     * slow ({@link #ranSlow}), and neither that game nor the phone was on
     * Battery already (Battery's 30 fps cap averages just under 30, and more Battery won't help).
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
            if (f.length > 4 && PerfPreset.BATTERY.equalsIgnoreCase(f[4].trim())) return null;
            if (!ranSlow(avg, low)) return null;
            return new int[] { avg, low };
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Whether a game with this average and 1% low calls for Battery mode. A low near 0 is about a second
     * without a frame (an autosave, a load), which a fast phone has too: an S25 averaged 117 fps with a
     * low of 1 after one long save. So from 45 fps on only the average counts, and a low of 0 never does.
     */
    static boolean ranSlow(int avg, int low) {
        if (avg < 30) return true;
        return avg < 45 && low > 0 && low < 10;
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
    static synchronized void flush(Context c) {
        if (!mayGo() || InstanceShortcuts.isGameRunning(c)) return;
        File f = sessionFile(c);
        JsonObject s = readSession(c);
        if (s == null) return;
        SharedPreferences p = prefs();
        long last = p.getLong(KEY_LAST_SENT, 0);
        long now = System.currentTimeMillis();
        long day = now / 86_400_000L;
        String[] sd = p.getString(KEY_SENT_DAY, "").split(",");
        int today = sd.length == 2 && sd[0].equals(String.valueOf(day)) ? parse(sd[1]) : 0;
        // A crash or a black screen goes however short the game was: those are the ones we most need to hear about.
        // Dec 20: every game with a session record goes (that is 30 s+ in a colony); the server
        // filters short ones out of the frame-rate ranking but counts them for build health.
        boolean tooSoon = !urgent(s) && last > 0 && now - last < MIN_GAP && now > last;
        if (tooSoon || today >= MAX_PER_DAY) {
            f.delete();
            return;
        }
        JsonObject body = payload(c, s);
        try {
            int code = post(body);
            if (code >= 200 && code < 300) {
                p.edit().putLong(KEY_LAST_SENT, now).putString(KEY_SENT_DAY, day + "," + (today + 1)).apply();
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

    private static boolean crashed(JsonObject s) { return s.has("crashed") && s.get("crashed").getAsBoolean(); }

    /** Goes even right after another one: the game crashed, or a screen of it could not be drawn. */
    static boolean urgent(JsonObject s) { return crashed(s) || s.has(UiFault.FIELD); }

    private static int parse(String s) {
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    /** True when a result is waiting to go (the job keeps retrying while this holds). */
    static boolean waiting(Context c) { return mayGo() && sessionFile(c).isFile(); }

    /** This app, as results and reports name it: "0.4.0-beta.5 (405)". */
    static String appVersion() { return BuildConfig.VERSION_NAME.replace("-mobile", "") + " (" + BuildConfig.VERSION_CODE + ")"; }

    /**
     * The app version a game ran in. Its result can wait on the phone through an update (two games of beta 4
     * went out as beta 5's first ones), so the record names it. One from before it did, and from before the
     * last update, is of some earlier version nobody noted: null.
     */
    static String ranIn(JsonObject session, long updated, String now) {
        if (session.has("appVersion")) return session.get("appVersion").getAsString();
        return idOf(session) != 0 && idOf(session) < updated ? null : now;
    }

    /** When this version was installed, 0 if the phone doesn't say. */
    private static long updatedAt(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime;
        } catch (Exception e) {
            return 0;
        }
    }

    /** What is sent for a game, phone details included. The player reads about it on the privacy page. */
    static JsonObject payload(Context c, JsonObject session) {
        JsonObject o = new JsonObject();
        OurPhone.sign(c, o);
        String app = ranIn(session, updatedAt(c), appVersion());
        if (app != null) o.addProperty("appVersion", app);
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
        // Dec 19: every game's summary, so the server can tell games apart and count crashes.
        if (session.has("session")) o.add("session", session.get("session"));
        for (String k : new String[] { "crashed", "exitReason", UiFault.FIELD })
            if (session.has(k)) o.add(k, session.get(k));
        for (String k : new String[] { "fpsAvg", "fps1Low", "sessionMin", "colonists", "mapSize", "modsCount", "dlc", "background", "memory", "before" })
            if (session.has(k)) o.add(k, session.get(k));
        for (String k : COLONY) if (session.has(k)) o.add(k, session.get(k));
        PlayedMods.addTo(o, session, PlayedMods.told());
        // Loading times came later too, together with the setup steps ({@link SetupReport}).
        if (PlayedMods.told())
            for (String k : new String[] { "menuSec", "colonySec" }) if (session.has(k)) o.add(k, session.get(k));
        // X8 phone classes: the raw chip id, the class it got and the preset and hitches it ran with,
        // for the weekly ranking that tunes phone-classes.json (contract: discord/data-api.md).
        String soc = android.os.Build.SOC_MODEL;
        if (soc != null && !soc.isEmpty()) o.addProperty("soc", soc);
        try { o.addProperty("deviceClass", DeviceClass.name(DeviceClass.get(c)).toUpperCase(java.util.Locale.ROOT)); }
        catch (Throwable ignored) { }
        for (String k : new String[] { "preset", "presetSource", "stuttersPerMin", "stuttersByScreen", "trial" })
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
    public static int ramGb(Context c) {
        try {
            android.app.ActivityManager am = c.getSystemService(android.app.ActivityManager.class);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return soldGb(mi.totalMem);
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * The size as sold for the memory Android has. Counted in 1024s, like the chips: Android always has less than the
     * chips hold, but in thousands a 4 GB phone can come out as 4.1 and would pass for a 6 GB one.
     */
    static int soldGb(long total) {
        double gb = total / (double) (1L << 30);
        for (int s : new int[] { 2, 3, 4, 6, 8, 10, 12, 16, 18, 24, 32 }) if (gb <= s) return s;
        return (int) Math.ceil(gb);
    }

    private static String cap(String s) {
        return s == null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
