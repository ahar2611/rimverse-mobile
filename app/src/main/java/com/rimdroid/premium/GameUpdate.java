package com.rimdroid.premium;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.rimdroid.DownloadKeepAliveService;
import com.rimdroid.GameBuilds;
import com.rimdroid.InstallerService;
import com.rimdroid.InstanceUpdater;
import com.rimdroid.R;
import com.rimdroid.SteamDownloadSpike;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * A newer tested RimWorld build into the game the player has (the "Game update ready" pill on Home).
 * The build comes from GameBuilds (the build we tested, never Steam's untested newest), together
 * with the matching expansions, through the stored Steam session, into the app's own storage. Then
 * InstanceUpdater swaps only the game's files: Mods/, the saves and settings stay where they are (the
 * saves are copied aside first, and a failed swap is undone). One run at a time; it outlives the
 * screen like setup does. {@link #start} with {@code repair} puts the tested build back over the same
 * version (Settings, developer mode).
 */
public final class GameUpdate implements SteamDownloadSpike.Listener {
    private static final String TAG = "RimDroid/GameUpdate";
    private static final GameUpdate INSTANCE = new GameUpdate();

    public static GameUpdate get() { return INSTANCE; }

    public enum State { IDLE, DOWNLOADING, INSTALLING, DONE, FAILED }

    private final Handler main = new Handler(Looper.getMainLooper());
    private Context app;
    private Runnable watcher;
    private Runnable settingsWatcher;
    private SteamDownloadSpike active;

    private volatile State state = State.IDLE;
    private volatile int percent;
    private volatile long etaMillis = -1;
    private volatile String error;
    private volatile String target;     // the version going in
    private volatile String instance;   // the game copy it goes into
    private long percentStartAt;
    private int percentStart;
    private float gameFraction;
    private final Map<Integer, Float> expansionFractions = new HashMap<>();
    private int expansionCount;

    private GameUpdate() { }

    public State state() { return state; }
    public int percent() { return percent; }
    public long etaMillis() { return etaMillis; }
    public String error() { return error; }
    public String target() { return target; }
    public boolean running() { return state == State.DOWNLOADING || state == State.INSTALLING; }

    /** Home's pill and sheet listen here (one at a time); called on the main thread. */
    void listen(Runnable r) { watcher = r; }
    /** Settings' RimWorld row keeps its words current while it is open. */
    void listenFromSettings(Runnable r) { settingsWatcher = r; }

    /**
     * The tested build when it is newer than the game on Home (same major version: a 1.6 game is
     * never offered 1.7), or null.
     */
    static GameBuilds.Build offered(Context c, GameInstance gi) {
        if (gi == null) return null;
        String installed = GameBuilds.installedVersion(new File(gi.getGamePath()));
        GameBuilds.Build tested = GameBuilds.cached(c).tested;
        if (installed == null || tested.version == null) return null;
        if (!sameMajor(installed, tested.version)) return null;
        if (!InstanceUpdater.canUpdate(new File(gi.getGamePath()))) return null;
        return GameBuilds.compare(tested.version, installed) > 0 ? tested : null;
    }

    private static boolean sameMajor(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        return x.length >= 2 && y.length >= 2 && x[0].equals(y[0]) && x[1].equals(y[1]);
    }

    /** Downloads the tested build and puts it into {@code gi}. False when it cannot start (signed out). */
    synchronized boolean start(Context context, GameInstance gi, boolean repair) {
        if (running()) return true;
        app = context.getApplicationContext();
        SteamAccount account = SteamAccount.load(app);
        if (account == null || gi == null) return false;
        GameBuilds.Build build = GameBuilds.cached(app).tested;
        if (!repair && offered(app, gi) == null) return false;
        instance = gi.getName();
        target = build.version;
        error = null;
        percent = 0;
        etaMillis = -1;
        percentStartAt = 0;
        gameFraction = 0f;
        expansionFractions.clear();
        expansionCount = 0;
        active = new SteamDownloadSpike(null, null, 0L, false, SteamDownloadSpike.Version.V1_7, this)
                .withSession(account.accountName, account.refreshToken)
                .directInstall(true)
                .pinned(build);
        set(State.DOWNLOADING);
        try {
            DownloadKeepAliveService.start(app, app.getString(R.string.pd_gu_notif));
        } catch (RuntimeException e) {
            Log.w(TAG, "keep-alive refused", e);
        }
        new Thread(active, "rd-game-update").start();
        return true;
    }

    /** Back to idle after the player has seen how it ended. */
    synchronized void reset() {
        if (!running()) { state = State.IDLE; error = null; }
    }

    // ---- downloader callbacks (background threads) ----

    @Override
    public CompletableFuture<String> requestSteamGuardCode(boolean previousWrong, String email) {
        // A stored session never asks for a code; if Steam does, the update cannot go on here.
        CompletableFuture<String> f = new CompletableFuture<>();
        f.complete("");
        return f;
    }

    @Override
    public void onProgress(String message) {
        Log.i(TAG, message == null ? "" : message);
    }

    @Override
    public void onSessionRejected() {
        if (app != null) SteamAccount.signOut(app);
    }

    @Override
    public synchronized void onExpansions(java.util.List<String> names) {
        expansionCount = names.size();
    }

    @Override
    public void onDepotPercent(int depotId, boolean gameDepot, float fraction) {
        int total;
        synchronized (this) {
            if (gameDepot) gameFraction = fraction;
            else expansionFractions.put(depotId, fraction);
            int n = Math.max(expansionCount, expansionFractions.size());
            float sum = 0f;
            for (float f : expansionFractions.values()) sum += f;
            float overall = n == 0 ? gameFraction : 0.6f * gameFraction + 0.4f * sum / n;
            total = Math.round(overall * 100f);
        }
        long now = SystemClock.elapsedRealtime();
        int p = Math.max(0, Math.min(100, total));
        if (percentStartAt == 0 || p < percentStart) { percentStartAt = now; percentStart = p; }
        int gained = p - percentStart;
        long spent = now - percentStartAt;
        etaMillis = gained >= 2 && spent > 5000 ? spent * (100 - p) / gained : -1;
        if (p != percent) {
            percent = p;
            notifyWatchers();
            Context c = app;
            if (c != null) DownloadKeepAliveService.progress(c, c.getString(R.string.pd_gu_notif), p,
                    PdUi.timeLeft(c, etaMillis));
        }
    }

    @Override
    public void onGameFolder(File dir) {
        set(State.INSTALLING);
        listenForInstall();
        InstallerService.startUpdateInstance(app, dir.getAbsolutePath(), instance);
    }

    @Override
    public void onDone(String message) {
        active = null;
        if (state == State.INSTALLING) return;   // the installer reports the end
        if (app != null) DownloadKeepAliveService.stop(app);
        fail(message);
    }

    private void listenForInstall() {
        main.post(() -> {
            BroadcastReceiver r = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    boolean ok = InstallerService.BROADCAST_DONE.equals(i.getAction())
                            && i.getBooleanExtra(InstallerService.EXTRA_SUCCESS, false);
                    try { app.unregisterReceiver(this); } catch (Exception ignored) { }
                    DownloadKeepAliveService.stop(app);
                    if (ok) {
                        // The previous build is not kept: it is a gigabyte, and this build was tested.
                        InstanceUpdater.deleteBackup(instance);
                        com.rimdroid.game.GameInstanceManager.requireSingleton().reload();
                        set(State.DONE);
                        if (SettingsPage.readyNotices()) DownloadKeepAliveService.ready(app,
                                app.getString(R.string.pd_gu_done_notice, target), app.getString(R.string.pd_dl_tap_to_play));
                    } else {
                        fail(i.getStringExtra(InstallerService.EXTRA_MESSAGE));
                    }
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(InstallerService.BROADCAST_DONE);
            f.addAction(InstallerService.BROADCAST_ERROR);
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
            else app.registerReceiver(r, f);
        });
    }

    private void fail(String message) {
        Log.w(TAG, "game update failed: " + message);
        error = message;
        set(State.FAILED);
    }

    private void set(State s) {
        state = s;
        notifyWatchers();
    }

    private void notifyWatchers() {
        main.post(() -> {
            Runnable w = watcher;
            if (w != null) w.run();
            Runnable sw = settingsWatcher;
            if (sw != null) sw.run();
        });
    }
}
