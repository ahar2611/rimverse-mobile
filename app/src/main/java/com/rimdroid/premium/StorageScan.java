package com.rimdroid.premium;

import android.content.Context;

import com.rimdroid.game.GameInstance;
import com.rimdroid.game.TextureCache;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Settings > Storage (L7): how much room the game takes, split the way a player thinks of it, and
 * the two safe clean-ups (caches, old backups). Sizes walk the folders, so call off the UI thread.
 * The game, the expansions, mods and saves are only ever counted here, never removed.
 */
final class StorageScan {
    private StorageScan() {}

    static final String GAME = "game", EXPANSIONS = "expansions", MODS = "mods", SAVES = "saves",
            BACKUPS = "backups", LOGS = "logs", CACHES = "caches", APP = "app";

    /** Newest backups of each save that "Delete old backups" always keeps. */
    static final int KEEP_PER_SAVE = 2;

    static final class Result {
        /** Bytes per part, in display order (game, expansions, mods, saves, backups, logs, caches, this app). */
        final Map<String, Long> parts = new LinkedHashMap<>();
        long total;
        long freeOnDevice;
        long cacheBytes;
        final List<File> oldBackups = new ArrayList<>();
        long oldBackupBytes;
    }

    static Result scan(Context c, GameInstance gi) {
        Result r = new Result();
        File game = new File(gi.getGamePath());

        long expansions = 0;
        File[] data = new File(game, "Data").listFiles(File::isDirectory);
        if (data != null) for (File d : data) if (!"Core".equalsIgnoreCase(d.getName())) expansions += size(d);
        long mods = size(new File(game, "Mods"));
        long saves = size(SaveFiles.savesDir(gi));
        long backups = size(SaveFiles.backupsDir(gi));
        long logs = 0;
        for (File f : logFiles(gi)) logs += size(f);
        long caches = 0;
        for (File f : cacheDirs(c, gi)) caches += size(f);
        // Everything else in the game folder (Core, the engine, the user folder's config) is "the game".
        long inGame = size(game);
        long cachesInGame = size(TextureCache.dir(gi));
        long gameOnly = Math.max(0, inGame - expansions - mods - saves - backups - logs - cachesInGame);

        r.parts.put(GAME, gameOnly);
        r.parts.put(EXPANSIONS, expansions);
        r.parts.put(MODS, mods);
        r.parts.put(SAVES, saves);
        r.parts.put(BACKUPS, backups);
        r.parts.put(LOGS, logs);
        r.parts.put(CACHES, caches);
        r.parts.put(APP, appBytes(c));
        for (long v : r.parts.values()) r.total += v;
        r.cacheBytes = caches;
        r.freeOnDevice = game.getUsableSpace();

        r.oldBackups.addAll(oldBackups(gi));
        for (File f : r.oldBackups) r.oldBackupBytes += f.length();
        return r;
    }

    /** The launcher itself as Android counts it: its app file and code (not the game, saves or caches above). */
    static long appBytes(Context c) {
        try {
            android.app.usage.StorageStatsManager ssm = c.getSystemService(android.app.usage.StorageStatsManager.class);
            return ssm.queryStatsForPackage(android.os.storage.StorageManager.UUID_DEFAULT, c.getPackageName(),
                    android.os.Process.myUserHandle()).getAppBytes();
        } catch (Throwable e) {
            long sum = 0;   // fall back to the app files on disk
            android.content.pm.ApplicationInfo ai = c.getApplicationInfo();
            sum += new File(ai.sourceDir).length();
            if (ai.splitSourceDirs != null) for (String s : ai.splitSourceDirs) sum += new File(s).length();
            return sum;
        }
    }

    /** Folders that are rebuilt when needed: the app's caches and the engine's texture cache. */
    static List<File> cacheDirs(Context c, GameInstance gi) {
        List<File> out = new ArrayList<>();
        out.add(c.getCacheDir());
        File ext = c.getExternalCacheDir();
        if (ext != null) out.add(ext);
        out.add(TextureCache.dir(gi));
        return out;
    }

    static List<File> logFiles(GameInstance gi) {
        File user = gi.getUserDataDir();
        File game = new File(gi.getGamePath());
        return Arrays.asList(new File(user, "Logs"), new File(user, "Player.log"), new File(user, "Player-prev.log"),
                new File(game, "dotnet.log"));
    }

    /**
     * Backups past the newest {@link #KEEP_PER_SAVE} of each save (by the name before " · "),
     * oldest first. A sync's kept copy counts like any other: the player sees the list first.
     */
    static List<File> oldBackups(GameInstance gi) {
        Map<String, List<File>> bySave = new HashMap<>();
        for (File f : SaveFiles.backups(gi)) {          // newest first
            String n = f.getName();
            int dot = n.indexOf(" · ");
            String base = (dot > 0 ? n.substring(0, dot) : n).toLowerCase(java.util.Locale.ROOT);
            List<File> l = bySave.get(base);
            if (l == null) bySave.put(base, l = new ArrayList<>());
            l.add(f);
        }
        List<File> out = new ArrayList<>();
        for (List<File> l : bySave.values())
            if (l.size() > KEEP_PER_SAVE) out.addAll(l.subList(KEEP_PER_SAVE, l.size()));
        out.sort((a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        return out;
    }

    /**
     * Empties the cache folders (never the folders themselves). Returns the bytes freed. Only while
     * the game is closed: it reads from the shared cache while it runs. Skipped during a download,
     * whose files wait in the cache.
     */
    static long clearCaches(Context c, GameInstance gi) {
        if (com.rimdroid.DownloadKeepAliveService.running()) return 0;
        long freed = 0;
        for (File dir : cacheDirs(c, gi)) {
            File[] fs = dir.listFiles();
            if (fs == null) continue;
            for (File f : fs) freed += delete(f);
        }
        return freed;
    }

    /** Deletes the given backups, but only files inside this copy's Backups folder. */
    static long deleteBackups(GameInstance gi, List<File> files) {
        long freed = 0;
        String root;
        try { root = SaveFiles.backupsDir(gi).getCanonicalPath() + File.separator; } catch (Exception e) { return 0; }
        for (File f : files) {
            try {
                if (!f.getCanonicalPath().startsWith(root) || !f.isFile()) continue;
                long len = f.length();
                if (f.delete()) freed += len;
            } catch (Exception ignored) { }
        }
        return freed;
    }

    /** Bytes under a file or folder; links are not followed. */
    static long size(File f) {
        if (f == null || !f.exists()) return 0;
        if (isLink(f)) return 0;
        if (f.isFile()) return f.length();
        long sum = 0;
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) sum += size(x);
        return sum;
    }

    private static long delete(File f) {
        if (isLink(f)) { f.delete(); return 0; }
        long freed = 0;
        if (f.isDirectory()) {
            File[] fs = f.listFiles();
            if (fs != null) for (File x : fs) freed += delete(x);
            f.delete();
            return freed;
        }
        long len = f.length();
        return f.delete() ? len : 0;
    }

    private static boolean isLink(File f) {
        try {
            return java.nio.file.Files.isSymbolicLink(f.toPath());
        } catch (Exception e) {
            return false;
        }
    }
}
