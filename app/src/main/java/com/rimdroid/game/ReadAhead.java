package com.rimdroid.game;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import com.rimdroid.mods.ModList;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads the files the game is about to need into Android's file cache while .NET and the engine are still starting, so the
 * game finds them there instead of waiting for the storage, one small file after the other. Matters for a start after a
 * restart of the phone, or after other apps used up the memory; when the files are in the cache already it only takes a
 * moment. Runs on a slow core and stops when memory gets short: it must never cost the start anything.
 */
public final class ReadAhead {
    private static final String TAG = "RimDroid/ReadAhead";
    /** A file with this name in the game's folder switches it off, for measuring. */
    static final String OFF = ".rd-no-read-ahead";
    static final long MOST_BYTES = 256L << 20;
    private static final long LEAST_FREE = 1L << 30;
    private static final Set<String> SKIP = new HashSet<>(Arrays.asList("textures", "sounds", "languages", "source", ".git", ".vs", "obj"));

    private ReadAhead() {}

    public static void start(Context context, File game) {
        if (new File(game, OFF).exists()) { Log.i(TAG, "off"); return; }
        Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                run(app, game);
            } catch (Throwable t) {
                Log.w(TAG, "stopped: " + t);
            }
        }, "rd-read-ahead").start();
    }

    private static void run(Context app, File game) {
        long from = SystemClock.uptimeMillis();
        ActivityManager am = app.getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo mem = new ActivityManager.MemoryInfo();
        byte[] buf = new byte[256 << 10];
        long bytes = 0;
        int files = 0;
        String end = "all";
        for (File f : files(game)) {
            if ((files & 63) == 0 && am != null) {
                am.getMemoryInfo(mem);
                if (mem.lowMemory || mem.availMem < LEAST_FREE) { end = "memory is short"; break; }
            }
            if (bytes > MOST_BYTES) { end = "enough"; break; }
            try (FileInputStream in = new FileInputStream(f)) {
                int n;
                while ((n = in.read(buf)) > 0) bytes += n;
                files++;
            } catch (IOException ignored) {}
        }
        Log.i(TAG, files + " files, " + (bytes >> 20) + " MB in " + (SystemClock.uptimeMillis() - from) + " ms (" + end + ")");
    }

    /** In the order the game asks for them: its own code, the mods' code, then the definitions, Core and expansions first. */
    static List<File> files(File game) {
        List<File> out = new ArrayList<>();
        File[] own = game.listFiles();
        if (own != null) for (File f : own) if (f.getName().endsWith(".dll")) out.add(f);
        List<File> folders = new ArrayList<>();
        Map<String, ModList.Mod> mods = ModList.byId(ModList.installed(game));
        List<String> on = ModList.loadedOrder(ModList.activeOrder(game), mods);
        if (on != null) for (String id : on) folders.add(mods.get(id).folder);
        List<File> defs = new ArrayList<>();
        for (File folder : folders) collect(folder, out, defs);
        out.addAll(defs);
        return out;
    }

    static void collect(File folder, List<File> code, List<File> defs) {
        java.util.ArrayDeque<File> dirs = new java.util.ArrayDeque<>();
        dirs.add(folder);
        while (!dirs.isEmpty()) {
            File[] list = dirs.poll().listFiles();
            if (list == null) continue;
            for (File f : list) {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (SKIP.contains(n)) continue;
                if (n.endsWith(".xml")) defs.add(f);
                else if (n.endsWith(".dll")) code.add(f);
                // A name with an ending is a file, except for version folders ("1.7").
                else if ((n.lastIndexOf('.') <= 0 || Character.isDigit(n.charAt(n.length() - 1))) && f.isDirectory()) dirs.add(f);
            }
        }
    }
}
