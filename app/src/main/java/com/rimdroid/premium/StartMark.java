package com.rimdroid.premium;

import android.content.Context;

import java.io.File;
import java.io.IOException;

/**
 * Whether this start of the game got in: to its main menu, or into the colony Continue asked for (L19). The
 * game's process sets the mark, the launcher reads it after a crash, so it is a file. It never leaves the phone.
 */
public final class StartMark {
    private static boolean done;   // in the game's process

    private StartMark() {}

    private static File file(Context c) { return new File(c.getFilesDir(), "start-reached"); }

    /** A new start. */
    public static void clear(Context c) {
        done = false;
        //noinspection ResultOfMethodCallIgnored
        file(c).delete();
    }

    /** Once a second from the game while its mod says that the start is done. */
    public static void set(Context c) {
        if (done) return;
        done = true;
        try {
            //noinspection ResultOfMethodCallIgnored
            file(c).createNewFile();
        } catch (IOException ignored) { }   // then only the time counts against this start
    }

    static boolean reached(Context c) { return file(c).isFile(); }
}
