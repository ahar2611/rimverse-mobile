package com.rimdroid.premium;

import android.content.Context;

import com.rimdroid.InstanceSettings;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.game.NativeEngine;

import java.util.ArrayList;
import java.util.List;

/**
 * Sharpness (Settings, Performance): how much of the screen's own size the game is drawn at, before
 * the phone stretches it. Nothing is stored for Automatic: 72 %, as on every phone before there was a
 * choice, and as fine as Sharper on a strong phone ({@link #automatic(boolean, boolean, int)}). It is the
 * render scale of the game copy ({@link InstanceSettings#setRenderScalePercent}), so a number from the old
 * settings screens shows as the nearest choice until the player taps another. Used from the next start of
 * the game; the Battery preset draws at a bit less than any of them ({@link PerfPreset#scaleRenderSize}).
 */
public final class Sharpness {
    /** In percent of the screen's size; Automatic has none of its own. */
    static final int AUTOMATIC = 0, SHARPER = 85, FULL = 100;
    /** What Automatic is drawn at on most phones. */
    static final int MOST = 72;
    /** Automatic never draws more lines than this: what a Galaxy S25 was measured with (Dec 28). */
    private static final int LINES = 1080;
    /** Two sizes closer than this look the same: not worth a choice. */
    private static final int APART = 5;

    private Sharpness() {}

    /** What {@code choice} is drawn at on a screen that needs at least {@code floor} percent. */
    static int drawn(int choice, int automatic, int floor) {
        return Math.max(choice == AUTOMATIC ? automatic : choice, floor);
    }

    /** The choices that differ on this screen, Automatic first. Alone it is no choice. */
    static List<Integer> choices(int automatic, int floor) {
        List<Integer> l = new ArrayList<>();
        l.add(AUTOMATIC);
        int last = drawn(AUTOMATIC, automatic, floor);
        for (int c : new int[] { SHARPER, FULL }) {
            int d = drawn(c, automatic, floor);
            if (d - last < APART) continue;
            l.add(c);
            last = d;
        }
        return l;
    }

    /** The choice a stored percentage counts as: the one drawn nearest to it. */
    static int nearest(int stored, int automatic, int floor) {
        int size = Math.max(stored, floor), best = AUTOMATIC, off = Integer.MAX_VALUE;
        for (int c : choices(automatic, floor)) {
            int d = Math.abs(drawn(c, automatic, floor) - size);
            if (d < off) { off = d; best = c; }
        }
        return best;
    }

    /**
     * The choices for this phone and game copy, null for no row: 4 GB phones (a bigger picture takes the
     * graphics memory they are short of), a copy with one of the old black-margin sizes (they set the size
     * themselves), a screen so small that the game fills it anyway.
     */
    static List<Integer> offered(Context c, InstanceSettings is) {
        int ram = DeviceResults.ramGb(c);
        if (ram > 0 && ram <= 4 || is.getFixedResMode() != InstanceSettings.FIXED_NONE) return null;
        int floor = floor(c);
        if (floor <= 0) return null;
        List<Integer> l = choices(automatic(), floor);
        return l.size() > 1 ? l : null;
    }

    static int current(Context c, InstanceSettings is) {
        return is.hasRenderScale() ? nearest(is.getRenderScalePercent(), automatic(), Math.max(floor(c), 0)) : AUTOMATIC;
    }

    static void set(InstanceSettings is, int choice) {
        if (choice == AUTOMATIC) is.clearRenderScale();
        else is.setRenderScalePercent(choice);
    }

    /** Whether the player's own size makes the picture bigger than Automatic would, so harder to draw. */
    static boolean bigger(Context c, InstanceSettings is) {
        if (!is.hasRenderScale() || is.getFixedResMode() != InstanceSettings.FIXED_NONE) return false;
        int floor = Math.max(floor(c), 0);
        return Math.max(is.getRenderScalePercent(), floor) > drawn(AUTOMATIC, automatic(), floor);
    }

    /** Whether Automatic draws this game finer than on most phones. */
    static boolean finer(Context c, InstanceSettings is) {
        int own = automatic(c);
        return own > MOST && automatic() == own && !is.hasRenderScale() && is.getFixedResMode() == InstanceSettings.FIXED_NONE;
    }

    /**
     * Automatic's size: Sharper on a strong phone, which a Galaxy S25 showed to cost next to nothing. A strong
     * phone that ran slow or hot with it takes the smaller one for a while ({@link AutoPreset#tooFine}). Not on
     * the Battery preset, so a strong phone that didn't keep up ({@link AutoPreset}) is back at the smaller
     * one too. Not on a 1440 screen: its 72 % are more lines than 85 % of a 1080 one.
     */
    static int automatic(boolean strong, boolean battery, int lines) {
        return strong && !battery && lines > 0 && lines * SHARPER <= LINES * 100 ? SHARPER : MOST;
    }

    /** Automatic's size on this phone, for the next start. */
    public static int automatic(Context c) {
        try {
            int[] s = NativeEngine.screen(c);
            return automatic(DeviceClass.get(c) == DeviceClass.HIGH && !AutoPreset.coarser(c),
                    PerfPreset.BATTERY.equals(PerfPreset.effective(c)), s == null ? 0 : s[1]);
        } catch (RuntimeException e) {
            return MOST;
        }
    }

    /** {@link #automatic(Context)}, or the phone test's own number. */
    private static int automatic() { return LauncherPreferences.requireSingleton().getRenderScalePercent(); }

    /** The least this screen may be drawn at, in percent; 0 when the screen can't be read. */
    private static int floor(Context c) {
        int[] s = NativeEngine.screen(c);
        return s == null ? 0 : LauncherPreferences.minRenderScalePercent(s[0], s[1]);
    }
}
