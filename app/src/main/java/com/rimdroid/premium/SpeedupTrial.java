package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.system.Os;
import android.util.Log;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.BuildConfig;
import com.rimdroid.LauncherPreferences;

import java.util.Set;

/**
 * X10 "Try new speedups" (Dec 21): beta players can let a speedup that isn't sure yet run in every other
 * game, so each phone compares it with itself. One speedup at a time; the turn moves on after a game of
 * 5 minutes or more; a crash with it on stops the trial on this phone until the next version, and so does
 * a phone that can't do it. The game's record says which turn it was ({@link DeviceResults.Session}).
 * Spec: ideas/specs/approved-dec21.md.
 */
public final class SpeedupTrial {
    private static final String TAG = "RimDroid/Trial";
    private static final String KEY_ON = "pd_try_speedups", KEY_STATE = "pd_try_speedups_state";

    /**
     * What is on trial in this build, the first one a phone can still try. Only a speedup that showed a real gain
     * on the S25 goes in. Empty: no switch in Settings, no turns. (Tricks.PACING was out on Dec 21: with it on,
     * the S25 fell from 30 to 26 fps on Battery and from 99 to 86 on Smooth.)
     */
    static final String[] CANDIDATES = {};
    private static final int REAL_GAME = 5;   // minutes

    private SpeedupTrial() {}

    /** One game's turn. */
    public static final class Turn {
        public final String id;
        public final boolean on;

        Turn(String id, boolean on) {
            this.id = id;
            this.on = on;
        }
    }

    /** What is kept between games. No Android here: unit-tested. */
    static final class State {
        String id;               // the speedup the turns are for
        boolean next = true;     // the next game's turn
        String playing;          // the turn that runs now, or ran last: "pacing+" on, "pacing-" off
        String stopped;          // stopped here, for this version of the app
        int stoppedIn;

        static State read(String json) {
            State s = new State();
            try {
                JsonObject o = JsonParser.parseString(json).getAsJsonObject();
                s.id = string(o, "id");
                s.next = !o.has("next") || o.get("next").getAsBoolean();
                s.playing = string(o, "playing");
                s.stopped = string(o, "stopped");
                s.stoppedIn = o.has("in") ? o.get("in").getAsInt() : 0;
            } catch (RuntimeException ignored) { }   // none yet, or it doesn't read: from the start
            return s;
        }

        private static String string(JsonObject o, String k) { return o.has(k) ? o.get(k).getAsString() : null; }

        String write() {
            JsonObject o = new JsonObject();
            if (id != null) o.addProperty("id", id);
            o.addProperty("next", next);
            if (playing != null) o.addProperty("playing", playing);
            if (stopped != null) { o.addProperty("stopped", stopped); o.addProperty("in", stoppedIn); }
            return o.toString();
        }

        /** The speedup to try on this phone now, or null: not one the phone list turned off, nor one stopped here. */
        String candidate(String[] candidates, Set<String> off, int version) {
            for (String c : candidates)
                if (!off.contains(c) && !(c.equals(stopped) && stoppedIn == version)) return c;
            return null;
        }

        /** A game starts: its turn, or null with nothing to try. Another speedup starts with its "on" turn. */
        Turn begin(String[] candidates, Set<String> off, int version) {
            playing = null;
            String c = candidate(candidates, off, version);
            if (c == null) return null;
            if (!c.equals(id)) { id = c; next = true; }
            playing = c + (next ? "+" : "-");
            return new Turn(c, next);
        }

        /** The turn of the game that just ended, or null when it was none. */
        Turn played() {
            if (playing == null || playing.length() < 2) return null;
            int end = playing.length() - 1;
            return new Turn(playing.substring(0, end), playing.charAt(end) == '+');
        }

        /** That game is over. {@code worked} false: this phone can't do it. */
        void end(int minutes, boolean crashed, boolean worked, int version) {
            Turn t = played();
            playing = null;
            if (t == null || !t.id.equals(id)) return;
            if ((crashed && t.on) || !worked) {
                stopped = t.id;
                stoppedIn = version;
            } else if (minutes >= REAL_GAME) {
                next = !t.on;
            }
        }
    }

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    private static State state() { return State.read(prefs().getString(KEY_STATE, "")); }

    static boolean switchedOn() { return prefs().getBoolean(KEY_ON, false); }

    static void setSwitchedOn(boolean on) { prefs().edit().putBoolean(KEY_ON, on).apply(); }

    /** Whether Settings shows the switch: beta only, and only with something to try on this phone. */
    static boolean offered(Context c) {
        return AppUpdate.beta() && state().candidate(CANDIDATES, Tricks.off(c), BuildConfig.VERSION_CODE) != null;
    }

    /**
     * A game starts: puts this turn's value in the environment. Call after {@link Tricks#applyOff} and before
     * the instance's environment field ({@code field}) is applied: a value set there wins, and such a game is
     * no turn. Null when nothing is on trial.
     */
    public static Turn begin(Context c, String field) {
        State s = state();
        Turn t = null;
        if (AppUpdate.beta() && switchedOn()) {
            t = s.begin(CANDIDATES, Tricks.off(c), BuildConfig.VERSION_CODE);
            if (t != null && field != null && field.contains(Tricks.variable(t.id) + "=")) { s.playing = null; t = null; }
        } else {
            s.playing = null;
        }
        // Written at once: a game that crashes right away must still count.
        prefs().edit().putString(KEY_STATE, s.write()).commit();
        if (t == null) return null;
        try {
            // Off turns only measure (2), so both kinds of games have the same numbers.
            Os.setenv(Tricks.variable(t.id), t.on ? "1" : "2", true);
        } catch (android.system.ErrnoException e) {
            Log.w(TAG, t.id + " not set: " + e);
            return null;
        }
        Log.i(TAG, "this game " + (t.on ? "with " : "without ") + t.id);
        return t;
    }

    /**
     * The launcher sees a finished game. Adds its turn to the {@code record} when the game itself didn't get
     * to (a crash while loading), and moves on.
     */
    static void ended(JsonObject record, int minutes, boolean crashed) {
        State s = state();
        Turn t = s.played();
        if (t == null) return;
        if (!record.has("trial")) record.add("trial", object(t, 0, 0, 0));
        JsonObject o = record.getAsJsonObject("trial");
        s.end(minutes, crashed, !o.has("worked") || o.get("worked").getAsBoolean(), BuildConfig.VERSION_CODE);
        prefs().edit().putString(KEY_STATE, s.write()).apply();
        if (s.stopped != null && s.stopped.equals(t.id) && s.stoppedIn == BuildConfig.VERSION_CODE)
            Log.i(TAG, t.id + " stopped on this phone until the next version");
    }

    /**
     * The turn as the server takes it. {@code can}: 1 the phone does it, -1 it can't, 0 not known;
     * {@code frames} of them {@code onBeat} were shown on time.
     */
    static JsonObject object(Turn t, int can, long frames, long onBeat) {
        JsonObject o = new JsonObject();
        o.addProperty("id", t.id);
        o.addProperty("on", t.on);
        if (can != 0) o.addProperty("worked", can > 0);
        if (can > 0 && frames >= 600) o.addProperty("onBeat", Math.round(Math.min(onBeat, frames) * 100.0 / frames));
        return o;
    }
}
