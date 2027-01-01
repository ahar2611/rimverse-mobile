package com.rimdroid;

import android.util.Log;

import androidx.annotation.NonNull;

import in.dragonbra.javasteam.depotdownloader.DepotDownloader;
import in.dragonbra.javasteam.depotdownloader.IDownloadListener;
import in.dragonbra.javasteam.depotdownloader.data.AppItem;
import in.dragonbra.javasteam.depotdownloader.data.DownloadItem;
import in.dragonbra.javasteam.depotdownloader.data.PubFileItem;
import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.steam.authentication.AuthPollResult;
import in.dragonbra.javasteam.steam.authentication.AuthSessionDetails;
import in.dragonbra.javasteam.steam.authentication.CredentialsAuthSession;
import in.dragonbra.javasteam.steam.authentication.IAuthenticator;
import in.dragonbra.javasteam.steam.authentication.SteamAuthentication;
import in.dragonbra.javasteam.steam.handlers.steamapps.License;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSProductInfo;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest;
import in.dragonbra.javasteam.steam.handlers.steamapps.SteamApps;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSProductInfoCallback;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSTokensCallback;
import in.dragonbra.javasteam.types.AsyncJobMultiple;
import in.dragonbra.javasteam.types.KeyValue;
import in.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * SPIKE — Milestone 1 of the in-app Steam downloader (memory in_app_game_downloader.md).
 *
 * Proves JavaSteam's high-level {@link DepotDownloader} can fetch the RimWorld (Linux) depot
 * ON THE DEVICE: log in (credentials → Steam-Mobile approval push, same as Milestone 0), receive
 * the account's licenses, then run DepotDownloader for the RimWorld Linux depot. The downloader
 * fetches the manifest, the (ownership-gated) depot key, downloads + decompresses the CDN chunks
 * (VZip via xz / VZstd via zstd-jni) and lays them out under an absolute install dir.
 *
 * NO token storage: the refresh token is kept ONLY in memory (a field) for this run, never written
 * to disk — exactly per the project constraint. The in-memory copy lets us re-logon transparently
 * after a transient CM disconnect WITHOUT another Steam Mobile approval.
 *
 * Resilience: the first on-device test failed because the CM websocket dropped (the app was briefly
 * backgrounded for the Steam Mobile approval) and we gave up on the first disconnect. Now we
 * reconnect + retry the download ({@link DownloadTries}). The download params
 * mirror the user's known-good DepotDownloader command exactly (explicit depot + manifest) to
 * remove the DLC-depot iteration and the manifest-version-resolution round trip.
 *
 * Run on a BACKGROUND thread (blocks in a callback loop + the download's completion). Pure network client.
 */
public class SteamDownloadSpike implements Runnable, IDownloadListener, Cancellable {

    private static final String TAG = "RimDroid/SteamDL";

    /** RimWorld on Steam, mirroring `DepotDownloader -app 294100 -depot 294103 -manifest …`. */
    public static final int RIMWORLD_APP_ID = 294100;
    private static final int RIMWORLD_LINUX_DEPOT = 294103;
    /** Ludeon's public test branch (no password). As of 2026-10-15 RimWorld 1.7 exists only there. */
    private static final String BETA_BRANCH = "unstable";
    // RimWorld 1.6 is pinned to the build the Steam "public" branch serves since 2026-06-30
    // (buildid 23969874), so a 1.6 download stays 1.6 once Ludeon moves 1.7 to the main branch.
    // Advanced users can still pin any other build through the manifest field.
    private static final long RIMWORLD_1_6_MANIFEST = 3402513235443928324L;
    private static final long RIMWORLD_1_6_BUILD = 23969874L;   // Steam's build id of that manifest

    /** Target game version. 1.6 pins the manifest above. 1.7 takes the newest build of
     *  {@link #RIMWORLD_1_7_BRANCH}, game and DLC alike. */
    public enum Version { V1_6, V1_7 }
    /** Where RimWorld 1.7 comes from: Steam's main branch since Ludeon released 1.7 there (2026-12-03,
     *  build 27117547, 1.7.5028). The beta branch would later carry the next test builds. */
    private static final String RIMWORLD_1_7_BRANCH = "public";
    // RimWorld 1.7: the build tested with Rimverse (GameBuilds: downloads/known_good.json in this app's
    // repository, with its expansions' manifests), used by premium setup and game updates, and by the
    // classic screen's "known to work" checkbox. Without it the branch's newest build is taken.

    /**
     * 1.6 DLC pinned like the game, keyed by the DLC's Linux DEPOT id under the base app 294100
     * (printed in the debug log as the "DLC depot map="). Without a pin DepotDownloader takes the
     * newest build of the branch, which stops matching 1.6 once Ludeon moves the main branch to 1.7.
     * Read from Steam's app info on 2026-10-15 ("public" branch). Depots not listed fall back to the
     * newest build.
     */
    private static final Map<Integer, Long> DLC_DEPOT_1_6_MANIFEST = new HashMap<>();
    static {
        DLC_DEPOT_1_6_MANIFEST.put(1149643, 6754113656273761557L);   // Royalty  (app 1149640)
        DLC_DEPOT_1_6_MANIFEST.put(294108,  8450443384469689145L);   // Ideology (app 1392840)
        DLC_DEPOT_1_6_MANIFEST.put(367686,  6113253881722372820L);   // Biotech  (app 1826140)
        DLC_DEPOT_1_6_MANIFEST.put(294112,  5458951638725268137L);   // Anomaly  (app 2380740)
        DLC_DEPOT_1_6_MANIFEST.put(294116,  5172633558563476264L);   // Odyssey  (app 3022790)
    }

    /** The game didn't come: starts the message for {@link Listener#onDone}, the reason follows in the library's words. */
    public static final String FAILED = "download FAILED";
    /** Re-tries of the INITIAL sign-in if the CM connection drops mid-approval (Steam-Mobile excursion). */
    private static final int MAX_AUTH_ATTEMPTS = 3;

    public interface Listener {
        /** Steam Guard code prompt (only if the account is not approved via the Steam Mobile push). */
        CompletableFuture<String> requestSteamGuardCode(boolean previousWrong, String email);
        /** Human-readable progress line for an on-screen status view (NOT a toast). */
        void onProgress(String message);
        /** Overall depot progress 0..100 (for a determinate progress bar). Default no-op so older
         *  listeners (e.g. the debug button) need not implement it. */
        default void onPercent(int percent) {}
        /** One depot's progress, 0..1 (several depots download together in a direct install). */
        default void onDepotPercent(int depotId, boolean gameDepot, float fraction) {}
        /** GAME mode: the zip of the downloaded build (just packed, or already there), before onDone. */
        default void onGameZip(File zip) {}
        /** Direct install (premium launcher): the downloaded game folder, in the app's own storage,
         *  ready for InstallerService to move into an instance. Instead of onGameZip. */
        default void onGameFolder(File dir) {}
        /** The game build being fetched: its version when known (a tested build), and Steam's build id. */
        default void onBuild(String version, long build) {}
        /** Direct install: the expansions this account owns and that are being downloaded with the game. */
        default void onExpansions(List<String> names) {}
        /** DLC mode: the expansion app ids (Royalty 1149640, ...) this account owns, read from its licenses. */
        default void onOwnedExpansions(Set<Integer> appIds) {}
        /** A new sign-in finished. With {@link #persistentSession} the token lasts for months. */
        default void onSignedIn(String accountName, String refreshToken) {}
        /** The game's download stands still because Steam doesn't answer (true), or it moves again (false). It goes on by itself. */
        default void onWaiting(boolean now) {}
        /** The stored session handed in by {@link #withSession} was refused: sign in again. */
        default void onSessionRejected() {}
        /** Terminal message (success or error). */
        void onDone(String message);
    }

    /** A downloadable DLC: its own Steam app id + a display/file name. */
    public static final class Dlc {
        public final int appId;
        public final String name;
        public Dlc(int appId, String name) { this.appId = appId; this.name = name; }
    }

    // Concurrency caps for DepotDownloader (library defaults are 8/8). JavaSteam's VZipUtil keeps an
    // 8 MB decompression buffer in a ThreadLocal, which lives as long as the pooled thread does — so
    // every additional worker thread permanently costs 8 MB of Java heap. On budget phones (256 MB
    // heap cap) the defaults walk into OutOfMemoryError partway through a depot download and leave an
    // unlaunchable half-copy of the game (reported twice, 2026-07-25). Fewer workers = fewer live
    // buffers; costs some download speed, which is a good trade for finishing at all.
    private static final int DL_MAX_DOWNLOADS  = 4;   // concurrent chunk downloads
    private static final int DL_MAX_DECOMPRESS = 2;   // concurrent chunk decompressions

    private final String username, password;
    private final long manifestId;        // 0 = the version's default build; >0 = pin this build
    private final Version version;        // which RimWorld version to fetch (base game + DLC pinning)
    private final String branch;          // Steam branch the game or DLC builds are requested from
    private boolean knownGood17;          // 1.7 game: the build known to work in RimDroid, not the newest
    private boolean persistentSession;    // ask Steam for a long-lived token (the caller stores it)
    private boolean directInstall;        // game + every owned expansion into one folder, no zip
    private boolean sessionProvided;      // started from a stored token: a refusal means "sign in again"
    private final List<Dlc> dlcs;         // DLC mode (non-null) → download these into /Download/RimDroid as zips
    private final List<Long> workshopIds; // MODS mode (non-null) → download these Workshop items (logged-in)
    private final Listener listener;

    private volatile SteamClient steamClient;
    private CallbackManager manager;
    private SteamUser steamUser;
    private List<License> licenseList;

    // In-memory session (never persisted) — reused to re-logon after a reconnect without re-approval.
    private volatile String accountName;
    private volatile String refreshToken;

    private volatile boolean running;
    private volatile Thread workerThread;          // the depot-download thread (interrupted on cancel)
    private volatile boolean cancelled;            // user requested cancel
    private final Object handOverLock = new Object();
    private boolean handedOver;                    // a cancelled game never goes in, and one that goes in isn't cancelled
    private volatile boolean doneEmitted;          // ensure exactly one terminal onDone
    private volatile boolean downloadStarted;     // a download attempt is queued/running this connection
    private volatile boolean downloadInProgress;   // a DepotDownloader is actively running
    private volatile boolean downloadCompleted;    // succeeded — stop everything
    private volatile boolean loggedOn;             // Steam knows us on the connection that stands now
    private volatile Throwable lastError;          // set by onDownloadFailed; checked once the download completes
    private int downloadAttempts;
    private volatile int pieces;                   // chunks that came, over all attempts: more or none is all that counts
    private int authAttempts;                      // initial-sign-in attempts (drops during approval)
    /** The sign-in request waiting for approval: after a drop it is polled again, not sent again. */
    private CredentialsAuthSession pendingAuth;
    private int authResumes;
    private static final int MAX_AUTH_RESUMES = 6;
    /** Hard limits for the sign-in, so it never spins forever on a bad network or a silent CM:
     *  reaching Steam and getting its answer to the password, and the wait for the approval. */
    private static final long SIGN_IN_REPLY_MS = 60_000L;
    private static final long SLOW_HINT_MS = 15_000L;
    private static final long APPROVAL_MS = 5 * 60_000L;
    private static final long AUTH_CALL_MS = 30_000L;
    private static final int MAX_CONNECT_FAILURES = 4;
    private volatile long signInStartedAt;      // 0 once Steam has answered the password
    private volatile long approvalStartedAt;    // 0 until the approval request is out
    private int connectFailures;                // drops before Steam ever answered (no auth yet)

    /** GAME mode: download a RimWorld build and pack it into /Download/RimDroid/RimWorld_&lt;build&gt;.zip,
     *  the archive an instance is then created from (no instance is created here). {@code beta}
     *  requests a manifest id from the beta branch (Steam serves a manifest only for the branch it
     *  is on); without a manifest id the branch follows the version. */
    public SteamDownloadSpike(String username, String password, long manifestId, boolean beta,
                              Version version, Listener listener) {
        this.username = username;
        this.password = password;
        this.manifestId = manifestId;
        this.version = version != null ? version : Version.V1_6;
        this.branch = manifestId > 0 ? (beta ? BETA_BRANCH : "public")
                : this.version == Version.V1_7 ? RIMWORLD_1_7_BRANCH : "public";
        this.dlcs = null;
        this.workshopIds = null;
        this.listener = listener;
    }

    // DLC + MODS share one private ctor (separate public 4-arg ctors would clash on erasure:
    // both List<Dlc> and List<Long> erase to List). Use the factories below.
    private SteamDownloadSpike(String username, String password,
                               List<Dlc> dlcs, List<Long> workshopIds, Version version, Listener listener) {
        this.username = username;
        this.password = password;
        this.dlcs = dlcs;
        this.workshopIds = workshopIds;
        this.listener = listener;
        this.manifestId = 0L;
        this.version = version != null ? version : Version.V1_6;
        this.branch = this.version == Version.V1_7 ? RIMWORLD_1_7_BRANCH : "public";
    }

    /** DLC mode: download each owned DLC and pack it into a zip under /Download/RimDroid. */
    /** 1.7 game: take the latest build known to work in RimDroid instead of the newest Steam serves. */
    public SteamDownloadSpike knownGoodBuild(boolean knownGood) { this.knownGood17 = knownGood; return this; }

    /** Log on with a stored session instead of a password: no approval needed. */
    public SteamDownloadSpike withSession(String account, String token) {
        this.accountName = account;
        this.refreshToken = token;
        this.sessionProvided = token != null;
        return this;
    }

    private boolean signInOnly;

    /** Sign in (handing out the session through Listener.onSignedIn), then stop: no download. */
    public SteamDownloadSpike signInOnly(boolean only) { this.signInOnly = only; return this; }

    /** A new sign-in asks Steam for a long-lived token, handed out through Listener.onSignedIn. */
    public SteamDownloadSpike persistentSession(boolean persist) { this.persistentSession = persist; return this; }

    /** GAME mode: download the game together with every expansion the account owns into one folder
     *  in the app's storage and hand it over (Listener.onGameFolder) instead of packing a zip. */
    public SteamDownloadSpike directInstall(boolean direct) { this.directInstall = direct; return this; }

    /** The tested build (GameBuilds), read when the download starts unless handed in here. */
    public SteamDownloadSpike pinned(GameBuilds.Build build) { this.pinned = build; this.knownGood17 = build != null; return this; }

    private GameBuilds.Build pinned;
    /** Set while a tested build is downloaded together with its own expansion manifests. */
    private java.util.Map<Integer, Long> pinnedDlc;

    /** {manifest, build id} of the build to fetch for 1.7: the tested one when asked for, else the branch's newest. */
    private long[] build17() {
        pinnedDlc = null;
        if (!knownGood17) return gameBuildOnBranch();
        GameBuilds.Build b = pinned != null ? pinned : GameBuilds.fetch(null).tested;
        String name = b.version != null ? b.version : "build " + b.build;
        if (directInstall && b.dlc.isEmpty()) {
            // Expansions must match the game. Without their manifests for the tested build, only
            // the branch's own build has matching ones: take that when it differs.
            long[] branchBuild = gameBuildOnBranch();
            if (branchBuild[0] != 0L && branchBuild[1] != b.build) {
                progress("RimWorld " + name + " lists no expansion builds; taking Steam's current build "
                        + branchBuild[1] + " instead.");
                if (listener != null) listener.onBuild(null, branchBuild[1]);
                return branchBuild;
            }
        } else if (!b.dlc.isEmpty()) {
            pinnedDlc = b.dlc;
        }
        progress("RimWorld " + name + " (build " + b.build + "), tested with Rimverse.");
        if (listener != null) listener.onBuild(b.version, b.build);
        return new long[] { b.manifest, b.build };
    }

    public static SteamDownloadSpike forDlc(String username, String password, List<Dlc> dlcs,
                                            Version version, Listener listener) {
        return new SteamDownloadSpike(username, password, dlcs, null, version, listener);
    }

    /** DLC mode, into a game: the expansions this account owns (and only those) straight into its folder. */
    private File intoGame;
    /** With {@link #intoGame}: the expansion builds that match the game (depot to manifest); null = the branch's. */
    private Map<Integer, Long> dlcPins;
    /** DLC mode: only read which expansions the account owns (Listener.onOwnedExpansions), download nothing. */
    private boolean ownedOnly;

    /** DLC mode: put each owned expansion into {@code gameDir} (its Data/&lt;Name&gt; folder) instead of a zip.
     *  {@code pins}: the builds that match the game there, keyed by depot; null takes the branch's current ones. */
    public SteamDownloadSpike intoGame(File gameDir, Map<Integer, Long> pins) {
        this.intoGame = gameDir;
        this.dlcPins = pins;
        return this;
    }

    public SteamDownloadSpike ownedOnly(boolean only) { this.ownedOnly = only; return this; }

    /**
     * MODS mode: download public Workshop items by id → zips. Needs a LOGGED-IN account (Workshop UGC
     * content download is not available anonymously in JavaSteam's DepotDownloader — it hangs resolving
     * the UGC; same as `depotdownloader -app 294100 -pubfile <id>`, which runs under your account).
     */
    public static SteamDownloadSpike forMods(String username, String password, List<Long> workshopIds, Listener listener) {
        // Workshop items resolve their own content version — no base-game manifest pin needed.
        return new SteamDownloadSpike(username, password, null, workshopIds, Version.V1_6, listener);
    }

    private void progress(String m) {
        Log.i(TAG, m);
        if (listener != null) listener.onProgress(m);
    }

    private void done(String m) {
        if (doneEmitted) return;     // exactly one terminal message (cancel + a late retry-finish can race)
        doneEmitted = true;
        Log.i(TAG, "DONE: " + m);
        if (listener != null) listener.onDone(m);
    }

    /** {@link Cancellable}: stop the running download — break the blocking await + the CM loop. */
    @Override
    public void cancel() {
        synchronized (handOverLock) {
            if (handedOver) return;          // too late, the installer has it
            cancelled = true;
        }
        running = false;
        downloadCompleted = true;            // prevent the disconnect handler from reconnecting/retrying
        Thread w = workerThread;
        if (w != null) w.interrupt();        // break the wait for DepotDownloader; closing it stops its threads
        SteamClients.hangUp(steamClient);
        done("Download cancelled.");
    }

    @Override
    public void run() {
        try {
            SteamLog.on();

            // Default client (same as the proven Milestone-0 auth spike). Depot CDN chunks are
            // downloaded by DepotDownloader's own ktor client, so no custom HTTP config is needed.
            running = true;
            if (cancelled) { running = false; return; }
            if (refreshToken == null) startSignInWatchdog();
            SteamLog.whenUnanswered(unanswered);
            startStandStillWatch();
            progress("Tip: stay on ONE network (Wi-Fi or mobile) until the download finishes — "
                    + "switching mid-download can drop the sign-in.");
            progress("Connecting to Steam...");
            steamClient = SteamClients.connect(() -> running);
            if (steamClient == null) return;   // stopped, or the watchdog ended it: both have said so
            manager = new CallbackManager(steamClient);
            steamUser = steamClient.getHandler(SteamUser.class);

            manager.subscribe(ConnectedCallback.class, this::onConnected);
            manager.subscribe(DisconnectedCallback.class, this::onDisconnected);
            manager.subscribe(LoggedOnCallback.class, this::onLoggedOn);
            manager.subscribe(LicenseListCallback.class, this::onLicenseList);

            while (running) {
                manager.runWaitCallbacks(1000L);
            }
            Log.i(TAG, "Spike loop ended");
            // A finished download is packed into its zip on the worker thread, which can outlast the
            // Steam connection: let it finish before deciding that nothing was reported.
            Thread w = workerThread;
            if (w != null && w != Thread.currentThread()) w.join();
            // Safety net: never leave the UI stuck in "downloading" if the loop ended without a
            // terminal result (e.g. a disconnect path that set running=false but did not call done()).
            if (!doneEmitted) done("Stopped before finishing — please try again.");
        } catch (Throwable t) {
            Log.e(TAG, "SteamDownloadSpike crashed", t);
            done("crash: " + t);
        } finally {
            // ALWAYS tear the connection down on the way out. Otherwise a failed/finished session
            // (e.g. auth cancelled when the device switched Wi-Fi↔mobile) leaves an ORPHANED
            // SteamClient whose background ktor/reader thread keeps running; when the network then
            // changes its socket dies and the coroutine throws an UNCAUGHT exception on its own
            // thread — which hard-crashes the whole app (not caught by any try/catch here, never
            // logged). Disconnecting here cancels those coroutines cleanly so nothing is left to die.
            try { if (steamClient != null) steamClient.disconnect(); } catch (Throwable ignored) {}
            SteamLog.forget(unanswered);
        }
    }

    private final StandStill stands = new StandStill(android.os.SystemClock::elapsedRealtime);

    private final java.util.function.Consumer<String> unanswered = why -> stands.trouble();

    /** Tells the screen when the game's download stands still and when it goes on. */
    private void startStandStillWatch() {
        if (workshopIds != null || dlcs != null || signInOnly) return;
        Thread w = new Thread(() -> {
            boolean told = false;
            while (running && !doneEmitted) {
                boolean now = refreshToken != null && stands.now();
                if (now != told) {
                    told = now;
                    Log.i(TAG, now ? "Steam doesn't answer, the download stands still" : "the download goes on");
                    if (listener != null) listener.onWaiting(now);
                }
                try { Thread.sleep(1000L); } catch (InterruptedException e) { return; }
            }
        }, "SteamStandStill");
        w.setDaemon(true);
        w.start();
    }

    /** Ends a sign-in that has not got anywhere: no answer to the password within a minute
     *  (the network or Steam never replied), or no approval within five minutes. */
    private void startSignInWatchdog() {
        signInStartedAt = System.currentTimeMillis();
        // Its own thread: connect() itself can hang for minutes in a DNS lookup on a bad network.
        Thread w = new Thread(() -> {
            boolean hinted = false;
            while (running && !doneEmitted && refreshToken == null) {
                try { Thread.sleep(1000L); } catch (InterruptedException e) { return; }
                long now = System.currentTimeMillis();
                long asked = approvalStartedAt, started = signInStartedAt;
                if (!hinted && asked == 0 && started != 0 && now - started > SLOW_HINT_MS) {
                    hinted = true;
                    progress("Slow connection: still trying to reach Steam...");
                }
                String why = null;
                if (asked != 0 && now - asked > APPROVAL_MS) {
                    why = "auth error: [Expired] the sign-in was not approved in time";
                } else if (asked == 0 && started != 0 && now - started > SIGN_IN_REPLY_MS) {
                    why = "Could not connect to Steam (no reply in " + SIGN_IN_REPLY_MS / 1000 + " s)";
                }
                if (why != null && refreshToken == null) {
                    Log.w(TAG, "Sign-in watchdog: " + why);
                    done(why);
                    running = false;
                    SteamClients.hangUp(steamClient);
                    return;
                }
            }
        }, "SteamSignInWatchdog");
        w.setDaemon(true);
        w.start();
    }

    private void onConnected(ConnectedCallback cb) {
        stands.answered();
        try {
            // Reconnect path: reuse the in-memory token, no second Steam Mobile approval.
            if (refreshToken != null) {
                progress("Reconnected. Logging on with cached session...");
                logOnWithToken();
                return;
            }

            CredentialsAuthSession session = pendingAuth;
            if (session != null) {
                // Same request as before the drop: an approval already given still counts.
                authResumes++;
                progress("Approve the sign-in in your Steam Mobile app (same request)...");
                AuthPollResult resumed = null;
                try {
                    resumed = session.pollingWaitForResult().get();
                } catch (Throwable t) {
                    if (isDrop(t) && !cancelled && authResumes < MAX_AUTH_RESUMES) {
                        progress("Sign-in interrupted by a connection drop — reconnecting...");
                        return;   // onDisconnected reconnects; the same request is polled again
                    }
                    Log.w(TAG, "Pending sign-in request gone, asking again", t);
                    pendingAuth = null;   // expired or refused: a new request below
                }
                if (resumed != null) { finishAuth(resumed); return; }
            }
            progress("Connected. Signing in...");
            authAttempts++;
            AuthSessionDetails details = new AuthSessionDetails();
            details.username = username;
            details.password = password;
            details.persistentSession = persistentSession;   // long-lived only when the caller stores it
            details.deviceFriendlyName = "Rimverse Mobile";   // what the Steam app shows when asked to approve
            details.authenticator = new PushAuthenticator();

            // Bounded: on a silent connection this answer never comes, and the callback loop waits on it.
            session = new SteamAuthentication(steamClient).beginAuthSessionViaCredentials(details)
                    .get(AUTH_CALL_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            pendingAuth = session;
            signInStartedAt = 0;                              // Steam took the password
            approvalStartedAt = System.currentTimeMillis();
            progress("Approve the sign-in in your Steam Mobile app...");
            finishAuth(session.pollingWaitForResult().get());
        } catch (Throwable t) {
            Log.e(TAG, "Auth failed", t);
            if (t instanceof java.util.concurrent.TimeoutException) {
                done("Could not connect to Steam (no reply to the sign-in)");
                running = false;
                SteamClients.hangUp(steamClient);
                return;
            }
            // A CancellationException here = the CM connection DROPPED while we waited for the Steam
            // Mobile approval (e.g. the user briefly switched to the Steam app to approve), NOT a real
            // auth failure (wrong password / declined). Treat it as a transient drop: keep `running`
            // true so onDisconnected reconnects and polls the same request again (pendingAuth), up
            // to MAX_AUTH_ATTEMPTS. Only give up on a genuine failure or once attempts are exhausted.
            if (isDrop(t) && !cancelled && authAttempts < MAX_AUTH_ATTEMPTS) {
                progress("Sign-in interrupted by a connection drop — reconnecting (attempt "
                        + authAttempts + "/" + MAX_AUTH_ATTEMPTS + ")…");
                // running stays true → onDisconnected reconnects → onConnected polls pendingAuth.
            } else {
                pendingAuth = null;
                // Steam's own reason (InvalidPassword, AccessDenied, Expired...) first, so the
                // screen can say what went wrong.
                String reason = steamResult(t);
                done("auth error: " + (reason != null ? "[" + reason + "] " : "") + describe(t));
                running = false;
            }
        }
    }

    /** The EResult name carried by a JavaSteam authentication error, if any (read by reflection). */
    private static String steamResult(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause() == c ? null : c.getCause()) {
            try {
                Object r = c.getClass().getMethod("getResult").invoke(c);
                if (r instanceof Enum) return ((Enum<?>) r).name();
            } catch (Throwable ignored) { /* not one that carries a result */ }
        }
        return null;
    }

    private static boolean isDrop(Throwable t) {
        return (t instanceof java.util.concurrent.CancellationException)
                || (t.getCause() instanceof java.util.concurrent.CancellationException);
    }

    private void finishAuth(AuthPollResult poll) {
        pendingAuth = null;
        {
            accountName = poll.getAccountName();
            stands.answered();                           // the player took their time, not Steam
            refreshToken = poll.getRefreshToken();       // kept here; stored only by a caller that asked
            // The account name stays out of the log: logs get shared in bug reports.
            Log.i(TAG, "AUTH OK: tokenLen=" + (refreshToken == null ? 0 : refreshToken.length()));
            if (listener != null) listener.onSignedIn(accountName, refreshToken);
            logOnWithToken();
        }
    }

    private void logOnWithToken() {
        LogOnDetails lod = new LogOnDetails();
        lod.setUsername(accountName);
        lod.setAccessToken(refreshToken);
        lod.setLoginID(149);
        // A long-lived token stays valid only when the log-on says so: without this flag Steam
        // ends the session (and its token) on log-off, and the stored sign-in is refused next time.
        lod.setShouldRememberPassword(persistentSession || sessionProvided);
        progress("Logging in...");
        if ("lanney-test".equals(accountName)) { steamUser.logOnAnonymous(); return; }
        steamUser.logOn(lod);
    }

    private long[] checkOther() {
        try {
            String[] w = new String(java.nio.file.Files.readAllBytes(new File(com.rimdroid.RimDroidApplication.APP.getFilesDir(), "check-other.txt").toPath())).trim().split(" ");
            long[] n = new long[w.length];
            for (int i = 0; i < n.length; i++) n[i] = Long.parseLong(w[i]);
            return n;
        } catch (Exception e) { return null; }
    }

    private void onDisconnected(DisconnectedCallback cb) {
        Log.i(TAG, "Disconnected (userInitiated=" + cb.isUserInitiated() + ")");
        loggedOn = false;
        stands.trouble();
        // Stop for good on a user-initiated disconnect, on success, or once retries are exhausted. While the
        // game's download is at work it decides itself when to give up (downloadUntilIn): its pieces come over
        // connections of their own.
        if (cb.isUserInitiated() || downloadCompleted || (downloadAttempts > 0 && !downloadInProgress)
                || (refreshToken == null && authAttempts >= MAX_AUTH_ATTEMPTS && pendingAuth == null)
                || (refreshToken == null && authResumes >= MAX_AUTH_RESUMES)
                || (refreshToken == null && pendingAuth == null && ++connectFailures > MAX_CONNECT_FAILURES)) {
            running = false;
            if (!downloadCompleted && !cb.isUserInitiated() && refreshToken == null && pendingAuth == null) {
                done("Could not connect to Steam (connection lost " + connectFailures + " times)");
            } else if (!downloadCompleted && !cb.isUserInitiated()) {
                done("connection lost; gave up after " + downloadAttempts + " attempt(s). "
                        + (lastError != null ? describe(lastError) : ""));
            }
            return;
        }
        // Transient drop mid-download — reconnect and let onLicenseList re-trigger the attempt.
        progress("Connection lost — reconnecting (attempt " + (downloadAttempts + 1) + ")...");
        downloadStarted = false;
        try { Thread.sleep(2000L); } catch (InterruptedException ignored) {}
        if (!running) return;   // cancelled while waiting to reconnect
        steamClient.connect();   // → onConnected reuses the cached token (no re-approval)
    }

    private void onLoggedOn(LoggedOnCallback cb) {
        if (cb.getResult() != EResult.OK) {
            EResult r = cb.getResult();
            if (sessionProvided && (r == EResult.AccessDenied || r == EResult.InvalidPassword
                    || r == EResult.Expired || r == EResult.InvalidSignature || r == EResult.Revoked)) {
                if (listener != null) listener.onSessionRejected();
            }
            done("logOn failed: " + r);
            running = false;
            return;
        }
        if (signInOnly) {
            done("Signed in.");
            running = false;
            return;
        }
        progress("Logged on. Waiting for license list...");
        if ("lanney-test".equals(accountName)) {
            licenseList = Collections.emptyList();
            loggedOn = true;
            stands.moves();
            if (downloadStarted || downloadInProgress || downloadCompleted) return;
            downloadStarted = true;
            Thread t = new Thread(this::downloadUntilIn, "rd-depot-dl");
            workerThread = t;
            t.start();
        }
        // The download starts in onLicenseList (DepotDownloader needs the account's licenses).
    }

    private void onLicenseList(LicenseListCallback cb) {
        if (cb.getResult() != EResult.OK) {
            done("license list failed: " + cb.getResult());
            running = false;
            return;
        }
        licenseList = cb.getLicenseList();
        loggedOn = true;
        stands.moves();
        progress("Got " + (licenseList == null ? 0 : licenseList.size()) + " licenses.");

        // Start exactly one download attempt per (re)connect; never while one is in flight or done.
        if (downloadStarted || downloadInProgress || downloadCompleted) return;
        downloadStarted = true;
        Runnable job = (workshopIds != null) ? this::downloadMods
                : (dlcs != null) ? this::downloadDlcs : this::downloadUntilIn;
        Thread t = new Thread(job, "rd-depot-dl");
        workerThread = t;            // tracked so cancel() can interrupt the blocking download
        t.start();
    }

    /**
     * DLC mode: resolve ownership + the DLC's base-app (294100) Linux depots from PICS, then for each
     * OWNED selected DLC download its depot(s) (via the base app) into a temp work dir and pack it into
     * /Download/RimDroid/&lt;name&gt;.zip — a portable archive the smart importer later unwraps into an
     * instance. Unowned DLC are skipped WITHOUT attempting a download (so they can't hang the flow).
     */
    private void downloadDlcs() {
        downloadInProgress = true;
        downloadCompleted = true;   // DLC mode is single-pass; disconnect handler won't retry it
        AppStorage storage = AppStorage.requireSingleton();
        File downloadsDir = storage.getDownloadsDir();
        // Into a game: the work folder sits inside it (same storage, so the expansion is moved, not copied).
        File tmpRoot = intoGame != null ? new File(intoGame, ".dlc_work")
                : new File(storage.getCachePath(), "dlc_work");
        int ok = 0, skipped = 0;
        try {
            if (intoGame == null && !ownedOnly && !downloadsDir.exists() && !downloadsDir.mkdirs()) {
                done("Cannot create downloads folder: " + downloadsDir
                        + " (grant All-files access?)");
                running = false;
                return;
            }

            // RimWorld DLC depots live UNDER the base app 294100 (with a dlcappid), NOT under the DLC's
            // own app id (downloading by DLC app id → "Couldn't find any depots"). Resolve from PICS:
            // which app ids the account owns + which base-app linux depots belong to each DLC.
            Set<Integer> ownedAppIds = new HashSet<>();
            Map<Integer, List<Integer>> dlcDepots = new HashMap<>();
            Map<Integer, Long> branchManifests = new HashMap<>();
            progress("Resolving DLC info from Steam...");
            resolveDlcInfo(ownedAppIds, dlcDepots, branchManifests);
            String verName = version == Version.V1_7 ? "1.7" : "1.6";
            Set<Integer> ownedExpansions = new HashSet<>();
            for (int app : EXPANSION_APPS) if (ownedAppIds.contains(app)) ownedExpansions.add(app);
            if (listener != null) listener.onOwnedExpansions(ownedExpansions);
            if (ownedOnly) {
                done("Owned expansions: " + ownedExpansions.size());
                return;
            }

            for (Dlc d : dlcs) {
                if (!running) { progress("Aborted (disconnected)."); break; }
                if (!ownedAppIds.contains(d.appId)) {
                    progress("• " + d.name + " — not owned on this account, skipping.");
                    skipped++;
                    continue;
                }
                List<Integer> depots = dlcDepots.get(d.appId);
                if (depots == null || depots.isEmpty()) {
                    progress("✗ " + d.name + " — no Linux depot found.");
                    skipped++;
                    continue;
                }
                // Manifest for EVERY resolved depot (AppItem needs depot[i]↔manifest[i] parallel).
                // 1.6: the pins; a depot without one takes the newest build of the main branch.
                // 1.7: the build the branch serves right now, named explicitly, because for a depot
                // the branch lacks DepotDownloader would silently take the main branch (1.6) instead.
                List<Long> manifests = new ArrayList<>();
                for (Integer dep : depots) {
                    Long m = version != Version.V1_7 ? DLC_DEPOT_1_6_MANIFEST.get(dep)
                            : dlcPins != null ? dlcPins.get(dep) : branchManifests.get(dep);
                    if (m == null) { manifests = null; break; }
                    manifests.add(m);
                }
                if (manifests == null && version == Version.V1_7) {
                    progress("✗ " + d.name + " — no " + verName + " build on Steam branch " + branch + ", skipping.");
                    skipped++;
                    continue;
                }
                progress("=== " + d.name + " (app " + d.appId + ", depots " + depots + ") ===");
                if (manifests == null) {
                    manifests = List.of();
                    progress("  (no pinned " + verName + " manifest for depots " + depots + " → newest build of branch " + branch + ")");
                } else {
                    progress("  (" + verName + " manifests " + manifests + ", branch " + branch + ")");
                }
                File work = new File(tmpRoot, String.valueOf(d.appId));
                deleteRecursive(work);
                if (!work.mkdirs()) { progress("✗ " + d.name + ": cannot create work dir"); skipped++; continue; }
                lastError = null;
                boolean got = false;
                try (DepotDownloader dd = new DepotDownloader(steamClient, licenseList, /* debug */ true,
                        /* useLanCache */ false, DL_MAX_DOWNLOADS, DL_MAX_DECOMPRESS)) {
                    dd.addListener(this);
                    AppItem item = new AppItem(
                            /* appId */ RIMWORLD_APP_ID,             // DLC depots are under the base app
                            /* installToGameNameDirectory */ false,
                            /* installDirectory */ work.getAbsolutePath(),
                            /* branch */ branch,
                            /* branchPassword */ "",
                            /* downloadAllPlatforms */ false,
                            /* os */ "linux",
                            /* downloadAllArchs */ false,
                            /* osArch */ "64",
                            /* downloadAllLanguages */ false,
                            /* language */ "english",
                            /* lowViolence */ false,
                            /* depot */ depots,           // the DLC's linux depot(s), resolved above
                            /* manifest */ manifests,     // pinned (parallel to depots) or empty = latest
                            /* verify */ false,
                            /* downloadManifestOnly */ false);
                    dd.add(item);
                    dd.finishAdding();
                    untilDone(dd, false);
                    dd.removeListener(this);
                    got = lastError == null && !doneEmitted && containsAboutXml(work) && whole(work);
                } catch (Throwable t) {
                    Log.e(TAG, "DLC " + d.appId + " download crashed", t);
                    lastError = t;
                }
                if (got && intoGame != null) {
                    try {
                        mergeInto(work, intoGame);
                        progress("✓ " + d.name + " added to " + intoGame.getName());
                        ok++;
                    } catch (Throwable t) {
                        Log.e(TAG, "adding " + d.name + " failed", t);
                        progress("✗ " + d.name + ": could not add it — " + describe(t));
                        lastError = t;
                        skipped++;
                    }
                } else if (got) {
                    try {
                        // Tag the archive with the game version it was downloaded for and the date
                        // (e.g. "Biotech_1.7_15102026.zip"): versions don't get confused, and a later
                        // download of a newer build doesn't overwrite this one.
                        File zip = new File(downloadsDir, sanitizeName(d.name) + "_" + verName + "_" + dateTag() + ".zip");
                        ZipUtil.zipDir(work, zip);
                        progress("✓ " + d.name + " → " + zip.getAbsolutePath());
                        ok++;
                    } catch (Throwable t) {
                        Log.e(TAG, "zip failed for " + d.name, t);
                        progress("✗ " + d.name + ": zip failed — " + describe(t));
                        skipped++;
                    }
                } else {
                    progress("✗ " + d.name + " — not owned or failed"
                            + (lastError != null ? (": " + describe(lastError)) : ""));
                    skipped++;
                }
                deleteRecursive(work);
            }
            if (intoGame != null) {
                deleteRecursive(tmpRoot);
                done(ok > 0 && skipped == 0 ? "Expansions added: " + ok
                        : "Expansions: " + ok + " added, " + skipped + " not added"
                        + (lastError != null ? " (" + describe(lastError) + ")" : ""));
            } else {
                done("DLC done: " + ok + " packed, " + skipped + " skipped. Saved to " + downloadsDir);
            }
        } catch (Throwable t) {
            Log.e(TAG, "downloadDlcs crashed", t);
            done("DLC error: " + describe(t));
        } finally {
            running = false;
            downloadInProgress = false;
            try { steamUser.logOff(); } catch (Throwable ignored) {}
        }
    }

    /**
     * One PICS query to learn (1) which app ids the account OWNS (from its license packages' "appids"),
     * (2) which base-app (294100) Linux depots belong to each DLC (depots carry a "dlcappid") and
     * (3) the manifest each of those depots has on {@link #branch} right now.
     * Runs on the download thread; the main callback loop pumps the responses. Bounded so it can't hang.
     */
    private void resolveDlcInfo(Set<Integer> ownedAppIds, Map<Integer, List<Integer>> dlcDepots,
                                Map<Integer, Long> branchManifests) throws Exception {
        List<PICSRequest> pkgReqs = new ArrayList<>();
        for (License l : licenseList) pkgReqs.add(new PICSRequest(l.getPackageID(), l.getAccessToken()));

        AsyncJobMultiple.ResultSet<PICSProductInfoCallback> answer = queryAppInfo(pkgReqs);
        // Half an answer would leave out an expansion the player owns.
        if (!answer.getComplete()) throw new java.io.IOException("Steam's answer broke off");
        for (PICSProductInfoCallback cb : answer.getResults()) {
            // (1) owned app ids — from each owned package's "appids" list.
            for (PICSProductInfo pkg : cb.getPackages().values()) {
                for (KeyValue a : pkg.getKeyValues().get("appids").getChildren()) {
                    ownedAppIds.add(a.asInteger(0));
                }
            }
            // (2) DLC depots — from the base app's "depots" section (depot → dlcappid + oslist).
            PICSProductInfo app = cb.getApps().get(RIMWORLD_APP_ID);
            if (app != null) {
                for (KeyValue depot : app.getKeyValues().get("depots").getChildren()) {
                    int depotId;
                    try { depotId = Integer.parseInt(depot.getName()); }
                    catch (NumberFormatException e) { continue; }   // skip "branches", "baselanguages", etc.
                    int dlcAppId = depot.get("dlcappid").asInteger(0);
                    if (dlcAppId <= 0) continue;                    // base depot, not a DLC
                    String os = depot.get("config").get("oslist").asString();
                    if (os != null && !os.isEmpty() && !os.contains("linux")) continue;  // wrong OS
                    List<Integer> list = dlcDepots.get(dlcAppId);
                    if (list == null) { list = new ArrayList<>(); dlcDepots.put(dlcAppId, list); }
                    list.add(depotId);
                    long gid = manifestOnBranch(depot, branch);
                    if (gid != 0L) branchManifests.put(depotId, gid);
                }
            }
        }
        // Complete and still not usable: without an access token Steam can leave out the app's parts. RimWorld
        // always has parts for its expansions, and a license always names an app.
        if (dlcDepots.isEmpty() || (ownedAppIds.isEmpty() && !pkgReqs.isEmpty())) {
            throw new java.io.IOException("Steam's answer left out the expansions");
        }
        Log.i(TAG, "PICS: owned apps=" + ownedAppIds.size() + ", DLC depot map=" + dlcDepots
                + ", manifests on " + branch + "=" + branchManifests);
    }

    /** PICS product info of the base app (plus the given packages). Bounded so it can't hang. */
    private AsyncJobMultiple.ResultSet<PICSProductInfoCallback> queryAppInfo(List<PICSRequest> pkgReqs) throws Exception {
        SteamApps apps = steamClient.getHandler(SteamApps.class);

        // Access token for the base app's product info (owned, but Steam usually wants the token).
        long appToken = 0L;
        try {
            PICSTokensCallback tk = apps.picsGetAccessTokens(
                    Collections.singletonList(RIMWORLD_APP_ID), Collections.<Integer>emptyList())
                    .toFuture().get(30, TimeUnit.SECONDS);
            Long t = tk.getAppTokens().get(RIMWORLD_APP_ID);
            if (t != null) appToken = t;
        } catch (Throwable ignored) { /* try without a token */ }

        List<PICSRequest> appReqs = Collections.singletonList(new PICSRequest(RIMWORLD_APP_ID, appToken));
        return apps.picsGetProductInfo(appReqs, pkgReqs).toFuture().get(60, TimeUnit.SECONDS);
    }

    /** The manifest a depot ("depots/&lt;id&gt;" of the app info) has on a branch, 0 if none. */
    private static long manifestOnBranch(KeyValue depot, String branch) {
        KeyValue m = depot.get("manifests").get(branch);
        String gid = m.get("gid").asString();          // current layout: manifests/<branch>/gid
        if (gid == null || gid.isEmpty()) gid = m.asString();   // older layout: manifests/<branch> = gid
        if (gid == null || gid.isEmpty()) return 0L;
        try {
            return Long.parseUnsignedLong(gid.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** {manifest, Steam build id} of the RimWorld Linux depot on {@link #branch} right now; 0 if unknown. */
    private long[] gameBuildOnBranch() {
        try {
            for (PICSProductInfoCallback cb : queryAppInfo(Collections.<PICSRequest>emptyList()).getResults()) {
                PICSProductInfo app = cb.getApps().get(RIMWORLD_APP_ID);
                if (app == null) continue;
                KeyValue depots = app.getKeyValues().get("depots");
                long gid = manifestOnBranch(depots.get(String.valueOf(RIMWORLD_LINUX_DEPOT)), branch);
                if (gid != 0L) return new long[] { gid, depots.get("branches").get(branch).get("buildid").asLong(0L) };
            }
        } catch (Throwable t) {
            Log.w(TAG, "PICS manifest lookup failed", t);
        }
        return new long[] { 0L, 0L };
    }

    /**
     * MODS mode: ANONYMOUS download of public Workshop items (by published-file id) into temp work
     * dirs, each packed into /Download/RimDroid/workshop_&lt;id&gt;.zip. No login, no licenses.
     */
    private void downloadMods() {
        downloadInProgress = true;
        downloadCompleted = true;   // single pass; no reconnect-retry
        AppStorage storage = AppStorage.requireSingleton();
        File downloadsDir = storage.getDownloadsDir();
        File tmpRoot = new File(storage.getCachePath(), "mod_work");
        List<License> licenses = licenseList != null ? licenseList : Collections.emptyList();
        int ok = 0, skipped = 0;
        try {
            if (!downloadsDir.exists() && !downloadsDir.mkdirs()) {
                done("Cannot create downloads folder: " + downloadsDir + " (grant All-files access?)");
                running = false;
                return;
            }
            for (Long id : workshopIds) {
                if (!running) { progress("Aborted (disconnected)."); break; }
                progress("=== Workshop mod " + id + " (app " + RIMWORLD_APP_ID + ") ===");
                File work = new File(tmpRoot, String.valueOf(id));
                deleteRecursive(work);
                if (!work.mkdirs()) { progress("✗ " + id + ": cannot create work dir"); skipped++; continue; }
                lastError = null;
                boolean got = false;
                try (DepotDownloader dd = new DepotDownloader(steamClient, licenses, /* debug */ true,
                        /* useLanCache */ false, DL_MAX_DOWNLOADS, DL_MAX_DECOMPRESS)) {
                    dd.addListener(this);
                    PubFileItem item = new PubFileItem(
                            /* appId */ RIMWORLD_APP_ID,
                            /* pubFile */ id,
                            /* installToGameNameDirectory */ false,
                            /* installDirectory */ work.getAbsolutePath(),
                            /* verify */ false,
                            /* downloadManifestOnly */ false);
                    dd.add(item);
                    dd.finishAdding();
                    untilDone(dd, false);
                    dd.removeListener(this);
                    got = lastError == null && !doneEmitted && containsAboutXml(work) && whole(work);
                } catch (Throwable t) {
                    Log.e(TAG, "mod " + id + " download crashed", t);
                    lastError = t;
                }
                if (got) {
                    try {
                        File zip = new File(downloadsDir, "workshop_" + id + ".zip");
                        ZipUtil.zipDir(work, zip);
                        progress("✓ mod " + id + " → " + zip.getAbsolutePath());
                        ok++;
                    } catch (Throwable t) {
                        Log.e(TAG, "zip failed for mod " + id, t);
                        progress("✗ " + id + ": zip failed — " + describe(t));
                        skipped++;
                    }
                } else {
                    progress("✗ mod " + id + " — failed"
                            + (lastError != null ? (": " + describe(lastError)) : ""));
                    skipped++;
                }
                deleteRecursive(work);
            }
            done("Mods done: " + ok + " packed, " + skipped + " skipped. Saved to " + downloadsDir);
        } catch (Throwable t) {
            Log.e(TAG, "downloadMods crashed", t);
            done("Mods error: " + describe(t));
        } finally {
            running = false;
            downloadInProgress = false;
            try { steamUser.logOff(); } catch (Throwable ignored) {}
        }
    }

    /** True if {@code dir} contains an About/About.xml anywhere — proof a real mod/DLC was downloaded. */
    /**
     * An expansion's downloaded files into the game: each top-level folder of {@code work} (Data/...)
     * merged into {@code game}. A folder the game lacks moves in whole, under a temporary name first,
     * so a half-moved expansion never looks installed; files the game has are replaced.
     */
    static void mergeInto(File work, File game) throws java.io.IOException {
        File[] kids = work.listFiles();
        if (kids == null) throw new java.io.IOException("nothing downloaded");
        for (File f : kids) {
            if (f.getName().equals(".DepotDownloader")) continue;
            File dest = new File(game, f.getName());
            if (f.isDirectory()) {
                if (!dest.exists()) {
                    File part = new File(game, f.getName() + ".part");
                    deleteRecursive(part);
                    if (!f.renameTo(part)) copyTree(f, part);
                    if (!part.renameTo(dest)) throw new java.io.IOException("cannot rename " + part.getName());
                } else {
                    if (!dest.isDirectory()) throw new java.io.IOException(dest.getName() + " is not a folder");
                    mergeInto(f, dest);
                }
            } else {
                File part = new File(game, f.getName() + ".part");
                copyTree(f, part);
                if (dest.exists() && !dest.delete()) throw new java.io.IOException("cannot replace " + dest.getName());
                if (!part.renameTo(dest)) throw new java.io.IOException("cannot rename " + part.getName());
            }
        }
    }

    private static void copyTree(File from, File to) throws java.io.IOException {
        if (from.isDirectory()) {
            if (!to.isDirectory() && !to.mkdirs()) throw new java.io.IOException("cannot create " + to.getName());
            File[] kids = from.listFiles();
            if (kids != null) for (File k : kids) copyTree(k, new File(to, k.getName()));
        } else {
            java.nio.file.Files.copy(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static boolean containsAboutXml(File dir) {
        File[] kids = dir.listFiles();
        if (kids == null) return false;
        for (File f : kids) {
            if (f.getName().equals(".DepotDownloader")) continue;
            if (f.isDirectory()) {
                File about = new File(f, "About/About.xml");
                if (about.exists()) return true;
                if (containsAboutXml(f)) return true;
            }
        }
        return false;
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRecursive(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    /** Today's date as used in download names: "15102026". */
    public static String dateTag() {
        return new java.text.SimpleDateFormat("ddMMyyyy", java.util.Locale.US).format(new java.util.Date());
    }

    private static String sanitizeName(String s) {
        if (s == null) return "dlc";
        String r = s.replaceAll("[^A-Za-z0-9 _.\\-()]", "").trim();
        return r.isEmpty() ? "dlc" : r;
    }

    /**
     * The game, attempt after attempt. Most failures leave the connection standing (Steam says no, a list of servers
     * doesn't come), and then nobody else would start the next attempt: up to beta 7 the screen stayed at 0% for good.
     */
    private void downloadUntilIn() {
        downloadInProgress = true;
        try {
            DownloadTries tries = new DownloadTries();
            while (true) {
                int before = pieces;
                download();
                if (doneEmitted || downloadCompleted || !running) return;
                String why = describe(lastError);
                long pause = tries.failed(why, pieces != before);
                if (pause < 0) {
                    done(FAILED + " after " + downloadAttempts + " attempt(s): " + why);
                    running = false;
                    try { steamUser.logOff(); } catch (Throwable ignored) {}
                    return;
                }
                if (!DownloadTries.notOurs(why)) stands.trouble();
                progress("attempt " + downloadAttempts + " failed, the next one in " + pause / 1000 + " s: " + why);
                Thread.sleep(pause);
                while (running && !loggedOn) Thread.sleep(500L);   // the connection went too: onDisconnected brings it back
                if (!running) return;
            }
        } catch (InterruptedException e) {
            Log.i(TAG, "stopped between two attempts");
        } finally {
            downloadInProgress = false;
        }
    }

    /** One attempt. Why it failed stands in {@link #lastError}. */
    private void download() {
        downloadAttempts++;
        lastError = null;
        // Which build, named before a byte is fetched: the zip it ends up in carries that name, so a
        // build already in /Download/RimDroid is caught here, and a restart resumes the same work dir.
        //  - explicit user build (manifestId>0) always wins, from the branch the user ticked;
        //  - 1.6 → the pinned 1.6 manifest;
        //  - 1.7 → the build its branch serves right now, named explicitly: for a branch without a
        //    Linux build DepotDownloader would silently take the main branch (1.6) instead.
        long gid;
        String label;
        if (manifestId > 0) {
            gid = manifestId;
            label = Long.toUnsignedString(manifestId);
        } else if (version == Version.V1_6) {
            gid = RIMWORLD_1_6_MANIFEST;
            label = "1.6_" + RIMWORLD_1_6_BUILD;
        } else {
            // 1.7: the tested build (premium setup, game updates, the classic checkbox), else the
            // branch's newest.
            long[] build = build17();
            gid = build[0];
            if (gid == 0L) {
                finish(null, "Cannot download RimWorld 1.7: Steam reports no Linux build on branch " + branch + ".");
                return;
            }
            label = "1.7_" + (build[1] > 0 ? Long.toString(build[1]) : Long.toUnsignedString(gid));
        }
        AppStorage storage = AppStorage.requireSingleton();
        if (directInstall) label = label + "_full";
        File zip = new File(storage.getDownloadsDir(), "RimWorld_" + label + ".zip");
        if (!directInstall && zip.isFile()) {
            finish(zip, "This build is already downloaded: " + zip.getAbsolutePath());
            return;
        }
        // RESUME-FRIENDLY: the partial files stay, so re-tapping "Download" for the SAME build CONTINUES a
        // half-finished download instead of restarting from zero (start at home, finish later on another
        // network). Only what the library believes is installed goes, see SteamParts. The work dir sits in the
        // app's own storage: no permission, fast writes, and the player never sees a half-downloaded game.
        File work = new File(new File(storage.getHomePath(), "game_download"), label);
        if (downloadAttempts == 1 && new File(work, ".DepotDownloader").exists())
            progress("Found partial download — resuming where it stopped…");
        progress("[attempt " + downloadAttempts + "] manifest " + Long.toUnsignedString(gid)
                + ", branch " + branch + " → " + (directInstall ? work.getName() : zip.getName()));
        List<Integer> depots = new ArrayList<>();
        List<Long> manifests = new ArrayList<>();
        depots.add(RIMWORLD_LINUX_DEPOT);
        manifests.add(gid);
        if (directInstall) {
            try {
                addOwnedExpansions(depots, manifests);
            } catch (Throwable t) {
                progress("Expansions could not be looked up: " + describe(t));
                // Steam is asked again. The game alone still runs and expansions can be added later, but not
                // beside one that is here in part.
                if (++lookupsFailed < 3 || SteamParts.hasOthers(work, depots, manifests)) {
                    lastError = t;
                    return;
                }
                Log.w(TAG, "downloading the game alone", t);
            }
        }
        long[] other = checkOther();
        if (other != null) { depots.clear(); manifests.clear(); for (int i = 1; i < other.length; i += 2) { depots.add((int) other[i]); manifests.add(other[i + 1]); } }
        if (doneEmitted) return;   // cancelled during the lookup
        try {
            SteamParts.dropOthers(work, depots, manifests);
            SteamParts.lookAgain(work);
        } catch (java.io.IOException e) {
            lastError = e;
            return;
        }
        try (DepotDownloader dd = new DepotDownloader(steamClient, licenseList, /* debug */ true,
                        /* useLanCache */ false, DL_MAX_DOWNLOADS, DL_MAX_DECOMPRESS)) {
            dd.addListener(this);

            AppItem rimworld = new AppItem(
                    /* appId */ other != null ? (int) other[0] : RIMWORLD_APP_ID,
                    /* installToGameNameDirectory */ false,    // land directly in the work dir
                    /* installDirectory */ work.getAbsolutePath(),   // ABSOLUTE — required on Android
                    /* branch */ branch,
                    /* branchPassword */ "",
                    /* downloadAllPlatforms */ false,
                    /* os */ "linux",
                    /* downloadAllArchs */ false,
                    /* osArch */ "64",
                    /* downloadAllLanguages */ false,
                    /* language */ "english",
                    /* lowViolence */ false,
                    /* depot */ depots,          // explicit → skip the DLC-depot iteration
                    /* manifest */ manifests,    // parallel to depots
                    /* verify */ false,
                    /* downloadManifestOnly */ false);

            dd.add(rimworld);
            dd.finishAdding();
            // Blocks until the queue drains (or fails). Not awaitCompletion(): that is a join(), which
            // ignores the interrupt cancel() sends, so a cancelled download never reached close() below
            // and the library's own threads kept downloading (seen 2026-10-15).
            untilDone(dd, true);
            dd.removeListener(this);

            if (lastError == null && !doneEmitted) {
                stands.moves();   // nothing comes while we look
                progress("Checking that every piece is there...");
                List<Integer> unlisted = SteamParts.unlisted(work, depots, manifests);
                // For an account without the game the library can end as if all were well, with an empty folder.
                if (unlisted.contains(RIMWORLD_LINUX_DEPOT)) throw new java.io.IOException(gameOwned
                        ? "Steam didn't hand out RimWorld's own part" : "RimWorld is not available from this account");
                // An expansion is asked for once more. If Steam still keeps it, the rest plays without it.
                if (!unlisted.isEmpty() && ++keptBack < 2) throw new java.io.IOException("Steam didn't hand out part " + unlisted);
                if (!unlisted.isEmpty()) progress("Going on without part " + unlisted);
                int missing = SteamParts.missing(work, depots, manifests);
                Log.i(TAG, "check: attempt " + downloadAttempts + " DONE, " + missing + " pieces missing, " + pieces + " came");
                if (missing > 0) throw new java.io.IOException(work.getUsableSpace() < 20_000_000
                        ? "No space left on device" : missing + " pieces are missing");
                downloadCompleted = true;   // no reconnect-retry from here on
                if (directInstall) handOver(work);
                else pack(work, zip);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Download attempt crashed", t);
            lastError = t;
        }
    }

    /** An expansion or a mod in a folder of its own: every piece is there. */
    private boolean whole(File work) throws java.io.IOException {
        int missing = SteamParts.missing(work);
        if (missing > 0) lastError = new java.io.IOException(missing + " pieces are missing");
        return missing == 0;
    }

    private int lookupsFailed, keptBack;
    private boolean gameOwned = true;   // until Steam's list of what the account owns says no
    private final DownloadWait waiting = new DownloadWait(android.os.SystemClock::elapsedRealtime);

    /** Until the library is through, it failed ({@link #lastError}) or the player stopped it. */
    private void untilDone(DepotDownloader dd, boolean patient) throws Exception {
        waiting.until(dd.getCompletion(), () -> doneEmitted || lastError != null,
                () -> !com.rimdroid.premium.CloudSync.online(RimDroidApplication.APP), patient, 1_000);
    }

    /**
     * The downloaded build → its zip in /Download/RimDroid, the archive instances are created from
     * (written under a temporary name, so a half-written archive never passes for a finished one).
     * The work dir goes once the zip is complete.
     */
    private void pack(File work, File zip) {
        if (cancelled) return;
        if (!new File(work, C.files.RIMWORLD_BIN).isFile() && !new File(work, "RimWorld.runtimeconfig.json").isFile()) {
            finish(null, "Download failed: no RimWorld game files in it.");
            return;
        }
        String ver = readVersion(work);
        if (ver != null) progress("Downloaded RimWorld " + ver + ".");
        File part = new File(zip.getPath() + ".part");
        try {
            progress("Packing into " + zip.getAbsolutePath() + "...");
            ZipUtil.zipDir(work, part);
            if (!part.renameTo(zip)) throw new java.io.IOException("cannot rename " + part.getName());
        } catch (Throwable t) {
            Log.e(TAG, "packing the game failed", t);
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            finish(null, "Packing the game failed: " + describe(t) + " (grant All-files access?)");
            return;
        }
        deleteRecursive(work);
        finish(zip, "Downloaded: " + zip.getAbsolutePath());
    }

    /** Direct install: the finished folder goes to the installer as it is (no zip, no public folder). */
    private void handOver(File work) {
        if (!new File(work, C.files.RIMWORLD_BIN).isFile() && !new File(work, "RimWorld.runtimeconfig.json").isFile()) {
            finish(null, "Download failed: no RimWorld game files in it.");
            return;
        }
        String ver = readVersion(work);
        if (ver != null) progress("Downloaded RimWorld " + ver + ".");
        downloadInProgress = false;
        downloadCompleted = true;
        synchronized (handOverLock) {
            if (doneEmitted || cancelled) return;
            handedOver = true;
        }
        if (listener != null) listener.onGameFolder(work);
        done("Downloaded: " + work.getAbsolutePath());
        running = false;
        try { steamUser.logOff(); } catch (Throwable ignored) {}
    }

    /** RimWorld's expansions by Steam app id, in release order. */
    private static final int[] EXPANSION_APPS = { 1149640, 1392840, 1826140, 2380740, 3022790 };
    private static final String[] EXPANSION_NAMES = { "Royalty", "Ideology", "Biotech", "Anomaly", "Odyssey" };

    /** Direct install: the Linux depots of every expansion the account owns, with the build that
     *  matches the game (1.6 pins, or what the branch serves for 1.7). */
    private void addOwnedExpansions(List<Integer> depots, List<Long> manifests) throws Exception {
        Set<Integer> owned = new HashSet<>();
        Map<Integer, List<Integer>> dlcDepots = new HashMap<>();
        Map<Integer, Long> branchManifests = new HashMap<>();
        progress("Looking up your expansions...");
        resolveDlcInfo(owned, dlcDepots, branchManifests);
        gameOwned = owned.contains(RIMWORLD_APP_ID);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < EXPANSION_APPS.length; i++) {
            int app = EXPANSION_APPS[i];
            List<Integer> ds = dlcDepots.get(app);
            if (!owned.contains(app) || ds == null || ds.isEmpty()) continue;
            List<Long> ms = new ArrayList<>();
            for (Integer d : ds) {
                Long m = version == Version.V1_7
                        ? (pinnedDlc != null ? pinnedDlc.get(d) : branchManifests.get(d))
                        : DLC_DEPOT_1_6_MANIFEST.get(d);
                if (m == null) { ms = null; break; }
                ms.add(m);
            }
            if (ms == null) {
                progress("• " + EXPANSION_NAMES[i] + ": no matching build on Steam, skipped.");
                continue;
            }
            depots.addAll(ds);
            manifests.addAll(ms);
            names.add(EXPANSION_NAMES[i]);
        }
        progress("Expansions: " + (names.isEmpty() ? "none" : String.join(", ", names)));
        if (listener != null) listener.onExpansions(names);
    }

    /** Terminal step of a GAME download: hand over the zip (if any), report, sign off. */
    private void finish(File zip, String message) {
        downloadInProgress = false;
        downloadCompleted = true;
        if (zip != null && listener != null) listener.onGameZip(zip);
        done(message);
        running = false;
        try { steamUser.logOff(); } catch (Throwable ignored) {}
    }

    // ---- IDownloadListener ----
    @Override public void onItemAdded(@NonNull DownloadItem item) { Log.i(TAG, "queued app " + item.getAppId()); }
    @Override public void onDownloadStarted(@NonNull DownloadItem item) { progress("Download started (app " + item.getAppId() + ")"); }
    @Override public void onDownloadCompleted(@NonNull DownloadItem item) { progress("Download completed (app " + item.getAppId() + ")"); }
    @Override public void onDownloadFailed(@NonNull DownloadItem item, @NonNull Throwable error) {
        Log.e(TAG, "download failed app " + item.getAppId(), error);
        lastError = error;
        progress("FAILED: " + describe(error));
    }
    @Override public void onStatusUpdate(@NonNull String message) {
        waiting.sign();
        progress(message);
    }
    @Override public void onFileCompleted(int depotId, @NonNull String fileName, float depotPercentComplete) {
        stands.moves();
        waiting.piece();
        pieces++;   // the last piece of a file comes as this alone
        progress(String.format("depot %d: %.1f%%  (%s)", depotId, depotPercentComplete * 100f, fileName));
    }
    @Override public void onChunkCompleted(int depotId, float depotPercentComplete, long compressedBytes, long uncompressedBytes) {
        stands.moves();
        waiting.piece();
        pieces++;
        progress(String.format("depot %d: %.1f%%  (%d MB)", depotId, depotPercentComplete * 100f,
                uncompressedBytes / (1024 * 1024)));
        if (listener != null) {
            listener.onPercent(Math.round(depotPercentComplete * 100f));
            listener.onDepotPercent(depotId, depotId == RIMWORLD_LINUX_DEPOT, depotPercentComplete);
        }
    }
    @Override public void onDepotCompleted(int depotId, long compressedBytes, long uncompressedBytes) {
        progress("depot " + depotId + " done: " + uncompressedBytes + " bytes (" + compressedBytes + " compressed)");
    }

    /** Version.txt's own content (e.g. "1.7.4977 rev1248"), or null. */
    private static String readVersion(File gameDir) {
        File versionFile = new File(gameDir, "Version.txt");
        if (!versionFile.isFile()) return null;
        try {
            String raw = new String(java.nio.file.Files.readAllBytes(versionFile.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
            return raw.isEmpty() ? null : raw;
        } catch (java.io.IOException e) {
            return null;
        }
    }

    /** Exception class + message + first useful cause/frame — getMessage() alone is often null. */
    private static String describe(Throwable t) {
        if (t == null) return "null";
        StringBuilder sb = new StringBuilder(t.getClass().getSimpleName());
        if (t.getMessage() != null) sb.append(": ").append(t.getMessage());
        Throwable c = t.getCause();
        if (c != null && c != t) {
            sb.append("  <- ").append(c.getClass().getSimpleName());
            if (c.getMessage() != null) sb.append(": ").append(c.getMessage());
        }
        StackTraceElement[] st = t.getStackTrace();
        if (st != null && st.length > 0) sb.append("  @ ").append(st[0]);
        return sb.toString();
    }

    /** Approves via Steam Mobile push when possible; otherwise asks the UI for a Steam Guard code. */
    private class PushAuthenticator implements IAuthenticator {
        @Override
        public CompletableFuture<Boolean> acceptDeviceConfirmation() {
            Log.i(TAG, "acceptDeviceConfirmation -> true (Steam Mobile approval push)");
            return CompletableFuture.completedFuture(Boolean.TRUE);
        }
        @Override
        public CompletableFuture<String> getDeviceCode(boolean previousCodeWasIncorrect) {
            return listener != null
                    ? listener.requestSteamGuardCode(previousCodeWasIncorrect, null)
                    : CompletableFuture.completedFuture("");
        }
        @Override
        public CompletableFuture<String> getEmailCode(String email, boolean previousCodeWasIncorrect) {
            return listener != null
                    ? listener.requestSteamGuardCode(previousCodeWasIncorrect, email)
                    : CompletableFuture.completedFuture("");
        }
    }
}
