package com.rimdroid.premium;

import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.ModList;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * D15: which Workshop mods were on in a game, for its result ({@link DeviceResults}): the ids only, in
 * load order. It tells us which mods people play with on phones, so the most played ones get fixed first.
 *
 * Mods that aren't from the Workshop never leave the phone, neither their names nor their folders; Core,
 * the expansions, Harmony and Mobile UI say nothing and stay out too ({@link ModListLink#fromLoaded}).
 *
 * People who shared before this existed said yes to a shorter list. Until they have seen the new one
 * ({@link #told}) their results go without it: one small sheet asks, and once more after a later game.
 * Loading times and the steps of a setup ({@link SetupReport}) are new on that list as well.
 */
final class PlayedMods {
    private static final String TAG = "RimDroid/PlayedMods";

    static final String FIELD = "modIds";
    static final int MAX = 300;
    /** RimWorld's Workshop opened in 2016, with ids around 700 million. A smaller number is a folder
     *  somebody named after a date. */
    private static final long FIRST_ID = 100_000_000L;

    private static final String KEY_PLAY = "pd_played_mods";   // of the game that is running, ids joined with commas
    private static final String KEY_TOLD = "pd_played_mods_told";
    private static final String KEY_CLOSED = "pd_played_mods_sheet_closed";
    private static final String KEY_CLOSED_GAME = "pd_played_mods_sheet_game";

    private PlayedMods() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** The Workshop mods the game is about to load. Null when that can't be read. */
    private static List<String> of(GameInstance gi) {
        try {
            File dir = new File(gi.getGamePath());
            Map<String, ModList.Mod> byId = ModList.byId(ModList.installed(dir));
            return ids(ModListLink.fromLoaded(ModList.loadedOrder(ModList.activeOrder(dir), byId), byId));
        } catch (Throwable t) {
            Log.w(TAG, "cannot read which mods are on: " + t);
            return null;
        }
    }

    static List<String> ids(List<ModListLink.Entry> on) {
        List<String> out = new ArrayList<>();
        for (ModListLink.Entry e : on) {
            if (e.workshopId < FIRST_ID) continue;   // 0: not from the Workshop
            if (out.size() >= MAX) break;
            out.add(String.valueOf(e.workshopId));
        }
        return out;
    }

    /** Play: the list is kept until the game is over. The player may change it before the result goes out,
     *  and a start with only the core mods has a list of its own. Call off the UI thread. */
    static void starting(GameInstance gi) {
        List<String> ids = of(gi);
        prefs().edit().putString(KEY_PLAY, ids == null ? null : String.join(",", ids)).apply();
    }

    /** The mods of the game just ended, once; null when unknown (it wasn't started from here). */
    static JsonArray take() {
        String s = prefs().getString(KEY_PLAY, null);
        if (s == null) return null;
        prefs().edit().remove(KEY_PLAY).apply();
        return array(s);
    }

    static JsonArray array(String joined) {
        JsonArray a = new JsonArray();
        for (String id : joined.split(",")) if (!id.isEmpty()) a.add(id);
        return a;
    }

    /** Into what is sent, only for a player who has seen that it is. */
    static void addTo(JsonObject body, JsonObject session, boolean told) {
        if (told && session.has(FIELD)) body.add(FIELD, session.get(FIELD));
    }

    // ---- The player's yes ----

    /** The player has seen a text that names the Workshop mods, loading times and setup steps. */
    static boolean told() { return prefs().getBoolean(KEY_TOLD, false); }

    static void setTold() { prefs().edit().putBoolean(KEY_TOLD, true).apply(); }

    /**
     * The sheet for people who share since before: on Home after the update, and if that one was closed
     * without an answer once more after a later game. Then never again (and never any mods).
     */
    static boolean sheetDue(boolean afterGame, long lastGame) {
        if (!DeviceResults.switchedOn() || told() || DeviceResults.betaWelcomeDue()) return false;
        return sheetDue(prefs().getInt(KEY_CLOSED, 0), afterGame, lastGame, prefs().getLong(KEY_CLOSED_GAME, 0));
    }

    static boolean sheetDue(int closed, boolean afterGame, long lastGame, long closedAtGame) {
        return closed == 0 || closed == 1 && afterGame && lastGame != closedAtGame;
    }

    static void sheetClosed(long lastGame) {
        prefs().edit().putInt(KEY_CLOSED, prefs().getInt(KEY_CLOSED, 0) + 1).putLong(KEY_CLOSED_GAME, lastGame).apply();
    }
}
