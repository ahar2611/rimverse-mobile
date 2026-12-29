package com.rimdroid;

import android.util.Log;

import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.steam.authentication.AuthPollResult;
import in.dragonbra.javasteam.steam.authentication.AuthSessionDetails;
import in.dragonbra.javasteam.steam.authentication.CredentialsAuthSession;
import in.dragonbra.javasteam.steam.authentication.IAuthenticator;
import in.dragonbra.javasteam.steam.authentication.SteamAuthentication;
import in.dragonbra.javasteam.steam.handlers.steamcloud.AppFileChangeList;
import in.dragonbra.javasteam.steam.handlers.steamcloud.AppFileInfo;
import in.dragonbra.javasteam.steam.handlers.steamcloud.FileDownloadInfo;
import in.dragonbra.javasteam.steam.handlers.steamcloud.FileUploadInfo;
import in.dragonbra.javasteam.steam.handlers.steamcloud.HttpHeaders;
import in.dragonbra.javasteam.steam.handlers.steamcloud.SteamCloud;
import in.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;
import in.dragonbra.javasteam.util.log.DefaultLogListener;
import in.dragonbra.javasteam.util.log.LogManager;

import java.io.File;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * SPIKE — Steam Cloud cross-save, milestone 0: READ-ONLY enumeration.
 *
 * RimWorld DOES sync saves through Steam Cloud (store-page feature; confirmed working on PC),
 * which our June notes wrongly wrote off — see memory saves_settings_backup.md (corrected
 * 2026-07-21). JavaSteam 1.8.0 (already shipped for the in-app downloader) carries the full
 * Cloud service: changelist enumeration, file download, block upload.
 *
 * This spike answers the ONE open design question that gates the real feature: HOW does
 * RimWorld lay its files out in the cloud — what path prefixes/roots ({@code pathPrefixes}),
 * which files (Saves/*.rws? Config? ModsConfig.xml?), what sizes and timestamps. It logs the
 * complete file list and touches NOTHING: no downloads, no uploads, no instance writes.
 *
 * Auth = the proven credentials + Steam-Mobile-approval flow copied from
 * {@link SteamDownloadSpike} (same constraints: token kept in memory only, never persisted).
 * Run on a background thread (blocks in the callback loop).
 */
public class SteamCloudSpike implements Runnable, Cancellable {

    private static final String TAG = "RimDroid/SteamCloud";

    private static final int MAX_AUTH_ATTEMPTS = 3;

    /** One cloud file, in plain terms the UI can render without touching JavaSteam types. */
    public static final class CloudFile {
        public final String filename;      // e.g. "Autosave-1.rws" (no path prefix)
        public final long rawSize;         // bytes of the real .rws
        public final long timestampMs;     // when the cloud copy was written
        CloudFile(String filename, long rawSize, long timestampMs) {
            this.filename = filename; this.rawSize = rawSize; this.timestampMs = timestampMs;
        }
    }

    /** Push decision when the cloud already holds files with the same names. */
    public static final int PUSH_CANCEL = 0, PUSH_REPLACE = 1, PUSH_ONLY_NEW = 2;

    /** Adds the file listing and the push-conflict question to the shared progress/done listener. */
    public interface CloudListener extends SteamDownloadSpike.Listener {
        void onFileList(java.util.List<CloudFile> files);

        /**
         * Sending is about to replace these cloud files (the PC will load our version instead).
         * Answer with PUSH_REPLACE / PUSH_ONLY_NEW / PUSH_CANCEL. Called on the worker thread, so
         * the UI must complete the future from its own thread.
         */
        default CompletableFuture<Integer> resolvePushConflicts(java.util.List<CloudFile> clashes) {
            return CompletableFuture.completedFuture(PUSH_CANCEL);
        }
    }

    private final String username, password;
    private final int appId;                              // which game's cloud to enumerate
    private final String instanceName;                    // null/empty = cache-only test; else pull into
                                                          // instances/<name>/…/Saves/
    private final boolean listOnly;                       // just enumerate and report, download nothing
    private final boolean upload;                         // push local saves TO the cloud instead
    private final java.util.Set<String> selected;         // null = every file; else only these filenames
    private File pullDir;                                 // pull target: a temp dir, NOT the Saves/ folder
    private CloudPull pulled;                             // pull: what has come; push: what the pull before it had
    private File compareDir;                              // pull: existing Saves/, to skip identical files
    private final SteamDownloadSpike.Listener listener;   // same shape → same UI wiring

    private volatile SteamClient steamClient;
    private CallbackManager manager;
    private SteamUser steamUser;

    // In-memory session (never persisted) — lets a transient reconnect skip the re-approval.
    private volatile String accountName;
    private volatile String refreshToken;

    private boolean sessionProvided;   // started from a stored token: a refusal means "sign in again"
    private boolean autoSync;          // push without questions: newer-here only, never delete

    private volatile boolean running;
    private volatile boolean cancelled;
    private volatile boolean doneEmitted;
    private volatile boolean enumerationStarted;
    private volatile boolean enumerationCompleted;
    /** When this job last showed signs of life (a step, or bytes moving). See {@link #lastActivity()}. */
    private volatile long lastActivity = System.currentTimeMillis();
    private int authAttempts;

    private SteamCloudSpike(String username, String password, int appId, String instanceName,
                            boolean listOnly, boolean upload, java.util.Set<String> selected,
                            SteamDownloadSpike.Listener listener) {
        this.username = username;
        this.password = password;
        this.appId = appId;
        this.instanceName = (instanceName == null || instanceName.trim().isEmpty())
                ? null : instanceName.trim();
        this.listOnly = listOnly;
        this.upload = upload;
        this.selected = selected;
        this.listener = listener;
    }

    /** Sign in and report what is in the cloud — downloads nothing. */
    public static SteamCloudSpike forList(String user, String pass, int appId, CloudListener l) {
        return new SteamCloudSpike(user, pass, appId, null, true, false, null, l);
    }

    /**
     * Download EVERY cloud save into {@code tempDir} and then hang up. Nothing is decided about the
     * user's Saves/ folder while the connection is open — placing the files (and asking about clashing
     * names) happens afterwards, offline, with no session to keep alive and no rush.
     */
    public static SteamCloudSpike forPull(String user, String pass, int appId, File tempDir,
                                          File savesDir, SteamDownloadSpike.Listener l) {
        SteamCloudSpike s = new SteamCloudSpike(user, pass, appId, null, false, false, null, l);
        s.pullDir = tempDir;
        s.pulled = new CloudPull(tempDir);
        s.compareDir = savesDir;
        return s;
    }

    /** Push the instance's saves up: new names go silently, existing ones are asked about once. */
    public static SteamCloudSpike forPush(String user, String pass, int appId, String instanceName,
                                          SteamDownloadSpike.Listener l) {
        return new SteamCloudSpike(user, pass, appId, instanceName, false, true, null, l);
    }

    /** Log on with a stored session (premium launcher) instead of a password: no approval needed. */
    public SteamCloudSpike withSession(String account, String token) {
        this.accountName = account;
        this.refreshToken = token;
        this.sessionProvided = token != null;
        return this;
    }

    /**
     * Push mode for automatic sync: send only saves that are newer here than in the cloud (or not in
     * the cloud at all), ask nothing, and delete nothing from the cloud. A version in the cloud is
     * replaced only if {@code before}, the pull that ran just before, has seen exactly that one.
     */
    public SteamCloudSpike autoSync(CloudPull before) { this.autoSync = true; this.pulled = before; return this; }

    /** With {@link #forPull}: what has come. */
    public CloudPull pulled() { return pulled; }

    /** Names (e.g. "Colony.rws") to remove from the cloud, and nothing else: no uploads at all. */
    private java.util.Set<String> deleteNames;
    /** Full cloud path of each file in the list, by its name (prefixes differ between PC and phone). */
    private final java.util.Map<String, String> cloudPathOf = new java.util.HashMap<>();
    private volatile boolean batchFailed;

    /** With {@link #forPush}: deletes exactly these saves from the cloud and sends nothing. */
    public SteamCloudSpike deleteOnly(java.util.Set<String> names) { this.deleteNames = names; return this; }

    /** The upload/delete batch hit an error, so a deletion may not have gone through. */
    public boolean batchFailed() { return batchFailed; }

    private volatile boolean allSent;

    /** After an upload: the cloud holds every save that had to go up now, or none had to. "Send complete" doesn't say so. */
    public boolean allSent() { return allSent; }

    static boolean allSent(int toSend, int sent, int leftAlone, boolean batchFailed, boolean cancelled) {
        return sent == toSend && leftAlone == 0 && !batchFailed && !cancelled;
    }

    private volatile java.util.Set<String> gone = java.util.Collections.emptySet();

    /** Names the cloud lists as deleted (or forgotten) and holds no live copy of; set once listed. */
    public java.util.Set<String> goneFromCloud() { return gone; }

    /** Steam keeps deleted files in the list, marked: only state 0 (persisted) is really there. */
    private static boolean isLive(AppFileInfo f) {
        try {
            return f.getPersistState() == null || f.getPersistState().getNumber() == 0;
        } catch (Throwable t) {
            return true;   // an unknown state: treat as there, the safe side (nothing gets removed)
        }
    }

    /**
     * When the job last moved: a step finished or bytes went over the wire. A caller can wait as long
     * as this keeps moving, and give up only once it stalls, so a big save on slow Wi-Fi isn't cut off.
     */
    public long lastActivity() { return lastActivity; }

    private void touch() { lastActivity = System.currentTimeMillis(); }

    /**
     * Exceptions from a transfer can carry its signed link, which works for anyone until it expires.
     * Logs end up in bug reports, so links are cut out of anything we log or show.
     */
    public static String redact(Object o) {
        return o == null ? "null" : String.valueOf(o).replaceAll("https?://\\S+", "<link>");
    }

    private void progress(String m) {
        touch();
        Log.i(TAG, m);
        if (listener != null) listener.onProgress(m);
    }

    private void done(String m) {
        if (doneEmitted) return;
        doneEmitted = true;
        Log.i(TAG, "DONE: " + m);
        if (listener != null) listener.onDone(m);
    }

    @Override
    public void cancel() {
        cancelled = true;
        running = false;
        enumerationCompleted = true;   // stop the disconnect handler from reconnecting
        SteamClients.hangUp(steamClient);
        done("Cancelled.");
    }

    @Override
    public void run() {
        try {
            LogManager.addListener(new DefaultLogListener());
            if (pullDir != null) pulled.empty();   // also when the sign-in fails, nothing old is taken for new
            running = true;
            if (cancelled) { running = false; return; }
            progress("Connecting to Steam...");
            steamClient = SteamClients.connect(() -> !cancelled);
            if (steamClient == null) return;   // stopped meanwhile
            manager = new CallbackManager(steamClient);
            steamUser = steamClient.getHandler(SteamUser.class);

            manager.subscribe(ConnectedCallback.class, this::onConnected);
            manager.subscribe(DisconnectedCallback.class, this::onDisconnected);
            manager.subscribe(LoggedOnCallback.class, this::onLoggedOn);

            while (running) {
                manager.runWaitCallbacks(1000L);
            }
            if (!doneEmitted) done("Stopped before finishing — please try again.");
        } catch (Throwable t) {
            Log.e(TAG, "SteamCloudSpike crashed", t);
            done("crash: " + t);
        } finally {
            // Same lesson as the downloader: never leave an orphaned SteamClient whose ktor
            // thread dies uncaught on a later network change and takes the whole app with it.
            try { if (steamClient != null) steamClient.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private void onConnected(ConnectedCallback cb) {
        try {
            if (refreshToken != null) {
                progress("Reconnected. Logging on with cached session...");
                logOnWithToken();
                return;
            }
            progress("Connected. Signing in...");
            authAttempts++;
            AuthSessionDetails details = new AuthSessionDetails();
            details.username = username;
            details.password = password;
            details.persistentSession = false;
            details.deviceFriendlyName = "Rimverse Mobile";   // what the Steam app shows when asked to approve
            details.authenticator = new PushAuthenticator();

            CredentialsAuthSession session =
                    new SteamAuthentication(steamClient).beginAuthSessionViaCredentials(details).get();
            progress("Approve the sign-in in your Steam Mobile app...");

            AuthPollResult poll = session.pollingWaitForResult().get();
            accountName = poll.getAccountName();
            refreshToken = poll.getRefreshToken();
            Log.i(TAG, "AUTH OK");   // the account name stays out of the log
            logOnWithToken();
        } catch (Throwable t) {
            Log.e(TAG, "Auth failed", t);
            boolean connectionDropped =
                    (t instanceof java.util.concurrent.CancellationException)
                            || (t.getCause() instanceof java.util.concurrent.CancellationException);
            if (connectionDropped && !cancelled && authAttempts < MAX_AUTH_ATTEMPTS) {
                progress("Sign-in interrupted by a connection drop — reconnecting, approve again "
                        + "(attempt " + authAttempts + "/" + MAX_AUTH_ATTEMPTS + ")…");
            } else {
                done("auth error: " + t.getMessage());
                running = false;
            }
        }
    }

    private void logOnWithToken() {
        LogOnDetails lod = new LogOnDetails();
        lod.setUsername(accountName);
        lod.setAccessToken(refreshToken);
        lod.setLoginID(151);   // distinct from the downloader's 149 so the two can't collide
        // A stored long-lived session must survive this log-off, or the next sync is refused.
        lod.setShouldRememberPassword(sessionProvided);
        progress("Logging in...");
        steamUser.logOn(lod);
    }

    private void onDisconnected(DisconnectedCallback cb) {
        Log.i(TAG, "Disconnected (userInitiated=" + cb.isUserInitiated() + ")");
        if (cb.isUserInitiated() || enumerationCompleted
                || (refreshToken == null && authAttempts >= MAX_AUTH_ATTEMPTS)) {
            running = false;
            if (!enumerationCompleted && !cb.isUserInitiated()) done("connection lost.");
            return;
        }
        progress("Connection lost — reconnecting...");
        // The run that has started goes on by itself (every request is tried again). A second one next to it
        // would empty the folder under it and write the same files.
        try { Thread.sleep(2000L); } catch (InterruptedException ignored) {}
        if (!running) return;
        steamClient.connect();
    }

    private void onLoggedOn(LoggedOnCallback cb) {
        if (cb.getResult() != EResult.OK) {
            EResult r = cb.getResult();
            if (sessionProvided && (r == EResult.AccessDenied || r == EResult.InvalidPassword
                    || r == EResult.Expired || r == EResult.InvalidSignature || r == EResult.Revoked)) {
                if (listener != null) listener.onSessionRejected();
            }
            enumerationCompleted = true;   // a refused session must not reconnect and retry
            done("logOn failed: " + r);
            running = false;
            return;
        }
        // Start the pull EXACTLY once. onLoggedOn fires again on every reconnect (the CM websocket
        // drops mid-pull), and a plain volatile check-then-set let two threads both pass and run the
        // whole file loop concurrently (bogus "N failed" summary; double writes deduped only by
        // skip-if-exists). Guard the check+set atomically so a reconnect can never spawn a second run.
        synchronized (this) {
            if (enumerationStarted || enumerationCompleted) return;
            enumerationStarted = true;
        }
        new Thread(this::enumerate, "rd-cloud-enum").start();
    }

    /** The read-only payload: fetch the full cloud changelist for RimWorld and log every file. */
    private void enumerate() {
        try {
            progress("Logged on. Requesting cloud file list for app " + appId + "...");
            SteamCloud cloud = steamClient.getHandler(SteamCloud.class);
            // Kotlin default args are not visible from Java — pass the scope explicitly.
            AppFileChangeList list = cloud.getAppFileListChange(
                            appId, 0L,
                            kotlinx.coroutines.CoroutineScopeKt.CoroutineScope(
                                    kotlinx.coroutines.Dispatchers.getIO()))
                    .get(60, TimeUnit.SECONDS);

            List<String> prefixes = list.getPathPrefixes();
            // A deleted (or forgotten) file stays in the list with a mark instead of leaving it.
            // Those are gone as far as every client is concerned: never download, compare or
            // list them, and tell the caller their names so a copy here can follow the delete.
            List<AppFileInfo> files = new java.util.ArrayList<>();
            java.util.Set<String> live = new java.util.HashSet<>();
            java.util.Set<String> marked = new java.util.HashSet<>();
            for (AppFileInfo f : list.getFiles()) {
                if (isLive(f)) { files.add(f); live.add(f.getFilename()); }
                else marked.add(f.getFilename());
            }
            marked.removeAll(live);   // deleted once, uploaded again since: it is there
            gone = java.util.Collections.unmodifiableSet(marked);
            progress("Cloud changelist #" + list.getCurrentChangeNumber()
                    + ": " + files.size() + " files"
                    + (marked.isEmpty() ? "" : (" (+" + marked.size() + " deleted)")) + ", "
                    + prefixes.size() + " path prefixes " + prefixes);
            for (String n : marked) Log.i(TAG, "marked deleted in the cloud: " + n);

            long totalBytes = 0;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < files.size(); i++) {
                AppFileInfo f = files.get(i);
                int pi = f.getPathPrefixIndex();
                String prefix = (pi >= 0 && pi < prefixes.size()) ? prefixes.get(pi) : ("prefix#" + pi);
                totalBytes += f.getRawFileSize();
                String line = String.format(java.util.Locale.ROOT, "[%d] %s%s  %,d B  %s",
                        i, prefix, f.getFilename(), f.getRawFileSize(), f.getTimestamp());
                Log.i(TAG, line);
                // The on-screen status view only shows the last line — batch a readable summary.
                if (i < 40) sb.append(line).append('\n');
            }
            if (files.size() > 40) sb.append("… +").append(files.size() - 40).append(" more (full list in logcat)\n");
            progress(sb.toString());

            if (listOnly) {
                // Report the listing to the UI and stop — this mode never downloads anything.
                java.util.List<CloudFile> out = new java.util.ArrayList<>();
                for (AppFileInfo f : files)
                    out.add(new CloudFile(f.getFilename(), f.getRawFileSize(),
                            f.getTimestamp() == null ? 0L : f.getTimestamp().getTime()));
                if (listener instanceof CloudListener) ((CloudListener) listener).onFileList(out);
                enumerationCompleted = true;
                done(files.isEmpty() ? "Nothing in the cloud for this game."
                                     : ("Found " + files.size() + " save(s) in the cloud."));
                return;
            }

            if (upload) {
                // The changelist doubles as "what's already up there": names it doesn't contain are
                // new and go silently; names it does contain would overwrite what the PC loads, so we
                // stop and ask once, listing them with both dates.
                java.util.Map<String, CloudFile> inCloud = new java.util.HashMap<>();
                java.util.Map<String, byte[]> cloudSha = new java.util.HashMap<>();
                for (AppFileInfo f : files) {
                    inCloud.put(f.getFilename(), new CloudFile(f.getFilename(), f.getRawFileSize(),
                            f.getTimestamp() == null ? 0L : f.getTimestamp().getTime()));
                    cloudSha.put(f.getFilename(), f.getShaFile());
                    cloudPathOf.put(f.getFilename(), prefixOf(f, prefixes) + f.getFilename());
                }
                uploadAll(cloud, prefixes.isEmpty() ? DEFAULT_CLOUD_PREFIX : prefixes.get(0),
                        inCloud, cloudSha);
                return;
            }

            if (pulled != null) pulled.listed(live.size());
            if (files.isEmpty()) {
                enumerationCompleted = true;
                done("Cloud enumeration OK: 0 files. Nothing to download.");
                return;
            }

            // PULL: fetch EVERY cloud save into a scratch dir, then hang up. Deciding what goes into
            // the user's Saves/ (and asking about names that clash) happens afterwards with no live
            // session — so a slow human answering a dialog can't cost us the connection, and a failed
            // download never lands anywhere near real saves.
            if (pullDir == null) { done("internal: no pull target"); return; }
            if (!pullDir.isDirectory() && !pullDir.mkdirs()) {
                done("Cannot create the temporary folder: " + pullDir);
                return;
            }
            int ok = 0, failed = 0, same = 0;
            for (AppFileInfo f : files) {
                if (!running) break;
                // Already have this exact file? The changelist carries the cloud's SHA-1, so we can
                // tell before spending any bandwidth — and it keeps the "same name" dialog for real
                // differences instead of asking about a file that is identical.
                if (compareDir != null && sameContent(new File(compareDir, f.getFilename()), f.getShaFile())) {
                    progress("Unchanged, skipping: " + f.getFilename());
                    pulled.same(f.getFilename(), f.getShaFile());
                    same++;
                    continue;
                }
                String path = prefixOf(f, prefixes) + f.getFilename();
                byte[] raw = fetchAndDecode(cloud, path, f.getRawFileSize(), f.getShaFile());
                if (raw == null) { failed++; continue; }   // fetchAndDecode logged the reason
                try {
                    pulled.store(f.getFilename(), raw, f.getTimestamp() == null ? 0L : f.getTimestamp().getTime(), f.getShaFile());
                    ok++;
                    progress("Downloaded: " + f.getFilename() + " (" + raw.length + " B)");
                } catch (java.io.IOException e) {
                    progress("FAILED " + f.getFilename() + ": " + redact(e));
                    failed++;
                }
            }
            enumerationCompleted = true;
            done("Downloaded " + ok + " save(s)"
                    + (same > 0 ? (", " + same + " already up to date") : "")
                    + (failed > 0 ? (", " + failed + " failed") : "")
                    + ". Disconnected from Steam.");
            return;
        } catch (Throwable t) {
            Log.e(TAG, "enumeration failed: " + redact(t));
            done("cloud enumeration failed: " + redact(t));
        } finally {
            running = false;   // one-shot: end the callback loop either way
        }
    }

    /** Where RimWorld's saves live in the cloud when the account has never synced from a PC yet.
     *  (Observed prefix on a real account: this exact string.) */
    private static final String DEFAULT_CLOUD_PREFIX =
            "%WinAppDataLocalLow%Ludeon Studios/RimWorld by Ludeon Studios/Saves/";

    /**
     * Push the selected local saves up to the cloud.
     *
     * Steam takes an upload as a BATCH: open it, then per file declare name/sizes/SHA and receive a
     * list of blocks to PUT, then commit the file, then close the batch. Each block either carries a
     * slice of our payload ({@code blockOffset}/{@code blockLength}) or a body Steam supplies itself
     * ({@code explicitBodyData}).
     *
     * The payload is built the same way the cloud hands files back: a ZIP with a single entry, where
     * {@code fileSize} is the archive and {@code rawFileSize} the real .rws — that symmetry is why the
     * download side could be decoded, so we mirror it here.
     *
     * Uploading REPLACES the cloud file of the same name, i.e. what the PC will next pick up, so the
     * log states for every file whether it creates or replaces.
     */
    private void uploadAll(SteamCloud cloud, String cloudPrefix,
                           java.util.Map<String, CloudFile> alreadyInCloud,
                           java.util.Map<String, byte[]> cloudSha) {
        CloudSyncState state = CloudSyncState.load(instanceName);
        File saveDir = new File(AppStorage.requireSingleton().getInstanceDir(instanceName),
                "unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Saves");
        java.util.List<File> picked = new java.util.ArrayList<>();
        int unchanged = 0;
        for (File f : orEmpty(saveDir.listFiles((d, n) -> n.endsWith(".rws")))) {
            // Identical to what's already up there? Sending it again would burn quota and bandwidth
            // and move the cloud timestamp for nothing — and would make us ask about "replacing" a
            // file with itself, e.g. right after pulling.
            if (sameContent(f, cloudSha.get(f.getName()))) { unchanged++; continue; }
            if (!com.rimdroid.premium.WholeSave.is(f)) {
                progress("Left alone: " + f.getName() + " (it was never written to its end)");
                continue;
            }
            picked.add(f);
        }
        // Deletions travel too, the way Steam does it — but ONLY for names this instance is on record
        // as having synced. A cloud file we never synced belongs to another instance or to the PC:
        // treating "not in this folder" as "deleted" would let a sync from an instance holding two
        // saves wipe every other colony out of the cloud, and off the PC on its next sync.
        java.util.Set<String> localNames = new java.util.HashSet<>();
        for (File f : orEmpty(saveDir.listFiles((d, n) -> n.endsWith(".rws")))) localNames.add(f.getName());
        java.util.List<String> toDelete = new java.util.ArrayList<>();
        int leftAlone = 0;
        if (!autoSync) {
            for (String known : state.knownNames())
                if (!localNames.contains(known) && alreadyInCloud.containsKey(known))
                    toDelete.add(cloudPrefix + known);
        } else {
            // Automatic: only what is newer here goes up. A cloud copy at least as new stays as it is
            // (the next pull brings it down instead), and nothing is ever deleted from the cloud.
            java.util.List<File> newer = new java.util.ArrayList<>();
            for (File f : picked) {
                CloudFile cf = alreadyInCloud.get(f.getName());
                if (cf != null && f.lastModified() <= cf.timestampMs + 2000L) continue;
                if (cf == null || pulled.mayReplace(f.getName(), cloudSha.get(f.getName()))) newer.add(f);
                else {
                    leftAlone++;
                    progress("Left alone: " + f.getName() + " (its version in the cloud didn't come down)");
                }
            }
            picked = newer;
        }

        if (deleteNames != null) {
            // Only the saves the player chose to delete everywhere: nothing goes up.
            picked = new java.util.ArrayList<>();
            toDelete = new java.util.ArrayList<>();
            for (String n : deleteNames) {
                String path = cloudPathOf.get(n);
                if (path != null) toDelete.add(path);
            }
            unchanged = 0;
        }
        if (picked.isEmpty() && toDelete.isEmpty()) {
            enumerationCompleted = true;
            allSent = allSent(0, 0, leftAlone, false, cancelled);
            done(unchanged > 0
                    ? ("Nothing to send — all " + unchanged + " save(s) already match the cloud.")
                    : ("Nothing to send: no saves in " + saveDir));
            return;
        }
        if (unchanged > 0) progress(unchanged + " save(s) already match the cloud — skipping those.");
        if (!toDelete.isEmpty())
            progress("Removing " + toDelete.size() + " save(s) from the cloud (deleted here since the "
                    + "last sync).");

        // Names the cloud already holds would replace what the PC loads next — ask once before any
        // of them goes up. New names need no question and are uploaded regardless of the answer.
        java.util.List<CloudFile> clashes = new java.util.ArrayList<>();
        for (File f : picked) {
            CloudFile cf = alreadyInCloud.get(f.getName());
            if (cf != null) clashes.add(cf);
        }
        if (!clashes.isEmpty() && !autoSync && listener instanceof CloudListener) {
            int answer;
            try {
                answer = ((CloudListener) listener).resolvePushConflicts(clashes).get(10, TimeUnit.MINUTES);
            } catch (Throwable t) {
                answer = PUSH_CANCEL;
            }
            if (answer == PUSH_CANCEL) {
                enumerationCompleted = true;
                done("Cancelled — nothing was sent.");
                return;
            }
            if (answer == PUSH_ONLY_NEW) {
                java.util.List<File> onlyNew = new java.util.ArrayList<>();
                for (File f : picked) if (!alreadyInCloud.containsKey(f.getName())) onlyNew.add(f);
                picked = onlyNew;
                if (picked.isEmpty()) {
                    enumerationCompleted = true;
                    done("Nothing new to send — every save is already in the cloud.");
                    return;
                }
            }
        }

        long batchId = 0;
        int ok = 0, failed = 0;
        java.util.List<String> deleted = new java.util.ArrayList<>();
        try {
            java.util.List<String> names = new java.util.ArrayList<>();
            for (File f : picked) names.add(cloudPrefix + f.getName());
            progress("Opening upload batch for " + picked.size() + " file(s)…");
            batchId = cloud.beginAppUploadBatch(
                            appId, "RimDroid", names, toDelete,
                            steamClient.getSteamID().convertToUInt64(),   // clientId (undocumented; SteamID works as an id)
                            0L,                                           // appBuildId — we don't track the game's build
                            ioScope())
                    .get(60, TimeUnit.SECONDS)
                    .getBatchID();
            Log.i(TAG, "upload batch id=" + batchId);

            // Naming a file in the batch's delete list only announces it: the delete itself is its
            // own call (what Steam's client sends), tied to this batch. Without it the file stays.
            if (!toDelete.isEmpty()) {
                in.dragonbra.javasteam.rpc.service.Cloud svc = steamClient
                        .getHandler(in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages.class)
                        .createService(in.dragonbra.javasteam.rpc.service.Cloud.class);
                for (String p : toDelete) {
                    EResult res;
                    try {
                        res = svc.clientDeleteFile(in.dragonbra.javasteam.protobufs.steamclient.SteammessagesCloudSteamclient
                                        .CCloud_ClientDeleteFile_Request.newBuilder()
                                        .setAppid(appId)
                                        .setFilename(p)
                                        .setIsExplicitDelete(true)
                                        .setUploadBatchId(batchId)
                                        .build())
                                .toFuture().get(60, TimeUnit.SECONDS).getResult();
                    } catch (Throwable t) {
                        Log.w(TAG, "delete failed for " + baseName(p) + ": " + redact(t));
                        res = null;
                    }
                    // Already gone counts as done.
                    if (res == EResult.OK || res == EResult.FileNotFound) {
                        deleted.add(p);
                        Log.i(TAG, "deleted from the cloud: " + baseName(p));
                    } else {
                        batchFailed = true;
                        Log.w(TAG, "cloud refused the delete of " + baseName(p) + ": " + res);
                    }
                }
            }

            for (File f : picked) {
                if (!running) break;
                try {
                    byte[] raw = readFile(f);
                    byte[] zip = zipSingleEntry(raw);
                    byte[] sha = java.security.MessageDigest.getInstance("SHA-1").digest(raw);
                    String cloudPath = cloudPrefix + f.getName();
                    progress((alreadyInCloud.containsKey(f.getName()) ? "Replacing " : "Creating ")
                            + f.getName() + " (" + zip.length + " B zipped / " + raw.length + " B raw)…");

                    // Mobile transfers drop mid-flight (the same "connection abort" the download side
                    // hit). Retry the whole file — the block URLs are one-shot, so each attempt asks
                    // beginFileUpload for a FRESH set. Commit only once the blocks are all through.
                    boolean sent = false;
                    final int MAX_UP = 4;
                    for (int attempt = 1; attempt <= MAX_UP && !sent && running; attempt++) {
                        if (attempt > 1) {
                            progress("Retrying " + f.getName() + " (" + attempt + "/" + MAX_UP + ")…");
                            try { Thread.sleep(1500L); } catch (InterruptedException ignored) {}
                        }
                        FileUploadInfo up = cloud.beginFileUpload(
                                        appId, zip.length, raw.length, sha, new java.util.Date(f.lastModified()),
                                        cloudPath,
                                        -1,                                   // platformsToSync = all
                                        steamClient.getCellID() == null ? 0 : steamClient.getCellID(),
                                        false,                                // canEncrypt — keep the payload plain
                                        false,                                // isSharedFile
                                        null,                                 // deprecatedRealm
                                        batchId, ioScope())
                                .get(60, TimeUnit.SECONDS);
                        sent = putBlocks(up, zip);
                    }
                    boolean committed = cloud.commitFileUpload(sent, appId, sha, cloudPath, ioScope())
                            .get(60, TimeUnit.SECONDS);
                    if (sent && committed) {
                        ok++;
                        // Both sides now hold this exact content — record it, so a later deletion
                        // here can be told apart from a file that was never ours.
                        state.remember(f.getName(), hex(sha));
                        state.save();
                        progress("Sent: " + f.getName());
                    }
                    else { failed++; progress("FAILED " + f.getName() + " (sent=" + sent + " committed=" + committed + ")"); }
                } catch (Throwable t) {
                    Log.e(TAG, "upload failed for " + f + ": " + redact(t));
                    progress("FAILED " + f.getName() + ": " + redact(t));
                    failed++;
                }
            }
        } catch (Throwable t) {
            batchFailed = true;
            Log.e(TAG, "upload batch failed: " + redact(t));
            progress("Upload batch error: " + redact(t));
            failed = picked.size() - ok;
        } finally {
            if (batchId != 0) {
                try { cloud.completeAppUploadBatch(appId, batchId, EResult.OK, ioScope()).get(60, TimeUnit.SECONDS); }
                catch (Throwable t) { batchFailed = true; Log.w(TAG, "completeAppUploadBatch: " + redact(t)); }
            }
            // Deleted ones leave the record, so nothing tries again; a refused one stays on it.
            for (String p : deleted) state.forget(baseName(p));
            // Cancelled: the next sync may already have written what it knows, and that is newer.
            if (!cancelled) state.save();
            enumerationCompleted = true;
            allSent = allSent(picked.size(), ok, leftAlone, batchFailed, cancelled);
            done("Send complete: " + ok + " uploaded"
                    + (toDelete.isEmpty() ? "" : (", " + deleted.size() + " of " + toDelete.size() + " removed from the cloud"))
                    + (failed > 0 ? (", " + failed + " failed") : "") + "."
                    + (ok > 0 ? " Your PC will pick them up next time Steam syncs RimWorld." : ""));
            running = false;
        }
    }

    /** PUT/POST every block Steam asked for. Returns false on the first block that doesn't take. */
    private boolean putBlocks(FileUploadInfo up, byte[] payload) {
        java.util.List<in.dragonbra.javasteam.steam.handlers.steamcloud.FileUploadBlockDetails> blocks =
                up.getBlockRequests();
        if (blocks == null || blocks.isEmpty()) {
            Log.w(TAG, "no upload blocks returned");
            return false;
        }
        for (int i = 0; i < blocks.size(); i++) {
            in.dragonbra.javasteam.steam.handlers.steamcloud.FileUploadBlockDetails b = blocks.get(i);
            String url = (b.getUseHttps() ? "https://" : "http://") + b.getUrlHost() + b.getUrlPath();
            // Steam either supplies the body itself, or wants a slice of our payload.
            byte[] body = (b.getExplicitBodyData() != null && b.getExplicitBodyData().length > 0)
                    ? b.getExplicitBodyData()
                    : java.util.Arrays.copyOfRange(payload, (int) b.getBlockOffset(),
                            Math.min(payload.length, (int) b.getBlockOffset() + b.getBlockLength()));
            try {
                java.net.HttpURLConnection c =
                        (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                c.setRequestMethod(httpMethodName(b.getHttpMethod()));
                c.setDoOutput(true);
                c.setConnectTimeout(30000);
                c.setReadTimeout(120000);
                c.setFixedLengthStreamingMode(body.length);
                if (b.getRequestHeaders() != null)
                    for (HttpHeaders h : b.getRequestHeaders()) c.setRequestProperty(h.getName(), h.getValue());
                try (java.io.OutputStream os = c.getOutputStream()) {
                    // In slices, so a slow upload still counts as moving (see lastActivity()).
                    for (int off = 0; off < body.length; off += 1 << 16) {
                        os.write(body, off, Math.min(1 << 16, body.length - off));
                        touch();
                    }
                }
                int code = c.getResponseCode();
                c.disconnect();
                Log.i(TAG, "block " + (i + 1) + "/" + blocks.size() + " " + body.length + " B -> HTTP " + code);
                if (code / 100 != 2) return false;
            } catch (Throwable t) {
                Log.e(TAG, "block " + (i + 1) + " failed: " + redact(t));
                return false;
            }
        }
        return true;
    }

    /** EHTTPMethod (SteamKit ordering) → the verb HttpURLConnection needs. */
    private static String httpMethodName(int m) {
        switch (m) {
            case 1: return "GET";
            case 2: return "HEAD";
            case 3: return "POST";
            case 5: return "DELETE";
            case 6: return "OPTIONS";
            default: return "PUT";   // 4, and the sane default for a block upload
        }
    }

    /** Wrap the bytes exactly like the cloud does: one ZIP entry (its name is irrelevant — the
     *  download side sees entries called "z"). */
    private static byte[] zipSingleEntry(byte[] raw) throws java.io.IOException {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(raw.length / 8 + 1024);
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(bos)) {
            zos.setLevel(9);
            zos.putNextEntry(new java.util.zip.ZipEntry("z"));
            zos.write(raw);
            zos.closeEntry();
        }
        return bos.toByteArray();
    }

    private static byte[] readFile(File f) throws java.io.IOException {
        byte[] out = new byte[(int) f.length()];
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f))) {
            in.readFully(out);
        }
        return out;
    }

    private static kotlinx.coroutines.CoroutineScope ioScope() {
        return kotlinx.coroutines.CoroutineScopeKt.CoroutineScope(kotlinx.coroutines.Dispatchers.getIO());
    }

    private static String prefixOf(AppFileInfo f, List<String> prefixes) {
        int i = f.getPathPrefixIndex();
        return (i >= 0 && i < prefixes.size()) ? prefixes.get(i) : "";
    }

    /**
     * Fetch one cloud file, decode it (Steam wraps files in a ZIP), and verify SHA-1 against the
     * cloud's {@code shaFile}. Returns the reconstructed raw bytes, or {@code null} on any failure
     * (network aborts after retries, encrypted-without-key, undecodable, or SHA mismatch — a
     * mismatch is a corruption we must NOT write). Uses {@link #progress} for per-file status; the
     * CALLER decides where to write and emits the terminal {@link #done}. Retries the whole fetch a
     * few times with a FRESH download URL each attempt (the Azure SAS url is short-lived/one-shot and
     * mobile networks drop mid-transfer).
     */
    private byte[] fetchAndDecode(SteamCloud cloud, String cloudPath, int rawFileSize, byte[] expectSha) {
        try {
            // The Azure blob URL is SAS-signed and short-lived, and the first run hit a mid-transfer
            // "connection abort" (mobile networks drop). Retry the WHOLE fetch — a FRESH download URL
            // each attempt (an expired/one-shot SAS can't be re-GET'd) — a few times before giving up.
            byte[] wire = null;
            FileDownloadInfo info = null;
            final int MAX = 4;
            for (int attempt = 1; attempt <= MAX && wire == null; attempt++) {
                try {
                    progress("Requesting download URL (attempt " + attempt + "/" + MAX + ")…");
                    // Kotlin default args (realm, forceProxy, parentScope) aren't visible from Java — pass all.
                    info = cloud.clientFileDownload(
                                    appId, cloudPath,
                                    in.dragonbra.javasteam.enums.ESteamRealm.SteamGlobal,
                                    false,
                                    kotlinx.coroutines.CoroutineScopeKt.CoroutineScope(
                                            kotlinx.coroutines.Dispatchers.getIO()))
                            .get(60, TimeUnit.SECONDS);

                    String url = (info.getUseHttps() ? "https://" : "http://")
                            + info.getUrlHost() + info.getUrlPath();
                    Log.i(TAG, "download info: host=" + info.getUrlHost() + " encrypted=" + info.getEncrypted()
                            + " fileSize=" + info.getFileSize() + " rawFileSize=" + info.getRawFileSize()
                            + " headers=" + (info.getRequestHeaders() == null ? 0 : info.getRequestHeaders().size()));
                    progress("Downloading " + String.format(java.util.Locale.ROOT, "%,d", info.getFileSize())
                            + " B (raw " + String.format(java.util.Locale.ROOT, "%,d", info.getRawFileSize())
                            + ", encrypted=" + info.getEncrypted() + ")…");

                    java.net.HttpURLConnection conn =
                            (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(30000);
                    conn.setReadTimeout(60000);
                    if (info.getRequestHeaders() != null)
                        for (HttpHeaders h : info.getRequestHeaders())
                            conn.setRequestProperty(h.getName(), h.getValue());

                    int code = conn.getResponseCode();
                    if (code != 200) {
                        Log.w(TAG, "attempt " + attempt + ": HTTP " + code + " " + conn.getResponseMessage());
                        conn.disconnect();
                        Thread.sleep(1500L);
                        continue;
                    }
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(
                            Math.max(1024, info.getFileSize()));
                    try (java.io.InputStream in = conn.getInputStream()) {
                        byte[] buf = new byte[1 << 16];
                        int n;
                        while ((n = in.read(buf)) != -1) { bos.write(buf, 0, n); touch(); }
                    } finally {
                        conn.disconnect();
                    }
                    byte[] got = bos.toByteArray();
                    // A truncated transfer (abort) leaves fewer bytes than fileSize — treat as a retry.
                    if (info.getFileSize() > 0 && got.length < info.getFileSize()) {
                        Log.w(TAG, "attempt " + attempt + ": short read " + got.length + "/" + info.getFileSize());
                        Thread.sleep(1500L);
                        continue;
                    }
                    wire = got;
                } catch (Throwable t) {
                    Log.w(TAG, "attempt " + attempt + " failed: " + redact(t));
                    if (attempt < MAX) { try { Thread.sleep(1500L); } catch (InterruptedException ignored) {} }
                }
            }
            if (wire == null) {
                progress("FAILED " + baseName(cloudPath) + ": network aborts after " + MAX + " attempts.");
                return null;
            }
            String magic = wire.length >= 4
                    ? String.format("%02x %02x %02x %02x", wire[0], wire[1], wire[2], wire[3]) : "(short)";
            Log.i(TAG, "downloaded " + wire.length + " bytes, magic=" + magic);

            if (info.getEncrypted()) {
                progress("FAILED " + baseName(cloudPath) + ": ENCRYPTED (magic " + magic
                        + ") — need the cloud key; skipping.");
                return null;
            }

            // Reconstruct the original bytes. Steam Cloud wraps each file in a ZIP (observed magic
            // "PK\3\4" 50 4b 03 04) whose single entry IS the real file; the fileSize/rawFileSize pair
            // is the zip vs contained size. So: sizes-match → plain; PK magic → unzip first entry;
            // else fall back to raw zlib inflate (some files may differ).
            byte[] raw = null;
            String method = null;
            boolean isZip = wire.length >= 4 && wire[0] == 0x50 && wire[1] == 0x4b
                    && wire[2] == 0x03 && wire[3] == 0x04;
            if (wire.length == rawFileSize) {
                raw = wire; method = "plain (no compression)";
            } else if (isZip) {
                try (java.util.zip.ZipInputStream zin = new java.util.zip.ZipInputStream(
                        new java.io.ByteArrayInputStream(wire))) {
                    java.util.zip.ZipEntry e = zin.getNextEntry();
                    if (e != null) {
                        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(rawFileSize);
                        byte[] buf = new byte[1 << 16];
                        int m;
                        while ((m = zin.read(buf)) != -1) out.write(buf, 0, m);
                        raw = out.toByteArray();
                        method = "zip-entry '" + e.getName() + "'";
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "zip extract failed: " + t);
                }
            } else {
                try {
                    java.util.zip.Inflater inf = new java.util.zip.Inflater();   // zlib fallback
                    inf.setInput(wire);
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(rawFileSize);
                    byte[] buf = new byte[1 << 16];
                    while (!inf.finished()) {
                        int m = inf.inflate(buf);
                        if (m == 0) { if (inf.finished() || inf.needsInput()) break; }
                        out.write(buf, 0, m);
                    }
                    inf.end();
                    raw = out.toByteArray();
                    method = "zlib-inflate";
                } catch (Throwable t) {
                    Log.w(TAG, "zlib inflate failed: " + t);
                }
            }
            if (raw == null) {
                progress("FAILED " + baseName(cloudPath) + ": undecodable (magic " + magic + ").");
                return null;
            }

            // A SHA mismatch = corruption. Never write a corrupt save into an instance.
            String sha = sha1Hex(raw);
            String expect = expectSha == null ? null : hex(expectSha);
            if (expect != null && !expect.equalsIgnoreCase(sha)) {
                progress("FAILED " + baseName(cloudPath) + ": SHA-1 mismatch (got " + sha + ").");
                return null;
            }
            Log.i(TAG, "decoded " + baseName(cloudPath) + " via " + method + ": " + raw.length
                    + " B, SHA-1 " + (expect == null ? "(no reference)" : "OK"));
            return raw;
        } catch (Throwable t) {
            Log.e(TAG, "fetch/decode failed for " + cloudPath + ": " + redact(t));
            progress("FAILED " + baseName(cloudPath) + ": " + redact(t));
            return null;
        }
    }

    /** listFiles() returns null for a missing/unreadable dir — treat that as "nothing there". */
    private static File[] orEmpty(File[] fs) { return fs == null ? new File[0] : fs; }

    /**
     * Is this local file byte-for-byte what the cloud holds? Compares against the SHA-1 the cloud
     * reports for that name, so "has it changed" is answered by CONTENT rather than by timestamps
     * (which drift across devices and say nothing about the bytes). False whenever we can't be sure —
     * an unreadable file or a missing hash means "treat as different", never skip on a guess.
     */
    private static boolean sameContent(File local, byte[] cloudSha1) {
        if (local == null || !local.isFile() || cloudSha1 == null || cloudSha1.length == 0) return false;
        try (java.io.FileInputStream in = new java.io.FileInputStream(local)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
            return java.util.Arrays.equals(md.digest(), cloudSha1);
        } catch (Throwable t) {
            Log.w(TAG, "sameContent check failed for " + local + ": " + t);
            return false;
        }
    }

    private static String baseName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** Cache-test writer (used only when no instance is targeted). */
    private File writeTestFile(String filename, byte[] data, String suffix) {
        try {
            File dir = new File(AppStorage.requireSingleton().getCachePath(), "cloud_test");
            if (!dir.isDirectory() && !dir.mkdirs()) return null;
            File out = new File(dir, baseName(filename) + suffix);
            try (java.io.FileOutputStream os = new java.io.FileOutputStream(out)) { os.write(data); }
            return out;
        } catch (Throwable t) {
            Log.w(TAG, "writeTestFile failed: " + t);
            return null;
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static String sha1Hex(byte[] data) throws java.security.NoSuchAlgorithmException {
        return hex(java.security.MessageDigest.getInstance("SHA-1").digest(data));
    }

    /** SHA-1 of a file as hex, or null if it can't be read — the key the sync record is built on. */
    public static String sha1Hex(File f) {
        if (f == null || !f.isFile()) return null;
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
            return hex(md.digest());
        } catch (Throwable t) {
            Log.w(TAG, "sha1 failed for " + f + ": " + t);
            return null;
        }
    }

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
