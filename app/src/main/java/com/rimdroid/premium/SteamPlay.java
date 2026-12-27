package com.rimdroid.premium;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;

/**
 * "Count play time in Steam" (Lanney, Dec 26): a switch in Settings, off at first. While it is on, the game's
 * screen holds on to {@link SteamPlayService} for as long as it is in front, and that service tells Steam.
 * Leaving the app, a closed game and a crash all let go of it, so no hours run on by themselves.
 */
public final class SteamPlay implements Application.ActivityLifecycleCallbacks, ServiceConnection {
    private static final String TAG = "RimDroid/SteamPlay";
    /** A file of its own: three processes read it, and none of them may bring an old copy of the others' settings. */
    private static final String PREFS = "steam_play", KEY_ON = "on", KEY_REFUSED = "refused";
    /** The start of the game has the phone for itself; so long at most, for a game without our mod. */
    private static final long START_MS = 240_000, LOOK_MS = 5_000;

    private final Activity game;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final long from = android.os.SystemClock.elapsedRealtime();
    private final Runnable hold = this::hold;
    private boolean held;

    private SteamPlay(Activity game) { this.game = game; }

    // ---- The switch ----

    /** Read anew each time: another process may have written it. */
    @SuppressWarnings("deprecation")
    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_MULTI_PROCESS);
    }

    static boolean switchedOn(Context c) { return prefs(c).getBoolean(KEY_ON, false); }

    static void setSwitchedOn(Context c, boolean on) { prefs(c).edit().putBoolean(KEY_ON, on).apply(); }

    /** Not with a sign-in that Steam has refused: asking again at every game would only make it suspicious. */
    static boolean isOn(Context c) { return switchedOn(c) && !needsSignIn(c); }

    /** Steam didn't take this sign-in any more. Another one gets its own chance. */
    static void refused(Context c, String session) { prefs(c).edit().putString(KEY_REFUSED, session).commit(); }

    /** For the launcher: signs out of what Steam has refused, as downloads and save sync do, so Settings asks for a new one. */
    static void dropRefused(Context c) {
        String session = SteamAccount.session(c);
        if (session != null && session.equals(prefs(c).getString(KEY_REFUSED, null))) SteamAccount.signOut(c);
    }

    /** The switch is on, but Steam wants a new sign-in first. */
    static boolean needsSignIn(Context c) {
        if (!switchedOn(c)) return false;
        String session = SteamAccount.session(c);
        return session == null || session.equals(prefs(c).getString(KEY_REFUSED, null));
    }

    // ---- In the game's process ----

    /** From the game's screen when it is made. */
    public static void follow(Activity game) { game.registerActivityLifecycleCallbacks(new SteamPlay(game)); }

    private void hold() {
        boolean loading = !StartMark.done() && android.os.SystemClock.elapsedRealtime() - from < START_MS;
        if (loading) { ui.postDelayed(hold, LOOK_MS); return; }
        try {
            if (held || !isOn(game)) return;
            // Neither the game's processor time nor its place in the memory: this one is closed first.
            held = true;
            if (!game.bindService(new Intent(game, SteamPlayService.class), this,
                    Context.BIND_AUTO_CREATE | Context.BIND_NOT_FOREGROUND | Context.BIND_NOT_PERCEPTIBLE))
                Log.w(TAG, "not started");
        } catch (RuntimeException e) {
            Log.w(TAG, "not started: " + e);
        }
    }

    private void letGo() {
        ui.removeCallbacks(hold);
        if (!held) return;
        held = false;
        try { game.unbindService(this); } catch (RuntimeException e) { Log.w(TAG, "letting go: " + e); }
    }

    // In sight, not in focus: a pop-up over the game or a second window beside it changes nothing.
    @Override public void onActivityStarted(@NonNull Activity a) { ui.removeCallbacks(hold); ui.postDelayed(hold, LOOK_MS); }
    @Override public void onActivityStopped(@NonNull Activity a) { letGo(); }
    @Override public void onActivityDestroyed(@NonNull Activity a) { letGo(); }

    @Override public void onActivityCreated(@NonNull Activity a, Bundle b) { }
    @Override public void onActivityResumed(@NonNull Activity a) { }
    @Override public void onActivityPaused(@NonNull Activity a) { }
    @Override public void onActivitySaveInstanceState(@NonNull Activity a, @NonNull Bundle b) { }
    @Override public void onServiceConnected(ComponentName n, IBinder b) { }
    @Override public void onServiceDisconnected(ComponentName n) { }
}
