package com.rimdroid.premium;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import com.rimdroid.GogAuth;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;

/**
 * "Play your PC colonies here too?" (Lanney, Dec 26): save sync stays off by itself, so whoever signs in to
 * Steam or GOG is asked about it once, right after that. Saying no, closing the question or having moved the
 * switch in Settings before ends the asking for good. Players who were signed in already are not asked.
 */
final class SaveSyncAsk {
    enum Cloud { STEAM, GOG }

    /** Signed in anew and not answered yet; answered (here or with the switch); the saves to bring first. */
    private static final String KEY_WAITS = "pd_sync_ask_", KEY_ANSWERED = "pd_sync_answered_", KEY_FIRST = "pd_sync_first";

    private SaveSyncAsk() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    static boolean due(boolean waits, boolean answered, boolean signedIn, boolean on) {
        return waits && !answered && signedIn && !on;
    }

    /** A sign-in went through: with a password, a code to scan or on GOG's page, not one that was stored. */
    static void signedIn(Cloud cloud) { prefs().edit().putBoolean(KEY_WAITS + cloud, true).apply(); }

    /** The player has said what they want. */
    static void answered(Cloud cloud) { prefs().edit().putBoolean(KEY_ANSWERED + cloud, true).apply(); }

    /** The cloud to ask about now, or null. */
    static Cloud next(Context c) {
        for (Cloud cloud : Cloud.values()) {
            boolean steam = cloud == Cloud.STEAM;
            if (due(prefs().getBoolean(KEY_WAITS + cloud, false), prefs().getBoolean(KEY_ANSWERED + cloud, false),
                    steam ? SteamAccount.isSignedIn(c) : GogAuth.isSignedIn(),
                    steam ? CloudSync.switchedOn() : CloudSync.gogSwitchedOn())) return cloud;
        }
        return null;
    }

    /** {@code yes} runs after the switch is on. A screen that closes under the question doesn't answer it. */
    static void show(Activity a, Cloud cloud, Runnable yes) {
        boolean steam = cloud == Cloud.STEAM;
        new Sheet(a, a.getString(R.string.pd_sync_ask_title)).icon(R.drawable.ic_pd_s_cloud, Sheet.TINT_INFO)
                .message(a.getString(steam ? R.string.pd_sync_ask_steam : R.string.pd_sync_ask_gog))
                .cancelLabel(a.getString(R.string.pd_crash_not_now))
                .confirm(a.getString(R.string.pd_sync_ask_yes), false, () -> {
                    if (steam) CloudSync.setSwitchedOn(true);
                    else CloudSync.setGogSwitchedOn(true);
                    prefs().edit().putString(KEY_FIRST, cloud.name()).apply();
                    if (yes != null) yes.run();
                })
                .onClose(() -> answered(cloud))
                .show();
    }

    /** Said yes, and the PC's saves have not been fetched since: from which cloud, or null. */
    static Cloud first() {
        String name = prefs().getString(KEY_FIRST, null);
        return name == null ? null : Cloud.valueOf(name);
    }

    static void firstDone() { prefs().edit().remove(KEY_FIRST).apply(); }
}
