package com.rimdroid.premium;

import android.content.Context;

import com.rimdroid.LauncherPreferences;

/**
 * L18: a phone with too little memory is told so before the download, not by the game closing at its
 * start (a 4 GB phone went through the whole setup and then ran out of memory). The Welcome asks
 * once: Try anyway, and the game then starts with the smallest pictures (InstanceSettings.getTexTier),
 * or Not now. Phones with {@link #ENOUGH_GB} or more never see any of it, nor does anyone who has a game.
 */
public final class LowMemory {
    /** What our website asks for: 6 GB, as phones are sold. */
    static final int ENOUGH_GB = 6;
    private static final String KEY_TRY = "pd_low_memory_try";

    private LowMemory() {}

    /** {@code ramGb} as {@link DeviceResults#ramGb} gives it; -1 (not known) counts as enough. */
    static boolean low(int ramGb) { return ramGb > 0 && ramGb < ENOUGH_GB; }

    /** The Welcome still has to say it: a phone like that, no game yet and no "Try anyway" so far. */
    static boolean asks(Context c) {
        return !tries() && low(DeviceResults.ramGb(c)) && !HomeModel.hasGame();
    }

    /** "Try anyway" was tapped: games installed from now on start with the smallest pictures. */
    public static boolean tries() {
        return LauncherPreferences.requireSingleton().getSharedPrefs().getBoolean(KEY_TRY, false);
    }

    static void tryAnyway() {
        LauncherPreferences.requireSingleton().getSharedPrefs().edit().putBoolean(KEY_TRY, true).apply();
    }
}
