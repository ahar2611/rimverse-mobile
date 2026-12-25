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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Workshop mods straight into the game: downloaded anonymously into app storage, unpacked into the
 * instance's Mods folder, switched on with what they need, and the load order sorted. One at a time,
 * kept here so it carries on when the Workshop screen rotates or closes.
 */
final class WorkshopDownload {

    private static final String TAG = "RimDroid/Workshop";
    private static final Pattern ITEM_START = Pattern.compile("=== Workshop item (\\d+)");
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
        boolean cancelled;
        /** Installed, but the game was running or the list could not be written: not switched on. */
        boolean notSwitchedOn;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private Watcher view;
    private volatile boolean running;
    private volatile SteamAnonModDownloader active;
    private volatile int index, total, percent;
    private volatile String current;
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
    /** The running batch updates installed mods (ModUpdater), not new ones. */
    boolean updating() { return running && updateBatch; }
    int index() { return index; }
    int total() { return total; }
    int percent() { return percent; }
    String current() { return current; }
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

    /** Downloads {@code wanted} now, or right after the one running. */
    synchronized boolean add(Context ctx, GameInstance gi, Map<Long, String> wanted) {
        if (!running) return start(ctx, gi, wanted);
        for (Map.Entry<Long, String> e : wanted.entrySet()) {
            if (inFlight.contains(e.getKey()) || pending.containsKey(e.getKey())) continue;
            pending.put(e.getKey(), e.getValue());
            total++;
        }
        pendingGame = gi;
        changed();
        return true;
    }

    /** Whether this mod is downloading or waiting its turn. */
    synchronized boolean busyWith(long id) {
        return running && (inFlight.contains(id) || pending.containsKey(id));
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
        index = 0;
        total = wanted.size();
        percent = 0;
        current = null;
        Map<Long, String> titles = new LinkedHashMap<>(wanted);
        inFlight.clear();
        inFlight.addAll(titles.keySet());
        File out = new File(app.getCacheDir(), "workshop_zips");
        if (!out.isDirectory() && !out.mkdirs()) Log.w(TAG, "cannot create " + out);
        Map<Long, File> zips = new LinkedHashMap<>();
        Object lock = new Object();
        final String[] doneMessage = {null};
        List<String> upToDate = java.util.Collections.synchronizedList(new ArrayList<>());
        SteamAnonModDownloader dl = new SteamAnonModDownloader(new ArrayList<>(titles.keySet()),
                new SteamAnonModDownloader.Listener() {
                    @Override public void onProgress(String message) {
                        Matcher m = message == null ? null : ITEM_START.matcher(message);
                        if (m != null && m.find()) {
                            long id = Long.parseLong(m.group(1));
                            index++;
                            if (index > total) total = index;   // one tried again after a failure
                            percent = 0;
                            synchronized (WorkshopDownload.this) { current = titles.get(id); }
                            changed();
                        }
                    }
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
                        }
                        changed();
                    }
                    @Override public void onPercent(int p) {
                        percent = p;
                        changed();
                    }
                    @Override public void onModZip(long workshopId, File zip) {
                        synchronized (zips) { zips.put(workshopId, zip); }
                    }
                    @Override public void onDone(String message) {
                        synchronized (lock) {
                            doneMessage[0] = message == null ? "" : message;
                            lock.notifyAll();
                        }
                    }
                }).outputDir(out);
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
                Map<Long, File> got;
                synchronized (zips) { got = new LinkedHashMap<>(zips); }
                for (Long id : titles.keySet()) {
                    if (!got.containsKey(id) && !r.cancelled) r.failed.add(titles.get(id));
                }
                current = null;
                installing = !got.isEmpty();
                changed();
                if (updateFolders != null) installUpdates(app, gi, got, updateFolders, titles, r);
                else install(app, gi, got, r);
            } catch (Throwable t) {
                Log.e(TAG, "workshop download failed", t);
            } finally {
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
                }
                if (!next.isEmpty() && nextGame != null) {
                    main.post(() -> start(app, nextGame, next));
                    return;
                }
                com.rimdroid.DownloadKeepAliveService.stop(app);
                // A shared mod list (L13) waiting on these downloads: now its load order.
                if (ModListLink.hasPlan(app)) {
                    try { ModListLink.settle(app, new File(gi.getGamePath())); }
                    catch (Throwable t) { Log.w(TAG, "shared list not settled", t); }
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

    /**
     * New versions of installed mods: each old folder moves aside (Undo), the new copy goes in under
     * the same name, and a failed one puts the old copy back. ModsConfig is untouched: a mod that was
     * on stays on, in its place.
     */
    private static void installUpdates(Context app, GameInstance gi, Map<Long, File> zips, Map<Long, File> folders,
                                       Map<Long, String> titles, Result r) {
        if (zips.isEmpty()) return;
        File dir = new File(gi.getGamePath());
        File mods = new File(dir, "Mods");
        boolean begun = false;
        for (Map.Entry<Long, File> e : zips.entrySet()) {
            long id = e.getKey();
            File zip = e.getValue();
            File old = folders.get(id);
            String title = titles.get(id) != null ? titles.get(id) : old != null ? old.getName() : String.valueOf(id);
            try {
                if (InstanceShortcuts.isGameRunning(app)) { r.failed.add(title); continue; }   // never under the game
                if (old == null || !old.isDirectory()) {   // gone meanwhile: a plain install, nothing to undo
                    if (!ModImporter.importZip(zip, mods, String.valueOf(id)).imported.isEmpty()) r.updated.add(title);
                    else r.failed.add(title);
                    continue;
                }
                if (!begun) { ModUpdateUndo.begin(dir, System.currentTimeMillis()); begun = true; }
                File aside = ModUpdateUndo.moveAside(dir, old);
                if (aside == null) { r.failed.add(title); continue; }
                ModImporter.Result ir = ModImporter.importZip(zip, mods, old.getName());
                if (ir.imported.isEmpty()) {
                    Log.w(TAG, "update of " + title + " failed: " + ir.errors);
                    if (!ModUpdateUndo.putBack(aside, old)) Log.w(TAG, "old copy of " + title + " stays in " + aside);
                    r.failed.add(title);
                } else {
                    ModUpdateUndo.record(dir, old.getName(), ir.imported, title);
                    ModUpdater.forget(app, dir, old.getName());
                    r.updated.add(title);
                }
            } finally {
                //noinspection ResultOfMethodCallIgnored
                zip.delete();
            }
        }
    }

    /** Unpack each zip into Mods, then switch the new mods on with what they need, sorted. */
    private static void install(Context app, GameInstance gi, Map<Long, File> zips, Result r) {
        if (zips.isEmpty()) return;
        File dir = new File(gi.getGamePath());
        File mods = new File(dir, "Mods");
        if (!mods.isDirectory() && !mods.mkdirs()) Log.w(TAG, "cannot create " + mods);
        Set<String> before = new HashSet<>(ModList.byId(ModList.installed(dir)).keySet());
        for (Map.Entry<Long, File> e : zips.entrySet()) {
            File zip = e.getValue();
            ModImporter.Result ir = ModImporter.importZip(zip, mods, String.valueOf(e.getKey()));
            if (ir.imported.isEmpty()) Log.w(TAG, "nothing imported from " + zip.getName() + ": " + ir.errors);
            //noinspection ResultOfMethodCallIgnored
            zip.delete();
        }
        List<ModList.Mod> all = ModList.installed(dir);
        Map<String, ModList.Mod> byId = ModList.byId(all);
        List<String> fresh = new ArrayList<>();
        Set<Long> wantedIds = zips.keySet();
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
        if (InstanceShortcuts.isGameRunning(app)) { r.notSwitchedOn = true; return; }
        ModList.ensureConfig(dir);
        List<String> order = ModList.activeOrder(dir);
        if (order == null) { r.notSwitchedOn = true; return; }
        for (String id : fresh) {
            if (!order.contains(id)) order.add(id);
            ModList.Mod m = byId.get(id);
            if (m == null) continue;
            for (ModList.Dependency d : m.dependencies) {
                String dep = d.packageId.toLowerCase(Locale.ROOT);
                ModList.Mod dm = byId.get(dep);
                if (dm != null && !dm.official && !order.contains(dep)) order.add(dep);
            }
        }
        ModSorter.Result sorted = ModSorter.sort(order, byId, CommunityRules.load(app));
        if (!ModList.writeOrder(dir, sorted.order)) r.notSwitchedOn = true;
    }

    private Context appContext;

    private void changed() {
        Context c = appContext;
        if (c != null && running && total > 0) {
            int overall = installing ? 100 : (int) Math.min(99, ((Math.max(1, index) - 1) * 100L + percent) / total);
            com.rimdroid.DownloadKeepAliveService.progress(c, c.getString(com.rimdroid.R.string.pd_dl_mods), overall,
                    installing ? c.getString(com.rimdroid.R.string.pd_dl_installing)
                            : c.getString(com.rimdroid.R.string.pd_dl_mod_n_of, Math.max(1, index), total));
        }
        main.post(() -> {
            Watcher v;
            synchronized (this) { v = view; }
            if (v != null) v.onDownloadChanged();
        });
    }
}
