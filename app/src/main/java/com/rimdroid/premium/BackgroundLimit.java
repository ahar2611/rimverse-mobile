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
     * open; back from the page the arrow or a check says how the setting is now.
     */
    static LinearLayout row(Activity a) {
        LinearLayout row = PdUi.linkRow(a, a.getString(R.string.pd_crash_free), a.getString(R.string.pd_crash_free_meta),
                null, v -> openPage(a));
        ViewTreeObserver.OnWindowFocusChangeListener back = focus -> {
            if (focus) show(row, !limited(a));
        };
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { v.getViewTreeObserver().addOnWindowFocusChangeListener(back); }
            @Override public void onViewDetachedFromWindow(View v) { v.getViewTreeObserver().removeOnWindowFocusChangeListener(back); }
        });
        return row;
    }

    /** The row's end as the setting is now: a check once the limit is gone, the arrow again when it is back. */
    private static void show(LinearLayout row, boolean free) {
        View arrow = row.findViewWithTag("chevron"), tick = row.findViewWithTag("tick");
        if (arrow == null) return;
        if (tick == null) {
            if (!free) return;
            Context c = row.getContext();
            ImageView t = new ImageView(c);
            t.setTag("tick");
            t.setImageResource(R.drawable.ic_pd_s_check);
            t.setColorFilter(PdUi.OK);
            t.setContentDescription(c.getString(R.string.pd_done));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(PdUi.dp(c, 20), PdUi.dp(c, 20));
            lp.gravity = Gravity.CENTER_VERTICAL;
            lp.setMarginEnd(PdUi.dp(c, 4));
            ((ViewGroup) arrow.getParent()).addView(t, lp);
            tick = t;
        }
        tick.setVisibility(free ? View.VISIBLE : View.GONE);
        arrow.setVisibility(free ? View.GONE : View.VISIBLE);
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
