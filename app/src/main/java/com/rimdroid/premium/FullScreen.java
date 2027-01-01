package com.rimdroid.premium;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.view.View;
import android.view.Window;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * Hiding the status and navigation bars. The first time an app hides them, Android shows its own
 * "Viewing full screen" hint across the top until it is dismissed; on a new phone that landed on
 * the Welcome logo (beta.1 fresh-install check, Dec 18). So the Welcome keeps the bars (see-through,
 * light icons) until the hint has had its moment somewhere harmless: the download screen, where the
 * player waits anyway. After any hide the app counts it as seen and goes full screen everywhere.
 */
final class FullScreen {
    private static final String PREFS = "pd_ui", SEEN = "full_screen_seen";

    private FullScreen() {}

    static boolean seen(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(SEEN, false);
    }

    /** Full screen, as every page of the app is once the hint has been seen. */
    static void hide(Activity a) {
        hideBars(a.getWindow());
        if (!seen(a)) a.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(SEEN, true).apply();
    }

    /** Hides the bars of one window, a page's or a sheet's. Only a swipe brings them back for a moment. */
    static void hideBars(Window w) {
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(w, w.getDecorView());
        c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        c.hide(WindowInsetsCompat.Type.systemBars());
        // Android 11 forgets the behaviour above when a window's flags change, as where the screen stays on
        // for a download: the next tap then only brings the bars back (seen in sheets). The old flags stay.
        if (Build.VERSION.SDK_INT < 31) w.getDecorView().setSystemUiVisibility(w.getDecorView().getSystemUiVisibility() | OLD_FLAGS);
    }

    private static final int OLD_FLAGS = View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;

    /** The bars stay, drawn over the page's own dark art with light icons. */
    static void keepBars(Activity a) {
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(a.getWindow(), a.getWindow().getDecorView());
        c.setAppearanceLightStatusBars(false);
        c.setAppearanceLightNavigationBars(false);
        if (Build.VERSION.SDK_INT < 31) {
            View v = a.getWindow().getDecorView();
            v.setSystemUiVisibility(v.getSystemUiVisibility() & ~OLD_FLAGS);
        }
        c.show(WindowInsetsCompat.Type.systemBars());
    }
}
