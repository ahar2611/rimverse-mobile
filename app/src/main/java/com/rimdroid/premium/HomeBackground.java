package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;

import com.rimdroid.C;
import com.rimdroid.R;

/**
 * Home's background art, picked in Settings: our own vector worlds, each drawn for landscape and
 * for portrait (the planet placed by us for each), with a frosted copy for the pages. The first
 * one is the default; more can be added to {@link #ALL}.
 */
public final class HomeBackground {
    private HomeBackground() {}

    private static final String KEY = "pd_home_bg";

    /** id, full art, frosted art, small preview, home-screen widget art, accent {solid, text, on-accent}. */
    private static final Object[][] ALL = {
            {"ringed", R.drawable.pd_bg_ringed, R.drawable.pd_bg_ringed_blur, R.drawable.pd_bg_thumb_ringed, R.drawable.pd_widget_art,
                    new int[]{0xFF7CC8E0, 0xFF9FD8EA, 0xFF06141A}},
            {"amber", R.drawable.pd_bg_amber, R.drawable.pd_bg_amber_blur, R.drawable.pd_bg_thumb_amber, R.drawable.pd_widget_art_amber,
                    new int[]{0xFFEDB24C, 0xFFF2C46A, 0xFF1D1406}},
            {"crimson", R.drawable.pd_bg_crimson, R.drawable.pd_bg_crimson_blur, R.drawable.pd_bg_thumb_crimson, R.drawable.pd_widget_art_crimson,
                    new int[]{0xFFEE6A58, 0xFFF59180, 0xFF1E0806}},
    };

    static int count() { return ALL.length; }

    static String id(int i) { return (String) ALL[i][0]; }

    static int thumb(int i) { return (int) ALL[i][3]; }

    /** Works in the game's process too, where the launcher's preferences aren't set up. */
    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(C.shprefs.NAME, Context.MODE_PRIVATE);
    }

    static String current(Context c) {
        String id = prefs(c).getString(KEY, null);
        return index(id) >= 0 ? id : id(0);
    }

    static void set(Context c, String id) {
        prefs(c).edit().putString(KEY, id).apply();
    }

    private static int index(String id) {
        if (id == null) return -1;
        for (int i = 0; i < ALL.length; i++) if (ALL[i][0].equals(id)) return i;
        return -1;
    }

    /** The full art for the screen's orientation (resources pick landscape or portrait). */
    public static int art(Context c) { return (int) ALL[Math.max(0, index(current(c)))][1]; }

    /** The planet the home-screen widget shows until the colony has a picture of its own. */
    static int widgetArt(Context c) { return (int) ALL[Math.max(0, index(current(c)))][4]; }

    /** Switches, progress, the update dot and picked things take the picked world's colour. */
    static void applyAccent(Context c) {
        int[] a = (int[]) ALL[Math.max(0, index(current(c)))][5];
        PdUi.AMBER = a[0];
        PdUi.AMBER_TEXT = a[1];
        PdUi.ON_AMBER = a[2];
    }

    /** The Thrumbo's page: this world's planet (up close) and its sky colours, top to bottom. */
    static int petPlanet(Context c) {
        switch (current(c)) {
            case "amber": return R.drawable.pd_pet_planet_amber;
            case "crimson": return R.drawable.pd_pet_planet_crimson;
            default: return R.drawable.pd_pet_planet_ringed;
        }
    }

    static int[] petSky(Context c) {
        switch (current(c)) {
            case "amber": return new int[]{0xFF050505, 0xFF100B09, 0xFF1E120C};
            case "crimson": return new int[]{0xFF060405, 0xFF13080A, 0xFF240C10};
            default: return new int[]{0xFF070912, 0xFF120F26, 0xFF24152A};
        }
    }

    /** The frosted art the pages sit on. */
    public static int frosted(Context c) { return (int) ALL[Math.max(0, index(current(c)))][2]; }
}
