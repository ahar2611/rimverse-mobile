package com.rimdroid.premium;

import android.content.Context;

import com.rimdroid.LauncherPreferences;

/**
 * L18: a phone with too little memory is told so before the download, not by the game closing at its
 * start. The Welcome asks once: Try anyway or Not now. Phones with {@link #ENOUGH_GB} or more never see
 * any of it, nor does anyone who has a game.
 * With less than {@link #ROOMY_GB} a new game starts with the smallest pictures (InstanceSettings.getTexTier),
 * asked or not: that is a good part of why 4 GB are enough.
 */
public final class LowMemory {
    /** What our website asks for: 4 GB, as phones are sold. */
    static final int ENOUGH_GB = 4;
    /** From here on a new game starts with the usual pictures. */
    static final int ROOMY_GB = 6;
    private static final String KEY_TRY = "pd_low_memory_try";

    private LowMemory() {}

    /** {@code ramGb} as {@link DeviceResults#ramGb} gives it; -1 (not known) counts as enough. */
    static boolean low(int ramGb) { return ramGb > 0 && ramGb < ENOUGH_GB; }

    /** Not much more than the game needs. Not known counts as roomy. */
    static boolean tight(int ramGb) { return ramGb > 0 && ramGb < ROOMY_GB; }

    /** Games installed from now on start with the smallest pictures. */
    public static boolean smallPictures() {
        return tight(DeviceResults.ramGb(com.rimdroid.RimDroidApplication.APP)) || tries();
    }

    /** The Welcome still has to say it: a phone like that, no game yet and no "Try anyway" so far. */
    static boolean asks(Context c) {
        return !tries() && low(DeviceResults.ramGb(c)) && !HomeModel.hasGame();
    }

    /** "Try anyway" was tapped, by now or before 4 GB counted as enough. */
    private static boolean tries() {
        return LauncherPreferences.requireSingleton().getSharedPrefs().getBoolean(KEY_TRY, false);
    }

    static void tryAnyway() {
        LauncherPreferences.requireSingleton().getSharedPrefs().edit().putBoolean(KEY_TRY, true).apply();
    }
}
