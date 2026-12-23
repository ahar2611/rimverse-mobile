package com.rimdroid.premium;

import com.rimdroid.R;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.rimdroid.AppStorage;
import com.rimdroid.DownloadKeepAliveService;
import com.rimdroid.InstallerService;
import com.rimdroid.SteamDownloadSpike;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Getting RimWorld ready, start to finish, with nothing to pick: sign in (password with Steam app
 * approval, or a stored session), download the game together with every owned expansion straight
 * into the app's storage, then install it as an instance. One run at a time; it outlives the screen
 * (a foreground service keeps the process alive), and the screen re-attaches to watch it.
 */
public final class PremiumSetup implements SteamDownloadSpike.Listener {
    private static final String TAG = "RimDroid/Setup";
    private static final PremiumSetup INSTANCE = new PremiumSetup();

    public static PremiumSetup get() { return INSTANCE; }

    public enum Phase { IDLE, SIGNING_IN, APPROVE, CODE, DOWNLOADING, INSTALLING, DONE, FAILED }

    /** What the screen shows. Called on the main thread. */
    public interface View {
        void onSetupChanged(PremiumSetup s);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private Context app;
    private View view;
    private SteamDownloadSpike active;
    private BroadcastReceiver installReceiver;

    private volatile Phase phase = Phase.IDLE;
    private volatile int percent;
    private volatile long etaMillis = -1;
    private volatile boolean codeWasWrong;
    private volatile String codeEmail;
    private volatile String error;
    private volatile boolean sessionRejected;
    private final List<String> expansions = new ArrayList<>();
    private CompletableFuture<String> pendingCode;
    private long percentStartAt;
    private int percentStart;

    private String previousLast;

    private PremiumSetup() { }

    public Phase phase() { return phase; }
    /** Reaching Steam is taking long (bad network): the sign-in screen says it is still trying. */
    public boolean slow() { return slow && phase == Phase.SIGNING_IN; }
    private volatile boolean slow;
    public int percent() { return percent; }
    /** Estimated time left, or -1 until there is enough progress to tell. */
    public long etaMillis() { return etaMillis; }
    public boolean codeWasWrong() { return codeWasWrong; }
    /** The address a code was mailed to, or null for a Steam app code. */
    public String codeEmail() { return codeEmail; }
    public String error() { return error; }
    /** The stored session was refused and has been forgotten: the player signs in again. */
    public boolean sessionRejected() { return sessionRejected; }
    public synchronized List<String> expansions() { return new ArrayList<>(expansions); }
    public boolean isRunning() {
        Phase p = phase;
        return p != Phase.IDLE && p != Phase.DONE && p != Phase.FAILED;
    }

    public void attach(View v) {
        view = v;
        if (v != null) v.onSetupChanged(this);
    }

    public void detach(View v) {
        if (view == v) view = null;
    }

    /** With a password: Steam asks for approval in the Steam app (or a code), then keeps a session. */
    public void startWithPassword(Context context, String user, String password) {
        signInOnly = false;
        start(context, new SteamDownloadSpike(user, password, 0L, false, SteamDownloadSpike.Version.V1_7, this)
                .persistentSession(true), Phase.SIGNING_IN);
    }

    /** With the stored session: no sign-in step at all. */
    public void startWithSession(Context context, SteamAccount account) {
        signInOnly = false;
        start(context, new SteamDownloadSpike(null, null, 0L, false, SteamDownloadSpike.Version.V1_7, this)
                .withSession(account.accountName, account.refreshToken), Phase.DOWNLOADING);
    }

    /** A game is already here: sign in to keep a session (Steam Cloud sync), download nothing. */
    public void startSignInOnly(Context context, String user, String password) {
        signInOnly = true;
        start(context, new SteamDownloadSpike(user, password, 0L, false, SteamDownloadSpike.Version.V1_7, this)
                .persistentSession(true).signInOnly(true), Phase.SIGNING_IN);
    }

    private volatile boolean signInOnly;
    private volatile String buildVersion;

    /** The RimWorld version being installed (the tested build), or null until the download names it
     *  (or when Steam's current build was taken instead). */
    public String buildVersion() { return buildVersion; }

    private synchronized void start(Context context, SteamDownloadSpike dl, Phase first) {
        if (isRunning()) return;
        app = context.getApplicationContext();
        fromFile = false;
        source = SetupReport.STEAM;
        // A copy installed beside an existing game must not take over Home's Play.
        previousLast = HomeModel.hasGame()
                ? com.rimdroid.LauncherPreferences.requireSingleton().getLastInstanceName() : null;
        error = null;
        sessionRejected = false;
        percent = 0;
        etaMillis = -1;
        percentStartAt = 0;
        gameFraction = 0f;
        expansionFractions.clear();
        expansions.clear();
        buildVersion = null;
        // The build tested with Rimverse (GameBuilds), not whatever Steam serves today.
        active = dl.directInstall(true).knownGoodBuild(true);
        // The game alone is about 1 GB: say there's no room now, not when the phone fills up halfway.
        // (A half-finished download already holds part of it: that one is let through.)
        if (!signInOnly) {
            File home = new File(com.rimdroid.AppStorage.requireSingleton().getHomePath());
            File partial = new File(home, "game_download");
            String[] started = partial.list();
            long free = home.getUsableSpace();
            if ((started == null || started.length == 0) && free > 0 && free < SETUP_ROOM) {
                active = null;
                SetupReport.enter(app, source, "download");
                fail(NO_ROOM + free);
                return;
            }
        }
        set(first);
        // Also while only signing in: approving means switching to the Steam app, and in the
        // background, without this, the connection drops and Steam asks for approval again.
        try {
            DownloadKeepAliveService.start(app, app.getString(signInOnly ? R.string.pd_setup_steam_sign_in : R.string.pd_dl_game));
        } catch (RuntimeException e) {
            Log.w(TAG, "keep-alive refused", e);
        }
        new Thread(active, "rd-premium-setup").start();
    }

    /** Whether the running (or last) setup came from a file the player picked, not from Steam. */
    public boolean fromFile() { return fromFile; }
    private volatile boolean fromFile;
    /** Where the game comes from, for the setup steps a player may share (SetupReport). */
    private volatile String source = SetupReport.STEAM;

    /**
     * "Use a game copy": a RimWorld archive (zip, or a zip of GOG installers) the player picked.
     * Copied into the app (the Getting RimWorld ready bar), then installed like a Steam download,
     * beside any game already here, which keeps Home's Play.
     */
    public synchronized void startFromFile(Context context, android.net.Uri uri) {
        if (isRunning() || uri == null) return;
        app = context.getApplicationContext();
        previousLast = HomeModel.hasGame()
                ? com.rimdroid.LauncherPreferences.requireSingleton().getLastInstanceName() : null;
        fromFile = true;
        source = SetupReport.COPY;
        signInOnly = false;
        error = null;
        sessionRejected = false;
        percent = 0;
        etaMillis = -1;
        percentStartAt = 0;
        expansions.clear();
        buildVersion = null;
        set(Phase.DOWNLOADING);
        try {
            DownloadKeepAliveService.start(app, app.getString(R.string.pd_dl_game));
        } catch (RuntimeException e) {
            Log.w(TAG, "keep-alive refused", e);
        }
        Context a = app;
        new Thread(() -> {
            File copy = new File(a.getCacheDir(), "instance.zip");
            try {
                InstallerService.busy = true;   // the launcher must not clear it while it is copied
                long size = -1;
                try (android.database.Cursor c = a.getContentResolver().query(uri,
                        new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
                    if (c != null && c.moveToFirst() && !c.isNull(0)) size = c.getLong(0);
                } catch (Exception ignored) { }
                // Room for the copy and the unpacked game side by side.
                long free = a.getCacheDir().getUsableSpace();
                if (size > 0 && free < size * 3) throw new java.io.IOException(NO_ROOM + free);
                try (java.io.InputStream in = a.getContentResolver().openInputStream(uri);
                     java.io.FileOutputStream out = new java.io.FileOutputStream(copy)) {
                    if (in == null) throw new java.io.IOException("The file can't be opened");
                    byte[] buf = new byte[1 << 16];
                    long done = 0;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                        done += n;
                        if (size > 0) updatePercent((int) (done * 100 / size));
                    }
                }
                // A 1.6 copy would install fine and then only say on Play that it can't run here.
                String version = com.rimdroid.Versions.inZip(copy);
                if (com.rimdroid.Versions.tooOld(version)) throw new java.io.IOException(OLD_GAME + version);
                set(Phase.INSTALLING);
                String name = AppStorage.freeDefaultInstanceName();
                listenForInstall(name);
                InstallerService.startInstallInstance(a, copy.getAbsolutePath(), name);
            } catch (Exception e) {
                InstallerService.busy = false;
                copy.delete();
                DownloadKeepAliveService.stop(a);
                fail(e.getMessage() != null ? e.getMessage() : com.rimdroid.RimDroidApplication.APP.getString(R.string.pd_setup_copy_stopped));
            }
        }, "rd-premium-file").start();
    }

    /**
     * A game file already on the phone (a GOG installer we downloaded): installed in place, with its
     * expansions' installers, beside any game already here.
     */
    public synchronized void startFromPath(Context context, File game, List<String> extras) {
        if (isRunning() || game == null || !game.isFile()) return;
        app = context.getApplicationContext();
        previousLast = HomeModel.hasGame()
                ? com.rimdroid.LauncherPreferences.requireSingleton().getLastInstanceName() : null;
        fromFile = true;
        source = SetupReport.GOG;
        signInOnly = false;
        error = null;
        sessionRejected = false;
        percent = 0;
        etaMillis = -1;
        expansions.clear();
        buildVersion = null;
        try {
            DownloadKeepAliveService.start(app, app.getString(R.string.pd_dl_game));
        } catch (RuntimeException e) {
            Log.w(TAG, "keep-alive refused", e);
        }
        set(Phase.INSTALLING);
        String name = AppStorage.freeDefaultInstanceName();
        listenForInstall(name);
        InstallerService.startInstallInstance(app, game.getAbsolutePath(), name,
                extras == null ? new String[0] : extras.toArray(new String[0]));
    }

    /** The code the player typed (Steam app code or the one mailed to them). */
    public synchronized void submitCode(String code) {
        CompletableFuture<String> f = pendingCode;
        pendingCode = null;
        if (f != null) {
            set(Phase.APPROVE);
            f.complete(code == null ? "" : code.trim());
        }
    }

    public synchronized void cancel() {
        SteamDownloadSpike dl = active;
        if (dl != null) dl.cancel();
    }

    /** Back to the start after a failure the player has seen. */
    public synchronized void reset() {
        if (!isRunning()) { phase = Phase.IDLE; error = null; }
    }

    // ---- downloader callbacks (background threads) ----

    @Override
    public CompletableFuture<String> requestSteamGuardCode(boolean previousWrong, String email) {
        CompletableFuture<String> f = new CompletableFuture<>();
        synchronized (this) {
            pendingCode = f;
            codeWasWrong = previousWrong;
            codeEmail = email;
        }
        set(Phase.CODE);
        return f;
    }

    @Override
    public void onProgress(String message) {
        // The log stays in logcat: the screen shows only the phase, the percent and the time left.
        if (message != null && message.startsWith("Slow connection")) { slow = true; notifyView(); }
        if (message != null && message.startsWith("Connected")) { slow = false; notifyView(); }
        if (phase == Phase.SIGNING_IN && message != null && message.startsWith("Approve")) set(Phase.APPROVE);
        // A dropped connection throws that request away: say "signing in" again until the next
        // request has really gone out, so nobody approves one nothing is listening for.
        if (phase == Phase.APPROVE && message != null && (message.startsWith("Sign-in interrupted")
                || message.startsWith("Connection lost") || message.startsWith("Connected. Signing in"))) {
            set(Phase.SIGNING_IN);
        }
        if (!signInOnly && message != null && message.startsWith("Logged on")) set(Phase.DOWNLOADING);
    }

    @Override
    public void onSignedIn(String accountName, String refreshToken) {
        if (app != null) SteamAccount.save(app, accountName, refreshToken);
        if (!signInOnly) set(Phase.DOWNLOADING);
    }

    @Override
    public void onSessionRejected() {
        sessionRejected = true;
        if (app != null) SteamAccount.signOut(app);
    }

    @Override
    public void onBuild(String version, long build) {
        buildVersion = version;
        notifyView();
    }

    @Override
    public synchronized void onExpansions(List<String> names) {
        expansions.clear();
        expansions.addAll(names);
        notifyView();
    }

    /** Per depot, 0..1: the game's own depot and the expansions' (keyed by depot id). */
    private float gameFraction;
    private final java.util.Map<Integer, Float> expansionFractions = new java.util.HashMap<>();

    @Override
    public void onDepotPercent(int depotId, boolean gameDepot, float fraction) {
        int total;
        synchronized (this) {
            if (gameDepot) gameFraction = fraction;
            else expansionFractions.put(depotId, fraction);
            // The game is most of the download; the expansions share the rest. Each depot's own
            // fraction only grows, so the overall figure never goes backwards.
            int n = Math.max(expansions.size(), expansionFractions.size());
            float sum = 0f;
            for (float f : expansionFractions.values()) sum += f;
            float overall = n == 0 ? gameFraction : 0.6f * gameFraction + 0.4f * sum / n;
            total = Math.round(overall * 100f);
        }
        updatePercent(total);
    }

    @Override
    public void onPercent(int p) {
        // Per-depot figure: onDepotPercent combines the depots into one.
    }

    private void updatePercent(int p) {
        long now = SystemClock.elapsedRealtime();
        int clamped = Math.max(0, Math.min(100, p));
        if (percentStartAt == 0 || clamped < percentStart) { percentStartAt = now; percentStart = clamped; }
        int gained = clamped - percentStart;
        long spent = now - percentStartAt;
        etaMillis = gained >= 2 && spent > 5000 ? spent * (100 - clamped) / gained : -1;
        if (clamped != percent) {
            percent = clamped;
            notifyView();
            Context c = app;
            if (c != null) DownloadKeepAliveService.progress(c, c.getString(com.rimdroid.R.string.pd_dl_game),
                    clamped, PdUi.timeLeft(c, etaMillis));
        }
    }

    @Override
    public void onGameFolder(File dir) {
        set(Phase.INSTALLING);
        String name = AppStorage.freeDefaultInstanceName();
        listenForInstall(name);
        InstallerService.startInstallInstance(app, dir.getAbsolutePath(), name);
    }

    @Override
    public void onDone(String message) {
        active = null;
        if (phase == Phase.INSTALLING) return;   // the installer reports the end
        if (signInOnly && "Signed in.".equals(message) && app != null && SteamAccount.isSignedIn(app)) {
            DownloadKeepAliveService.stop(app);
            set(Phase.DONE);
            return;
        }
        if (app != null) DownloadKeepAliveService.stop(app);
        fail(message);
    }

    // ---- install ----

    private void listenForInstall(String name) {
        main.post(() -> {
            installReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    boolean ok = InstallerService.BROADCAST_DONE.equals(i.getAction())
                            && i.getBooleanExtra(InstallerService.EXTRA_SUCCESS, false);
                    try { app.unregisterReceiver(this); } catch (Exception ignored) { }
                    installReceiver = null;
                    DownloadKeepAliveService.stop(app);
                    if (ok) {
                        com.rimdroid.game.GameInstanceManager.requireSingleton().reload();
                        com.rimdroid.LauncherPreferences.requireSingleton()
                                .setLastInstanceName(previousLast != null ? previousLast : name);
                        if (previousLast != null) GameCopies.added(name);   // Home offers to switch
                        set(Phase.DONE);
                        if (SettingsPage.readyNotices()) DownloadKeepAliveService.ready(app,
                                app.getString(com.rimdroid.R.string.pd_dl_game_ready), app.getString(com.rimdroid.R.string.pd_dl_tap_to_play));
                    } else {
                        String why = i.getStringExtra(InstallerService.EXTRA_MESSAGE);
                        if (fromFile && GameFileError.of(why) == GameFileError.PARTS_MISSING) dropCopy(name, why);
                        else fail(why);
                    }
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(InstallerService.BROADCAST_DONE);
            f.addAction(InstallerService.BROADCAST_ERROR);
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(installReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            else app.registerReceiver(installReceiver, f);
        });
    }

    /**
     * The installer leaves a copy with parts of the game missing where it is, as the one Home plays,
     * so the player can add the files. Nothing in these screens can do that: Home would offer a Play
     * that can't work, also after a good copy was added. So it goes again, with the room it took, and
     * Home keeps the copy it had. The file it came from stays.
     */
    private void dropCopy(String name, String why) {
        com.rimdroid.LauncherPreferences.requireSingleton().setLastInstanceName(previousLast != null ? previousLast : "");
        new Thread(() -> {
            // Walked without following links: only what is inside the copy itself.
            try (java.util.stream.Stream<java.nio.file.Path> all =
                         java.nio.file.Files.walk(AppStorage.requireSingleton().getInstanceDir(name).toPath())) {
                all.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
            } catch (java.io.IOException | RuntimeException e) {
                Log.w(TAG, "an incomplete copy stayed", e);
            }
            main.post(() -> {
                com.rimdroid.game.GameInstanceManager.requireSingleton().reload();
                fail(why);
            });
        }, "rd-premium-drop").start();
    }

    /** Room a first download needs at the least: the game (about 1 GB) and some to spare.
     *  Owned expansions add to it; those are only known once Steam has answered. */
    static final long SETUP_ROOM = 1_300_000_000L;
    /** An error that starts with this means the phone ran out of room (free bytes follow). */
    public static final String NO_ROOM = "No room: ";
    /** An error that starts with this means the picked game is older than RimWorld 1.7 (its version follows). */
    public static final String OLD_GAME = "Old game: ";

    /** The phone filled up (here or in the installer): the room message, not a raw "ENOSPC". */
    static String roomError(String message) {
        if (message == null || message.startsWith(NO_ROOM)) return message;
        if (message.contains("ENOSPC") || message.contains("No space left")) {
            File home = new File(com.rimdroid.AppStorage.requireSingleton().getHomePath());
            return NO_ROOM + home.getUsableSpace();
        }
        return message;
    }

    private void fail(String message) {
        Log.w(TAG, "setup failed: " + message);
        message = roomError(message);
        error = message;
        set(Phase.FAILED);
    }

    private void set(Phase p) {
        if (p == Phase.IDLE || p == Phase.FAILED) slow = false;
        phase = p;
        shareStep(p);
        notifyView();
    }

    /** The setup's steps, only when the player shares them (off by default). */
    private void shareStep(Phase p) {
        Context c = app;
        if (c == null || signInOnly) return;
        switch (p) {
            case SIGNING_IN: SetupReport.enter(c, source, "signin"); break;
            case APPROVE: SetupReport.enter(c, source, "approve"); break;
            case CODE: SetupReport.enter(c, source, "code"); break;
            case DOWNLOADING: SetupReport.enter(c, source, SetupReport.COPY.equals(source) ? "copy" : "download"); break;
            case INSTALLING: SetupReport.enter(c, source, "install"); break;
            case DONE: SetupReport.done(c); break;
            case FAILED: SetupReport.failed(c, SetupReport.error(error, fromFile, sessionRejected)); break;
            default:
        }
    }

    private void notifyView() {
        main.post(() -> { View v = view; if (v != null) v.onSetupChanged(this); });
    }
}
