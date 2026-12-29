package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.rimdroid.InstanceShortcuts;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModUpdateUndo;
import com.rimdroid.mods.ModUpdates;
import com.rimdroid.LauncherPreferences;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Workshop mod updates (Dec 19, a tester's ask): which installed mods have a newer version on Steam
 * (one GetPublishedFileDetails call, {@link ModUpdates}), at most every {@link #CHECK_EVERY_MS}, kept
 * per game copy; Update all / one mod through {@link WorkshopDownload#startUpdate}, with the old
 * copies kept for Undo ({@link ModUpdateUndo}); and the optional auto-update (Settings > Downloads,
 * off by default), which runs when the app opens, on Wi-Fi, with the game closed.
 *
 * The launcher's own mods (Rimverse Mobile UI, Harmony) are never offered: the app keeps those.
 */
final class ModUpdater {
    private static final String TAG = "RimDroid/ModUpdater";
    static final long CHECK_EVERY_MS = 6L * 60 * 60 * 1000;
    private static final String PREFS = "rd_mod_updates";
    private static final String KEY_AUTO = "pd_mod_auto_update";
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private ModUpdater() {}

    // ---- The switch ----------------------------------------------------------------------------

    static boolean autoUpdate() {
        return LauncherPreferences.requireSingleton().getSharedPrefs().getBoolean(KEY_AUTO, false);
    }

    static void setAutoUpdate(boolean on) {
        LauncherPreferences.requireSingleton().getSharedPrefs().edit().putBoolean(KEY_AUTO, on).apply();
    }

    // ---- What the last check found -------------------------------------------------------------

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String key(File dir) { return Integer.toHexString(dir.getAbsolutePath().hashCode()); }

    /** When Steam last gave no answer: offline, the next try waits a little (every page refresh asks). */
    private static volatile long failedAt;
    private static final long RETRY_MS = 15L * 60 * 1000;

    /** Whether it's time to ask Steam again for this game copy. */
    static boolean due(Context c, File dir) {
        long at = prefs(c).getLong("checked_" + key(dir), 0);
        long now = System.currentTimeMillis();
        if (now - failedAt < RETRY_MS) return false;
        return now - at >= CHECK_EVERY_MS || at > now;
    }

    /** The installed mods the last check found an update for (still installed, not yet updated). */
    static List<ModList.Mod> outdated(Context c, File dir) {
        Set<String> names = prefs(c).getStringSet("outdated_" + key(dir), null);
        List<ModList.Mod> out = new ArrayList<>();
        if (names == null || names.isEmpty()) return out;
        for (ModList.Mod m : candidates(dir)) if (names.contains(m.folder.getName())) out.add(m);
        return out;
    }

    /**
     * The Workshop version (Steam's time_updated, seconds) of each installed mod folder, as far as the
     * last check knows it: a mod without a waiting update is Steam's newest. Outdated or unchecked mods
     * are left out (unknown).
     */
    static Map<String, Long> versionTimes(Context c, File dir) {
        Map<String, Long> out = new java.util.HashMap<>();
        Set<String> steam = prefs(c).getStringSet("steam_" + key(dir), null);
        if (steam == null) return out;
        Set<String> outdated = prefs(c).getStringSet("outdated_" + key(dir), new HashSet<>());
        for (String e : steam) {
            int eq = e.lastIndexOf('=');
            if (eq <= 0) continue;
            String folder = e.substring(0, eq);
            if (outdated.contains(folder)) continue;
            try { out.put(folder, Long.parseLong(e.substring(eq + 1))); } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    /** Updated: no longer outdated. */
    static synchronized void forget(Context c, File dir, String folder) {
        String k = "outdated_" + key(dir);
        Set<String> names = new HashSet<>(prefs(c).getStringSet(k, new HashSet<>()));
        if (names.remove(folder)) prefs(c).edit().putStringSet(k, names).apply();
    }

    /** Undone: the earlier versions are back, so their updates are waiting again. */
    static synchronized void remember(Context c, File dir, Collection<String> folders) {
        String k = "outdated_" + key(dir);
        Set<String> names = new HashSet<>(prefs(c).getStringSet(k, new HashSet<>()));
        if (names.addAll(folders)) prefs(c).edit().putStringSet(k, names).apply();
    }

    /** Mods the check looks at: Workshop mods the player put in (not Core/DLC, not the launcher's own). */
    static List<ModList.Mod> candidates(File dir) {
        List<ModList.Mod> out = new ArrayList<>();
        for (ModList.Mod m : ModList.installed(dir)) {
            if (m.official || ModsPage.MOBILE_UI.equalsIgnoreCase(m.packageId) || ModsPage.HARMONY.equalsIgnoreCase(m.packageId)
                    || ModList.BUILTIN.equals(m.packageId) || BundledMobileUiMod.isBundledCopy(m.folder)) continue;
            if (ModUpdates.workshopId(m.folder) > 0) out.add(m);
        }
        return out;
    }

    /**
     * Asks Steam about every candidate (network: off the UI thread). Returns the mods with an update,
     * or null when Steam couldn't be asked (the earlier answer stays).
     */
    static List<ModList.Mod> check(Context c, File dir) {
        List<ModList.Mod> mods = candidates(dir);
        List<File> folders = new ArrayList<>();
        for (ModList.Mod m : mods) folders.add(m.folder);
        Map<File, Long> times = new java.util.HashMap<>();
        Map<File, ModUpdates.Status> st = folders.isEmpty() ? new java.util.HashMap<>() : ModUpdates.check(folders, times);
        Set<String> steam = new HashSet<>();
        for (Map.Entry<File, Long> e : times.entrySet()) steam.add(e.getKey().getName() + "=" + e.getValue());
        int known = 0;
        Set<String> names = new HashSet<>();
        List<ModList.Mod> out = new ArrayList<>();
        for (ModList.Mod m : mods) {
            ModUpdates.Status s = st.get(m.folder);
            if (s == ModUpdates.Status.UNKNOWN || s == null) continue;
            known++;
            if (s == ModUpdates.Status.UPDATE) { names.add(m.folder.getName()); out.add(m); }
        }
        if (!mods.isEmpty() && known == 0) {
            failedAt = System.currentTimeMillis();
            Log.w(TAG, "no answer from Steam for " + mods.size() + " mods");
            return null;
        }
        prefs(c).edit().putStringSet("outdated_" + key(dir), names).putStringSet("steam_" + key(dir), steam)
                .putLong("checked_" + key(dir), System.currentTimeMillis()).apply();
        Log.i(TAG, "checked " + mods.size() + " mods: " + out.size() + " with an update");
        return out;
    }

    // ---- Updating ------------------------------------------------------------------------------

    /** Starts updating these mods; false when the game runs, a download already runs, or none can be. */
    static boolean update(Context c, GameInstance gi, List<ModList.Mod> mods) {
        if (gi == null || mods.isEmpty() || InstanceShortcuts.isGameRunning(c)) return false;
        Map<Long, String> wanted = new LinkedHashMap<>();
        Map<Long, File> folders = new LinkedHashMap<>();
        for (ModList.Mod m : mods) {
            long id = ModUpdates.workshopId(m.folder);
            if (id <= 0 || wanted.containsKey(id)) continue;
            wanted.put(id, m.name);
            folders.put(id, m.folder);
        }
        return !wanted.isEmpty() && WorkshopDownload.get().startUpdate(c, gi, wanted, folders);
    }

    /** Puts the last batch's earlier versions back (off the UI thread). */
    static boolean undo(Context c, File dir) {
        if (InstanceShortcuts.isGameRunning(c)) return false;
        List<String> folders = ModUpdateUndo.oldFolders(dir);
        boolean ok = ModUpdateUndo.undo(dir);
        // Whatever went back has its update waiting again.
        Set<String> back = new HashSet<>(folders);
        back.removeAll(ModUpdateUndo.oldFolders(dir));
        remember(c, dir, back);
        return ok;
    }

    /** Undo for one mod (its old folder name, ModUpdateUndo.oldFolderFor); its update waits again. */
    static boolean undoOne(Context c, File dir, String oldFolder) {
        if (InstanceShortcuts.isGameRunning(c) || oldFolder == null) return false;
        boolean ok = ModUpdateUndo.undo(dir, oldFolder);
        if (ok) remember(c, dir, java.util.Collections.singleton(oldFolder));
        return ok;
    }

    /**
     * When the app opens: with auto-update on, the game closed and Wi-Fi (no mobile data), checks
     * (every {@link #CHECK_EVERY_MS}) and updates what has an update. Quiet: the Mods page shows the
     * result, and Undo, afterwards.
     */
    static void autoInBackground(Context ctx) {
        if (!autoUpdate()) return;
        Context app = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                GameInstance gi = HomeModel.homeInstance();
                if (gi == null || InstanceShortcuts.isGameRunning(app) || DataGuard.metered(app)) return;
                if (WorkshopDownload.get().isRunning() || AppUpdate.installing()) return;
                File dir = new File(gi.getGamePath());
                ModUpdateUndo.expire(dir, System.currentTimeMillis());
                // Only after a fresh check, so a mod whose update keeps failing is tried every few hours, not at every open.
                if (!due(app, dir)) return;
                List<ModList.Mod> todo = check(app, dir);
                if (todo == null || todo.isEmpty()) return;
                UI.post(() -> {
                    if (!AppUpdate.installing() && update(app, gi, todo)) Log.i(TAG, "auto-update started for " + todo.size() + " mods");
                });
            } catch (Throwable t) {
                Log.w(TAG, "auto-update skipped", t);
            }
        }, "rd-mod-auto-update").start();
    }
}
