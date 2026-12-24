package com.rimdroid.game;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Which of the game's and the mods' DLLs this build of the app has already been through (DotnetEngine.patchMods and
 * DotnetPatcher). Every start used to read and take apart all of them again, only to find them as it had left them: with
 * 67 mods on a realme 10 that was most of the 4.7 s between the game's screen opening and .NET starting (a player's
 * report, Dec 23).
 *
 * <p>A file counts as known while its size, its inode and the time of its last change are the ones written down after the
 * check. The change time (ctime) is the kernel's own: no copy, unzip or download can set it, so a replaced or edited DLL is
 * always checked again. A new build of the app, or another setting that changes what the checks do, starts from nothing.
 */
final class CheckedFiles {
    private static final String TAG = "RimDroid/dotnet";
    static final String NAME = ".rd-checked";

    /** What tells one state of a file from another; null if it can't be read. */
    interface Stamp { String of(File f); }

    static final Stamp DISK = f -> {
        try {
            android.system.StructStat s = android.system.Os.stat(f.getPath());
            return s.st_size + "," + s.st_ino + "," + s.st_ctim.tv_sec + "." + s.st_ctim.tv_nsec;
        } catch (android.system.ErrnoException e) {
            return null;
        }
    };

    private final File file;
    private final String key;
    private final Stamp stamp;
    private final Map<String, String> before = new HashMap<>();
    private final Map<String, String> now = new TreeMap<>();
    private boolean dirty;

    /** {@code key}: the app's build and everything the checks depend on; null = trust nothing, write nothing. */
    CheckedFiles(File file, String key, Stamp stamp) {
        this.file = file;
        this.key = key;
        this.stamp = stamp;
        if (key == null || !file.isFile()) return;
        try {
            String[] lines = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).split("\n");
            if (!lines[0].equals(key)) return;
            for (int i = 1; i < lines.length; i++) {
                int tab = lines[i].indexOf('\t');
                if (tab > 0) before.put(lines[i].substring(tab + 1), lines[i].substring(0, tab));
            }
        } catch (IOException | RuntimeException e) {
            before.clear();
        }
    }

    /** True if the file is still as it was after its last check. */
    synchronized boolean known(File f) {
        String was = before.get(f.getPath());
        if (was == null || !was.equals(stamp.of(f))) return false;
        now.put(f.getPath(), was);
        return true;
    }

    /** The file has been checked (and changed, if it had to be): remember it as it is now. */
    synchronized void done(File f) {
        String s = stamp.of(f);
        if (s == null) return;
        now.put(f.getPath(), s);
        dirty = true;
    }

    /** Writes the list, without the files that are gone. */
    synchronized void save() {
        if (key == null || (!dirty && now.size() == before.size())) return;
        StringBuilder sb = new StringBuilder(key).append('\n');
        for (Map.Entry<String, String> e : now.entrySet())
            if (e.getKey().indexOf('\n') < 0) sb.append(e.getValue()).append('\t').append(e.getKey()).append('\n');
        File tmp = new File(file.getPath() + ".tmp");
        try {
            Files.write(tmp.toPath(), sb.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Log.w(TAG, "cannot write " + file + ": " + e);   // the next start checks everything again
        }
    }
}
