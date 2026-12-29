/*
 * SPDX-License-Identifier: MIT
 *
 * Anonymous Steam Workshop mod downloader — original mechanism by udarmolota for RimDroid.
 * Copyright (c) 2026 udarmolota
 *
 * NOTE: This single file is licensed under the MIT License, NOT under the GPL-3.0 that covers the
 * rest of RimDroid. This is intentional: the author reuses this mechanism across her own projects
 * (e.g. Zomdroid), and others are welcome to reuse it too — the only condition is that this
 * copyright and permission notice is preserved. MIT is GPL-compatible, so keeping this file MIT
 * does not affect the GPL-3.0 licensing of the rest of the project.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software
 * and associated documentation files (the "Software"), to deal in the Software without restriction,
 * including without limitation the rights to use, copy, modify, merge, publish, distribute,
 * sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following condition: the above copyright notice and this
 * permission notice shall be included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT
 * NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
 * DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package com.rimdroid;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import in.dragonbra.javasteam.enums.EDepotFileFlag;
import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.steam.cdn.Client;
import in.dragonbra.javasteam.steam.cdn.Server;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSProductInfo;
import in.dragonbra.javasteam.steam.handlers.steamapps.SteamApps;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.DepotKeyCallback;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSProductInfoCallback;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSTokensCallback;
import in.dragonbra.javasteam.steam.handlers.steamcontent.CDNAuthToken;
import in.dragonbra.javasteam.steam.handlers.steamcontent.SteamContent;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;
import in.dragonbra.javasteam.types.AsyncJobMultiple;
import in.dragonbra.javasteam.types.ChunkData;
import in.dragonbra.javasteam.types.DepotManifest;
import in.dragonbra.javasteam.types.FileData;
import in.dragonbra.javasteam.util.log.DefaultLogListener;
import in.dragonbra.javasteam.util.log.LogManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import kotlinx.coroutines.Deferred;
import kotlinx.coroutines.GlobalScope;

/**
 * ANONYMOUS in-app Workshop mod downloader (no Steam login). De-risked by SteamAnonModSpike: an
 * anonymous account CAN obtain the workshop depot key (confirmed keyLen=32 on RimWorld).
 *
 * App-AGNOSTIC: we read the mod's owning game from the item itself (GetPublishedFileDetails →
 * consumer_app_id), so this downloads ANY public Workshop item, not just RimWorld — same reach as the
 * ggntw browser path, but in-app and no login. (Items that require ownership return EResult != OK on
 * the depot key → those fall back to the ggntw browser path.)
 *
 * <p><b>Why this is a manual SteamPipe download instead of JavaSteam's high-level DepotDownloader:</b>
 * DepotDownloader 1.8.0's {@code processPublishedFile} skips any item whose EWorkshopFileType isn't in
 * its supported set — but the set holds {@code EWorkshopFileType.Community} while {@code from(0)} returns
 * the DISTINCT enum constant {@code First} (same code 0). Community is the type of essentially every
 * normal mod, so DepotDownloader logs "unsupported file type First. Skipping file" and downloads
 * nothing. We therefore drive the lower-level pieces ourselves (resolve workshop depot via PICS, get the
 * depot key, pick a CDN server, get the manifest request code, download + decrypt the manifest, then
 * download + decrypt + decompress each chunk) — all reusing JavaSteam's CDN {@link Client} and crypto,
 * just skipping the buggy file-type gate.
 *
 * Output: each item packed into /Download/RimDroid/workshop_&lt;id&gt;.zip (the smart ModImporter unwraps
 * it into an instance later). Run on a background thread (blocks in the callback loop + awaits).
 */
public class SteamAnonModDownloader implements Runnable, Cancellable {

    private static final String TAG = "RimDroid/AnonMod";

    public interface Listener {
        void onProgress(String message);
        default void onPercent(int percent) {}
        /** What will be downloaded, before the first item: collections unfolded, id to title (null: not known). */
        default void onItems(Map<Long, String> items) {}
        /** Right before {@link #onItems}: how many bytes each one is, where Steam says so. */
        default void onSizes(Map<Long, Long> bytes) {}
        /** An item begins; again for one that failed and is tried once more. */
        default void onItemStart(long workshopId) {}
        /** How much of one item is there. {@link #onPercent} tells the same without saying of which. */
        default void onItemPercent(long workshopId, int percent) {}
        default void onItemEnd(long workshopId, boolean ok) {}
        /** Whether this mod of a collection is already installed in this version: then it isn't downloaded. */
        default boolean alreadyHave(long workshopId, long manifest, String title) { return false; }
        /** One Workshop item packed into its zip, before onDone. */
        default void onModZip(long workshopId, File zip) {}
        /** With {@link #asFolders}: one item's finished folder, the listener's to move away. */
        default void onModFolder(long workshopId, File folder, String version) {}
        void onDone(String message);
    }

    /** Minimal resolved info from GetPublishedFileDetails. */
    private static final class PubInfo {
        int consumerAppId;
        long hcontentFile;     // SteamPipe content manifest GID
        long bytes;            // 0: Steam didn't say
        String title = "(workshop item)";
        boolean ok;
    }

    /** An app's Workshop depot and its key: the same for all of its items. */
    private static final class Depot {
        final int id;
        final byte[] key;
        Depot(int id, byte[] key) { this.id = id; this.key = key; }
    }

    /** One item on its way. */
    private static final class Item {
        final long id;
        String title;     // for an informative zip name
        long manifest;    // its content manifest: the version
        File have;        // a finished copy of that version, from before: nothing to download
        Item(long id) { this.id = id; }
    }

    private List<Long> workshopIds;   // as entered; collections are unfolded into it on start
    private final Listener listener;
    /** Where the zips go; null = the public Download/RimDroid folder (needs All-files access). */
    private File outputDir;

    /** The new launcher's Workshop keeps its zips in app storage: no storage permission needed. */
    public SteamAnonModDownloader outputDir(File dir) { this.outputDir = dir; return this; }

    /** Where finished items go as folders; null = zips. */
    private File foldersDir;
    /** How many items are on their way side by side. The classic screen's log tells of one after another. */
    private int atOnce = 1;

    /**
     * Items as plain folders in {@code dir}, {@code atOnce} of them side by side: nothing is packed
     * into a zip only to be unpacked again. What is still incomplete there is called "part-…".
     */
    public SteamAnonModDownloader asFolders(File dir, int atOnce) {
        this.foldersDir = dir;
        this.atOnce = Math.max(1, atOnce);
        return this;
    }

    /**
     * Workshop IDs from what the player typed or pasted: bare numbers, and links of mods or
     * collections (…/filedetails/?id=NUMBER, with or without more parameters), separated by spaces,
     * commas or line breaks. Anything else is skipped.
     */
    public static List<Long> parseWorkshopIds(String text) {
        List<Long> ids = new java.util.ArrayList<>();
        if (text == null) return ids;
        java.util.regex.Pattern link = java.util.regex.Pattern.compile("[?&]id=(\\d+)");
        for (String tok : text.trim().split("[\\s,]+")) {
            if (tok.isEmpty()) continue;
            java.util.regex.Matcher m = link.matcher(tok);
            String number = m.find() ? m.group(1) : tok;
            try {
                long id = Long.parseLong(number);
                if (!ids.contains(id)) ids.add(id);
            } catch (NumberFormatException ignored) { /* not a number or a link */ }
        }
        return ids;
    }

    private volatile SteamClient steamClient;
    private CallbackManager manager;
    private SteamUser steamUser;
    private volatile boolean running;
    private volatile boolean cancelled;     // also before run() got to its connection
    private volatile boolean started;       // anonymous logon succeeded → real work began
    private int connectAttempts = 0;
    private static final int MAX_CONNECT_ATTEMPTS = 5;
    private volatile Thread workerThread;   // the download thread (interrupted on cancel)
    private volatile boolean doneEmitted;   // ensure exactly one terminal onDone

    // What Steam is asked for once, for all items of the batch.
    private final Map<Long, PubInfo> infos = new ConcurrentHashMap<>();
    private final Map<Integer, Depot> depots = new HashMap<>();      // guarded by itself
    private final Map<String, String> tokens = new HashMap<>();      // guarded by itself
    private volatile List<Server> servers;
    private final AtomicInteger nextServer = new AtomicInteger();
    private final AtomicInteger parts = new AtomicInteger();
    /** The chunks of all items: more items side by side don't mean more requests at once. */
    private volatile ExecutorService chunkPool;
    private volatile ExecutorService itemPool;   // with atOnce > 1

    public SteamAnonModDownloader(List<Long> workshopIds, Listener listener) {
        this.workshopIds = workshopIds;
        this.listener = listener;
    }

    private void progress(String m) { Log.i(TAG, m); if (listener != null) listener.onProgress(m); }
    private void done(String m)     {
        if (doneEmitted) return;    // exactly one terminal message (cancel can race the natural finish)
        doneEmitted = true;
        Log.i(TAG, "DONE: " + m);
        if (listener != null) listener.onDone(m);
    }
    private void percent(int p)     { if (listener != null) listener.onPercent(p); }

    /** {@link Cancellable}: stop the running download — break the chunk loop + its blocking I/O. */
    @Override
    public void cancel() {
        cancelled = true;
        running = false;                     // chunk/file loops check this and bail
        Thread w = workerThread;
        if (w != null) w.interrupt();        // break the chunk .get() / Deferred wait
        stopPools();
        SteamClients.hangUp(steamClient);    // called from a button: never wait here
        done("Download cancelled.");
    }

    private void stopPools() {
        ExecutorService items = itemPool, chunks = chunkPool;
        if (items != null) items.shutdownNow();
        if (chunks != null) chunks.shutdownNow();
    }

    @Override
    public void run() {
        try {
            LogManager.addListener(new DefaultLogListener());
            running = true;
            if (cancelled) { running = false; return; }
            progress("Connecting to Steam (anonymous)...");
            steamClient = SteamClients.connect(() -> !cancelled);
            if (steamClient == null) { running = false; return; }   // stopped meanwhile
            // OkHttp's own limit is 5 at a time per server, and all chunks come from one: without this
            // three of the PARALLEL_CHUNKS would only ever wait.
            steamClient.getConfiguration().getHttpClient().dispatcher().setMaxRequestsPerHost(PARALLEL_CHUNKS);
            manager = new CallbackManager(steamClient);
            steamUser = steamClient.getHandler(SteamUser.class);
            manager.subscribe(ConnectedCallback.class, this::onConnected);
            manager.subscribe(DisconnectedCallback.class, this::onDisconnected);
            manager.subscribe(LoggedOnCallback.class, this::onLoggedOn);
            while (running) manager.runWaitCallbacks(1000L);
            Log.i(TAG, "Anon downloader loop ended");
            // Safety net: if the loop ended without any terminal result (e.g. Steam dropped the
            // connection before anonymous logon), still fire done() so the UI leaves the
            // "downloading" state and the keep-alive service is stopped — otherwise it looks frozen.
            if (!doneEmitted) done("Stopped before finishing — please try again.");
        } catch (Throwable t) {
            if (running) {
                Log.e(TAG, "SteamAnonModDownloader crashed", t);
                done("crash: " + t);
            } else {
                Log.i(TAG, "Callback loop stopped: " + t);
                if (!doneEmitted) done("Stopped.");
            }
        } finally {
            // A cancel() in the moment the connection was handed over had nothing to hang up on yet.
            if (cancelled) SteamClients.hangUp(steamClient);
        }
    }

    private void onConnected(ConnectedCallback cb) {
        progress("Connected. Logging on anonymously (no account)...");
        steamUser.logOnAnonymous();
    }

    private void onDisconnected(DisconnectedCallback cb) {
        if (!running) return;
        // Steam often drops the first connect attempt before logon — retry a few times before
        // giving up, otherwise a transient drop kills the whole download.
        if (!started && connectAttempts < MAX_CONNECT_ATTEMPTS) {
            connectAttempts++;
            progress("Connection dropped — retrying (" + connectAttempts + "/" + MAX_CONNECT_ATTEMPTS + ")...");
            try { Thread.sleep(2000L); } catch (InterruptedException ignored) {}
            if (!running) return;   // cancelled while waiting to reconnect
            steamClient.connect();
            return;
        }
        if (!started) {
            done("Could not connect to Steam after " + connectAttempts
                    + " attempts. Check your connection and try again.");
        } else {
            progress("Disconnected.");
        }
        running = false;
    }

    private void onLoggedOn(LoggedOnCallback cb) {
        if (cb.getResult() != EResult.OK) {
            done("Anonymous logon failed: " + cb.getResult());
            running = false;
            return;
        }
        started = true;              // real work begins; stop treating disconnects as pre-logon retries
        Thread t = new Thread(this::downloadAll, "rd-anon-mod-dl");
        workerThread = t;            // tracked so cancel() can interrupt the chunk download
        t.start();
    }

    private void downloadAll() {
        AppStorage storage = AppStorage.requireSingleton();
        File downloadsDir = outputDir != null ? outputDir : storage.getDownloadsDir();
        File tmpRoot = new File(storage.getCachePath(), "anon_mod_work");
        Client cdn = new Client(steamClient);
        AtomicInteger ok = new AtomicInteger();
        try {
            if (foldersDir != null) {
                downloadsDir = foldersDir;
                tmpRoot = foldersDir;
            }
            if (!downloadsDir.exists() && !downloadsDir.mkdirs()) {
                done("Cannot create downloads folder: " + downloadsDir + " (grant All-files access?)");
                return;
            }
            chunkPool = Executors.newFixedThreadPool(PARALLEL_CHUNKS);
            Map<Long, String> names = new HashMap<>();
            workshopIds = expandCollections(workshopIds, names);
            if (listener != null) {
                Map<Long, String> items = new java.util.LinkedHashMap<>();
                Map<Long, Long> bytes = new HashMap<>();
                for (Long id : workshopIds) {
                    items.put(id, names.get(id));
                    PubInfo info = infos.get(id);
                    if (info != null && info.bytes > 0) bytes.put(id, info.bytes);
                }
                listener.onSizes(bytes);
                listener.onItems(items);
            }
            // Two passes: an item that fails (a CDN node answering 503 for one chunk, a dropped
            // connection) is tried once more after the others, so one bad moment does not cost a
            // whole collection. Finished zips are kept either way.
            List<Long> failed = pass(cdn, workshopIds, tmpRoot, downloadsDir, ok);
            int skipped = 0;
            if (running && !failed.isEmpty()) {
                progress("=== Retrying " + failed.size() + " item(s) that failed ===");
                skipped = pass(cdn, failed, tmpRoot, downloadsDir, ok).size();
            }
            done("Mods done: " + ok.get() + " downloaded, " + skipped + " skipped. Saved to " + downloadsDir);
        } catch (Throwable t) {
            Log.e(TAG, "downloadAll crashed", t);
            done("error: " + describe(t));
        } finally {
            running = false;
            stopPools();
            try { steamUser.logOff(); } catch (Throwable ignored) {}
        }
    }

    /** Downloads these items, {@link #atOnce} side by side, and returns the ones that failed, in their order. */
    private List<Long> pass(Client cdn, List<Long> ids, File tmpRoot, File downloadsDir, AtomicInteger ok) throws InterruptedException {
        List<Long> failed = new java.util.ArrayList<>();
        if (atOnce <= 1) {
            for (Long id : ids) {
                if (!running) { progress("Aborted (disconnected)."); break; }
                if (downloadItem(cdn, id, tmpRoot, downloadsDir)) ok.incrementAndGet(); else failed.add(id);
            }
            return failed;
        }
        ExecutorService lanes = Executors.newFixedThreadPool(atOnce);
        itemPool = lanes;
        try {
            Map<Long, Future<Boolean>> all = new java.util.LinkedHashMap<>();
            for (Long id : ids) all.put(id, lanes.submit(() -> running && downloadItem(cdn, id, tmpRoot, downloadsDir)));
            for (Map.Entry<Long, Future<Boolean>> e : all.entrySet()) {
                boolean got = false;
                try { got = e.getValue().get(); }
                catch (java.util.concurrent.ExecutionException x) { Log.e(TAG, "item " + e.getKey() + " failed", x.getCause()); }
                if (got) ok.incrementAndGet(); else failed.add(e.getKey());
            }
        } finally {
            lanes.shutdownNow();
        }
        return failed;
    }

    /** One item into its zip (or folder) in {@code downloadsDir}; false when nothing usable came of it. */
    private boolean downloadItem(Client cdn, long id, File tmpRoot, File downloadsDir) {
        progress("=== Workshop item " + id + " (anonymous) ===");
        if (listener != null) listener.onItemStart(id);
        // A folder of its own for each try: a late chunk of a failed one can't land in the next.
        File work = new File(tmpRoot, foldersDir == null ? String.valueOf(id)
                : "part-" + System.currentTimeMillis() + "-" + parts.incrementAndGet() + "-" + id);
        deleteRecursive(work);
        boolean ok = false;
        try {
            if (!work.mkdirs()) {
                progress("✗ " + id + ": cannot create work dir");
                return false;
            }
            Item item = new Item(id);
            if (downloadOne(cdn, item, work, downloadsDir) && (item.have != null || containsAboutXml(work))) {
                String version = versionTag(id, item.manifest);
                File out = item.have;
                if (foldersDir != null) {
                    if (out == null) {
                        out = folderOfVersion(id, item.manifest);
                        if (!work.renameTo(out)) throw new java.io.IOException("cannot rename to " + out.getName());
                    }
                } else if (out == null) {
                    // Informative name: "<Mod Title>_<id>.zip" (id kept for uniqueness/traceability).
                    out = new File(downloadsDir, sanitizeFileName(item.title) + "_" + id + ".zip");
                    ZipUtil.zipDir(work, out, version);
                }
                progress("✓ " + id + " → " + out.getAbsolutePath());
                if (listener != null) {
                    if (foldersDir != null) listener.onModFolder(id, out, version);
                    else listener.onModZip(id, out);
                }
                ok = true;
            } else {
                progress("✗ " + id + " — nothing usable downloaded "
                        + "(if it needs ownership, use the browser/ggntw option).");
            }
        } catch (Throwable t) {
            Log.e(TAG, "item " + id + " failed", t);
            progress("✗ " + id + " — " + describe(t)
                    + " (if it needs ownership, use the browser/ggntw option).");
        } finally {
            deleteRecursive(work);
            if (listener != null) listener.onItemEnd(id, ok);
        }
        return ok;
    }

    /** Where this version of an item lies once all of it is there (with {@link #asFolders}). */
    private File folderOfVersion(long id, long manifest) {
        return new File(foldersDir, id + "-" + Long.toUnsignedString(manifest));
    }

    /**
     * Collections among the IDs become their mods, in the collection's order (Steam's public
     * GetCollectionDetails: no login, no key). A mod ID comes back unchanged; a mod listed twice,
     * once. A collection that cannot be read stays as it is and fails like any other item.
     * {@code names} gets the titles of a collection's mods.
     */
    private List<Long> expandCollections(List<Long> ids, Map<Long, String> names) {
        Map<Long, List<Long>> collections = new HashMap<>();
        for (List<Long> some : hundreds(ids)) {
            try {
                collections.putAll(collectionChildren(some));
            } catch (Exception e) {
                Log.w(TAG, "collection check failed: " + describe(e));
            }
        }
        // Everything there is to know about all of them, the collections' names too.
        List<Long> all = new java.util.ArrayList<>(new java.util.LinkedHashSet<>(ids));
        for (List<Long> children : collections.values())
            for (Long child : children) if (!all.contains(child)) all.add(child);
        for (List<Long> some : hundreds(all)) {
            try {
                infos.putAll(details(some));
            } catch (Exception e) {
                Log.w(TAG, "details: " + describe(e));   // each item asks for itself then
            }
        }
        for (Map.Entry<Long, PubInfo> e : infos.entrySet())
            if (e.getValue().ok && !e.getValue().title.isEmpty()) names.put(e.getKey(), e.getValue().title);
        List<Long> out = new java.util.ArrayList<>();
        for (Long id : ids) {
            List<Long> children = collections.get(id);
            if (children == null || children.isEmpty()) {
                if (!out.contains(id)) out.add(id);
                continue;
            }
            String title = names.get(id);
            progress("Collection '" + (title != null ? title : "(collection)") + "' (" + id + "): " + children.size() + " mods");
            // The mods by number and name, as the log shows them when typed in by hand.
            int n = 0;
            for (Long child : children) {
                n++;
                String name = names.get(child);
                PubInfo info = infos.get(child);
                // One that was asked for by itself is always downloaded: that is how a broken copy is replaced.
                boolean have = !ids.contains(child) && info != null && info.ok && info.hcontentFile != 0
                        && listener != null && listener.alreadyHave(child, info.hcontentFile, name);
                progress("  " + n + ". " + child + (name != null ? " — " + name : "") + (have ? " (up to date)" : ""));
                if (!have && !out.contains(child)) out.add(child);
            }
        }
        return out;
    }

    /** Steam answers for a list of items in one request; a very long list goes in parts. */
    private static List<List<Long>> hundreds(List<Long> ids) {
        List<List<Long>> out = new java.util.ArrayList<>();
        for (int from = 0; from < ids.size(); from += 100) out.add(ids.subList(from, Math.min(ids.size(), from + 100)));
        return out;
    }

    /** One request about {@code ids} to Steam's public Web API: no login, no key. */
    private static JSONObject askSteam(String what, String count, List<Long> ids) throws Exception {
        URL url = new URL("https://api.steampowered.com/ISteamRemoteStorage/" + what + "/v1/");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setConnectTimeout(20000);
            c.setReadTimeout(30000);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            StringBuilder body = new StringBuilder(count + "=" + ids.size());
            // publishedfileids[0]=id&publishedfileids[1]=…
            for (int i = 0; i < ids.size(); i++) body.append("&publishedfileids%5B").append(i).append("%5D=").append(ids.get(i));
            try (OutputStream os = c.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (in != null) {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line);
                }
            }
            JSONObject resp = new JSONObject(sb.toString()).optJSONObject("response");
            return resp != null ? resp : new JSONObject();
        } finally {
            c.disconnect();
        }
    }

    /** The mods of each collection among {@code ids}, in order; anything that is not a collection is left out. */
    private static Map<Long, List<Long>> collectionChildren(List<Long> ids) throws Exception {
        Map<Long, List<Long>> out = new HashMap<>();
        JSONArray details = askSteam("GetCollectionDetails", "collectioncount", ids).optJSONArray("collectiondetails");
        for (int n = 0; details != null && n < details.length(); n++) {
            JSONObject d = details.getJSONObject(n);
            JSONArray arr = d.optJSONArray("children");
            if (d.optInt("result", 0) != 1 || arr == null) continue;
            // sortorder is the author's order; the array normally comes that way, but make sure.
            java.util.TreeMap<Integer, Long> ordered = new java.util.TreeMap<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject ch = arr.getJSONObject(i);
                if (ch.optInt("filetype", 0) != 0) continue;   // 0 = an item; a nested collection is skipped
                try {
                    ordered.put(ch.optInt("sortorder", i), Long.parseLong(ch.optString("publishedfileid", "")));
                } catch (NumberFormatException ignored) {}
            }
            try {
                if (!ordered.isEmpty()) out.put(Long.parseLong(d.optString("publishedfileid", "")), new java.util.ArrayList<>(ordered.values()));
            } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    /**
     * Full manual SteamPipe download of one Workshop item into {@code work}, unless a zip (or folder)
     * in {@code downloadsDir} already holds this version: then that is {@link Item#have} and nothing
     * is downloaded.
     */
    private boolean downloadOne(Client cdn, Item item, File work, File downloadsDir) throws Exception {
        long id = item.id;
        PubInfo info = infos.remove(id);   // asked for with the whole batch; a second try asks again
        if (info == null) info = details(Collections.singletonList(id)).get(id);
        if (info == null) info = new PubInfo();
        item.title = info.title;
        if (!info.ok || info.consumerAppId <= 0 || info.hcontentFile == 0) {
            progress("✗ " + id + ": not found / no content manifest.");
            return false;
        }
        int appId = info.consumerAppId;
        progress("item '" + info.title + "' → app " + appId + ", manifest " + info.hcontentFile);
        item.manifest = info.hcontentFile;
        File have = foldersDir != null ? folderOfVersion(id, info.hcontentFile) : zipOfVersion(downloadsDir, id, info.hcontentFile);
        if (have != null && have.exists()) {
            progress("up to date, not downloading again: " + have.getName());
            item.have = have;
            return true;
        }

        Depot d = depotOf(appId);
        if (d == null) return false;
        int depot = d.id;
        byte[] depotKey = d.key;

        SteamContent content = steamClient.getHandler(SteamContent.class);
        List<Server> servers = serverList(content);
        if (servers == null || servers.isEmpty()) { progress("✗ no CDN servers"); return false; }

        long requestCode = awaitDeferred(
                content.getManifestRequestCode(depot, appId, info.hcontentFile, "public", null,
                        GlobalScope.INSTANCE), 30000);

        // Try servers in order until one serves the manifest; remember which one worked.
        DepotManifest manifest = null;
        Exception lastErr = null;
        int first = nextServer.get();
        for (int i = 0; i < servers.size() && running; i++) {
            Server s = servers.get(Math.floorMod(first + i, servers.size()));
            try {
                manifest = cdn.downloadManifestFuture(depot, info.hcontentFile, requestCode, s,
                        depotKey, null, cdnTokenFor(content, appId, depot, s))
                        .get(90, TimeUnit.SECONDS);
                if (i > 0) nextServer.compareAndSet(first, first + i);
                break;
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                lastErr = e;
                Log.w(TAG, "manifest via " + s.getHost() + " failed: " + describe(e));
            }
        }
        if (manifest == null) {
            progress("✗ manifest download failed: " + describe(lastErr));
            return false;
        }

        List<FileData> files = manifest.getFiles();
        long totalBytes = 0;
        for (FileData f : files) {
            if (!f.getFlags().contains(EDepotFileFlag.Directory)) totalBytes += f.getTotalSize();
        }
        progress("manifest OK: " + files.size() + " entries, "
                + (totalBytes / (1024 * 1024)) + " MB — downloading...");

        // Files first: created at their full size, so chunks can land in any order.
        List<ChunkJob> jobs = new java.util.ArrayList<>();
        for (FileData f : files) {
            if (!running) return false;
            String rel = sanitizeRel(f.getFileName());
            if (rel == null) continue;
            File out = new File(work, rel);
            if (f.getFlags().contains(EDepotFileFlag.Directory)) {
                //noinspection ResultOfMethodCallIgnored
                out.mkdirs();
                continue;
            }
            File parent = out.getParentFile();
            if (parent != null) //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            try (RandomAccessFile raf = new RandomAccessFile(out, "rw")) {
                raf.setLength(f.getTotalSize());
            }
            for (ChunkData chunk : f.getChunks()) jobs.add(new ChunkJob(out, chunk));
        }

        // Chunks in parallel, as DepotDownloader does (PARALLEL_CHUNKS at a time): a mod is thousands
        // of small files, and one request at a time spends its time waiting, not transferring
        // (0.15 MB/s on a 117 MB mod, 2026-10-11). CDN edge nodes throw transient 503s under load;
        // each chunk rotates across the server list and retries on its own.
        AtomicLong doneBytes = new AtomicLong();
        AtomicInteger lastPct = new AtomicInteger(-1);
        AtomicBoolean gaveUp = new AtomicBoolean();
        final long total = totalBytes;
        List<Future<?>> futures = new java.util.ArrayList<>();
        try {
            for (ChunkJob job : jobs) {
                futures.add(chunkPool.submit(() -> {
                    if (!running || gaveUp.get()) return null;
                    int written = fetchChunk(cdn, depot, job.chunk, servers, depotKey, content, appId, job.file);
                    long done = doneBytes.addAndGet(written);
                    int pct = total > 0 ? (int) (done * 100 / total) : 0;
                    if (lastPct.getAndSet(pct) != pct) {
                        percent(pct);
                        if (listener != null) listener.onItemPercent(id, pct);
                    }
                    return null;
                }));
            }
            for (Future<?> fu : futures) fu.get();   // the first failure stops the item
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            throw cause instanceof Exception ? (Exception) cause : e;
        } finally {
            gaveUp.set(true);   // the pool goes on with the other items
            for (Future<?> fu : futures) if (!fu.isDone()) fu.cancel(true);
        }
        if (!running) return false;
        progress("content fetched (" + (doneBytes.get() / (1024 * 1024)) + " MB)");
        return true;
    }

    /** How many chunks download at once, of all items together (DepotDownloader's default). */
    private static final int PARALLEL_CHUNKS = 8;

    private static final class ChunkJob {
        final File file;
        final ChunkData chunk;
        ChunkJob(File file, ChunkData chunk) { this.file = file; this.chunk = chunk; }
    }

    /** One chunk, with retries across the CDN servers, written at its offset. Returns the bytes written. */
    private int fetchChunk(Client cdn, int depot, ChunkData chunk, List<Server> servers, byte[] depotKey,
                           SteamContent content, int appId, File out) throws Exception {
        // Buffer must be >= compressedLength (Future precondition); the decompressor writes
        // uncompressedLength. Tiny/incompressible chunks can store larger than raw → take max.
        byte[] dest = new byte[Math.max(chunk.getCompressedLength(), chunk.getUncompressedLength())];
        int written = -1;
        Exception chunkErr = null;
        int tries = Math.max(servers.size(), 10);
        for (int t = 0; t < tries && written < 0 && running; t++) {
            Server s = servers.get(Math.floorMod(nextServer.get(), servers.size()));
            try {
                written = cdn.downloadDepotChunkFuture(depot, chunk, s, dest, depotKey, null,
                        cdnTokenFor(content, appId, depot, s)).get(180, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                chunkErr = e;
                Log.w(TAG, "chunk via " + s.getHost() + " failed (try " + (t + 1) + "): " + describe(e));
                nextServer.incrementAndGet();            // rotate to the next CDN server
                Thread.sleep(Math.min(400L * (t + 1), 3000L));   // 503s pass in a moment
            }
        }
        if (written < 0) {
            if (!running) throw new java.io.IOException("cancelled");
            throw chunkErr != null ? chunkErr : new java.io.IOException("chunk download failed");
        }
        try (RandomAccessFile raf = new RandomAccessFile(out, "rw")) {
            raf.seek(chunk.getOffset());
            raf.write(dest, 0, written);
        }
        return written;
    }

    /** CDN auth token is optional for public content; fetch best-effort + cache per host, null on failure. */
    private String cdnTokenFor(SteamContent content, int appId, int depot, Server s) {
        String host = s.getHost() != null ? s.getHost() : s.getVHost();
        if (host == null) return null;
        String key = depot + "@" + host;
        synchronized (tokens) {   // chunks download in parallel; one token request per host
            if (tokens.containsKey(key)) return tokens.get(key);
            String token = null;
            try {
                CDNAuthToken tok = awaitDeferred(
                        content.getCDNAuthToken(appId, depot, host, GlobalScope.INSTANCE), 15000);
                if (tok != null && tok.getResult() == EResult.OK) token = tok.getToken();
            } catch (Throwable ignored) { /* public content usually doesn't need a token */ }
            tokens.put(key, token);
            return token;
        }
    }

    /** The app's Workshop depot with its key, asked for once; null (and said why) when Steam gives none. */
    private Depot depotOf(int appId) {
        synchronized (depots) {   // items side by side: the first one asks, the others wait for it
            Depot d = depots.get(appId);
            if (d != null) return d;
            int id = resolveWorkshopDepot(appId);
            if (id <= 0) { progress("✗ could not resolve workshop depot for app " + appId); return null; }
            byte[] key = getDepotKey(id, appId);
            if (key == null) { progress("✗ no depot key (item likely needs game ownership)."); return null; }
            d = new Depot(id, key);
            depots.put(appId, d);
            return d;
        }
    }

    private List<Server> serverList(SteamContent content) throws Exception {
        synchronized (nextServer) {
            if (servers == null || servers.isEmpty())
                servers = awaitDeferred(content.getServersForSteamPipe(null, null, GlobalScope.INSTANCE), 30000);
            return servers;
        }
    }

    /** Get the AES depot key anonymously (proven viable for workshop depots). */
    private byte[] getDepotKey(int depot, int appId) {
        try {
            SteamApps apps = steamClient.getHandler(SteamApps.class);
            DepotKeyCallback dk = apps.getDepotDecryptionKey(depot, appId)
                    .toFuture().get(30, TimeUnit.SECONDS);
            if (dk.getResult() == EResult.OK && dk.getDepotKey() != null && dk.getDepotKey().length == 32) {
                return dk.getDepotKey();
            }
            Log.w(TAG, "depot key result=" + dk.getResult());
        } catch (Throwable t) {
            Log.e(TAG, "getDepotKey failed", t);
        }
        return null;
    }

    /** PICS product info → depots.workshopdepot for the given app (anonymous public read). */
    private int resolveWorkshopDepot(int appId) {
        try {
            SteamApps apps = steamClient.getHandler(SteamApps.class);
            long token = 0L;
            try {
                PICSTokensCallback tk = apps.picsGetAccessTokens(
                        Collections.singletonList(appId), Collections.<Integer>emptyList())
                        .toFuture().get(30, TimeUnit.SECONDS);
                Long t = tk.getAppTokens().get(appId);
                if (t != null) token = t;
            } catch (Throwable ignored) {}
            List<PICSRequest> reqs = Collections.singletonList(new PICSRequest(appId, token));
            AsyncJobMultiple.ResultSet<PICSProductInfoCallback> rs =
                    apps.picsGetProductInfo(reqs, Collections.<PICSRequest>emptyList())
                        .toFuture().get(60, TimeUnit.SECONDS);
            for (PICSProductInfoCallback cb : rs.getResults()) {
                PICSProductInfo app = cb.getApps().get(appId);
                if (app != null) {
                    return app.getKeyValues().get("depots").get("workshopdepot").asInteger(-1);
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "resolveWorkshopDepot failed", t);
        }
        return -1;
    }

    /**
     * Resolve consumer_app_id + content-manifest GID via the public Web API — no login, no CM needed.
     * Keeps the downloader app-agnostic (we feed the right appId to the depot/manifest lookups). One
     * request for up to a hundred items.
     */
    private static Map<Long, PubInfo> details(List<Long> ids) throws Exception {
        Map<Long, PubInfo> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        JSONArray arr = askSteam("GetPublishedFileDetails", "itemcount", ids).optJSONArray("publishedfiledetails");
        for (int i = 0; arr != null && i < arr.length(); i++) {
            JSONObject d = arr.getJSONObject(i);
            PubInfo pf = new PubInfo();
            pf.ok = d.optInt("result", 0) == 1;
            pf.consumerAppId = (int) d.optLong("consumer_app_id", 0L);
            pf.title = d.optString("title", "(workshop item)");
            pf.bytes = Math.max(0, d.optLong("file_size", 0L));
            try { pf.hcontentFile = Long.parseUnsignedLong(d.optString("hcontent_file", "0")); }
            catch (NumberFormatException ignored) {}
            try { out.put(Long.parseLong(d.optString("publishedfileid", "")), pf); }
            catch (NumberFormatException ignored) {}
        }
        return out;
    }

    /** Await a Kotlin Deferred from Java without coroutine interop: poll completion, then read it. */
    @SuppressWarnings("unchecked")
    private static <T> T awaitDeferred(Deferred<T> d, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!d.isCompleted()) {
            if (System.currentTimeMillis() > deadline) throw new TimeoutException("deferred timed out");
            Thread.sleep(40);
        }
        return (T) d.getCompleted();
    }

    /** Normalize a manifest path and reject traversal/absolute escapes. */
    private static String sanitizeRel(String name) {
        if (name == null) return null;
        String rel = name.replace('\\', '/');
        while (rel.startsWith("/")) rel = rel.substring(1);
        if (rel.isEmpty() || rel.contains("../")) return null;
        return rel;
    }

    /**
     * The zip comment naming the Workshop version a zip holds. Every update of an item gets a new
     * content manifest, and GetPublishedFileDetails tells it before any download.
     */
    private static String versionTag(long id, long manifest) {
        return "rimdroid workshop=" + id + " manifest=" + Long.toUnsignedString(manifest);
    }

    /** A zip of this item in {@code dir} that holds exactly this version, else null. */
    private static File zipOfVersion(File dir, long id, long manifest) {
        File[] zips = dir.listFiles((d, name) -> name.endsWith("_" + id + ".zip"));
        if (zips == null) return null;
        String tag = versionTag(id, manifest);
        for (File z : zips) {
            try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(z)) {
                if (tag.equals(zf.getComment())) return z;
            } catch (java.io.IOException e) {
                // Unreadable or half written (the comment is the zip's very end): download it again.
            }
        }
        return null;
    }

    /** Make a Workshop title safe + tidy for a filename (drop illegal chars, collapse spaces, cap length). */
    private static String sanitizeFileName(String title) {
        if (title == null) return "workshop";
        String s = title.replaceAll("[\\\\/:*?\"<>|]", " ")   // illegal on common filesystems
                        .replaceAll("\\s+", " ")
                        .trim();
        if (s.length() > 60) s = s.substring(0, 60).trim();
        return s.isEmpty() ? "workshop" : s;
    }

    private static boolean containsAboutXml(File dir) {
        File[] kids = dir.listFiles();
        if (kids == null) return false;
        for (File f : kids) {
            if (f.isDirectory()) {
                if (new File(f, "About/About.xml").exists()) return true;
                if (containsAboutXml(f)) return true;
            } else if (f.getName().equalsIgnoreCase("About.xml")) {
                return true;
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

    private static String describe(Throwable t) {
        if (t == null) return "null";
        String m = t.getMessage();
        return t.getClass().getSimpleName() + (m != null ? (": " + m) : "");
    }
}
