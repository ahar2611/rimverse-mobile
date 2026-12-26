package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.rimdroid.CloudPull;
import com.rimdroid.CloudSyncState;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.SteamCloudSpike;
import com.rimdroid.SteamDownloadSpike;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Keeps an instance's saves in step with Steam Cloud on its own, with the session stored at sign-in:
 * the cloud's newer saves come down before Play, this phone's newer saves go up after the game.
 *
 * Nothing is ever lost. Where this phone and the cloud hold different versions of a save, the newer
 * one keeps the name and the other is kept in Colonies → Backups ("phone" or "Steam Cloud" copy),
 * which the automatic clean-up never removes. A cloud version is only replaced once its copy is
 * safe here, and nothing is deleted from the cloud. Every call blocks, so run it off the main
 * thread. Never throws.
 */
public final class CloudSync {
    private static final String TAG = "RimDroid/CloudSync";
    private static final int APP_ID = SteamDownloadSpike.RIMWORLD_APP_ID;
    static final String KEY_ON = "pd_cloud_sync";
    private static final String KEY_LAST = "pd_cloud_last_";

    /** What one pull or push did. */
    static final class Result {
        int moved;               // saves brought down (pull) or sent up (push)
        boolean ran;             // signed in, switched on, and Steam answered
        boolean rejected;        // the stored session is no longer valid: sign in again
        boolean unsafe;          // a version could not be kept: nothing may be sent up
        int kept;                // versions that lost and were kept in the backups
        int removed;             // saves deleted from the cloud elsewhere, moved to Backups here
        boolean stopped;         // a game started meanwhile: the sync after that game does it all
        private CloudPull pulled;   // what the pull has seen: the push replaces nothing else
    }

    private static final SyncTurn TURN = new SyncTurn();

    private CloudSync() { }

    /**
     * Every start of a game says so here first, synced or not: a sync that still runs ends at its next step. The
     * answer goes to {@link #pull}.
     */
    public static int gameStarts() { return TURN.gameStarts(); }

    /** For {@link #sync}: taken when it is decided, so that a game starting right after it still counts. */
    static int turn() { return TURN.now(); }

    /** Signed in, switched on, and online (offline, Play must not wait for a sync that can't run). */
    static boolean enabled(Context c) {
        return SteamAccount.isSignedIn(c) && switchedOn() && online(c);
    }

    private static boolean online(Context c) {
        try {
            android.net.ConnectivityManager cm = c.getSystemService(android.net.ConnectivityManager.class);
            android.net.NetworkCapabilities nc = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (Throwable t) {
            return true;   // can't tell: let the timeout decide
        }
    }

    /** Signed in with sync switched on: what the game's main menu is told (it can't reach Steam itself). */
    public static boolean isOn(Context c) {
        try {
            // Also called from the game's own process, where the launcher's prefs object may not
            // exist yet: read the same file directly.
            LauncherPreferences lp = LauncherPreferences.getSingleton();
            SharedPreferences sp = lp != null ? lp.getSharedPrefs()
                    : c.getSharedPreferences(com.rimdroid.C.shprefs.NAME, Context.MODE_PRIVATE);
            return SteamAccount.isSignedIn(c) && sp.getBoolean(KEY_ON, false);
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean switchedOn() {
        return LauncherPreferences.requireSingleton().getSharedPrefs().getBoolean(KEY_ON, false);
    }

    /**
     * Sync starts OFF on a new install (Lanney, Dec 16). It used to start on, so an install that
     * already had the app keeps it on unless its owner switched it off. Writes the answer once.
     */
    static void settleDefault(Context c) {
        SharedPreferences sp = prefs();
        if (sp.contains(KEY_ON)) return;
        boolean updated;
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            updated = pi.firstInstallTime != pi.lastUpdateTime;
        } catch (Exception e) {
            updated = false;
        }
        sp.edit().putBoolean(KEY_ON, updated).apply();
    }

    static void setSwitchedOn(boolean on) {
        LauncherPreferences.requireSingleton().getSharedPrefs().edit().putBoolean(KEY_ON, on).apply();
    }

    /** When this instance last finished a sync with Steam Cloud, or 0. */
    static long lastSync(GameInstance gi) {
        return gi == null ? 0 : prefs().getLong(KEY_LAST + gi.getName(), 0);
    }

    private static SharedPreferences prefs() {
        return LauncherPreferences.requireSingleton().getSharedPrefs();
    }

    /**
     * Bring the cloud's newer saves down. Gives up (keeping everything as it was) once nothing has
     * moved for {@code idleMs}, or after {@code maxMs} in all, the wait for a sync that still ends
     * among it. {@code turn} is what {@link #gameStarts} gave.
     */
    static Result pull(Context context, GameInstance gi, int turn, long idleMs, long maxMs) {
        long until = System.nanoTime() + maxMs * 1_000_000L;
        try {
            if (!TURN.enter(turn, maxMs)) return new Result();
        } catch (InterruptedException e) {
            return new Result();
        }
        try {
            return bring(context, gi, turn, idleMs, (until - System.nanoTime()) / 1_000_000L);
        } finally {
            TURN.leave();
        }
    }

    private static Result bring(Context context, GameInstance gi, int turn, long idleMs, long maxMs) {
        Result r = new Result();
        File all = new File(context.getCacheDir(), "cloud_sync");
        try {
            if (gi == null || !enabled(context)) return r;
            SteamAccount acc = SteamAccount.load(context);
            if (acc == null) return r;
            File saves = SaveFiles.savesDir(gi);
            // A folder of its own: a download that was cut off may still write for a moment.
            clear(all);
            File temp = new File(all, Long.toString(System.nanoTime()));
            AtomicBoolean rejected = new AtomicBoolean();
            AtomicBoolean ok = new AtomicBoolean();
            java.util.List<String> same = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
            SteamCloudSpike spike = SteamCloudSpike.forPull(null, null, APP_ID, temp, saves,
                    listener(rejected, ok, null, "Downloaded", same)).withSession(acc.accountName, acc.refreshToken);
            run(spike, turn, idleMs, maxMs);
            if (rejected.get()) return rejected(context, r);
            if (!ok.get() || TURN.over(turn)) return r;

            CloudSyncState state = CloudSyncState.load(gi.getName());
            // Deleted from the cloud elsewhere (the PC, or Delete everywhere on another phone): a
            // copy here that is still the version both sides last agreed on follows the delete into
            // Backups, or the next push would bring it back. One played on here since stays, and
            // goes up as a save of its own.
            for (String name : spike.goneFromCloud()) {
                File here = new File(saves, name);
                if (!here.isFile()) { state.forget(name); continue; }
                String mine = SteamCloudSpike.sha1Hex(here);
                if (mine != null && state.matches(name, mine)) {
                    if (SaveFiles.remove(gi, here)) {
                        state.forget(name);
                        r.removed++;
                        Log.i(TAG, "pull: " + name + " was deleted from the cloud; moved to Backups");
                    } else {
                        r.unsafe = true;   // still here and still unsynced: nothing may go up
                    }
                } else {
                    state.forget(name);
                    Log.i(TAG, "pull: " + name + " deleted from the cloud but changed here; kept");
                }
            }
            // Saves that already match the cloud: both sides agree on them now.
            for (String name : same) {
                File here = new File(saves, name);
                if (here.isFile()) remember(state, here);
            }
            File[] got = temp.listFiles();
            if (got != null && got.length > 0) {
                if (!saves.isDirectory() && !saves.mkdirs()) return r;
                // Only files whose content differs from the one here were downloaded. A version is
                // kept in Backups only when it exists nowhere else: if one side still holds what both
                // agreed on at the last sync, only the other side has moved on (ordinary play).
                for (File f : got) {
                    File dest = new File(saves, f.getName());
                    if (!dest.exists()) {
                        if (move(f, dest)) { r.moved++; remember(state, dest); }
                        else r.unsafe = true;
                    } else if (f.lastModified() > dest.lastModified() + 2000L) {
                        // The cloud's is newer: this phone's version is kept first, then replaced.
                        String mine = SteamCloudSpike.sha1Hex(dest);
                        boolean safe;
                        if (mine != null && state.matches(dest.getName(), mine)) {
                            // Played on only elsewhere since: this version came from (or went to) the
                            // cloud. An ordinary backup is enough (the newest 5 are kept).
                            safe = SaveFiles.backUp(gi, dest) != null;
                        } else if (SaveFiles.hasCopy(gi, dest, mine)) {
                            safe = true;
                        } else {
                            safe = SaveFiles.keepCopy(gi, dest, dest.getName(), SaveFiles.FROM_PHONE) != null;
                            if (safe) r.kept++;
                        }
                        if (safe && move(f, dest)) {
                            r.moved++;
                            remember(state, dest);
                        } else {
                            r.unsafe = true;
                        }
                    } else {
                        // This phone's is newer and will be sent up, replacing the cloud's: keep the
                        // cloud's version here first, unless it is the one this phone last synced
                        // (then this phone simply played on) or a copy of it is already kept.
                        // If keeping fails, nothing may be sent.
                        String theirs = SteamCloudSpike.sha1Hex(f);
                        if (theirs != null && state.matches(f.getName(), theirs)) {
                            Log.i(TAG, "pull: " + f.getName() + " moved on only here; no copy needed");
                        } else if (SaveFiles.hasCopy(gi, f, theirs)) {
                            Log.i(TAG, "pull: " + f.getName() + " cloud version already kept");
                        } else if (SaveFiles.keepCopy(gi, f, f.getName(), SaveFiles.FROM_CLOUD) != null) {
                            r.kept++;
                        } else {
                            r.unsafe = true;
                        }
                    }
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
            state.save();
            r.pulled = spike.pulled();
            r.ran = true;
            // Saves that did not come down stay as they are on both sides, and the time of the last sync too.
            if (r.pulled.whole()) stamp(gi);
            else Log.w(TAG, "pull: not every save came down; the rest waits for the next sync");
            Log.i(TAG, "pull: " + r.moved + " save(s) from the cloud into " + gi.getName());
        } catch (Throwable t) {
            Log.w(TAG, "pull skipped", t);
        } finally {
            clear(all);
        }
        return r;
    }

    private static void clear(File dir) {
        File[] in = dir.listFiles();
        if (in == null) return;
        for (File f : in) {
            if (f.isDirectory()) clear(f);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /**
     * After a game: first the pull (so every cloud version that would be replaced is kept here),
     * then this phone's newer saves go up. Nothing is sent unless the pull went through cleanly.
     * {@code turn} is what {@link #turn} gave.
     */
    static Result sync(Context context, GameInstance gi, int turn, long idleMs, long maxMs) {
        Result r = new Result();
        boolean playing = false;
        try {
            if (TURN.enter(turn, maxMs)) {
                try {
                    // It may have waited for the pull of a game that is open by now.
                    playing = InstanceShortcuts.isGameRunning(context);
                    if (!playing) r = bring(context, gi, turn, idleMs, maxMs);
                    if (!r.rejected && r.ran && !r.unsafe && !TURN.over(turn)) {
                        Result in = r;
                        r = push(context, gi, turn, idleMs, maxMs, in.pulled);
                        r.kept += in.kept;
                        r.removed += in.removed;
                    }
                } finally {
                    TURN.leave();
                }
            }
        } catch (InterruptedException ignored) { }
        r.stopped = playing || TURN.over(turn);
        return r;
    }

    private static void remember(CloudSyncState state, File f) {
        String sha = SteamCloudSpike.sha1Hex(f);
        if (sha != null) state.remember(f.getName(), sha);
    }

    /** Send this phone's newer saves up. Only through {@link #sync}, which keeps the cloud's first. */
    private static Result push(Context context, GameInstance gi, int turn, long idleMs, long maxMs, CloudPull pulled) {
        Result r = new Result();
        try {
            if (gi == null || !enabled(context)) return r;
            if (!SaveFiles.savesDir(gi).isDirectory()) return r;
            SteamAccount acc = SteamAccount.load(context);
            if (acc == null) return r;
            AtomicBoolean rejected = new AtomicBoolean();
            AtomicBoolean ok = new AtomicBoolean();
            AtomicInteger sent = new AtomicInteger();
            SteamCloudSpike spike = SteamCloudSpike.forPush(null, null, APP_ID, gi.getName(),
                    listener(rejected, ok, sent, "Sent: ", null)).withSession(acc.accountName, acc.refreshToken)
                    .autoSync(pulled);
            run(spike, turn, idleMs, maxMs);
            if (rejected.get()) return rejected(context, r);
            if (!ok.get()) return r;
            r.moved = sent.get();
            r.ran = true;
            if (pulled.whole()) stamp(gi);
            Log.i(TAG, "push: " + r.moved + " save(s) from " + gi.getName() + " to the cloud");
        } catch (Throwable t) {
            Log.w(TAG, "push skipped", t);
        }
        return r;
    }

    /**
     * Removes one save from Steam Cloud (the player deleted it everywhere). Automatic sync never
     * deletes, so without this a deleted colony would come back on the next sync. True when the
     * cloud no longer holds it.
     */
    static boolean deleteFromCloud(Context context, GameInstance gi, String name, long idleMs, long maxMs) {
        try {
            if (gi == null || name == null || !SteamAccount.isSignedIn(context)) return false;
            SteamAccount acc = SteamAccount.load(context);
            if (acc == null) return false;
            AtomicBoolean rejected = new AtomicBoolean();
            AtomicBoolean ok = new AtomicBoolean();
            SteamCloudSpike spike = SteamCloudSpike.forPush(null, null, APP_ID, gi.getName(),
                    listener(rejected, ok, null, "", null)).withSession(acc.accountName, acc.refreshToken)
                    .deleteOnly(java.util.Collections.singleton(name));
            run(spike, idleMs, maxMs);
            if (rejected.get()) { rejected(context, new Result()); return false; }
            boolean done = ok.get() && !spike.batchFailed();
            // Steam answering is not enough: only a fresh list without the save proves it is gone.
            if (done) done = Boolean.FALSE.equals(inCloud(acc, name, idleMs, maxMs));
            Log.i(TAG, "delete from the cloud: " + (done ? "done" : "failed"));
            return done;
        } catch (Throwable t) {
            Log.w(TAG, "delete from the cloud failed: " + SteamCloudSpike.redact(t));
            return false;
        }
    }

    /** Whether the cloud still lists {@code name} as a live save; null when Steam didn't answer. */
    private static Boolean inCloud(SteamAccount acc, String name, long idleMs, long maxMs)
            throws InterruptedException {
        java.util.concurrent.atomic.AtomicReference<Boolean> found = new java.util.concurrent.atomic.AtomicReference<>();
        SteamCloudSpike spike = SteamCloudSpike.forList(null, null, APP_ID, new SteamCloudSpike.CloudListener() {
            @Override public void onFileList(java.util.List<SteamCloudSpike.CloudFile> files) {
                boolean there = false;
                for (SteamCloudSpike.CloudFile f : files) if (name.equals(f.filename)) there = true;
                found.set(there);
            }
            @Override public java.util.concurrent.CompletableFuture<String> requestSteamGuardCode(boolean previousWrong, String email) {
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            }
            @Override public void onProgress(String message) { }
            @Override public void onSessionRejected() { }
            @Override public void onDone(String message) { }
        }).withSession(acc.accountName, acc.refreshToken);
        run(spike, idleMs, maxMs);
        return found.get();
    }

    private static Result rejected(Context context, Result r) {
        // A refused session can't be fixed by retrying: sign out, so Settings asks for a sign-in.
        SteamAccount.signOut(context);
        r.rejected = true;
        return r;
    }

    private static void stamp(GameInstance gi) {
        prefs().edit().putLong(KEY_LAST + gi.getName(), System.currentTimeMillis()).apply();
    }

    /** Done messages that mean Steam answered and the job finished (see SteamCloudSpike). */
    private static boolean finished(String m) {
        return m != null && (m.startsWith("Downloaded ") || m.startsWith("Cloud enumeration OK")
                || m.startsWith("Send complete") || m.startsWith("Nothing to send"));
    }

    private static SteamCloudSpike.CloudListener listener(AtomicBoolean rejected, AtomicBoolean ok,
                                                          AtomicInteger count, String countPrefix,
                                                          java.util.List<String> unchanged) {
        return new SteamCloudSpike.CloudListener() {
            @Override public void onFileList(java.util.List<SteamCloudSpike.CloudFile> files) { }
            @Override public java.util.concurrent.CompletableFuture<String> requestSteamGuardCode(boolean previousWrong, String email) {
                // A stored session never asks for a code; if Steam does, this sync just gives up.
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            }
            @Override public void onProgress(String message) {
                if (count != null && message != null && message.startsWith(countPrefix)) count.incrementAndGet();
                if (unchanged != null && message != null && message.startsWith(UNCHANGED))
                    unchanged.add(message.substring(UNCHANGED.length()));
            }
            @Override public void onSessionRejected() { rejected.set(true); }
            @Override public void onDone(String message) { ok.set(finished(message)); }
        };
    }

    /** SteamCloudSpike's note for a save that already matches the cloud (not downloaded). */
    private static final String UNCHANGED = "Unchanged, skipping: ";

    /**
     * Runs the job on its own thread and waits for it while it keeps moving: it is cancelled once
     * nothing has happened for {@code idleMs} (no step, no bytes), or after {@code maxMs} in all.
     */
    private static void run(SteamCloudSpike spike, long idleMs, long maxMs) throws InterruptedException {
        run(spike, null, idleMs, maxMs);
    }

    /** The same, and it is also cancelled once {@code turn} is over. */
    private static void run(SteamCloudSpike spike, Integer turn, long idleMs, long maxMs) throws InterruptedException {
        CountDownLatch end = new CountDownLatch(1);
        Thread t = new Thread(() -> {
            try { spike.run(); } finally { end.countDown(); }
        }, "rd-cloud-sync");
        long start = System.currentTimeMillis();
        t.start();
        while (!end.await(500, TimeUnit.MILLISECONDS)) {
            long now = System.currentTimeMillis();
            boolean stalled = now - Math.max(start, spike.lastActivity()) > idleMs;
            boolean over = turn != null && TURN.over(turn);
            if (stalled || over || now - start > maxMs) {
                Log.i(TAG, "Steam Cloud " + (over ? "sync ends, a game starts" : stalled ? "stopped moving: skipped" : "took too long: skipped"));
                spike.cancel();
                end.await(5, TimeUnit.SECONDS);
                return;
            }
        }
    }

    private static boolean move(File from, File to) {
        long when = from.lastModified();
        File tmp = new File(to.getPath() + ".rdtmp");
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
        boolean ok = from.renameTo(tmp);
        if (!ok) {
            try {
                java.nio.file.Files.copy(from.toPath(), tmp.toPath());
                ok = true;
            } catch (Exception e) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();   // cut off, on a full disk
                return false;
            }
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.setLastModified(when);
        // rename() replaces the old file in one step: there is never a moment without either.
        return tmp.renameTo(to);
    }
}
