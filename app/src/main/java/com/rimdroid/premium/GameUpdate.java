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
import com.rimdroid.GogApi;
import com.rimdroid.GogAuth;
import com.rimdroid.GogGame;
import com.rimdroid.GogInstall;
import com.rimdroid.InstallerService;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.InstanceUpdater;
import com.rimdroid.R;
import com.rimdroid.DownloadTries;
import com.rimdroid.SteamDownloadSpike;
import com.rimdroid.Versions;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * A newer tested RimWorld build into the game the player has (the "Game update ready" pill on Home).
 * The build comes from GameBuilds (the build we tested, never Steam's untested newest), together
 * with the matching expansions, through the stored Steam session, into the app's own storage. A game
 * from GOG is updated from there, with GOG's newest build once that is the tested one. Then
 * InstanceUpdater swaps only the game's files: Mods/, the saves and settings stay where they are (the
 * saves are copied aside first, and a failed swap is undone). One run at a time; it outlives the
 * screen like setup does. {@link #start} with {@code repair} puts the tested build back over the same
 * version (Settings, developer mode).
 */
public final class GameUpdate implements SteamDownloadSpike.Listener {
    private static final String TAG = "RimDroid/GameUpdate";
    private static final GameUpdate INSTANCE = new GameUpdate();

    public static GameUpdate get() { return INSTANCE; }

    /** READY: the download is there and waits until the game is closed. */
    public enum State { IDLE, DOWNLOADING, READY, INSTALLING, DONE, FAILED }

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
    private volatile java.util.Map<String, String> expansionsBefore = new java.util.HashMap<>();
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
    public boolean running() { return state == State.DOWNLOADING || state == State.READY || state == State.INSTALLING; }

    /** Home's pill and sheet listen here (one at a time); called on the main thread. */
    void listen(Runnable r) { watcher = r; }
    /** Settings' RimWorld row keeps its words current while it is open. */
    void listenFromSettings(Runnable r) { settingsWatcher = r; }

    /**
     * What Home offers for the game on it, or null. Everyone: the tested build once it is newer
     * than the installed one (same major version: a 1.6 game is never offered 1.7). Beta players
     * ("Get beta updates" on) first: Steam's newer build that is not tested yet, so they try it
     * before it goes to everyone; their game-run results are what confirm it.
     */
    static GameBuilds.Build offered(Context c, GameInstance gi) {
        if (gi == null) return null;
        File dir = new File(gi.getGamePath());
        String installed = GameBuilds.installedVersion(dir);
        if (installed == null || !InstanceUpdater.canUpdate(dir)) return null;
        GameBuilds.Snapshot s = GameBuilds.cached(c);
        GameBuilds.Build tested = s.tested;
        if (fromGog(c, gi))
            return GogGame.offer(GogApi.newest(c), installed, tested.version, AppUpdate.beta()) ? gogs(c, tested) : null;
        GameBuilds.Build steam = s.steam;
        if (AppUpdate.beta() && isBeta(s) && (steam.version == null || Versions.sameMajor(installed, steam.version))
                && installedBuild(c, gi, installed, s) < steam.build) return steam;
        if (!Versions.sameMajor(installed, tested.version)) return null;
        return GameBuilds.compare(tested.version, installed) > 0 ? tested : null;
    }

    /** What "Reinstall" puts back: the tested build, or what GOG hands out. Null while that isn't known. */
    static GameBuilds.Build reinstalls(Context c, GameInstance gi) {
        GameBuilds.Build tested = GameBuilds.cached(c).tested;
        if (!fromGog(c, gi)) return tested;
        String installed = GameBuilds.installedVersion(new File(gi.getGamePath())), newest = GogApi.newest(c);
        return newest == null || installed != null && !Versions.sameMajor(installed, newest) ? null : gogs(c, tested);
    }

    private static GameBuilds.Build gogs(Context c, GameBuilds.Build tested) {
        String newest = GogApi.newest(c);
        return newest.equals(tested.version) ? tested : GameBuilds.Build.named(newest);
    }

    /** Steam has a newer build than the tested one, with everything needed to download it. */
    static boolean isBeta(GameBuilds.Snapshot s) {
        return s.steam != null && s.steam.build > s.tested.build && s.steam.manifest != 0L && !s.steam.dlc.isEmpty();
    }

    /**
     * The Steam build the game here is on. Version.txt names only the version, so: the build this
     * app last put in (kept per game copy), else the list's build of that version; a version newer
     * than every known one counts as newest.
     */
    private static long installedBuild(Context c, GameInstance gi, String installed, GameBuilds.Snapshot s) {
        android.content.SharedPreferences p = prefs(c);
        if (installed.equals(p.getString("version_" + gi.getName(), null))) return p.getLong("build_" + gi.getName(), 0L);
        if (installed.equals(s.tested.version)) return s.tested.build;
        if (s.steam != null && installed.equals(s.steam.version)) return s.steam.build;
        return GameBuilds.compare(installed, s.tested.version) > 0 ? Long.MAX_VALUE : 0L;
    }

    private static android.content.SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("rimverse_game_update", Context.MODE_PRIVATE);
    }

    /** Where the setup got this game copy from. */
    static void cameFrom(Context c, String instance, boolean gog) {
        prefs(c).edit().putBoolean("gog_" + instance, gog).apply();
    }

    private static boolean cameFromGog(Context c, GameInstance gi) {
        return gi != null && prefs(c).getBoolean("gog_" + gi.getName(), false);
    }

    /** GOG brings this copy's updates: it came from there, or GOG is the only place the player is signed in. */
    static boolean fromGog(Context c, GameInstance gi) {
        return gi != null && GogAuth.isSignedIn() && (cameFromGog(c, gi) || !SteamAccount.isSignedIn(c));
    }

    /** Signed out of GOG since, and it is GOG's page that is missing for the update, not Steam's. */
    static boolean needsGog(Context c, GameInstance gi) {
        return cameFromGog(c, gi) && !GogAuth.isSignedIn() && !SteamAccount.isSignedIn(c);
    }

    /** The build going in is an untested one (a beta player's update). */
    public boolean beta() { return beta; }
    private volatile boolean beta;
    private volatile long targetBuild;

    /** Downloads the tested build and puts it into {@code gi}. False when it cannot start (signed out). */
    synchronized boolean start(Context context, GameInstance gi, boolean repair) {
        if (running()) return true;
        if (ExpansionDownload.get().running()) return false;   // one download into the game at a time
        app = context.getApplicationContext();
        SteamAccount account = SteamAccount.load(app);
        gog = fromGog(app, gi);
        if (gi == null || account == null && !gog) return false;
        GameBuilds.Snapshot list = GameBuilds.cached(app);
        GameBuilds.Build build = repair ? reinstalls(app, gi) : offered(app, gi);
        if (build == null) return false;
        instance = gi.getName();
        // Expansions with no version yet get the game's current one, so one this update leaves
        // alone (added from a GOG zip) still shows what it was made for; afterwards the ones the
        // update put in get the new version (Dec 19).
        File gameDir = new File(gi.getGamePath());
        File dataDir = new File(gameDir, "Data");
        ExpansionVersions.baseline(dataDir, GameBuilds.installedVersion(gameDir));
        expansionsBefore = ExpansionVersions.snapshot(dataDir);
        beta = build != list.tested;
        target = build.version != null ? build.version : app.getString(R.string.pd_gb_build, build.build);
        targetBuild = build.build;
        error = null;
        noRoom = -1;
        noGame = false;
        waiting = false;
        percent = 0;
        etaMillis = -1;
        percentStartAt = 0;
        gameFraction = 0f;
        expansionFractions.clear();
        expansionCount = 0;
        forgetReady();
        active = gog ? null : new SteamDownloadSpike(null, null, 0L, false, SteamDownloadSpike.Version.V1_7, this)
                .withSession(account.accountName, account.refreshToken)
                .directInstall(true)
                .pinned(build);
        set(State.DOWNLOADING);
        try {
            DownloadKeepAliveService.start(app, app.getString(R.string.pd_gu_notif));
        } catch (RuntimeException e) {
            Log.w(TAG, "keep-alive refused", e);
        }
        new Thread(gog ? this::bringFromGog : active, "rd-game-update").start();
        return true;
    }

    /** The whole game with its expansions, unpacked beside the installed one; what stopped halfway goes on there. */
    private void bringFromGog() {
        try {
            onGameFolder(new GogInstall(app, gogFolder(), new GogInstall.Listener() {
                @Override public void onExpansions(java.util.List<String> names) { }
                @Override public void onProgress(float all) { show(Math.round(all * 100f)); }
                @Override public void onWaiting(boolean now) { waiting = now; notifyWatchers(); }
            }).game());
        } catch (Throwable t) {
            Log.w(TAG, "from GOG", t);
            if (t instanceof GogInstall.NoRoom) noRoom = ((GogInstall.NoRoom) t).free;
            DownloadKeepAliveService.stop(app);
            fail(String.valueOf(t));
        }
    }

    private static File gogFolder() {
        return GogInstall.added(new File(com.rimdroid.AppStorage.requireSingleton().getHomePath()));
    }

    private volatile boolean gog;
    /** The room there was when it stopped because that was too little, else -1. */
    public long noRoom() { return noRoom; }
    private volatile long noRoom = -1;
    /** It stopped because RimWorld isn't among the games of the Steam account signed in here. */
    public boolean noGame() { return noGame; }
    private volatile boolean noGame;
    /** The new version comes from GOG, not from Steam. */
    public boolean gog() { return gog; }
    /** The download stands still until there is a connection again, then goes on by itself. */
    public boolean waiting() { return waiting && state == State.DOWNLOADING; }
    private volatile boolean waiting;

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
        show(total);
    }

    private void show(int total) {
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
        // Kept on the phone too: the launcher may be closed behind the game before it can go in.
        prefs(app).edit().putString("ready", dir.getAbsolutePath()).putString("ready_instance", instance)
                .putString("ready_target", target).putLong("ready_build", targetBuild)
                .putBoolean("ready_beta", beta).putBoolean("ready_gog", gog).apply();
        if (install(dir)) return;
        Log.i(TAG, "downloaded; it goes in once the game is closed");
        DownloadKeepAliveService.stop(app);
        set(State.READY);
    }

    // ---- never under the game ----

    private final InstallGate gate = new InstallGate();

    /** Every start of the game asks first. False while its files are being replaced. */
    public boolean gameMayStart() { return gate.gameMayStart(SystemClock.elapsedRealtime()); }

    /** Play was tapped, the game isn't open yet. */
    boolean gameOnItsWay() { return gate.gameOnItsWay(SystemClock.elapsedRealtime()); }

    /** False while a game is open or starts, or when Android lets no service start now: the download stays for later. */
    private boolean install(File dir) {
        if (AppUpdate.installing()) return false;   // Android would end it halfway
        if (!gate.installMayStart(InstanceShortcuts.isGameRunning(app), SystemClock.elapsedRealtime())) return false;
        State before = state;
        state = State.INSTALLING;   // before the installer can report anything
        BroadcastReceiver end = listenForInstall();
        try {
            InstallerService.startUpdateInstance(app, dir.getAbsolutePath(), instance);
        } catch (RuntimeException e) {
            Log.w(TAG, "the install can't start now", e);
            main.post(() -> { try { app.unregisterReceiver(end); } catch (IllegalArgumentException ignored) { } });
            state = before;
            gate.installed();
            return false;
        }
        forgetReady();
        notifyWatchers();
        return true;
    }

    private void forgetReady() { prefs(app).edit().remove("ready").apply(); }

    /**
     * Back in the launcher: a download that waited for the game to close goes in now, also one from before the
     * launcher was closed. False while it still has to wait.
     */
    synchronized boolean installReady(Context context) {
        gate.backFromGame();
        if (state != State.IDLE && state != State.READY) return true;
        app = context.getApplicationContext();
        android.content.SharedPreferences p = prefs(app);
        String path = p.getString("ready", null), name = p.getString("ready_instance", null);
        if (path == null || name == null) return true;
        File dir = new File(path), game = com.rimdroid.AppStorage.requireSingleton().getInstanceDir(name);
        if (!InstanceUpdater.canUpdate(dir) || !InstanceUpdater.canUpdate(game)) {   // cleared away meanwhile
            forgetReady();
            set(State.IDLE);
            return true;
        }
        if (state == State.IDLE) {
            instance = name;
            target = p.getString("ready_target", "");
            targetBuild = p.getLong("ready_build", 0L);
            beta = p.getBoolean("ready_beta", false);
            gog = p.getBoolean("ready_gog", false);
            expansionsBefore = ExpansionVersions.snapshot(new File(game, "Data"));
            error = null;
            noRoom = -1;
            percent = 100;
        }
        if (install(dir)) return true;
        if (state != State.READY) set(State.READY);
        return false;
    }

    @Override
    public void onDone(String message) {
        active = null;
        if (state == State.INSTALLING || state == State.READY) return;   // the installer reports the end
        if (app != null) DownloadKeepAliveService.stop(app);
        noGame = DownloadTries.notOurs(message);
        fail(message);
    }

    @Override
    public void onWaiting(boolean now) { waiting = now; notifyWatchers(); }

    private BroadcastReceiver listenForInstall() {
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
                    // Which Steam build this copy is on now (Version.txt names only the version).
                    String now = GameBuilds.installedVersion(
                            com.rimdroid.AppStorage.requireSingleton().getInstanceDir(instance));
                    File dataNow = new File(com.rimdroid.AppStorage.requireSingleton().getInstanceDir(instance), "Data");
                    ExpansionVersions.markChanged(dataNow, expansionsBefore, now);
                    // GOG may have had a newer one by the time it came: then it isn't the build with this number.
                    boolean numbered = targetBuild != 0L && (!gog || target.equals(now));
                    android.content.SharedPreferences.Editor e = prefs(app).edit();
                    if (numbered) e.putString("version_" + instance, now).putLong("build_" + instance, targetBuild);
                    else e.remove("version_" + instance).remove("build_" + instance);   // known by its version alone
                    e.apply();
                    if (gog) {
                        cameFrom(app, instance, true);
                        if (now != null) target = now;
                        new Thread(() -> GogInstall.forget(gogFolder()), "rd-gog-tidy").start();
                    }
                    com.rimdroid.game.GameInstanceManager.requireSingleton().reload();
                    set(State.DONE);
                    if (SettingsPage.readyNotices()) DownloadKeepAliveService.ready(app,
                            app.getString(R.string.pd_gu_done_notice, target), app.getString(R.string.pd_dl_tap_to_play));
                } else {
                    fail(i.getStringExtra(InstallerService.EXTRA_MESSAGE));
                }
            }
        };
        main.post(() -> {
            IntentFilter f = new IntentFilter();
            f.addAction(InstallerService.BROADCAST_DONE);
            f.addAction(InstallerService.BROADCAST_ERROR);
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
            else app.registerReceiver(r, f);
        });
        return r;
    }

    private void fail(String message) {
        Log.w(TAG, "game update failed: " + message);
        error = message;
        set(State.FAILED);
    }

    private void set(State s) {
        state = s;
        if (s == State.DONE || s == State.FAILED) gate.installed();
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
