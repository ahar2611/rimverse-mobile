package com.rimdroid.premium;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.rimdroid.LauncherPreferences;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.ModList;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Crash recovery (L2): notices that the last game ended badly and offers a way back in.
 *
 * Play marks the game as started. When Home opens again and the game's process is gone, Android's
 * record of how that process ended (ApplicationExitInfo, Android 11+) tells a crash from a clean
 * Quit: the game leaves with _exit(0); a crash is a fatal signal, an abort (.NET's unhandled
 * exception), an ANR, an exit with an error code, or the system killing it for memory while it was
 * on screen. Swiping it away from Recents, or Android tidying up a game left in the background, is
 * not a crash.
 *
 * "Start without extra mods" is one run with only the game, its expansions, Harmony and Mobile UI.
 * The player's own mod list is kept aside and put back as soon as that run is over.
 */
final class CrashWatch {
    private static final String TAG = "RimDroid/CrashWatch";

    private static final String KEY_ON = "pd_crash_recovery";
    private static final String KEY_STARTED = "pd_crash_started_at";
    private static final String KEY_INSTANCE = "pd_crash_instance";
    private static final String KEY_QUICK = "pd_crash_quick_count";
    private static final String KEY_LAST_QUICK = "pd_crash_last_quick_at";
    private static final String KEY_SAFE_ORDER = "pd_crash_safe_order";
    private static final String KEY_SAFE_INSTANCE = "pd_crash_safe_instance";

    /** A crash this soon after Play counts as "the game doesn't start". */
    private static final long QUICK_MS = 2 * 60_000;
    private static final String GAME_PROCESS = ":clr";

    /** The mods kept in a run without extra mods, besides the game and its expansions. */
    private static final String[] KEEP = { "brrainz.harmony", BundledMobileUiMod.PACKAGE_ID };

    /** What the last game's end looked like. */
    static final class Crash {
        final String instance;
        /** Two quick crashes in a row: lead with the run without extra mods. */
        final boolean startsBadly;
        Crash(String instance, boolean startsBadly) { this.instance = instance; this.startsBadly = startsBadly; }
    }

    private CrashWatch() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** Developer mode only can switch it off; everyone else always gets the offer. */
    static boolean switchedOn() { return !SettingsPage.devMode() || prefs().getBoolean(KEY_ON, true); }

    static void setSwitchedOn(boolean on) { prefs().edit().putBoolean(KEY_ON, on).apply(); }

    /** Play: the game is about to start. */
    static void started(GameInstance gi) {
        prefs().edit().putLong(KEY_STARTED, System.currentTimeMillis()).putString(KEY_INSTANCE, gi.getName()).apply();
    }

    /**
     * Home is back and the game is not running: how did the last one end? Returns a crash once (the
     * started mark is used up), or null for a clean end, nothing to check, or recovery switched off.
     */
    static Crash check(Context c) {
        SharedPreferences p = prefs();
        long started = p.getLong(KEY_STARTED, 0);
        String instance = p.getString(KEY_INSTANCE, null);
        if (started == 0 || instance == null) return null;
        p.edit().remove(KEY_STARTED).remove(KEY_INSTANCE).apply();

        ApplicationExitInfo end = lastGameExit(c, started);
        if (end == null) return null;   // no record: say nothing rather than guess
        boolean crashed = isCrash(end);
        Log.i(TAG, "last game ended: reason " + end.getReason() + ", status " + end.getStatus()
                + ", importance " + end.getImportance() + (crashed ? " -> crash" : ""));
        if (!crashed) {
            p.edit().putInt(KEY_QUICK, 0).apply();
            return null;
        }
        boolean quick = end.getTimestamp() - started < QUICK_MS;
        int count = quick ? p.getInt(KEY_QUICK, 0) + 1 : 0;
        p.edit().putInt(KEY_QUICK, count).apply();
        if (!switchedOn()) return null;
        return new Crash(instance, count >= 2);
    }

    private static ApplicationExitInfo lastGameExit(Context c, long since) {
        try {
            ActivityManager am = c.getSystemService(ActivityManager.class);
            if (am == null) return null;
            List<ApplicationExitInfo> list = am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 16);
            for (ApplicationExitInfo e : list) {   // newest first
                if (e.getTimestamp() < since) break;
                String name = e.getProcessName();
                if (name != null && name.endsWith(GAME_PROCESS)) return e;
            }
        } catch (Throwable t) {
            Log.w(TAG, "cannot read how the game ended: " + t);
        }
        return null;
    }

    static boolean isCrash(ApplicationExitInfo e) {
        switch (e.getReason()) {
            case ApplicationExitInfo.REASON_CRASH:
            case ApplicationExitInfo.REASON_CRASH_NATIVE:
            case ApplicationExitInfo.REASON_ANR:
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE:
                return true;
            case ApplicationExitInfo.REASON_SIGNALED:
                int s = e.getStatus();   // SIGILL, SIGABRT, SIGBUS, SIGFPE, SIGSEGV
                return s == 4 || s == 6 || s == 7 || s == 8 || s == 11;
            case ApplicationExitInfo.REASON_EXIT_SELF:
                return e.getStatus() != 0;
            case ApplicationExitInfo.REASON_LOW_MEMORY:
                // Out of memory on screen feels like a crash; tidied up in the background it doesn't.
                return e.getImportance() <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
            default:
                return false;   // swiped away, force-stopped, app update, ...
        }
    }

    /** The newest autosave's name (without .rws), or null when there is none. */
    static String newestAutosave(GameInstance gi) {
        File[] files = SaveFiles.savesDir(gi).listFiles();
        File best = null;
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (!f.isFile() || !n.endsWith(".rws") || !n.toLowerCase(java.util.Locale.ROOT).startsWith("autosave")) continue;
                if (best == null || f.lastModified() > best.lastModified()) best = f;
            }
        }
        return best == null ? null : best.getName().substring(0, best.getName().length() - 4);
    }

    /**
     * One run with only the game, its expansions, Harmony and Mobile UI: the player's list is kept
     * aside until {@link #restoreMods} puts it back. Returns false (and changes nothing) on failure.
     */
    static boolean modsOffForOneRun(GameInstance gi) {
        File dir = new File(gi.getGamePath());
        restoreMods(gi);   // never stack two runs: the kept list is the player's own
        List<String> order = ModList.activeOrder(dir);
        if (order.isEmpty()) return false;
        java.util.Map<String, ModList.Mod> mods = ModList.byId(ModList.installed(dir));
        List<String> safe = new ArrayList<>();
        for (String id : order) {
            ModList.Mod m = mods.get(id);
            boolean keep = (m != null && m.official) || ModList.CORE.equals(id);
            for (String k : KEEP) keep |= k.equals(id);
            if (keep) safe.add(id);
        }
        if (safe.size() == order.size()) return true;   // nothing extra to switch off
        prefs().edit().putString(KEY_SAFE_ORDER, String.join("\n", order))
                .putString(KEY_SAFE_INSTANCE, gi.getName()).commit();
        if (!ModList.writeOrder(dir, safe)) {
            prefs().edit().remove(KEY_SAFE_ORDER).remove(KEY_SAFE_INSTANCE).apply();
            return false;
        }
        Log.i(TAG, "one run without extra mods: " + (order.size() - safe.size()) + " switched off");
        return true;
    }

    /** Puts the player's mod list back after a run without extra mods. Safe to call any time. */
    static void restoreMods(GameInstance gi) {
        SharedPreferences p = prefs();
        String kept = p.getString(KEY_SAFE_ORDER, null);
        if (kept == null || gi == null || !gi.getName().equals(p.getString(KEY_SAFE_INSTANCE, null))) return;
        List<String> order = new ArrayList<>(java.util.Arrays.asList(kept.split("\n")));
        if (ModList.writeOrder(new File(gi.getGamePath()), order)) {
            p.edit().remove(KEY_SAFE_ORDER).remove(KEY_SAFE_INSTANCE).apply();
            Log.i(TAG, "mod list put back (" + order.size() + " mods)");
        }
    }
}
