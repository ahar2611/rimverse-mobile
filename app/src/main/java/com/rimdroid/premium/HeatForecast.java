package com.rimdroid.premium;

/**
 * How many of Smooth's frames above 60 are left out for a while, because the phone says it will soon be hot
 * (PowerManager.getThermalHeadroom: 1.0 is where Android throttles hard, 0.1 is about 3 °C). At MODERATE
 * "Ease off when hot" goes all the way to Battery and the system cuts the clocks, so this steps in just
 * below that, and nowhere earlier: a phone that is only warm keeps its frame rate.
 *
 * Until 2026-12-22 the line was a fixed 0.8. A Galaxy S25 Ultra is there with its battery at 34.5 °C,
 * right after loading, and had to fall below 0.65 to come back, which it never does while playing. So
 * Smooth ran at 60 fps on a cool phone. Now the phone's own MODERATE line counts (Android 15+), and where
 * it can't say, the 0.95 Google names for it. Loading heats the phone in one go and the forecast draws
 * that on in a straight line, so one reading above the line isn't enough.
 *
 * Until 2026-12-28 it went from everything straight to 60. A Galaxy S25 with a big colony at 3x got there
 * after 30 seconds to 4 minutes, while the same phone left alone held 110 fps for a quarter of an hour. So
 * now it goes down in steps (about 90 first, 60 only when that wasn't enough), and up again the same way.
 * Android's own MODERATE is still never waited for: that close, 60 comes at once.
 */
public final class HeatForecast {
    /** Google's guess for MODERATE (developer.android.com/games/optimize/adpf/thermal). */
    static final float MODERATE_GUESS = 0.95f;
    /** Steps in this far below MODERATE, about 1 °C. */
    static final float AHEAD = 0.03f;
    /** Back when it is this much cooler, about 2 °C, for COOL_MS. */
    static final float COOLER = 0.07f;
    static final long COOL_MS = 60_000;
    /** Up again was too soon when the next step down comes within this time: then it waits twice as long, up to COOL_MOST_MS. */
    static final long TOO_SOON_MS = 5 * 60_000;
    static final long COOL_MOST_MS = 10 * 60_000;
    /** Readings above the line in a row, ten seconds apart. */
    static final int READINGS = 2;
    /** What one step does to the heat shows only after a while: the next one waits this long. */
    static final long SETTLE_MS = 60_000;

    /** Never fewer while warm (Lanney: the fps a preset promises never drops further than that). */
    public static final int WARM_FPS = 60;
    /** The step before it, about; the screen's own rate next to it is taken ({@link #middle}). */
    static final int MIDDLE_FPS = 90;
    private static final int MIDDLE_FROM = 80, MIDDLE_TO = 100;

    /** A preset's frames per second (0 = no cap) with this cap for the heat (0 = none). */
    public static int frames(int fps, int cap) {
        return cap > 0 && (fps <= 0 || fps > cap) ? cap : fps;
    }

    /**
     * The step between everything and 60: the screen's own rate that is closest to 90, so that every frame is on
     * the screen for the same time, or 90 where it has none. 0 when {@code full} (the screen's rate, or the
     * player's own cap) isn't above 100: then there is nothing worth a step of its own.
     */
    public static int middle(float[] rates, int full) {
        if (full <= MIDDLE_TO) return 0;
        int best = 0;
        for (float r : rates) {
            int hz = Math.round(r);
            if (hz < MIDDLE_FROM || hz > MIDDLE_TO) continue;
            if (best == 0 || Math.abs(hz - MIDDLE_FPS) < Math.abs(best - MIDDLE_FPS)) best = hz;
        }
        return best != 0 ? best : MIDDLE_FPS;
    }

    /** 0 = everything, 1 = the middle, 2 = 60. */
    private int step;
    private int above, near;
    private long coolSince = -1, downAt, upAt = -1, coolMs = COOL_MS;

    /** The headroom from which on frames are dropped; {@code moderate} is NaN where the phone doesn't say. */
    public static float line(float moderate) {
        return (moderate > 0f ? moderate : MODERATE_GUESS) - AHEAD;
    }

    /**
     * One reading of the forecast. NaN (not supported, asked too soon) changes nothing.
     * Returns the most frames per second for now, 0 for no cap; {@code middle} from {@link #middle}.
     */
    public int update(float headroom, float moderate, int middle, long nowMs) {
        if (Float.isNaN(headroom)) return cap(middle);
        float line = line(moderate);
        above = headroom >= line ? above + 1 : 0;
        near = headroom >= line + AHEAD ? near + 1 : 0;
        if (step == 1 && middle == 0) step = 2;               // the screen went to a slower rate meanwhile
        if (step < 2) {
            boolean hot = near >= READINGS || above >= READINGS && middle == 0;
            if (hot) down(2, nowMs);
            else if (above >= READINGS && (step == 0 || nowMs - downAt >= SETTLE_MS)) down(step + 1, nowMs);
        }
        if (step == 0 || headroom >= line - COOLER) coolSince = -1;
        else if (coolSince < 0) coolSince = nowMs;
        else if (nowMs - coolSince >= coolMs) {
            step = step == 2 && middle != 0 ? 1 : 0;
            upAt = nowMs;
            coolSince = -1;
        }
        return cap(middle);
    }

    private void down(int to, long nowMs) {
        coolMs = upAt >= 0 && nowMs - upAt < TOO_SOON_MS ? Math.min(coolMs * 2, COOL_MOST_MS) : COOL_MS;
        step = to;
        downAt = nowMs;
        coolSince = -1;
    }

    private int cap(int middle) { return step == 0 ? 0 : step == 1 && middle != 0 ? middle : WARM_FPS; }

    /** Switched off: forget everything. */
    public int reset() {
        step = above = near = 0;
        coolSince = upAt = -1;
        coolMs = COOL_MS;
        return 0;
    }
}
