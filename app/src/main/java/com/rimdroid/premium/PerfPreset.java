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
 * "Battery preset when low" (X5, off by default) plays on Battery under 15 % while not charging, and
 * goes back on charge. Developer mode keeps a custom frame-rate cap that overrides the preset's.
 */
public final class PerfPreset {
    public static final String BATTERY = "battery", BALANCED = "balanced", SMOOTH = "smooth";
    private static final String KEY = "pd_perf_preset";
    private static final String KEY_LOW = "pd_perf_low_battery";
    private static final String KEY_OVERRIDE = "pd_fps_override";   // -1 none, 0 no cap, else fps
    public static final int LOW_PERCENT = 15;
    /** Battery's picture: this share of the usual render size (never below the device's floor). */
    static final float BATTERY_SCALE = 0.85f;

    private PerfPreset() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    public static String current() {
        String p = prefs().getString(KEY, BALANCED);
        return BATTERY.equals(p) || SMOOTH.equals(p) ? p : BALANCED;
    }

    static void set(String preset) { prefs().edit().putString(KEY, preset).apply(); }

    public static boolean lowBatterySwitch() { return prefs().getBoolean(KEY_LOW, false); }

    static void setLowBatterySwitch(boolean on) { prefs().edit().putBoolean(KEY_LOW, on).apply(); }

    /** Developer mode's custom cap: -1 when the preset decides, 0 for no cap, else frames a second. */
    public static int fpsOverride() { return prefs().getInt(KEY_OVERRIDE, -1); }

    static void setFpsOverride(int fps) { prefs().edit().putInt(KEY_OVERRIDE, fps).apply(); }

    /** Whether the low-battery switch puts the game on Battery now. */
    public static boolean lowNow(int percent, boolean charging) {
        return lowBatterySwitch() && !charging && percent >= 0 && percent < LOW_PERCENT;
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
