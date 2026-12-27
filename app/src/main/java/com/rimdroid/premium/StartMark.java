package com.rimdroid.premium;

import android.content.Context;

import java.io.File;
import java.io.IOException;

/**
 * Whether this start of the game got in: to its main menu, or into the colony Continue asked for (L19). The
 * game's process sets the mark, the launcher reads it after a crash, so it is a file. It never leaves the phone.
 * The same for a game that could not finish loading, with the error it gave.
 */
public final class StartMark {
    private static boolean done;   // in the game's process

    private StartMark() {}

    private static File file(Context c) { return new File(c.getFilesDir(), "start-reached"); }

    private static File failed(Context c) { return new File(c.getFilesDir(), "load-failed"); }

    /** A new start. */
    public static void clear(Context c) {
        done = false;
        //noinspection ResultOfMethodCallIgnored
        file(c).delete();
        //noinspection ResultOfMethodCallIgnored
        failed(c).delete();
    }

    /** Once a second from the game while its mod says that the start is done. */
    public static void set(Context c) {
        if (done) return;
        done = true;
        try {
            //noinspection ResultOfMethodCallIgnored
            file(c).createNewFile();
        } catch (IOException e) { android.util.Log.w("RimDroid", "marking the start as done: " + e.getClass().getSimpleName()); }   // then only the time counts against this start
    }

    /** In the game's process: the start is over, one way or the other. */
    static boolean done() { return done; }

    static boolean reached(Context c) { return file(c).isFile() && !failed(c).isFile(); }

    /** From the game, just before it closes itself: its loading ended in this error ("" when it didn't say one). */
    public static void loadFailed(Context c, String error) {
        done = true;
        try {
            java.nio.file.Files.write(failed(c).toPath(), (error == null ? "" : error).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) { android.util.Log.w("RimDroid", "marking the failed loading: " + e.getClass().getSimpleName()); }   // then it counts as any crash
    }

    /** That error, or null when the last game wasn't one that failed to load. */
    static String loadError(Context c) {
        File f = failed(c);
        if (!f.isFile()) return null;
        try {
            return new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }
}
