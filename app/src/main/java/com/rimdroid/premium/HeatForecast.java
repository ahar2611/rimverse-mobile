package com.rimdroid.premium;

/**
 * Whether Smooth's frames above 60 are dropped for a while, because the phone says it will soon be hot
 * (PowerManager.getThermalHeadroom: 1.0 is where Android throttles hard, 0.1 is about 3 °C). At MODERATE
 * "Ease off when hot" goes all the way to Battery and the system cuts the clocks, so this steps in just
 * below that, and nowhere earlier: a phone that is only warm keeps its frame rate.
 *
 * Until 2026-12-22 the line was a fixed 0.8. A Galaxy S25 Ultra is there with its battery at 34.5 °C,
 * right after loading, and had to fall below 0.65 to come back, which it never does while playing. So
 * Smooth ran at 60 fps on a cool phone. Now the phone's own MODERATE line counts (Android 15+), and where
 * it can't say, the 0.95 Google names for it. Loading heats the phone in one go and the forecast draws
 * that on in a straight line, so one reading above the line isn't enough.
 */
public final class HeatForecast {
    /** Google's guess for MODERATE (developer.android.com/games/optimize/adpf/thermal). */
    static final float MODERATE_GUESS = 0.95f;
    /** Steps in this far below MODERATE, about 1 °C. */
    static final float AHEAD = 0.03f;
    /** Back when it is this much cooler, about 2 °C, for COOL_MS. */
    static final float COOLER = 0.07f;
    static final long COOL_MS = 60_000;
    /** Readings above the line in a row, ten seconds apart. */
    static final int READINGS = 2;

    /** Never fewer while warm (Lanney: the fps a preset promises never drops further than that). */
    public static final int WARM_FPS = 60;

    /** A preset's frames per second (0 = no cap) while the phone is warm or not. */
    public static int frames(int fps, boolean warm) {
        return warm && (fps <= 0 || fps > WARM_FPS) ? WARM_FPS : fps;
    }

    private boolean warm;
    private int above;
    private long coolSince = -1;

    /** The headroom from which on frames are dropped; {@code moderate} is NaN where the phone doesn't say. */
    public static float line(float moderate) {
        return (moderate > 0f ? moderate : MODERATE_GUESS) - AHEAD;
    }

    /** One reading of the forecast. NaN (not supported, asked too soon) changes nothing. */
    public boolean update(float headroom, float moderate, long nowMs) {
        if (Float.isNaN(headroom)) return warm;
        float line = line(moderate);
        above = headroom >= line ? above + 1 : 0;
        if (above >= READINGS) warm = true;
        if (!warm || headroom >= line - COOLER) coolSince = -1;
        else if (coolSince < 0) coolSince = nowMs;
        else if (nowMs - coolSince >= COOL_MS) { warm = false; coolSince = -1; }
        return warm;
    }

    /** Switched off: forget everything. */
    public boolean reset() {
        warm = false;
        above = 0;
        coolSince = -1;
        return false;
    }
}
