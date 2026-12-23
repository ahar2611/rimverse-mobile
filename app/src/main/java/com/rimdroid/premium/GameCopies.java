package com.rimdroid.premium;

import android.content.SharedPreferences;

import com.rimdroid.GameBuilds;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.Versions;
import com.rimdroid.game.DotnetEngine;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * More than one copy of the game on the phone: which one Home plays, and the ones to switch between
 * (⋯ on Home). Each copy has its own colonies and mods.
 */
final class GameCopies {
    private GameCopies() {}

    /** Whether Home can start this copy: RimWorld 1.7 or newer, with the base game complete. */
    static boolean runs(GameInstance gi) {
        if (!DotnetEngine.isWaylith(gi) && Versions.tooOld(GameBuilds.installedVersion(new File(gi.getGamePath())))) return false;
        return gi.isComplete();
    }

    /**
     * The copy Home plays: the last one played, unless it can't run here and another can. A 1.6 copy
     * used to keep Home for good, also after the player added the 1.7 copy it asked for.
     */
    static <T> T pick(List<T> installed, T last, Predicate<T> runs) {
        if (last != null && (installed.size() == 1 || runs.test(last))) return last;
        for (T copy : installed) if (runs.test(copy)) return copy;
        return last != null ? last : installed.isEmpty() ? null : installed.get(0);
    }

    /** The copies Home can play, with the one it plays now. More than one: there is something to switch. */
    static List<GameInstance> playable(List<GameInstance> installed, GameInstance now) {
        List<GameInstance> out = new ArrayList<>();
        for (GameInstance gi : installed)
            if (now != null && gi.getName().equals(now.getName()) || runs(gi)) out.add(gi);
        return out;
    }

    /** "RimWorld 2 · 1.7.5028": the copy's name, spaced, and its game version when that can be told. */
    static String label(GameInstance gi) {
        return label(gi.getName(), GameBuilds.installedVersion(new File(gi.getGamePath())));
    }

    static String label(String name, String version) {
        String n = name.replaceFirst("^(RimWorld)(\\d+)$", "$1 $2");
        return version == null ? n : n + " · " + version;
    }

    // ---- a new copy beside the one Home plays ----

    private static final String KEY_NEW = "new_game_copy";

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** A copy was added and Home kept the one it had: Home offers the new one, once. */
    static void added(String name) { prefs().edit().putString(KEY_NEW, name).apply(); }

    /** The copy Home hasn't offered yet, or null. */
    static String waiting() { return prefs().getString(KEY_NEW, null); }

    static void offered() { prefs().edit().remove(KEY_NEW).apply(); }
}
