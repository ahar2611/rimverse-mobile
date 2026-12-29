package com.rimdroid.premium;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.rimdroid.InstanceShortcuts;
import com.rimdroid.ModImporter;
import com.rimdroid.SteamAnonModDownloader;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.CommunityRules;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModSorter;
import com.rimdroid.mods.ModUpdateUndo;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Workshop mods straight into the game: downloaded anonymously next to the instance's Mods folder,
 * moved into it, switched on with what they need, and the load order sorted. One batch at a time,
 * kept here so it carries on when the Workshop screen rotates or closes.
 */
final class WorkshopDownload {

    private static final String TAG = "RimDroid/Workshop";
    /** Mods on their way side by side: most of a small mod's time is asking Steam for it, not its bytes. */
    private static final int AT_ONCE = 3;
    /**
     * Where they download, in the game's folder: from there into Mods is a rename. (The cache folder
     * would do for that too, but Android goes on counting what was written there as cache.)
     */
    private static final String STAGE = ".rd_workshop";
    /** Finished mods a stopped app left there are used by the next download for so long. */
    private static final long KEEP_MS = 2 * 24 * 3600_000L;
    private static final WorkshopDownload INSTANCE = new WorkshopDownload();

    static WorkshopDownload get() { return INSTANCE; }

    /** What the Workshop screen shows while a download runs, and once it is over. */
    interface Watcher {
        void onDownloadChanged();
    }

    static final class Result {
        final List<String> added = new ArrayList<>();
        final List<String> updated = new ArrayList<>();
        final List<String> failed = new ArrayList<>();
        /** Mods of a collection that were already there in Steam's newest version: not downloaded again. */
        final List<String> current = new ArrayList<>();
        /** Of the added ones, those made for another RimWorld version (ModVersions), and the game's own. */
        final List<String> otherVersion = new ArrayList<>();
        String game = "";
        boolean cancelled;
        /** Installed, but the game was running or the list could not be written: not switched on. */
        boolean notSwitchedOn;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private Watcher view;
    private volatile boolean running;
    private volatile SteamAnonModDownloader active;
    /** The running batch's; a new one each time, so a stopped batch's last words don't count in the next. */
    private volatile WorkshopProgress progress = new WorkshopProgress();
    /** With what waits behind the running batch. */
    private volatile int total;
    private volatile boolean installing;
    private Result result;
    private volatile boolean updateBatch;
    /** The last update batch's outcome, for the Mods page (kept apart from the Workshop screen's summary). */
    private Result updateResult;

    synchronized Result takeUpdateResult() {
        Result r = updateResult;
        updateResult = null;
        return r;
    }

    boolean isRunning() { return running; }
    /** Also between two batches, and while the mod list is written after the last one. */
    synchronized boolean atWork() { return running || settling || handedOver != null; }
    /** The running batch updates installed mods (ModUpdater), not new ones. */
    boolean updating() { return running && updateBatch; }
    int index() { return progress.index(); }
    int total() { return total; }
    /** Of the whole running batch. */
    int percent() { return progress.percent(); }
    /** One mod's own percent, or -1 while it waits its turn. */
    int percentOf(long id) { return progress.percentOf(id); }
    /** The names of the mods on their way now, or null. */
    String current() { return progress.current(); }
    boolean installing() { return installing; }

    /** The finished download's outcome, once: the screen showing it takes it. */
    synchronized Result takeResult() {
        Result r = result;
        result = null;
        return r;
    }

    synchronized void setView(Watcher v) { view = v; }

    synchronized void clearView(Watcher v) { if (view == v) view = null; }

    void cancel() {
        SteamAnonModDownloader dl = active;
        if (dl != null) dl.cancel();
    }

    /** Mods asked for while a download runs: they go next, into {@link #pendingGame}. */
    private final Map<Long, String> pending = new LinkedHashMap<>();
    private GameInstance pendingGame;
    /** The ids the running download is getting. */
    private final Set<Long> inFlight = new HashSet<>();
    /** What waited, between the end of one batch and the start of the next: still on its way. */
    private Set<Long> handedOver;
    /** The batch is in, the mod list is still being put in order after it. */
    private volatile boolean settling;

    /** Downloads {@code wanted} now, or right after the one running. */
    synchronized boolean add(Context ctx, GameInstance gi, Map<Long, String> wanted) {
        if (!running && handedOver == null) return start(ctx, gi, wanted);
        for (Map.Entry<Long, String> e : wanted.entrySet()) {
            if (busyWith(e.getKey())) continue;
            pending.put(e.getKey(), e.getValue());
            total++;
        }
        pendingGame = gi;
        changed();
        return true;
    }

    /** Whether this mod is downloading or waiting its turn. */
    synchronized boolean busyWith(long id) {
        return running && inFlight.contains(id) || pending.containsKey(id) || handedOver != null && handedOver.contains(id);
    }

    /** Whether one of these is still on its way, or the mod list is still being written after them. */
    synchronized boolean busyWithAny(Iterable<Long> ids) {
        if (settling) return true;
        for (long id : ids) if (busyWith(id)) return true;
        return false;
    }

    /** Starts downloading {@code wanted} (Workshop id to title) into {@code gi}; false if one is running. */
    synchronized boolean start(Context ctx, GameInstance gi, Map<Long, String> wanted) {
        return start(ctx, gi, wanted, null);
    }

    /**
     * Downloads new versions of installed mods: {@code folders} is each one's folder now. The old
     * copies move aside for Undo (ModUpdateUndo); on/off and the load order stay as they are.
     * False if a download is already running.
     */
    synchronized boolean startUpdate(Context ctx, GameInstance gi, Map<Long, String> wanted, Map<Long, File> folders) {
        return start(ctx, gi, wanted, new LinkedHashMap<>(folders));
    }

    private synchronized boolean start(Context ctx, GameInstance gi, Map<Long, String> wanted, Map<Long, File> updateFolders) {
        if (running || wanted.isEmpty()) return false;
        updateBatch = updateFolders != null;
        Context app = ctx.getApplicationContext();
        appContext = app;
        running = true;
        total = wanted.size();
        final WorkshopProgress progress = new WorkshopProgress();
        progress.items(wanted);
        this.progress = progress;
        Map<Long, String> titles = new LinkedHashMap<>(wanted);
        inFlight.clear();
        inFlight.addAll(titles.keySet());
        File stage = new File(gi.getGamePath(), STAGE);
        sweep(stage);
        Map<Long, Got> arrived = new LinkedHashMap<>();
        Object lock = new Object();
        final String[] doneMessage = {null};
        List<String> upToDate = java.util.Collections.synchronizedList(new ArrayList<>());
        SteamAnonModDownloader dl = new SteamAnonModDownloader(new ArrayList<>(titles.keySet()),
                new SteamAnonModDownloader.Listener() {
                    @Override public void onProgress(String message) {}
                    @Override public void onItemStart(long id) {
                        progress.start(id);
                        changed();
                    }
                    private volatile int told = -1;
                    @Override public void onItemPercent(long id, int p) {
                        progress.percent(id, p);
                        int now = progress.percent();
                        if (now == told) return;   // the bar wouldn't move
                        told = now;
                        changed();
                    }
                    @Override public void onItemEnd(long id, boolean ok) {
                        progress.end(id, ok);
                        changed();
                    }
                    @Override public void onSizes(Map<Long, Long> bytes) { progress.sizes(bytes); }
                    private Map<Long, Long> here;
                    @Override public boolean alreadyHave(long id, long manifest, String title) {
                        if (updateFolders != null) return false;
                        if (here == null) here = WorkshopPlan.versions(new File(gi.getGamePath(), "Mods"));
                        Long v = here.get(id);
                        if (v == null || v != manifest) return false;
                        upToDate.add(title != null && !title.isEmpty() ? title : String.valueOf(id));
                        return true;
                    }
                    @Override public void onItems(Map<Long, String> items) {
                        synchronized (WorkshopDownload.this) {
                            WorkshopPlan.unfold(titles, items);
                            inFlight.addAll(titles.keySet());
                            total = titles.size() + pending.size();
                            progress.items(titles);
                        }
                        changed();
                    }
                    @Override public void onModFolder(long workshopId, File folder, String version) {
                        synchronized (arrived) { arrived.put(workshopId, new Got(folder, version)); }
                    }
                    @Override public void onDone(String message) {
                        synchronized (lock) {
                            doneMessage[0] = message == null ? "" : message;
                            lock.notifyAll();
                        }
                    }
                }).asFolders(stage, AT_ONCE);
        active = dl;
        changed();
        // Keeps going in the background, with its progress in the notification.
        try { com.rimdroid.DownloadKeepAliveService.start(app, app.getString(com.rimdroid.R.string.pd_dl_mods)); }
        catch (RuntimeException e) { Log.w(TAG, "keep-alive refused", e); }
        new Thread(() -> {
            Result r = new Result();
            try {
                Thread worker = new Thread(dl, "rd-workshop-dl");
                worker.start();
                synchronized (lock) {
                    while (doneMessage[0] == null) lock.wait();
                }
                r.cancelled = doneMessage[0].toLowerCase(Locale.ROOT).contains("cancel");
                r.current.addAll(upToDate);
                Map<Long, Got> got;
                synchronized (arrived) { got = new LinkedHashMap<>(arrived); }
                for (Long id : titles.keySet()) {
                    if (!got.containsKey(id) && !r.cancelled) r.failed.add(titles.get(id));
                }
                installing = !got.isEmpty();
                changed();
                if (updateFolders != null) installUpdates(app, gi, got, updateFolders, titles, r);
                else install(app, gi, got, titles, r);
            } catch (Throwable t) {
                Log.e(TAG, "workshop download failed", t);
            } finally {
                delete(stage);
                installing = false;
                active = null;
                Map<Long, String> next;
                GameInstance nextGame;
                synchronized (WorkshopDownload.this) {
                    if (updateFolders != null) {
                        updateResult = r;
                    } else if (result != null) {   // an earlier batch nobody has seen yet: one summary
                        r.added.addAll(0, result.added);
                        r.updated.addAll(0, result.updated);
                        r.failed.addAll(0, result.failed);
                        r.current.addAll(0, result.current);
                        r.notSwitchedOn |= result.notSwitchedOn;
                    }
                    if (updateFolders == null) result = r;
                    running = false;
                    updateBatch = false;
                    inFlight.clear();
                    next = r.cancelled ? new LinkedHashMap<>() : new LinkedHashMap<>(pending);
                    nextGame = pendingGame;
                    pending.clear();
                    pendingGame = null;
                    if (!next.isEmpty() && nextGame != null) handedOver = new HashSet<>(next.keySet());
                    else settling = true;
                }
                if (!next.isEmpty() && nextGame != null) {
                    main.post(() -> {
                        synchronized (WorkshopDownload.this) {
                            handedOver = null;
                            if (start(app, nextGame, next)) return;
                            pending.putAll(next);   // an update of installed mods got in between: after it
                            pendingGame = nextGame;
                            total += next.size();
                        }
                    });
                    return;
                }
                try {
                    com.rimdroid.DownloadKeepAliveService.stop(app);
                    // A shared mod list (L13) waiting on these downloads: now its load order.
                    if (ModListLink.hasPlan(app)) {
                        try { ModListLink.settle(app, new File(gi.getGamePath())); }
                        catch (Throwable t) { Log.w(TAG, "shared list not settled", t); }
                    }
                    ModHistory.look(gi);
                } finally {
                    settling = false;
                }
                int got = r.added.size() + r.updated.size();
                if (got > 0 && !r.cancelled && SettingsPage.readyNotices()) {
                    com.rimdroid.DownloadKeepAliveService.ready(app, app.getString(com.rimdroid.R.string.pd_dl_mods_ready),
                            app.getResources().getQuantityString(com.rimdroid.R.plurals.pd_dl_mods_ready_meta, got, got));
                }
                changed();
            }
        }, "rd-workshop").start();
        return true;
    }

    /** A mod that is all there, in {@link #STAGE}. */
    private static final class Got {
        final File folder;
        final String version;
        Got(File folder, String version) { this.folder = folder; this.version = version; }
    }

    /**
     * What an app that was stopped in the middle left behind: half mods go, whole ones stay for the
     * next download unless they are old.
     */
    static void sweep(File stage) {
        File[] left = stage.listFiles();
        if (left == null) return;
        long old = System.currentTimeMillis() - KEEP_MS;
        for (File f : left) if (f.getName().startsWith("part-") || f.lastModified() < old) delete(f);
        //noinspection ResultOfMethodCallIgnored
        stage.delete();   // only when nothing is left in it
    }

    /** {@link #sweep} for the Mods page, so a download nobody starts again doesn't keep its space. */
    synchronized void sweepUnlessRunning(File gameDir) {
        if (!running) sweep(new File(gameDir, STAGE));
    }

    private static void delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) delete(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    /**
     * New versions of installed mods: each old folder moves aside (Undo), the new copy goes in under
     * the same name, and a failed one puts the old copy back. ModsConfig is untouched: a mod that was
     * on stays on, in its place.
     */
    private static void installUpdates(Context app, GameInstance gi, Map<Long, Got> arrived, Map<Long, File> folders,
                                       Map<Long, String> titles, Result r) {
        if (arrived.isEmpty()) return;
        File dir = new File(gi.getGamePath());
        File mods = new File(dir, "Mods");
        boolean begun = false;
        for (Map.Entry<Long, Got> e : arrived.entrySet()) {
            long id = e.getKey();
            Got got = e.getValue();
            File old = folders.get(id);
            String title = titles.get(id) != null ? titles.get(id) : old != null ? old.getName() : String.valueOf(id);
            if (InstanceShortcuts.isGameRunning(app)) { r.failed.add(title); continue; }   // never under the game
            if (old == null || !old.isDirectory()) {   // gone meanwhile: a plain install, nothing to undo
                if (!ModImporter.importFolder(got.folder, mods, String.valueOf(id), got.version).imported.isEmpty()) r.updated.add(title);
                else r.failed.add(title);
                continue;
            }
            if (!begun) { ModUpdateUndo.begin(dir, System.currentTimeMillis()); begun = true; }
            File aside = ModUpdateUndo.moveAside(dir, old);
            if (aside == null) { r.failed.add(title); continue; }
            ModImporter.Result ir = ModImporter.importFolder(got.folder, mods, old.getName(), got.version);
            if (ir.imported.isEmpty()) {
                Log.w(TAG, "update of " + title + " failed: " + ir.errors);
                if (!ModUpdateUndo.putBack(aside, old)) Log.w(TAG, "old copy of " + title + " stays in " + aside);
                r.failed.add(title);
            } else {
                ModUpdateUndo.record(dir, old.getName(), ir.imported, title);
                ModUpdater.forget(app, dir, old.getName());
                r.updated.add(title);
            }
        }
    }

    /** Move each mod into Mods, then switch the new ones on with what they need, sorted. */
    private static void install(Context app, GameInstance gi, Map<Long, Got> arrived, Map<Long, String> titles, Result r) {
        if (arrived.isEmpty()) return;
        File dir = new File(gi.getGamePath());
        File mods = new File(dir, "Mods");
        if (!mods.isDirectory() && !mods.mkdirs()) Log.w(TAG, "cannot create " + mods);
        Set<String> before = new HashSet<>(ModList.byId(ModList.installed(dir)).keySet());
        for (Map.Entry<Long, Got> e : arrived.entrySet()) {
            Got got = e.getValue();
            ModImporter.Result ir = ModImporter.importFolder(got.folder, mods, String.valueOf(e.getKey()), got.version);
            if (ir.imported.isEmpty()) {
                Log.w(TAG, "nothing imported from " + got.folder.getName() + ": " + ir.errors);
                String title = titles.get(e.getKey());
                r.failed.add(title != null ? title : String.valueOf(e.getKey()));
            }
        }
        List<ModList.Mod> all = ModList.installed(dir);
        Map<String, ModList.Mod> byId = ModList.byId(all);
        List<String> fresh = new ArrayList<>();
        Set<Long> wantedIds = arrived.keySet();
        for (ModList.Mod m : all) {
            if (m.official) continue;
            long wid = com.rimdroid.mods.ModUpdates.workshopId(m.folder);
            boolean ours = wantedIds.contains(wid);
            if (!before.contains(m.packageId)) {
                fresh.add(m.packageId);
                r.added.add(m.name);
            } else if (ours) {
                r.updated.add(m.name);
            }
        }
        if (fresh.isEmpty()) return;
        r.game = ModList.gameVersion(dir);
        List<ModList.Mod> added = new ArrayList<>();
        for (String id : fresh) if (byId.get(id) != null) added.add(byId.get(id));
        for (ModVersions.Item i : ModVersions.among(app, added, r.game, ModNotes.load(app),
                PhoneVotes.switchedOn() ? PhoneVotes.cached(app) : null)) r.otherVersion.add(i.mod.name);
        if (InstanceShortcuts.isGameRunning(app)) { r.notSwitchedOn = true; return; }
        ModList.ensureConfig(dir);
        List<String> order = ModList.activeOrder(dir);
        if (order == null) { r.notSwitchedOn = true; return; }
        for (String id : fresh) {
            if (!order.contains(id)) order.add(id);
            ModList.Mod m = byId.get(id);
            if (m == null) continue;
            for (ModList.Dependency d : m.dependencies) {
                String dep = d.among(byId.keySet());
                if (dep != null && !byId.get(dep).official && d.among(order) == null) order.add(dep);
            }
        }
        ModSorter.Result sorted = ModSorter.sort(order, byId, CommunityRules.load(app));
        if (!ModList.writeOrder(dir, sorted.order)) r.notSwitchedOn = true;
    }

    private Context appContext;

    private void changed() {
        Context c = appContext;
        if (c != null && running && total > 0) {
            // What waits behind this batch counts by the number of mods: its size isn't known yet.
            int overall = installing ? 100 : Math.min(99, progress.percent() * progress.count() / total);
            com.rimdroid.DownloadKeepAliveService.progress(c, c.getString(com.rimdroid.R.string.pd_dl_mods), overall,
                    installing ? c.getString(com.rimdroid.R.string.pd_dl_installing)
                            : c.getString(com.rimdroid.R.string.pd_dl_mod_n_of, Math.max(1, index()), total));
        }
        main.post(() -> {
            Watcher v;
            synchronized (this) { v = view; }
            if (v != null) v.onDownloadChanged();
        });
    }
}
