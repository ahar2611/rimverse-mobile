package com.rimdroid.premium;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.provider.Settings;

import com.google.gson.JsonObject;
import com.rimdroid.BuildConfig;
import com.rimdroid.LauncherPreferences;

/**
 * D18 (Dec 24, Lanney): our own test phones say so in what they send ("test": why), so the bot counts them
 * apart. Our tests looked like players who gave up. On a player's phone nothing is added.
 */
final class OurPhone {
    static final String FIELD = "test", LAB = "lab", EMULATOR = "emulator", BUILD = "build", OWN = "own";
    private static final String KEY_OWN = "pd_our_phone";

    private OurPhone() {}

    /** Why this phone is ours, or null for a player's. */
    static String why(Context c) {
        return why(lab(c), emulator(), testBuild(BuildConfig.VERSION_NAME, debuggable(c)), own());
    }

    static String why(boolean lab, boolean emulator, boolean testBuild, boolean own) {
        return testBuild ? BUILD : lab ? LAB : emulator ? EMULATOR : own ? OWN : null;
    }

    /** Players only get "0.4.0" or "0.4.0-beta.5"; a test build has more behind it or can be debugged. */
    static boolean testBuild(String version, boolean debuggable) {
        return debuggable || TestApp.ON || !version.replace("-mobile", "").matches("\\d+(\\.\\d+)*(-(alpha|beta|rc)\\.\\d+)?");
    }

    /** The start of every message that goes to our server: the random install number, and "test" on a phone of ours. */
    static void sign(Context c, JsonObject message) {
        message.addProperty("installId", ReportSender.installId());
        mark(message, why(c));
    }

    static void mark(JsonObject message, String why) { if (why != null) message.addProperty(FIELD, why); }

    /**
     * The app's name in a request to our site, which counts how many phones open each released version
     * (D14). It only counts a plain version, so ours isn't one.
     */
    static String agent(Context c) { return agent(BuildConfig.VERSION_NAME, why(c)); }

    static String agent(String version, String why) { return "RimverseMobile/" + version + (why == null ? "" : "+" + why); }

    /** The switch in the developer options: a phone of ours that runs the same app as the players. */
    static boolean own() { return LauncherPreferences.requireSingleton().getSharedPrefs().getBoolean(KEY_OWN, false); }

    static void setOwn(boolean on) {
        LauncherPreferences.requireSingleton().getSharedPrefs().edit().putBoolean(KEY_OWN, on).apply();
    }

    /** Google's Test Lab says so on its phones (firebase.google.com/docs/test-lab/android/android-studio). */
    private static boolean lab(Context c) {
        try { return "true".equals(Settings.System.getString(c.getContentResolver(), "firebase.test.lab")); }
        catch (RuntimeException e) { return false; }
    }

    private static boolean debuggable(Context c) { return (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0; }

    static boolean emulator() {
        String h = Build.HARDWARE == null ? "" : Build.HARDWARE, p = Build.PRODUCT == null ? "" : Build.PRODUCT;
        return h.contains("ranchu") || h.contains("goldfish") || p.startsWith("sdk_");
    }
}
