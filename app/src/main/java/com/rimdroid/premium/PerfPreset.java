package com.rimdroid.premium;

import android.content.SharedPreferences;

import com.rimdroid.LauncherPreferences;

/**
 * Performance presets (X4 + X2): one choice in Settings sets the frame rate, the screen's refresh
 * rate and the picture's sharpness together.
 * <ul>
 * <li>Battery: 30 fps, the screen at 60 Hz or less, a slightly softer picture.</li>
 * <li>Balanced (default): 60 fps at 60 Hz while playing; while the game is paused, the slowest
 *     rate the screen has.</li>
 * <li>Smooth: as fast as the screen goes (120 fps / 120 Hz on phones that have it).</li>
 * </ul>
 * "Ease off when low or hot" (X1 + X5, on by default) plays on Battery, live, while the battery is
 * under 15 % and not charging or while the phone runs hot (thermal MODERATE or worse), and goes back
 * when it charges or passes 20 %, or after 2 minutes back at NONE/LIGHT ({@link EaseOff}). Android's
 * game mode (B8: Game Booster, Game Dashboard) wins over the player's own preset while it isn't
 * Standard. Developer mode keeps a custom frame-rate cap that overrides everything.
 */
public final class PerfPreset {
    public static final String BATTERY = "battery", BALANCED = "balanced", SMOOTH = "smooth";
    private static final String KEY = "pd_perf_preset";
    private static final String KEY_LOW = "pd_perf_low_battery";
    private static final String KEY_OVERRIDE = "pd_fps_override";   // -1 none, 0 no cap, else fps
    public static final int LOW_PERCENT = 15;
    /** Back from easing off for the battery when it charges or rises above this. */
    public static final int RESUME_PERCENT = 20;
    /** Back from easing off for heat after this long at NONE or LIGHT. */
    static final long COOL_MS = 2 * 60 * 1000L;
    /** Why the game is easing off (the bridge's rd_clr_get_ease_off, bits 0-1). */
    public static final int EASE_NONE = 0, EASE_BATTERY = 1, EASE_HOT = 2;
    /** Battery's picture: this share of the usual render size (never below the device's floor). */
    static final float BATTERY_SCALE = 0.85f;

    private PerfPreset() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    public static String current() {
        String p = prefs().getString(KEY, null);
        if (p == null) return autoDefault();
        return BATTERY.equals(p) || SMOOTH.equals(p) ? p : BALANCED;
    }

    /** True while the player hasn't picked a preset: the phone's class picked it (autoDefault). */
    public static boolean autoPicked() { return !prefs().contains(KEY); }

    /**
     * The preset before the player picks one: Balanced on a flagship, Battery (30 fps, glass at rest,
     * a slightly softer picture) on everything else, where 60 fps of drawing takes the time the
     * colony itself needs (Dec 19: the first outside tester found the game "super laggy" and left).
     * Its own games may move it from there ({@link AutoPreset}).
     */
    static String autoDefault() {
        android.content.Context c = com.rimdroid.RimDroidApplication.APP;
        if (c == null) return BALANCED;
        try {
            return AutoPreset.preset(c);
        } catch (RuntimeException e) {
            return BALANCED;
        }
    }

    /** For the log and reports: "" or " (auto)", with what its games changed about it: " (auto, moved up)". */
    public static String autoNote(android.content.Context c) { return autoPicked() ? " (auto" + AutoPreset.note(c) + ")" : ""; }

    /** Whether a game measures what a frame takes, which only {@link AutoPreset} uses. The test app always logs it. */
    public static boolean measuresWork() { return autoPicked() || TestApp.ON; }

    static void set(String preset) { prefs().edit().putString(KEY, preset).apply(); }

    /** "Ease off when low or hot" (the key is the old "Battery preset when low" one, so choices carry over). */
    public static boolean easeOffSwitch() { return prefs().getBoolean(KEY_LOW, true); }

    static void setEaseOffSwitch(boolean on) { prefs().edit().putBoolean(KEY_LOW, on).apply(); }

    private static final String KEY_SLEEP = "pd_sleep_when_paused";

    /** B10: "Let the screen sleep when paused" (on by default). Read once when the game starts. */
    public static boolean sleepWhenPaused() { return prefs().getBoolean(KEY_SLEEP, true); }

    static void setSleepWhenPaused(boolean on) { prefs().edit().putBoolean(KEY_SLEEP, on).apply(); }

    /**
     * B8: the preset Android's game mode asks for (Game Booster / Game Dashboard): Performance is
     * Smooth, Battery is Battery. Null while it's Standard or unsupported: the player's own choice.
     */
    public static String systemPreset(android.content.Context c) {
        try {
            android.app.GameManager gm = c.getSystemService(android.app.GameManager.class);
            if (gm == null) return null;
            int m = gm.getGameMode();
            if (m == android.app.GameManager.GAME_MODE_PERFORMANCE) return SMOOTH;
            if (m == android.app.GameManager.GAME_MODE_BATTERY) return BATTERY;
        } catch (Throwable ignored) {}
        return null;
    }

    /** What the phone calls the place that sets game modes: Samsung's Game Booster, elsewhere Game Dashboard. */
    public static String gameModeApp() {
        return "samsung".equalsIgnoreCase(android.os.Build.MANUFACTURER) ? "Game Booster" : "Game Dashboard";
    }

    /** The preset in force: Android's game mode when it sets one, else the player's own. */
    public static String effective(android.content.Context c) {
        String s = systemPreset(c);
        return s != null ? s : current();
    }

    /**
     * Who chose the preset in force, for the results and reports (Dec 21: a Snapdragon 8 Elite was
     * reported on Battery and nobody could tell why): "system" (Android's game mode), "auto" (the
     * phone's class, the player never picked one) or "player" (Settings, or the "Running slow?" tip).
     */
    public static String source(android.content.Context c) {
        if (systemPreset(c) != null) return "system";
        return autoPicked() ? "auto" : "player";
    }

    /** The bridge's number for a preset (rd_clr_get_ease_off bits 8-9): 0 Battery, 1 Balanced, 2 Smooth. */
    public static int index(String preset) { return BATTERY.equals(preset) ? 0 : SMOOTH.equals(preset) ? 2 : 1; }

    /** Developer mode's custom cap: -1 when the preset decides, 0 for no cap, else frames a second. */
    /** Developer mode's test cap; -1 (the preset decides) whenever Developer mode is off. */
    public static int fpsOverride() { return SettingsPage.devMode() ? prefs().getInt(KEY_OVERRIDE, -1) : -1; }

    static void setFpsOverride(int fps) { prefs().edit().putInt(KEY_OVERRIDE, fps).apply(); }

    /**
     * X1 + X5: whether the game eases off to Battery now, with hysteresis so it doesn't flap. Feed it
     * every battery or thermal reading; thermal is PowerManager's status (-1 = unknown, counts as cool).
     */
    public static final class EaseOff {
        private boolean battery, hot;
        private long coolSince = -1;

        public int update(int percent, boolean charging, int thermal, long nowMs) {
            if (!easeOffSwitch()) { battery = hot = false; coolSince = -1; return EASE_NONE; }
            if (!battery) battery = !charging && percent >= 0 && percent < LOW_PERCENT;
            else if (charging || percent > RESUME_PERCENT) battery = false;
            if (thermal >= android.os.PowerManager.THERMAL_STATUS_MODERATE) {
                hot = true;
                coolSince = -1;
            } else if (hot) {
                if (coolSince < 0) coolSince = nowMs;
                else if (nowMs - coolSince >= COOL_MS) { hot = false; coolSince = -1; }
            }
            return state();
        }

        /** Heat first: its chip also offers a slower game speed. */
        public int state() { return hot ? EASE_HOT : battery ? EASE_BATTERY : EASE_NONE; }
    }

    /**
     * Whether the game runs below the preset's own frame rate and why, for {@link DeviceResults.Session}.
     * {@code target} is the frame rate asked for now, {@code own} the preset's (0 = no cap). Battery eased off
     * is still Battery, and a screen that can't go below the preset's rate isn't slower while paused.
     */
    public static int ranAt(boolean pausedSlow, boolean easedOff, int target, int own) {
        if (!pausedSlow && !easedOff || own > 0 && target >= own) return DeviceResults.Session.OWN;
        return easedOff ? DeviceResults.Session.EASED : DeviceResults.Session.PAUSED;
    }

    /** What a preset asks of the game and the screen. */
    public static final class Plan {
        /** Frame-rate cap, 0 = as fast as the screen goes. */
        public final int fps;
        /** Highest screen refresh rate to use, 0 = the fastest the screen has. */
        public final int maxHz;
        /** While paused: drop to the screen's slowest rate. */
        public final boolean slowWhenPaused;
        /** Render size factor on top of the copy's own render scale (1 = unchanged). */
        public final float scale;
        /** Battery (X6): the game's glass rests: no blur behind panels and no grain, the same tint. */
        public final boolean easyGlass;
        Plan(int fps, int maxHz, boolean slowWhenPaused, float scale, boolean easyGlass) {
            this.fps = fps; this.maxHz = maxHz; this.slowWhenPaused = slowWhenPaused; this.scale = scale;
            this.easyGlass = easyGlass;
        }
    }

    /** The plan for a preset, with Developer mode's cap on top when one is set. */
    public static Plan plan(String preset) {
        Plan p;
        switch (preset) {
            case BATTERY: p = new Plan(30, 60, false, BATTERY_SCALE, true); break;
            case SMOOTH: p = new Plan(0, 0, false, 1f, false); break;
            default: p = new Plan(60, 60, true, 1f, false); break;
        }
        int o = fpsOverride();
        if (o >= 0) p = new Plan(o, o == 0 ? 0 : Math.max(p.maxHz, o), p.slowWhenPaused, p.scale, p.easyGlass);
        return p;
    }

    /** A render size made smaller by the plan's factor, never below the device's floor. Null = screen. */
    public static int[] scaleRenderSize(Plan plan, int[] size, int screenW, int screenH) {
        if (plan.scale >= 0.999f) return size;
        int w = size != null ? size[0] : screenW, h = size != null ? size[1] : screenH;
        int floor = LauncherPreferences.minRenderScalePercent(screenW, screenH);
        float minW = screenW * floor / 100f;
        float f = Math.max(plan.scale, minW / w);
        if (f >= 0.999f) return size;
        return new int[] { Math.round(w * f), Math.round(h * f) };
    }
}
