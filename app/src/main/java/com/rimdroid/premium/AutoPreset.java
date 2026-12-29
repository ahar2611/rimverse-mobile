package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.JsonObject;
import com.rimdroid.LauncherPreferences;

/**
 * The preset for this phone, corrected by how its own games ran. It starts at what the phone list says
 * ({@link PerfPreset#autoDefault}: Balanced on a flagship, Battery on the rest). The list knows a chip's
 * benchmark score, not this phone's cooling, mods or colony, so after each game:
 * <ul>
 * <li>Battery held its 30 fps with little work per frame: Home suggests Balanced ({@link #offerDue}), and
 *     only a yes moves the phone up (Dec 26, Lanney: "maybe suggests to?"). Phones with 4 GB are never asked.</li>
 * <li>That one stayed under 50 fps, ran hot for a third of the time, or crashed: back to Battery, and no
 *     new suggestion for 30 days.</li>
 * <li>Balanced ran slow on a flagship: Battery, without asking.</li>
 * </ul>
 * A game the player made harder to draw ({@link Sharpness}) can't take a phone down, only a crash can. One that
 * Automatic drew finer on a strong phone gives up that first ({@link #tooFine}), also when the player picked the preset.
 * Only while the player never picked a preset: the first tap in Settings ends it for good. Nothing leaves
 * the phone. Off: "autopreset" in the phone list's "tricks" ({@link Tricks}).
 */
final class AutoPreset {
    private static final String TAG = "RimDroid/AutoPreset";
    private static final String KEY_STEP = "pd_perf_auto_step", KEY_BACK = "pd_perf_auto_back",
            KEY_OFFER = "pd_perf_auto_offer", KEY_NO = "pd_perf_auto_declined", KEY_COARSER = "pd_sharp_auto_back";

    /** Against the phone list: a preset lower, as the list says, a preset higher. */
    static final int DOWN = -1, LIST = 0, UP = 1;

    /** Minutes at the preset's own rate before a game says that a phone can do more, or that it can't keep up. */
    static final int ENOUGH = 5, SOON = 2;
    static final long WAIT_MS = 30L * 24 * 3600_000;
    /** Closed this often without a yes, the suggestion never comes again. */
    static final int ENOUGH_NO = 2;
    /** 30 fps held. The average alone: an autosave is a second or two without a frame on any phone. */
    static final double HELD = 29;
    /** What a frame may take, on the fastest core at its highest clock: half of 60 fps' 16.7 ms, as no phone keeps those clocks. */
    static final double WORK_MS = 8;
    /** Below this Balanced isn't worth its battery. */
    static final double BALANCED_MIN = 50;
    static final int HOT_PERCENT = 33;

    private static volatile Boolean off;

    private AutoPreset() {}

    /** How a game ran. -1 = not known. */
    static final class Game {
        String preset;              // what it ran on
        double fps = -1, low = -1;  // at the preset's own rate
        int minutes;                // at the preset's own rate
        int played;                 // and with the ones it eased off in
        double workMs = -1;         // Session.work
        int hotPercent;
        boolean crashed;
        boolean bigger;             // drawn at a bigger size than Automatic's: the player's own Sharpness
        boolean finer;              // drawn at the finer size Automatic takes on a strong phone

        static Game of(JsonObject s) {
            Game g = new Game();
            g.preset = s.has("preset") ? s.get("preset").getAsString() : "";
            g.fps = number(s, "fpsAvg");
            g.low = number(s, "fps1Low");
            g.minutes = (int) Math.max(0, number(s, "ownMin"));
            g.played = (int) Math.max(0, number(s, "playedMin"));
            g.workMs = number(s, "workMs");
            g.hotPercent = (int) Math.max(0, number(s, "hotPercent"));
            g.crashed = s.has("crashed") && s.get("crashed").getAsBoolean();
            return g;
        }

        private static double number(JsonObject s, String k) { return s.has(k) ? s.get(k).getAsDouble() : -1; }
    }

    /** The preset for a phone the list calls {@code high} (or not), after a step. */
    static String preset(boolean high, int step) {
        return step == UP || step == LIST && high ? PerfPreset.BALANCED : PerfPreset.BATTERY;
    }

    /** The step after a game: down by itself, never up ({@link #easy}). */
    static int next(boolean high, int step, Game g) {
        boolean balanced = PerfPreset.BALANCED.equals(preset(high, step));
        int battery = high ? DOWN : LIST;
        // Whatever the crash was: a phone that was moved up goes back to what it had.
        if (g.crashed) return step == UP ? battery : step;
        // The player asked for a sharper picture: slow or hot says nothing about the preset then.
        if (g.bigger) return step;
        // Before the next line: one that was hot from the start hardly ran on Balanced at all.
        if (step == UP && g.played >= ENOUGH && g.hotPercent >= HOT_PERCENT) return battery;
        // Eased off nearly all the time, Battery ran instead: nothing learned about the preset.
        if (!balanced || g.fps < 0 || !PerfPreset.BALANCED.equalsIgnoreCase(g.preset)) return step;
        if (step == UP) return g.minutes >= SOON && g.fps < BALANCED_MIN ? battery : step;
        return g.minutes >= ENOUGH && DeviceResults.ranSlow((int) Math.round(g.fps), (int) Math.round(g.low)) ? battery : step;
    }

    /**
     * Whether a game says that Automatic's finer picture is too much here. Then only that goes, for 30 days, and
     * the preset stays: from Balanced to Battery is half the frames, for a picture nobody asked for.
     */
    static boolean tooFine(Game g) {
        if (!g.finer || g.crashed) return false;
        if (g.played >= ENOUGH && g.hotPercent >= HOT_PERCENT) return true;
        return g.minutes >= ENOUGH && g.fps >= 0 && g.fps < BALANCED_MIN && !PerfPreset.BATTERY.equalsIgnoreCase(g.preset);
    }

    static boolean coarser(long since, long now) { return since > 0 && now >= since && now - since < WAIT_MS; }

    /** Automatic stays at the size of other phones for now: a game here was slow or hot with the finer one. */
    static boolean coarser(Context c) {
        return coarser(prefs().getLong(KEY_COARSER, 0), System.currentTimeMillis()) && !off(c);
    }

    /**
     * Whether a game on Battery says that Balanced would run well here.
     * {@code askedAt}: when Balanced was last given up or turned down (0 = never).
     */
    static boolean easy(boolean high, int ramGb, int step, long askedAt, long now, Game g) {
        if (!PerfPreset.BATTERY.equals(preset(high, step)) || !PerfPreset.BATTERY.equalsIgnoreCase(g.preset)) return false;
        if (g.crashed || ramGb <= 4 || askedAt > 0 && now >= askedAt && now - askedAt < WAIT_MS) return false;
        return g.minutes >= ENOUGH && g.fps >= HELD
                && g.workMs >= 0 && g.workMs <= WORK_MS && g.hotPercent == 0;
    }

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    private static boolean off(Context c) {
        Boolean o = off;
        if (o == null) off = o = Tricks.isOff(c, Tricks.AUTO_PRESET);
        return o;
    }

    private static int step(Context c) { return off(c) ? LIST : prefs().getInt(KEY_STEP, LIST); }

    static String preset(Context c) { return preset(DeviceClass.get(c) == DeviceClass.HIGH, step(c)); }

    /** For the log and reports: why the preset isn't the phone list's. */
    static String note(Context c) {
        int s = step(c);
        return s == UP ? ", moved up" : s == DOWN ? ", moved down" : "";
    }

    /** Whether Home suggests Balanced now: the last game on Battery was easy, and the phone still picks the preset. */
    static boolean offerDue(Context c) {
        SharedPreferences p = prefs();
        return p.getBoolean(KEY_OFFER, false) && p.getInt(KEY_NO, 0) < ENOUGH_NO
                && PerfPreset.autoPicked() && PerfPreset.systemPreset(c) == null && PerfPreset.fpsOverride() < 0 && !off(c);
    }

    /** The suggestion was closed: quiet for 30 days. A swipe or Back is a "Not now" too. */
    static void offerClosed(boolean taken) {
        SharedPreferences p = prefs();
        p.edit().remove(KEY_OFFER).putLong(KEY_BACK, System.currentTimeMillis())
                .putInt(KEY_NO, taken ? 0 : p.getInt(KEY_NO, 0) + 1).apply();
    }

    /** The player said yes. Still the phone's own pick, so a game that doesn't keep up takes it back. */
    static void offerTaken(Context c) {
        prefs().edit().putInt(KEY_STEP, DeviceClass.get(c) == DeviceClass.HIGH ? LIST : UP).apply();
    }

    /** After a game no earlier call has seen, with "crashed" in its record. Launcher side, before the "Running slow?" tip. */
    static void afterGame(Context c, JsonObject s) {
        try {
            // Developer mode's own frame-rate cap: not the preset's game.
            if (PerfPreset.fpsOverride() >= 0 || off(c)) return;
            Game g = Game.of(s);
            g.bigger = CrashWatch.ranBigger();
            g.finer = CrashWatch.ranFiner();
            if (tooFine(g)) {
                Log.i(TAG, "after " + g.minutes + " min on " + g.preset + ": " + g.fps + " fps, hot " + g.hotPercent
                        + "% -> Automatic draws at " + Sharpness.MOST + "% for 30 days, the preset stays");
                prefs().edit().putLong(KEY_COARSER, System.currentTimeMillis()).apply();
                return;
            }
            if (!PerfPreset.autoPicked()) return;
            if (!s.has("presetSource") || !"auto".equals(s.get("presetSource").getAsString())) return;
            boolean high = DeviceClass.get(c) == DeviceClass.HIGH;
            SharedPreferences p = prefs();
            int step = p.getInt(KEY_STEP, LIST);
            long now = System.currentTimeMillis();
            int next = next(high, step, g);
            boolean offer = easy(high, DeviceResults.ramGb(c), step, p.getLong(KEY_BACK, 0), now, g);
            Log.i(TAG, "after " + g.minutes + " min on " + g.preset + ": " + g.fps + " fps, slowest " + g.low + ", "
                    + g.workMs + " ms a frame, hot " + g.hotPercent + "%" + (g.crashed ? ", crashed" : "") + (g.bigger ? ", drawn bigger" : "")
                    + " -> " + preset(high, next) + (next == step ? " (as before)" : "")
                    + (offer ? ", could run Balanced" : ""));
            SharedPreferences.Editor e = p.edit();
            // A short game after an easy one says nothing new.
            if (offer || g.crashed || g.minutes >= ENOUGH) e.putBoolean(KEY_OFFER, offer);
            if (next != step) e.putInt(KEY_STEP, next).putLong(KEY_BACK, now);
            e.apply();
        } catch (RuntimeException e) {
            Log.w(TAG, "not judged: " + e);
        }
    }
}
