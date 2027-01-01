package com.rimdroid.premium;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.rimdroid.BuildConfig;
import com.rimdroid.LauncherPreferences;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Openings of the app that failed before anything stood on the screen. Such a crash can't be sent like the others:
 * its card shows on Home, and Home is what closes. So after two of them in a row {@link PlainActivity} comes up
 * instead. After one in native code Home's turning planet rests: it is the one thing there that the graphics driver
 * has to build a program for.
 *
 * <p>A file holds since when no opening worked. It goes as soon as a screen stood for {@link #UP_MS}; only while it is
 * there, Android's list of how the app ended is asked.
 */
public final class Openings {
    private static final String TAG = "RimDroid/Openings";
    private static final String FILE = "opening";
    private static final long UP_MS = 3000;

    private static volatile boolean plain;
    private static boolean nativeCrash;
    private static long since;

    private Openings() {}

    /** First thing in the launcher's own process. Never throws. */
    public static void begin(Application app) {
        if (TestApp.ON) return;
        try {
            count(app);
        } catch (RuntimeException e) {
            Log.w(TAG, "the openings aren't counted: " + e);
        }
    }

    private static void count(Application app) {
        File f = new File(app.getFilesDir(), FILE);
        long now = System.currentTimeMillis();
        since = f.isFile() ? since(read(f), BuildConfig.VERSION_CODE, now) : 0;
        if (since == 0) {
            since = now;
            write(f, now + "|" + BuildConfig.VERSION_CODE);
        } else {
            List<int[]> ends = ends(app);
            int failed = failed(ends);
            plain = failed >= 2;
            nativeCrash = !ends.isEmpty() && ends.get(0)[1] == ApplicationExitInfo.REASON_CRASH_NATIVE;
            if (failed > 0) Log.w(TAG, failed + " openings in a row ended in a crash");
        }
        watch(app, f);
    }

    /** With the settings at hand: the planet rests after a crash in native code. Settings has the switch. */
    public static void calm() {
        if (!nativeCrash || !PlanetMotion.switchedOn()) return;
        PlanetMotion.setSwitchedOn(false);
        Log.w(TAG, "the moving planet is off now");
    }

    /** Home gives way to the plain page. */
    public static boolean plain() { return plain; }

    /** The player wants to try Home again. If that fails too, the plain page comes back at the next opening.
     *  True if this process had started for the plain page. */
    static boolean again() {
        boolean was = plain;
        plain = false;
        return was;
    }

    /** What the plain page can send: the last of these crashes, or null. Reads files: off the UI thread. */
    static LauncherCrash crash(Context c) { return LauncherCrash.waiting(c, since - 1); }

    /** Since when no opening worked, from the file; 0 if it says nothing or is from another version of the app. */
    static long since(String s, int version, long now) {
        String[] w = s.trim().split("\\|", -1);
        try {
            long at = Long.parseLong(w[0]);
            return w.length == 2 && Integer.parseInt(w[1]) == version && at <= now ? at : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** How many processes crashed, of {id, reason}. Android 16 can note one crash twice, a few milliseconds apart. */
    static int failed(List<int[]> ends) {
        Set<Integer> crashed = new HashSet<>();
        for (int[] e : ends) {
            if (e[1] == ApplicationExitInfo.REASON_CRASH || e[1] == ApplicationExitInfo.REASON_CRASH_NATIVE
                    || e[1] == ApplicationExitInfo.REASON_ANR || e[1] == ApplicationExitInfo.REASON_INITIALIZATION_FAILURE) crashed.add(e[0]);
        }
        return crashed.size();
    }

    /** The launcher's processes that ended since then, newest first: {id, reason}. */
    private static List<int[]> ends(Application app) {
        try {
            return app.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(app.getPackageName(), 0, 16).stream()
                    .filter(e -> e.getTimestamp() >= since && app.getPackageName().equals(e.getProcessName())
                            && e.getImportance() <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND)   // not under the game, nor in the background
                    .map(e -> new int[]{e.getPid(), e.getReason()}).collect(Collectors.toList());
        } catch (Throwable t) {
            Log.w(TAG, "cannot read how the app ended: " + t);
            return List.of();
        }
    }

    private static void watch(Application app, File f) {
        Handler main = new Handler(Looper.getMainLooper());
        Runnable up = () -> f.delete();
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity a) {
                if (!(a instanceof PlainActivity) && f.isFile()) main.postDelayed(up, UP_MS);
            }
            @Override public void onActivityPaused(Activity a) { main.removeCallbacks(up); }
            @Override public void onActivityCreated(Activity a, Bundle b) { }
            @Override public void onActivityStarted(Activity a) { }
            @Override public void onActivityStopped(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
    }

    private static String read(File f) {
        try { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); } catch (IOException e) { return ""; }
    }

    private static void write(File f, String s) {
        try { Files.write(f.toPath(), s.getBytes(StandardCharsets.UTF_8)); } catch (IOException e) { Log.w(TAG, "the opening isn't noted: " + e.getMessage()); }
    }
}
