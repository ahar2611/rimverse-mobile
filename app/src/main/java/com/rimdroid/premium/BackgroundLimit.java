package com.rimdroid.premium;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.rimdroid.R;

/**
 * Whether the phone limits Rimverse in the background (Settings > Apps > Rimverse > Battery).
 *
 * Some phones close a big game without saying why, most likely for memory (LOW_MEMORY_LIKELY). Lifting
 * this limit may help there; nobody knows yet, so every game's result says how the phone was set
 * ({@link #state}) and the crash sheet offers the phone's own page for it ({@link #row}).
 */
final class BackgroundLimit {
    private static final String TAG = "RimDroid/BackgroundLimit";

    /** The setting's three choices: Unrestricted, Optimized (what every app starts with), Restricted. */
    static final String FREE = "free", LIMITED = "limited", RESTRICTED = "restricted";

    private BackgroundLimit() {}

    /** One of the three, or null when the phone doesn't say. */
    static String state(Context c) {
        try {
            ActivityManager am = c.getSystemService(ActivityManager.class);
            PowerManager pm = c.getSystemService(PowerManager.class);
            return state(am.isBackgroundRestricted(), pm.isIgnoringBatteryOptimizations(c.getPackageName()));
        } catch (Throwable t) {
            Log.w(TAG, "cannot read the battery setting: " + t);
            return null;
        }
    }

    static String state(boolean restricted, boolean unrestricted) {
        return restricted ? RESTRICTED : unrestricted ? FREE : LIMITED;
    }

    /** True while there is a limit to lift. */
    static boolean limited(Context c) {
        String s = state(c);
        return s != null && !FREE.equals(s);
    }

    /**
     * "Let Rimverse run without limits": opens the phone's page for the app. The sheet it sits on stays
     * open; back from the page with the limit gone, a check takes the arrow's place.
     */
    static LinearLayout row(Activity a) {
        LinearLayout row = PdUi.linkRow(a, a.getString(R.string.pd_crash_free), a.getString(R.string.pd_crash_free_meta),
                null, v -> openPage(a));
        ViewTreeObserver.OnWindowFocusChangeListener back = focus -> {
            if (focus && !limited(a)) check(row);
        };
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { v.getViewTreeObserver().addOnWindowFocusChangeListener(back); }
            @Override public void onViewDetachedFromWindow(View v) { v.getViewTreeObserver().removeOnWindowFocusChangeListener(back); }
        });
        return row;
    }

    private static void check(LinearLayout row) {
        View arrow = row.findViewWithTag("chevron");
        if (arrow == null) return;   // checked already
        Context c = row.getContext();
        ViewGroup end = (ViewGroup) arrow.getParent();
        end.removeView(arrow);
        ImageView tick = new ImageView(c);
        tick.setImageResource(R.drawable.ic_pd_s_check);
        tick.setColorFilter(PdUi.OK);
        tick.setContentDescription(c.getString(R.string.pd_done));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(PdUi.dp(c, 20), PdUi.dp(c, 20));
        lp.gravity = Gravity.CENTER_VERTICAL;
        lp.setMarginEnd(PdUi.dp(c, 4));
        end.addView(tick, lp);
        row.setOnClickListener(null);
        row.setClickable(false);
    }

    /** Settings > Apps > Rimverse, from where Battery is one tap on every phone. */
    private static void openPage(Activity a) {
        try {
            a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.getPackageName(), null)));
        } catch (Throwable t) {
            Log.w(TAG, "no settings page for the app: " + t);
        }
    }
}
