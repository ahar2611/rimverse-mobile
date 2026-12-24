package com.rimdroid.premium;

import android.content.Context;
import android.widget.Toast;

import com.rimdroid.BuildConfig;

/**
 * Rimverse Test (I28): the same app built with -PtestApp=true under its own id (com.rimverse.mobile.test), so
 * a test on a phone never touches the real one. It runs exactly what was put in: nothing is sent by itself,
 * nothing updates itself, and it never signs in to Steam, so no Cloud sync either.
 */
final class TestApp {
    static final boolean ON = BuildConfig.TEST_APP;

    private TestApp() {}

    /** In the test app: says that there is no Steam here, and true. For testers only, so not translated. */
    static boolean noSteam(Context c) {
        if (ON) Toast.makeText(c, "Rimverse Test never signs in to Steam. Put the game in from the PC, or pick a game file.",
                Toast.LENGTH_LONG).show();
        return ON;
    }
}
