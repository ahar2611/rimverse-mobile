package com.rimdroid;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.View;

/**
 * One haptic vocabulary for the launcher and the game (bridge v3), so a tap feels the same on Home
 * and in the colony. The kind numbers are the bridge's (rd_clr_haptic); the launcher uses the same
 * names. iPhone models: Tap/Light/Medium/Heavy/Soft are impacts, Select is the selection tick,
 * Success/Warning/Error are the notification patterns.
 *
 * <p>Rules: fire at the moment the thing happens (finger down for Tap, value change for Select,
 * commit for the rest). At most one effect per 35 ms, the stronger one wins; Select and Ruler at
 * most 30 a second. The app's one "Haptics" switch (default on) and Android's own touch-feedback
 * setting turn everything off.
 */
public final class Haptics {
    private Haptics() {}

    public static final int TAP = 0, LONG_PRESS = 1, CONFIRM = 2, RULER = 3, PLACE = 4, RAID = 5,
            DOWN = 6, SELECT = 7, SUCCESS = 8, ERROR = 9, WARNING = 10, LIGHT = 11, MEDIUM = 12,
            HEAVY = 13, SOFT = 14;
    public static final int LAST_KIND = SOFT;

    /** Which effect wins when two land within the coalesce window. */
    private static final int[] WEIGHT = {
            2 /*Tap*/, 3 /*LongPress*/, 3 /*Confirm*/, 1 /*Ruler*/, 4 /*Place*/, 6 /*Raid*/,
            6 /*Down*/, 1 /*Select*/, 4 /*Success*/, 4 /*Error*/, 4 /*Warning*/, 2 /*Light*/,
            3 /*Medium*/, 5 /*Heavy*/, 1 /*Soft*/};

    private static final String PREF = "haptic";
    private static final long COALESCE_MS = 35, TICK_GAP_MS = 33;

    private static long lastMs, lastTickMs;
    private static int lastWeight;
    private static Vibrator vibrator;
    private static final VibrationEffect[] cache = new VibrationEffect[LAST_KIND + 1];

    /** The app's switch (Settings > Haptics). On unless the player turned it off. */
    public static boolean enabled(Context c) {
        return c.getApplicationContext()
                .getSharedPreferences(C.shprefs.NAME, Context.MODE_PRIVATE)
                .getBoolean(PREF, true);
    }

    /** Plays {@code kind} from a touch on {@code v}. Safe to call for any view, any time. */
    public static void play(View v, int kind) {
        if (v != null) play(v.getContext(), kind);
    }

    /** Plays {@code kind}; unknown kinds, a switched-off app or phone, or a busy window do nothing. */
    public static synchronized void play(Context c, int kind) {
        if (c == null || kind < 0 || kind > LAST_KIND) return;
        try {
            if (!enabled(c) || !systemOn(c)) return;
            long now = SystemClock.uptimeMillis();
            if (kind == SELECT || kind == RULER) {
                if (now - lastTickMs < TICK_GAP_MS) return;
                lastTickMs = now;
            }
            int w = WEIGHT[kind];
            if (now - lastMs < COALESCE_MS && w <= lastWeight) return;
            lastMs = now;
            lastWeight = w;
            Vibrator vib = vibrator(c);
            if (vib == null || !vib.hasVibrator()) return;
            VibrationEffect e = cache[kind];
            if (e == null) cache[kind] = e = effect(vib, kind);
            vib.vibrate(e);
        } catch (Throwable ignored) {
            // A haptic glitch must never break a tap.
        }
    }

    private static boolean systemOn(Context c) {
        try {
            return android.provider.Settings.System.getInt(c.getContentResolver(),
                    android.provider.Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0;
        } catch (Throwable t) {
            return true;
        }
    }

    private static Vibrator vibrator(Context c) {
        if (vibrator != null) return vibrator;
        Context app = c.getApplicationContext();
        if (Build.VERSION.SDK_INT >= 31) {
            VibratorManager vm = (VibratorManager) app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            vibrator = vm != null ? vm.getDefaultVibrator() : null;
        } else {
            vibrator = (Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE);
        }
        return vibrator;
    }

    // ---- effects ----

    private static final int CLICK = 1, THUD = 2, SPIN = 3, QUICK_RISE = 4, SLOW_RISE = 5,
            QUICK_FALL = 6, TICK = 7, LOW_TICK = 8;   // VibrationEffect.Composition.PRIMITIVE_*

    /** Steps as {primitive, scale x100, delay ms}. */
    private static int[][] steps(int kind) {
        switch (kind) {
            case TAP:        return new int[][]{{CLICK, 50, 0}};
            case LONG_PRESS: return new int[][]{{CLICK, 80, 0}};
            case CONFIRM:    return new int[][]{{CLICK, 70, 0}};
            case RULER:      return new int[][]{{TICK, 40, 0}};
            case PLACE:      return new int[][]{{THUD, 60, 0}};
            case RAID:       return new int[][]{{THUD, 100, 0}, {THUD, 100, 120}};
            case DOWN:       return new int[][]{{SLOW_RISE, 60, 0}, {THUD, 90, 0}};
            case SELECT:     return new int[][]{{TICK, 50, 0}};
            case SUCCESS:    return new int[][]{{TICK, 60, 0}, {CLICK, 90, 90}};
            case ERROR:      return new int[][]{{CLICK, 80, 0}, {CLICK, 80, 70}, {CLICK, 80, 70}};
            case WARNING:    return new int[][]{{CLICK, 100, 0}, {CLICK, 50, 110}};
            case LIGHT:      return new int[][]{{CLICK, 45, 0}};
            case MEDIUM:     return new int[][]{{CLICK, 80, 0}};
            case HEAVY:      return new int[][]{{THUD, 100, 0}};
            default:         return new int[][]{{LOW_TICK, 60, 0}};   // SOFT
        }
    }

    private static VibrationEffect effect(Vibrator vib, int kind) {
        if (Build.VERSION.SDK_INT >= 31) {
            VibrationEffect composed = compose(vib, steps(kind));
            if (composed != null) return composed;
        }
        return classic(kind);
    }

    /** A composition, with near stand-ins for primitives this phone lacks; null if it has no click. */
    private static VibrationEffect compose(Vibrator vib, int[][] steps) {
        if (Build.VERSION.SDK_INT < 31) return null;
        VibrationEffect.Composition comp = VibrationEffect.startComposition();
        int added = 0;
        for (int[] s : steps) {
            int p = supported(vib, s[0]);
            if (p == 0) continue;
            float scale = s[1] / 100f;
            if (p != s[0] && s[0] == THUD) scale = Math.min(1f, scale + 0.15f);
            comp.addPrimitive(p, scale, s[2]);
            added++;
        }
        return added > 0 ? comp.compose() : null;
    }

    private static int supported(Vibrator vib, int p) {
        if (Build.VERSION.SDK_INT < 31) return 0;
        if (vib.areAllPrimitivesSupported(p)) return p;
        int stand;
        switch (p) {
            case THUD: case QUICK_RISE: case QUICK_FALL: case SPIN: stand = CLICK; break;
            case LOW_TICK: stand = TICK; break;
            case TICK: stand = CLICK; break;
            default: return 0;   // SLOW_RISE: just leave the swell out
        }
        if (vib.areAllPrimitivesSupported(stand)) return stand;
        return stand == TICK && vib.areAllPrimitivesSupported(CLICK) ? CLICK : 0;
    }

    /** For phones without composition primitives. */
    private static VibrationEffect classic(int kind) {
        switch (kind) {
            case RULER: case SELECT: case SOFT: case LIGHT:
                return VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK);
            case TAP: case CONFIRM: case MEDIUM:
                return VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK);
            case LONG_PRESS: case PLACE: case HEAVY:
                return VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK);
            case SUCCESS:
                return VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK);
            case ERROR:
                return VibrationEffect.createWaveform(new long[]{0, 30, 60, 30, 60, 30}, -1);
            case WARNING:
                return VibrationEffect.createWaveform(new long[]{0, 40, 100, 20}, -1);
            case RAID:
                return VibrationEffect.createWaveform(new long[]{0, 45, 110, 45}, -1);
            default:   // DOWN
                return VibrationEffect.createOneShot(350, VibrationEffect.DEFAULT_AMPLITUDE);
        }
    }
}
