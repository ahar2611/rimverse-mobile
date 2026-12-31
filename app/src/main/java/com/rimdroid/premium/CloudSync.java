package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.rimdroid.CloudPull;
import com.rimdroid.CloudSyncState;
import com.rimdroid.GogAuth;
import com.rimdroid.GogCloud;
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
import java.util.function.BooleanSupplier;

/**
 * Keeps an instance's saves in step with Steam Cloud and GOG's cloud on its own, with the session stored at sign-in:
 * the cloud's newer saves come down before Play, this phone's newer saves go up after the game.
 *
 * Nothing is ever lost. Where this phone and the cloud hold different versions of a save, the newer
 * one keeps the name and the other is kept in Colonies → Backups ("phone", "Steam Cloud" or "GOG" copy),
 * which the automatic clean-up never removes. A cloud version is only replaced once its copy is
 * safe here, and nothing is deleted from the cloud. Every call blocks, so run it off the main
 * thread. Never throws.
 */
public final class CloudSync {
    private static final String TAG = "RimDroid/CloudSync";
    private static final int APP_ID = SteamDownloadSpike.RIMWORLD_APP_ID;
    static final String KEY_ON = "pd_cloud_sync", KEY_GOG = "pd_cloud_sync_gog";
    private static final String KEY_LAST = "pd_cloud_last_", KEY_LAST_OF = "pd_cloud_last_of_";

    /** What one pull or push did. */
    static final class Result {
        int moved;               // saves brought down (pull) or sent up (push)
        boolean ran;             // signed in, switched on, and the cloud answered
        boolean rejected;        // the stored session is no longer valid: sign in again
        boolean unsafe;          // a version could not be kept: nothing may be sent up
        int kept;                // versions that lost and were kept in the backups
        int removed;             // saves deleted from the cloud elsewhere, moved to Backups here
        int gog;                 // of the moved ones, GOG's
        boolean gogRejected;     // GOG's sign-in is over
        boolean stopped;         // a game started meanwhile: the sync after that game does it all
        private CloudPull pulled;   // what the pull has seen: the push replaces nothing else

        private void add(Result o) {
            moved += o.moved;
            gog += o.gog;
            ran |= o.ran;
            rejected |= o.rejected;
            gogRejected |= o.gogRejected;
            unsafe |= o.unsafe;
            kept += o.kept;
            removed += o.removed;
        }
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

    static boolean atWork() { return TURN.taken(); }

    /** Signed in, switched on, and online (offline, Play must not wait for a sync that can't run). */
    static boolean enabled(Context c) {
        return on(c) && online(c);
    }

    /** At least one cloud is signed in and switched on. */
    static boolean on(Context c) { return steam(c) || gog(c); }

    static boolean steam(Context c) { return SteamAccount.isSignedIn(c) && switchedOn(); }

    static boolean gog(Context c) { return GogAuth.isSignedIn() && gogSwitchedOn(); }

    /** Why a download stands still: the phone has no connection, or it has one and Steam doesn't answer. */
    static int waitText(Context c, boolean gog) {
        return gog || !online(c) ? com.rimdroid.R.string.pd_gog_wait : com.rimdroid.R.string.pd_w_steam_wait;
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

    /** Signed in with sync switched on: what the game's main menu is told (it can't reach the clouds itself). */
    public static boolean isOn(Context c) {
        try {
            // Also called from the game's own process, where the launcher's prefs object may not
            // exist yet: read the same file directly.
            LauncherPreferences lp = LauncherPreferences.getSingleton();
            SharedPreferences sp = lp != null ? lp.getSharedPrefs()
                    : c.getSharedPreferences(com.rimdroid.C.shprefs.NAME, Context.MODE_PRIVATE);
            return SteamAccount.isSignedIn(c) && sp.getBoolean(KEY_ON, false) || GogAuth.isSignedIn() && sp.getBoolean(KEY_GOG, false);
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean switchedOn() {
        return LauncherPreferences.requireSingleton().getSharedPrefs().getBoolean(KEY_ON, false);
    }

    /** GOG's own switch: off until the player turns it on. */
    static boolean gogSwitchedOn() { return prefs().getBoolean(KEY_GOG, false); }

    static void setGogSwitchedOn(boolean on) {
        prefs().edit().putBoolean(KEY_GOG, on).apply();
        SaveSyncAsk.answered(SaveSyncAsk.Cloud.GOG);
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
        SaveSyncAsk.answered(SaveSyncAsk.Cloud.STEAM);
    }

    /** When this instance last finished a sync with a cloud, or 0: its saves came down, and after a game went up too. */
    static long lastSync(GameInstance gi) {
        return gi == null ? 0 : prefs().getLong(KEY_LAST + gi.getName(), 0);
    }

    /** The same for one cloud. Up to beta 6 there was only Steam's, and one time for all. */
    static long lastSync(GameInstance gi, SaveSyncAsk.Cloud cloud) {
        if (gi == null) return 0;
        long at = prefs().getLong(keyLast(gi, cloud), 0);
        return at == 0 && cloud == SaveSyncAsk.Cloud.STEAM && !prefs().contains(keyLast(gi, SaveSyncAsk.Cloud.GOG)) ? lastSync(gi) : at;
    }

    private static String keyLast(GameInstance gi, SaveSyncAsk.Cloud cloud) { return KEY_LAST_OF + cloud + "_" + gi.getName(); }

    private static SharedPreferences prefs() {
        return LauncherPreferences.requireSingleton().getSharedPrefs();
    }

    /**
     * Bring the cloud's newer saves down. Gives up (keeping everything as it was) once nothing has
     * moved for {@code idleMs}, or after {@code maxMs} in all: both clouds together, the wait for a
     * sync that still ends among it. {@code turn} is what {@link #gameStarts} gave.
     */
    static Result pull(Context context, GameInstance gi, int turn, long idleMs, long maxMs) {
        Result r = new Result();
        if (gi == null || !enabled(context)) return r;
        long until = System.nanoTime() + maxMs * 1_000_000L;
        try {
            if (!TURN.enter(turn, maxMs)) return r;
        } catch (InterruptedException e) {
            return r;
        }
        try {
            if (steam(context)) r.add(pullSteam(context, gi, turn, idleMs, left(until), false));
            // What Steam left of the time: before Play the mod waits for the saves only so long.
            long left = left(until);
            if (gog(context) && left > 0) r.add(gog(context, gi, turn, Math.min(idleMs, left), left, false));
        } finally {
            TURN.leave();
        }
        return r;
    }

    private static long left(long until) { return (until - System.nanoTime()) / 1_000_000L; }

    /** GOG's half: the pull, and with {@code send} this phone's newer saves after it, if it went through cleanly. */
    private static Result gog(Context context, GameInstance gi, int turn, long idleMs, long maxMs, boolean send) {
        Result r = new Result();
        try {
            GogCloudSync s = gogSync(context, gi, idleMs, maxMs, () -> TURN.over(turn));
            s.pull(r);
            if (send && r.ran && !r.unsafe) {
                r.moved = 0;
                r.ran = false;
                s.push(r);
            }
            if (r.ran && !r.unsafe) stamp(gi, SaveSyncAsk.Cloud.GOG);
        } catch (GogAuth.SignedOut e) {
            r.gogRejected = true;
        } catch (Throwable t) {
            r.ran = false;
            Log.w(TAG, "GOG skipped: " + t);
        }
        r.gog = r.moved;
        return r;
    }

    private static GogCloudSync gogSync(Context context, GameInstance gi, long idleMs, long maxMs, BooleanSupplier over) {
        return new GogCloudSync(GogCloud.open(context, idleMs, maxMs, over), SaveFiles.savesDir(gi), new File(gi.getGamePath()),
                new File(context.getCacheDir(), "cloud_sync_gog/" + gi.getName()), keeper(gi, SaveFiles.FROM_GOG));
    }

    private static CloudMerge.Keeper keeper(GameInstance gi, String cloud) {
        return new CloudMerge.Keeper() {
            @Override public boolean backUp(File save) { return SaveFiles.backUp(gi, save) != null; }
            @Override public boolean hasCopy(File save, String sha) { return SaveFiles.hasCopy(gi, save, sha); }
            @Override public boolean keep(File save, boolean fromPhone) {
                return SaveFiles.keepCopy(gi, save, save.getName(), fromPhone ? SaveFiles.FROM_PHONE : cloud) != null;
            }
            @Override public boolean remove(File save) { return SaveFiles.remove(gi, save); }
        };
    }

    /** @param sends this phone's newer saves go up after it: only then is the sync done, and {@link #push} sets its time */
    private static Result pullSteam(Context context, GameInstance gi, int turn, long idleMs, long maxMs, boolean sends) {
        Result r = new Result();
        File all = new File(context.getCacheDir(), "cloud_sync");
        try {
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
            if (!CloudMerge.merge(saves, temp, spike.goneFromCloud(), same, state, keeper(gi, SaveFiles.FROM_CLOUD), r)) return r;
            state.save();
            r.pulled = spike.pulled();
            r.ran = true;
            // Saves that did not come down stay as they are on both sides, and the time of the last sync too.
            if (!r.pulled.whole()) Log.w(TAG, "pull: not every save came down; the rest waits for the next sync");
            else if (!sends && !r.unsafe) stamp(gi, SaveSyncAsk.Cloud.STEAM);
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
        if (gi == null || !enabled(context)) return r;
        boolean playing = false;
        try {
            if (TURN.enter(turn, maxMs)) {
                try {
                    // It may have waited for the pull of a game that is open by now.
                    playing = InstanceShortcuts.isGameRunning(context);
                    if (!playing) WholeSave.putBack(SaveFiles.savesDir(gi));
                    if (!playing && steam(context)) r.add(syncSteam(context, gi, turn, idleMs, maxMs));
                    if (!playing && gog(context) && !TURN.over(turn)) r.add(gog(context, gi, turn, idleMs, maxMs, true));
                } finally {
                    TURN.leave();
                }
            }
        } catch (InterruptedException ignored) { }
        r.stopped = playing || TURN.over(turn);
        return r;
    }

    private static Result syncSteam(Context context, GameInstance gi, int turn, long idleMs, long maxMs) {
        Result in = pullSteam(context, gi, turn, idleMs, maxMs, true);
        if (in.rejected || !in.ran || in.unsafe || TURN.over(turn)) return in;
        Result out = push(context, gi, turn, idleMs, maxMs, in.pulled);
        out.kept += in.kept;
        out.removed += in.removed;
        return out;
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
            if (!spike.allSent()) Log.w(TAG, "push: not every save went up; the rest waits for the next sync");
            else if (pulled.whole()) stamp(gi, SaveSyncAsk.Cloud.STEAM);
            Log.i(TAG, "push: " + r.moved + " save(s) from " + gi.getName() + " to the cloud");
        } catch (Throwable t) {
            Log.w(TAG, "push skipped", t);
        }
        return r;
    }

    /**
     * Removes one save from every cloud signed in to (the player deleted it everywhere). Automatic sync never
     * deletes, so without this a deleted colony would come back on the next sync. True when no
     * cloud holds it any longer.
     */
    static boolean deleteFromCloud(Context context, GameInstance gi, String name, long idleMs, long maxMs) {
        boolean done = true;
        if (SteamAccount.isSignedIn(context)) done = deleteFromSteam(context, gi, name, idleMs, maxMs);
        if (gog(context)) {
            try {
                done &= gi != null && name != null && gogSync(context, gi, idleMs, maxMs, () -> false).delete(name);
            } catch (Throwable t) {
                Log.w(TAG, "delete from GOG failed: " + t);
                done = false;
            }
        }
        return done;
    }

    private static boolean deleteFromSteam(Context context, GameInstance gi, String name, long idleMs, long maxMs) {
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

    private static void stamp(GameInstance gi, SaveSyncAsk.Cloud cloud) {
        long now = System.currentTimeMillis();
        prefs().edit().putLong(KEY_LAST + gi.getName(), now).putLong(keyLast(gi, cloud), now).apply();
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
}
