package com.rimdroid.game;

import android.util.Log;

/**
 * The libraries that run RimWorld 1.5 and 1.6 through box64 inside the launcher's own process. Only their game screen
 * needs them, so they come with it and not with the app: they claim a range of addresses, replace dlopen for whatever
 * is loaded after them and touch 1.7 MB of memory, and an app that can't load a library as it opens can't open at all.
 */
public final class OldEngine {
    private static boolean loaded;

    private OldEngine() { }

    /** Before the first of their methods. ":fmoddec" must stay without them (FmodDecodeService). */
    public static synchronized void load() {
        if (loaded) return;
        System.loadLibrary("rimdroid");
        // x86_64 emulator builds have no box64 (arm64 only).
        try { System.loadLibrary("rimdroidlinker"); }
        catch (UnsatisfiedLinkError e) { Log.i("RimDroid", "no librimdroidlinker on this ABI: legacy path unavailable"); }
        loaded = true;
    }
}
