package com.rimdroid.premium;

import com.rimdroid.R;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import java.util.Arrays;

/**
 * The home-screen icon's colour. Android can't recolour an app icon at run time, so each colour is
 * its own launcher entry (an activity-alias in the manifest, .premium.Icon_<id>) and exactly one is
 * enabled. Midnight is the default.
 */
final class AppIcon {

    static final String[] IDS = {"midnight", "graphite", "amber", "ember", "forest", "violet",
            "colony", "aurora", "sunset", "ocean", "icefire", "toxic"};
    static final String[] LABELS = {"Midnight", "Graphite", "Amber", "Ember", "Forest", "Violet",
            "Colony", "Aurora", "Sunset", "Ocean dusk", "Ice and fire", "Toxic fallout"};

    private AppIcon() {}

    private static ComponentName alias(Context c, String id) {
        return new ComponentName(c.getPackageName(), "com.rimdroid.premium.Icon_" + id);
    }

    private static final String PREFS = "app_icon", KEY = "id";

    /** The colour now on the home screen: the one last picked (right after a switch, both entries
     *  are briefly on), else whichever entry is on. */
    static String current(Context c) {
        String picked = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null);
        PackageManager pm = c.getPackageManager();
        // Every look at an entry is a question to Android: the likely one first.
        // The pick, while its entry is on; a pick whose entry is off (a switch that never
        // finished) loses to what the home screen really shows.
        if (picked != null && Arrays.asList(IDS).contains(picked) && mipmap(c, picked) != 0 && on(pm, c, picked)) return picked;
        for (String id : IDS) if (on(pm, c, id)) return id;
        return IDS[0];   // nothing on at all: the manifest's default
    }

    /** Whether this entry is on: switched on, or left at the manifest's own setting (only Midnight's is on). */
    private static boolean on(PackageManager pm, Context c, String id) {
        int st = pm.getComponentEnabledSetting(alias(c, id));
        return st == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                || (st == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && id.equals(IDS[0]));
    }

    static String label(Context c, String id) {
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(id)) return label(c, i);
        return label(c, 0);
    }

    /** The icon's name in the app's language (pd_icon_<id>). */
    static String label(Context c, int i) {
        int res = c.getResources().getIdentifier("pd_icon_" + IDS[i], "string", c.getPackageName());
        return res != 0 ? c.getString(res) : LABELS[i];
    }

    static int mipmap(Context c, String id) {
        return c.getResources().getIdentifier("ic_launcher_" + id, "mipmap", c.getPackageName());
    }

    /** Switches the home-screen icon. Android closes a task whose first screen came from an entry
     *  that is switched off, so the app reopens itself from the new entry first (on Settings), then
     *  switches the others off once the old task is gone. */
    static void set(Activity a, String id) {
        if (id.equals(current(a))) return;
        Context app = a.getApplicationContext();
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, id).commit();
        PackageManager pm = app.getPackageManager();
        pm.setComponentEnabledSetting(alias(app, id), PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP);
        PremiumActivity.openPageOnReturn(PremiumActivity.PAGE_SETTINGS);
        a.startActivity(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(alias(app, id))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK));
        a.overridePendingTransition(0, 0);
        a.finishAndRemoveTask();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            for (String other : IDS) {
                if (other.equals(id)) continue;
                pm.setComponentEnabledSetting(alias(app, other), PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP);
            }
        }, 600);
    }
}
