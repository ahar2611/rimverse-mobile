package com.rimdroid;

import java.io.File;
import java.security.Security;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import in.dragonbra.javasteam.depotdownloader.DepotDownloader;
import in.dragonbra.javasteam.depotdownloader.IDownloadListener;
import in.dragonbra.javasteam.depotdownloader.data.AppItem;
import in.dragonbra.javasteam.depotdownloader.data.DownloadItem;
import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.steam.handlers.steamapps.License;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;

/** A free server program of Steam in two parts, the way the app fetches the game and its expansions. */
public final class Holes {
    static final int APP = 896660;
    static final List<Integer> DEPOTS = List.of(896661, 1006);
    static final List<Long> MANIFESTS = List.of(4030636686672900410L, 4559160656493359681L);

    public static void main(String[] a) throws Exception {
        File work = new File(a[1]).getAbsoluteFile();
        if (a[0].equals("count")) {
            long t = System.nanoTime();
            int n = SteamParts.missing(work, DEPOTS, MANIFESTS);
            System.out.println("MISSING PIECES " + n + " (looked for " + (System.nanoTime() - t) / 1_000_000 + " ms)");
            System.exit(0);
        }
        if (a[0].equals("forget")) SteamParts.lookAgain(work);
        Security.removeProvider("BC");
        Security.addProvider(new org.bouncycastle.jce.provider.BouncyCastleProvider());
        SteamClient client = new SteamClient();
        CallbackManager manager = new CallbackManager(client);
        SteamUser user = client.getHandler(SteamUser.class);
        CountDownLatch in = new CountDownLatch(1);
        manager.subscribe(ConnectedCallback.class, cb -> user.logOnAnonymous());
        manager.subscribe(LoggedOnCallback.class, cb -> {
            System.out.println("signed in as a guest: " + cb.getResult());
            if (cb.getResult() == EResult.OK) in.countDown(); else System.exit(3);
        });
        Thread loop = new Thread(() -> { while (true) manager.runWaitCallbacks(1000L); });
        loop.setDaemon(true);
        loop.start();
        client.connect();
        if (!in.await(60, TimeUnit.SECONDS)) { System.out.println("no sign-in"); System.exit(3); }

        AtomicLong pieces = new AtomicLong();
        long[] last = { System.nanoTime() };
        Throwable[] failed = { null };
        IDownloadListener says = new IDownloadListener() {
            @Override public void onItemAdded(DownloadItem item) { }
            @Override public void onDownloadStarted(DownloadItem item) { System.out.println("started"); }
            @Override public void onDownloadCompleted(DownloadItem item) { System.out.println("THE LIBRARY SAYS: COMPLETE"); }
            @Override public void onDownloadFailed(DownloadItem item, Throwable e) { failed[0] = e; System.out.println("THE LIBRARY SAYS: FAILED " + e); }
            @Override public void onStatusUpdate(String m) { }
            @Override public void onFileCompleted(int depot, String name, float p) { }
            @Override public void onChunkCompleted(int depot, float p, long c, long u) {
                long n = pieces.incrementAndGet();
                if (System.nanoTime() - last[0] > 5_000_000_000L) { last[0] = System.nanoTime(); System.out.printf("  %d pieces, part %d at %.1f%%%n", n, depot, p * 100); }
            }
        };
        long began = System.nanoTime();
        try (DepotDownloader dd = new DepotDownloader(client, new ArrayList<License>(), false, false, 8, 4)) {
            dd.addListener(says);
            dd.add(new AppItem(APP, false, work.getPath(), "public", "", false, "linux", false, "64", false, "english", false,
                    DEPOTS, MANIFESTS, false, false));
            dd.finishAdding();
            dd.getCompletion().get(25, TimeUnit.MINUTES);
        } catch (Throwable t) { System.out.println("ended with " + t); }
        System.out.printf("END OF THE RUN: %d pieces came in %d s%n", pieces.get(), (System.nanoTime() - began) / 1_000_000_000L);
        System.exit(0);
    }
}
