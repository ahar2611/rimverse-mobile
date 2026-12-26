package com.rimdroid.premium;

import android.content.Context;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;

import java.io.File;

/**
 * What .NET measured about the game's code, kept for the next start: it then makes the fast version of busy code
 * at once instead of measuring again, so loading is shorter and the first minutes on the map are smoother.
 *
 * <p>Our own build of .NET reads and writes the file (tools/dotnet-runtime, patch 4), and KeptProfile.cs in
 * tools/rimworld17/clrhooks says when to write. A file of another build of .NET, or a damaged one, is ignored and
 * replaced. It holds counts and the numbers of methods and types, nothing of the player's.
 *
 * <p>One file for all games and mod lists: a method counts as the same one only in the very same mod or game file,
 * and what hasn't been asked for in ten games is left out. In the cache folder, so "Clear cache" starts it anew.
 */
public final class KeptProfile {
    private static final String TAG = "RimDroid/KeptProfile";

    private KeptProfile() {}

    private static File file(Context c) { return new File(c.getCacheDir(), "measured-code.bin"); }

    /** In the game's process, before .NET starts and after the environment field: RIMVERSE_KEEP_PROFILE=0 turns it off. */
    public static void apply(Context c) {
        try {
            if ("0".equals(Os.getenv(Tricks.variable(Tricks.KEPT_PROFILE)))) Os.unsetenv("DOTNET_PgoKeepPath");
            else Os.setenv("DOTNET_PgoKeepPath", file(c).getPath(), true);
        } catch (ErrnoException e) {
            Log.w(TAG, "not set: " + e);
        }
    }

    /** After a crash: should it have come from code that was made with the file, the next start doesn't repeat it. */
    static void forget(Context c) {
        if (file(c).delete()) Log.i(TAG, "dropped after a crash");
    }
}
