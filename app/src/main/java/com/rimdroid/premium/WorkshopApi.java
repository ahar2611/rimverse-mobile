package com.rimdroid.premium;

import android.util.Log;

import com.google.protobuf.UnknownFieldSet;

import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.CPublishedFile_GetDetails_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.CPublishedFile_GetDetails_Response;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.CPublishedFile_QueryFiles_Request;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.CPublishedFile_QueryFiles_Response;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesPublishedfileSteamclient.PublishedFileDetails;
import in.dragonbra.javasteam.rpc.service.PublishedFile;
import in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages;
import in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.callback.ServiceMethodResponse;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * The Workshop's lists and mod pages straight from Steam, with no account: an anonymous Steam
 * connection asks Steam's own PublishedFile service, the one the Workshop website uses, so every
 * sort and filter the website has is here too. One connection is shared and closes when idle.
 * All calls block: run them off the main thread.
 */
final class WorkshopApi {
    private static final String TAG = "RimDroid/WorkshopApi";
    static final int APP = 294100;
    private static final long CONNECT_TIMEOUT_MS = 20_000;
    private static final long CALL_TIMEOUT_S = 20;
    private static final long IDLE_CLOSE_MS = 90_000;

    /** The expansions, as Steam's "Required DLC" filter knows them. */
    static final String[] DLC_NAMES = { "Royalty", "Ideology", "Biotech", "Anomaly", "Odyssey" };
    static final int[] DLC_APPS = { 1149640, 1392840, 1826140, 2380740, 3022790 };
    static final String[] DLC_PACKAGES = { "ludeon.rimworld.royalty", "ludeon.rimworld.ideology",
            "ludeon.rimworld.biotech", "ludeon.rimworld.anomaly", "ludeon.rimworld.odyssey" };

    /** Steam's sorts: EPublishedFileQueryType. */
    static final int SORT_POPULAR = 3, SORT_TOP_ALL_TIME = 0, SORT_NEWEST = 1, SORT_UPDATED = 21,
            SORT_SUBSCRIBED = 9, SORT_RELEVANCE = 12;

    private static final WorkshopApi INSTANCE = new WorkshopApi();
    static WorkshopApi get() { return INSTANCE; }

    /** Everything the Workshop website lets you pick, as one search. */
    static final class Query {
        int sort = SORT_POPULAR;
        /** For Popular: the window in days (1, 7, 30, 90, 180, 365); 0 is all time. */
        int days = 7;
        String text = "";
        /** 0 all text, 1 title only, 2 description only (Steam's "search in"). */
        int textTarget;
        /** Mod / Translation / Scenario and game versions: all must match, as on Steam. */
        final Set<String> tags = new LinkedHashSet<>();
        /** Per expansion: 0 any, 1 needs it, -1 does not need it. */
        final int[] dlc = new int[DLC_APPS.length];
        /** Items or collections. */
        boolean collections;
        /** Only items Steam marks as incompatible (the website's "Show incompatible items"). */
        boolean incompatibleOnly;
        /** Unix seconds, 0 for open. */
        long createdFrom, createdTo, updatedFrom, updatedTo;

        Query copy() {
            Query q = new Query();
            q.sort = sort; q.days = days; q.text = text; q.textTarget = textTarget;
            q.tags.addAll(tags);
            System.arraycopy(dlc, 0, q.dlc, 0, dlc.length);
            q.collections = collections; q.incompatibleOnly = incompatibleOnly;
            q.createdFrom = createdFrom; q.createdTo = createdTo; q.updatedFrom = updatedFrom; q.updatedTo = updatedTo;
            return q;
        }

        /** How many filters differ from a fresh search (for the Filters button). */
        int filterCount() {
            int n = tags.size();
            for (int d : dlc) if (d != 0) n++;
            if (collections) n++;
            if (incompatibleOnly) n++;
            if (createdFrom > 0 || createdTo > 0) n++;
            if (updatedFrom > 0 || updatedTo > 0) n++;
            if (textTarget != 0) n++;
            return n;
        }
    }

    /** One Workshop item, as much as the lists and the mod page need. */
    static final class Item {
        long id;
        String title = "", preview, shortDescription = "", description = "";
        float score;          // 0..1, Steam's rating
        int votesUp, votesDown;
        long subscriptions, lifetimeSubscriptions, fileSize, timeUpdated, timeCreated, creator;
        boolean collection, banned;
        final List<String> tags = new ArrayList<>();
        /** Required mods (a collection's children are its items). */
        final List<Long> children = new ArrayList<>();
        /** Extra pictures; YouTube previews are left out. */
        final List<String> previews = new ArrayList<>();
    }

    static final class Page {
        final List<Item> items = new ArrayList<>();
        int total;
        String nextCursor;
    }

    private final Object lock = new Object();
    private SteamClient client;
    private CallbackManager manager;
    private PublishedFile service;
    private volatile boolean loggedOn, closing;
    private volatile String failure;
    private long lastUse;
    private Thread loop;

    /** One page of a search. {@code cursor} is "*" for the first page, then the page's nextCursor. */
    Page query(Query q, String cursor, int perPage) throws IOException {
        CPublishedFile_QueryFiles_Request.Builder b = CPublishedFile_QueryFiles_Request.newBuilder()
                .setAppid(APP).setCreatorAppid(APP)
                .setNumperpage(perPage)
                .setCursor(cursor == null ? "*" : cursor)
                .setReturnVoteData(true).setReturnTags(true).setReturnPreviews(true)
                .setReturnShortDescription(true).setReturnChildren(true).setReturnDetails(true)
                .setStripDescriptionBbcode(true)
                .setMatchAllTags(true);
        String text = q.text == null ? "" : q.text.trim();
        int sort = q.sort;
        if (!text.isEmpty()) b.setSearchText(text);
        if (sort == SORT_POPULAR && q.days <= 0) sort = SORT_TOP_ALL_TIME;
        b.setQueryType(sort);
        if (sort == SORT_POPULAR) b.setDays(q.days);
        for (String t : q.tags) b.addRequiredtags(t);
        if (q.collections) b.setFiletype(1);   // k_PFI_MatchingFileType_Collections
        if (q.incompatibleOnly) b.addRequiredFlags("incompatible");
        if (q.createdFrom > 0 || q.createdTo > 0) b.setDateRangeCreated(
                CPublishedFile_QueryFiles_Request.DateRange.newBuilder()
                        .setTimestampStart((int) q.createdFrom)
                        .setTimestampEnd((int) (q.createdTo > 0 ? q.createdTo : System.currentTimeMillis() / 1000 + 86400)));
        if (q.updatedFrom > 0 || q.updatedTo > 0) b.setDateRangeUpdated(
                CPublishedFile_QueryFiles_Request.DateRange.newBuilder()
                        .setTimestampStart((int) q.updatedFrom)
                        .setTimestampEnd((int) (q.updatedTo > 0 ? q.updatedTo : System.currentTimeMillis() / 1000 + 86400)));
        // Fields this JavaSteam does not know yet, sent as Steam's numbers: 50 search_text_target,
        // 49 appids_required_for_use, 51 excluded_appids_required_for_use.
        UnknownFieldSet.Builder extra = UnknownFieldSet.newBuilder();
        if (!text.isEmpty() && q.textTarget != 0)
            extra.addField(50, UnknownFieldSet.Field.newBuilder().addVarint(q.textTarget).build());
        UnknownFieldSet.Field.Builder need = UnknownFieldSet.Field.newBuilder(), skip = UnknownFieldSet.Field.newBuilder();
        boolean anyNeed = false, anySkip = false;
        for (int i = 0; i < q.dlc.length; i++) {
            if (q.dlc[i] > 0) { need.addVarint(DLC_APPS[i]); anyNeed = true; }
            if (q.dlc[i] < 0) { skip.addVarint(DLC_APPS[i]); anySkip = true; }
        }
        if (anyNeed) extra.addField(49, need.build());
        if (anySkip) extra.addField(51, skip.build());
        CPublishedFile_QueryFiles_Request req = b.setUnknownFields(extra.build()).build();

        CPublishedFile_QueryFiles_Response.Builder body = call(() -> service().queryFiles(req));
        Page p = new Page();
        p.total = body.getTotal();
        p.nextCursor = body.getNextCursor();
        for (PublishedFileDetails d : body.getPublishedfiledetailsList()) {
            if (d.getResult() != 0 && d.getResult() != EResult.OK.code()) continue;
            p.items.add(toItem(d));
        }
        return p;
    }

    /** Full pages for these ids (the mod page, required mods, My mods), in the order given. */
    List<Item> details(List<Long> ids) throws IOException {
        if (ids.isEmpty()) return Collections.emptyList();
        List<Item> out = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += 50) {
            CPublishedFile_GetDetails_Request.Builder b = CPublishedFile_GetDetails_Request.newBuilder()
                    .setAppid(APP)
                    .setIncludevotes(true).setIncludechildren(true).setIncludetags(true)
                    .setIncludeadditionalpreviews(true).setShortDescription(false)
                    .setStripDescriptionBbcode(false);
            for (Long id : ids.subList(from, Math.min(ids.size(), from + 50))) b.addPublishedfileids(id);
            CPublishedFile_GetDetails_Request req = b.build();
            CPublishedFile_GetDetails_Response.Builder body = call(() -> service().getDetails(req));
            for (PublishedFileDetails d : body.getPublishedfiledetailsList()) {
                if (d.getResult() != EResult.OK.code()) continue;
                out.add(toItem(d));
            }
        }
        return out;
    }

    private static Item toItem(PublishedFileDetails d) {
        Item it = new Item();
        it.id = d.getPublishedfileid();
        it.title = d.getTitle();
        it.preview = d.getPreviewUrl();
        it.shortDescription = d.getShortDescription();
        it.description = d.getFileDescription();
        if (d.hasVoteData()) {
            it.score = d.getVoteData().getScore();
            it.votesUp = d.getVoteData().getVotesUp();
            it.votesDown = d.getVoteData().getVotesDown();
        }
        it.subscriptions = d.getSubscriptions();
        it.lifetimeSubscriptions = d.getLifetimeSubscriptions();
        it.fileSize = d.getFileSize();
        it.timeUpdated = d.getTimeUpdated();
        it.timeCreated = d.getTimeCreated();
        it.creator = d.getCreator();
        it.banned = d.getBanned();
        it.collection = d.getFileType() == 2;   // k_EWorkshopFileTypeCollection
        for (PublishedFileDetails.Tag t : d.getTagsList()) it.tags.add(t.getTag());
        for (PublishedFileDetails.Child c : d.getChildrenList()) it.children.add(c.getPublishedfileid());
        for (PublishedFileDetails.Preview pv : d.getPreviewsList()) {
            if (pv.getPreviewType() == 0 && !pv.getUrl().isEmpty()) it.previews.add(pv.getUrl());
        }
        return it;
    }

    // ---- The connection ----

    private interface Call<T extends com.google.protobuf.GeneratedMessage.Builder<T>> {
        in.dragonbra.javasteam.types.AsyncJobSingle<ServiceMethodResponse<T>> send() throws IOException;
    }

    /** Sends one call; on a dropped connection it connects again and tries once more. */
    private <T extends com.google.protobuf.GeneratedMessage.Builder<T>> T call(Call<T> c) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                ServiceMethodResponse<T> r = c.send().toFuture().get(CALL_TIMEOUT_S, TimeUnit.SECONDS);
                if (r.getResult() != EResult.OK) throw new IOException("Steam said " + r.getResult());
                touch();
                return r.getBody();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            } catch (IOException e) {
                last = e;
            } catch (Exception e) {
                last = new IOException(e.toString(), e);
            }
            Log.w(TAG, "call failed, reconnecting: " + last);
            close();
        }
        throw last;
    }

    /** The service on a logged-on connection, connecting first when needed. */
    private PublishedFile service() throws IOException {
        synchronized (lock) {
            if (loggedOn && client != null && client.isConnected() && service != null) return service;
            close();
            closing = false;
            failure = null;
            client = com.rimdroid.SteamClients.create();
            manager = new CallbackManager(client);
            SteamUser user = client.getHandler(SteamUser.class);
            SteamClient me = client;
            manager.subscribe(ConnectedCallback.class, cb -> user.logOnAnonymous());
            manager.subscribe(LoggedOnCallback.class, cb -> {
                synchronized (lock) {
                    if (client != me) return;
                    if (cb.getResult() == EResult.OK) loggedOn = true;
                    else failure = String.valueOf(cb.getResult());
                    lock.notifyAll();
                }
            });
            manager.subscribe(DisconnectedCallback.class, cb -> {
                synchronized (lock) {
                    if (client != me) return;
                    loggedOn = false;
                    if (failure == null) failure = "disconnected";
                    lock.notifyAll();
                }
            });
            CallbackManager mgr = manager;
            loop = new Thread(() -> {
                while (!closing && client == me) {
                    try { mgr.runWaitCallbacks(1000L); }
                    catch (Throwable t) { Log.w(TAG, "callbacks: " + t); break; }
                }
            }, "rd-ws-steam");
            loop.setDaemon(true);
            loop.start();
            client.connect();
            long until = System.currentTimeMillis() + CONNECT_TIMEOUT_MS;
            while (!loggedOn && failure == null) {
                long left = until - System.currentTimeMillis();
                if (left <= 0) break;
                try { lock.wait(left); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
            if (!loggedOn) {
                String why = failure != null ? failure : "timed out";
                close();
                throw new IOException("Can't reach Steam: " + why);
            }
            service = client.getHandler(SteamUnifiedMessages.class).createService(PublishedFile.class);
            touch();
            return service;
        }
    }

    private void touch() {
        lastUse = System.currentTimeMillis();
        idleCloser.removeCallbacksAndMessages(null);
        // Not on the main thread: a call that is connecting right now holds the lock for as long as that takes.
        idleCloser.postDelayed(() -> new Thread(this::closeIfIdle, "rd-ws-idle").start(), IDLE_CLOSE_MS);
    }

    private void closeIfIdle() {
        synchronized (lock) {
            if (System.currentTimeMillis() - lastUse >= IDLE_CLOSE_MS - 1000) close();
        }
    }

    private final android.os.Handler idleCloser = new android.os.Handler(android.os.Looper.getMainLooper());

    /** Drops the connection; the next call connects again. */
    void close() {
        SteamClient c;
        synchronized (lock) {
            c = client;
            client = null;
            manager = null;
            service = null;
            loggedOn = false;
            closing = true;
            lock.notifyAll();
        }
        com.rimdroid.SteamClients.hangUp(c);
    }
}
