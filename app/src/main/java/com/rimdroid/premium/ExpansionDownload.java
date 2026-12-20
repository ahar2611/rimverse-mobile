package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.rimdroid.DownloadKeepAliveService;
import com.rimdroid.GameBuilds;
import com.rimdroid.R;
import com.rimdroid.SteamDownloadSpike;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * An expansion the player owns on Steam but that isn't in their game (bought after the game was
 * installed, or a game copy without it): the Store page offers Download, and this puts that one
 * expansion into the game, nothing else. Ownership comes from the account's own Steam licenses
 * (the downloader skips anything not owned), read with the stored session and kept for 12 hours.
 * The expansion's build matches the game: the tested build's or Steam's newer build's expansion
 * manifests when the game is on one of those, else what Steam's 1.7 branch serves.
 */
final class ExpansionDownload implements SteamDownloadSpike.Listener {
    private static final String TAG = "RimDroid/Expansions";
    private static final ExpansionDownload INSTANCE = new ExpansionDownload();
    private static final long CHECK_EVERY = 12L * 60 * 60 * 1000;

    static ExpansionDownload get() { return INSTANCE; }

    enum State { IDLE, DOWNLOADING, DONE, FAILED }

    private final Handler main = new Handler(Looper.getMainLooper());
    private Context app;
    private Runnable watcher;
    private volatile State state = State.IDLE;
    private volatile int appId;          // the expansion going in
    private volatile File game;          // the game it goes into
    private volatile int percent;
    private volatile String error;
    private volatile boolean checking;
    private final Map<Integer, Float> fractions = new HashMap<>();
    /** True while the current run is only the ownership check. */
    private volatile boolean checkRun;

    private ExpansionDownload() { }

    State state() { return state; }
    int appId() { return appId; }
    int percent() { return percent; }
    String error() { return error; }
    boolean running() { return state == State.DOWNLOADING; }

    /** The Store page listens while it is open (one at a time); called on the main thread. */
    void listen(Runnable r) { watcher = r; }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("rimverse_expansions", Context.MODE_PRIVATE);
    }

    /** The expansions the signed-in account owns, as last read; empty when unknown or signed out. */
    static Set<Integer> owned(Context c) {
        if (!SteamAccount.isSignedIn(c)) return Collections.emptySet();
        SharedPreferences p = prefs(c);
        if (!String.valueOf(SteamAccount.accountName(c)).equals(p.getString("account", null))) return Collections.emptySet();
        Set<Integer> out = new HashSet<>();
        for (String s : p.getString("owned", "").split(",")) {
            try { if (!s.isEmpty()) out.add(Integer.parseInt(s)); } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    /** Reads the account's expansions again when the last read is old (or from another account). */
    synchronized void checkIfDue(Context context) {
        app = context.getApplicationContext();
        if (checking || running()) return;
        SteamAccount account = SteamAccount.load(app);
        if (account == null) return;
        SharedPreferences p = prefs(app);
        boolean sameAccount = account.accountName.equals(p.getString("account", null));
        if (sameAccount && System.currentTimeMillis() - p.getLong("checked", 0L) < CHECK_EVERY) return;
        checking = true;
        checkRun = true;
        SteamDownloadSpike s = SteamDownloadSpike.forDlc(null, null, Collections.emptyList(),
                        SteamDownloadSpike.Version.V1_7, this)
                .withSession(account.accountName, account.refreshToken)
                .ownedOnly(true);
        new Thread(s, "rd-expansions-owned").start();
    }

    /** Downloads one owned expansion into {@code gi}. False when it cannot start (signed out, busy). */
    synchronized boolean start(Context context, GameInstance gi, int expansionApp, String name) {
        if (running() || checking || gi == null) return false;
        app = context.getApplicationContext();
        if (GameUpdate.get().running()) return false;
        SteamAccount account = SteamAccount.load(app);
        if (account == null) return false;
        File game = new File(gi.getGamePath());
        this.game = game;
        appId = expansionApp;
        percent = 0;
        error = null;
        fractions.clear();
        checkRun = false;
        SteamDownloadSpike s = SteamDownloadSpike.forDlc(null, null,
                        Collections.singletonList(new SteamDownloadSpike.Dlc(expansionApp, name)),
                        SteamDownloadSpike.Version.V1_7, this)
                .withSession(account.accountName, account.refreshToken)
                .intoGame(game, pins(app, game));
        set(State.DOWNLOADING);
        try {
            DownloadKeepAliveService.start(app, app.getString(R.string.pd_s_dl_notif, name));
        } catch (RuntimeException e) {
            Log.w(TAG, "keep-alive refused", e);
        }
        new Thread(s, "rd-expansion-dl").start();
        return true;
    }

    /** The expansion builds that match the game: those of the known build it is on, else null (Steam's current). */
    private static Map<Integer, Long> pins(Context c, File game) {
        String installed = GameBuilds.installedVersion(game);
        if (installed == null) return null;
        GameBuilds.Snapshot s = GameBuilds.cached(c);
        if (installed.equals(s.tested.version) && !s.tested.dlc.isEmpty()) return s.tested.dlc;
        if (s.steam != null && installed.equals(s.steam.version) && !s.steam.dlc.isEmpty()) return s.steam.dlc;
        return null;
    }

    /** Back to idle after the player has seen how it ended. */
    synchronized void reset() {
        if (!running()) { state = State.IDLE; error = null; }
    }

    // ---- downloader callbacks (background threads) ----

    @Override
    public CompletableFuture<String> requestSteamGuardCode(boolean previousWrong, String email) {
        CompletableFuture<String> f = new CompletableFuture<>();
        f.complete("");     // a stored session never asks; if Steam does, this run can't go on
        return f;
    }

    @Override
    public void onProgress(String message) { Log.i(TAG, message == null ? "" : message); }

    @Override
    public void onSessionRejected() { if (app != null) SteamAccount.signOut(app); }

    @Override
    public void onOwnedExpansions(Set<Integer> appIds) {
        Context c = app;
        if (c == null) return;
        StringBuilder b = new StringBuilder();
        for (int id : appIds) b.append(b.length() == 0 ? "" : ",").append(id);
        prefs(c).edit().putString("owned", b.toString())
                .putString("account", String.valueOf(SteamAccount.accountName(c)))
                .putLong("checked", System.currentTimeMillis()).apply();
        notifyWatcher();
    }

    @Override
    public void onDepotPercent(int depotId, boolean gameDepot, float fraction) {
        int p;
        synchronized (this) {
            fractions.put(depotId, fraction);
            float sum = 0f;
            for (float f : fractions.values()) sum += f;
            p = Math.max(0, Math.min(100, Math.round(sum / fractions.size() * 100f)));
        }
        if (p != percent) {
            percent = p;
            notifyWatcher();
            Context c = app;
            if (c != null) DownloadKeepAliveService.progress(c, c.getString(R.string.pd_s_dl_notif, name(appId)), p, null);
        }
    }

    @Override
    public void onDone(String message) {
        if (checkRun) {
            checking = false;
            checkRun = false;
            notifyWatcher();
            return;
        }
        Context c = app;
        if (c != null) DownloadKeepAliveService.stop(c);
        boolean ok = message != null && message.startsWith("Expansions added");
        if (ok) {
            Log.i(TAG, message);
            File g = game;
            if (g != null) ExpansionVersions.mark(new File(g, "Data"), name(appId), GameBuilds.installedVersion(g));
            try { com.rimdroid.game.GameInstanceManager.requireSingleton().reload(); } catch (Throwable ignored) { }
            set(State.DONE);
            if (c != null && SettingsPage.readyNotices()) DownloadKeepAliveService.ready(c,
                    c.getString(R.string.pd_s_dl_done, name(appId)), c.getString(R.string.pd_dl_tap_to_play));
        } else {
            Log.w(TAG, "expansion download failed: " + message);
            error = message;
            set(State.FAILED);
        }
    }

    static String name(int appId) {
        switch (appId) {
            case 1149640: return "Royalty";
            case 1392840: return "Ideology";
            case 1826140: return "Biotech";
            case 2380740: return "Anomaly";
            case 3022790: return "Odyssey";
            default: return "Expansion";
        }
    }

    private void set(State s) {
        state = s;
        notifyWatcher();
    }

    private void notifyWatcher() {
        main.post(() -> {
            Runnable w = watcher;
            if (w != null) w.run();
        });
    }
}
