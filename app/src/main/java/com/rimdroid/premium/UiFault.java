package com.rimdroid.premium;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * D22: a screen of the game that could not be drawn, so the player sat in front of a black one. Nothing closes then,
 * and it often happens before there is a colony, so no result would tell of it. The mod names the screen by its tag
 * (newcolony, trade, window:Dialog_X, mod:packageId) and the game's process keeps that in a file at once: the player
 * swipes the game away right then. The launcher puts it into this game's result ({@link DeviceResults}), and only there.
 */
public final class UiFault {
    static final String FIELD = "uiFault";

    private UiFault() {}

    private static File file(Context c) { return new File(c.getFilesDir(), "ui-fault"); }

    /** Play: a new game. Not when the game restarts itself, that is still the same one. */
    static void clear(Context c) {
        //noinspection ResultOfMethodCallIgnored
        file(c).delete();
    }

    /** In the game's process. */
    public static void set(Context c, String screen) { set(file(c), screen); }

    /** The first one of a game stays: what comes after it may well come from it. */
    static void set(File f, String screen) {
        if (screen == null || screen.isEmpty() || f.length() > 0) return;
        try {
            Files.write(f.toPath(), screen.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w("RimDroid", "keeping the screen that wasn't drawn: " + e.getClass().getSimpleName());   // then nobody hears of it
        }
    }

    /** The screen of the game just ended, once; null when all of them were drawn (or the mod is an older one). */
    static String take(Context c) { return take(file(c)); }

    static String take(File f) {
        if (!f.isFile()) return null;
        try {
            String screen = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            return screen.isEmpty() ? null : screen;
        } catch (IOException e) {
            return null;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }
}
