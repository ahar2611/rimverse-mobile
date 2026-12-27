package com.rimdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import in.dragonbra.javasteam.steam.discovery.IServerListProvider;
import in.dragonbra.javasteam.steam.discovery.ServerRecord;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration;

/**
 * Stop while the connection to Steam is still being made (player report, Dec 27: "not responding"). The real
 * library, held where a slow network holds it: it wants to know Steam's servers.
 */
public class SteamHangUpTest {
    private final CountDownLatch asked = new CountDownLatch(1), answer = new CountDownLatch(1);
    private SteamClient client;
    private Thread connecting;

    @Before
    public void connectOnASlowNetwork() throws Exception {
        client = new SteamClient(SteamConfiguration.create(b -> b.withDirectoryFetch(false).withServerListProvider(new Slow())));
        connecting = new Thread(() -> { try { client.connect(); } catch (Throwable ignored) { } });
        connecting.setDaemon(true);
        connecting.start();
        assertTrue(asked.await(20, TimeUnit.SECONDS));
    }

    @After
    public void letGo() throws Exception {
        answer.countDown();
        connecting.join(20_000);
        assertFalse(connecting.isAlive());
    }

    /** If this ever fails, the library no longer waits there and {@link SteamClients#hangUp} has done its work. */
    @Test
    public void theLibraryItselfWaits() throws Exception {
        Thread direct = new Thread(() -> client.disconnect());
        direct.setDaemon(true);
        direct.start();
        direct.join(500);
        assertTrue(direct.isAlive());
        answer.countDown();
        direct.join(20_000);
        assertFalse(direct.isAlive());
    }

    @Test
    public void stoppingAModDownloadDoesNotWait() throws Exception {
        List<String> said = new ArrayList<>();
        SteamAnonModDownloader dl = downloader(said);
        give(dl, client);
        long from = System.nanoTime();
        dl.cancel();
        long ms = (System.nanoTime() - from) / 1_000_000;
        assertTrue("took " + ms + " ms", ms < 1000);
        assertEquals(Collections.singletonList("done: Download cancelled."), said);
        assertTrue(connecting.isAlive());
    }

    /** Stopped before it had a connection: it doesn't make one after all. */
    @Test
    public void whatWasStoppedBeforeItBeganStaysStopped() throws Exception {
        List<String> said = new ArrayList<>();
        SteamAnonModDownloader dl = downloader(said);
        dl.cancel();
        Thread run = new Thread(dl);
        run.setDaemon(true);
        run.start();
        run.join(20_000);
        assertFalse(run.isAlive());
        assertEquals(Collections.singletonList("done: Download cancelled."), said);
    }

    private static SteamAnonModDownloader downloader(List<String> said) {
        return new SteamAnonModDownloader(new ArrayList<>(Collections.singletonList(1L)), new SteamAnonModDownloader.Listener() {
            @Override public void onProgress(String message) { said.add(message); }
            @Override public void onDone(String message) { said.add("done: " + message); }
        });
    }

    private static void give(SteamAnonModDownloader dl, SteamClient c) throws Exception {
        Field f = SteamAnonModDownloader.class.getDeclaredField("steamClient");
        f.setAccessible(true);
        f.set(dl, c);
    }

    private final class Slow implements IServerListProvider {
        @Override public Instant getLastServerListRefresh() { return Instant.EPOCH; }
        @Override public List<ServerRecord> fetchServerList() {
            asked.countDown();
            try { answer.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return new ArrayList<>();
        }
        @Override public void updateServerList(List<ServerRecord> endpoints) { }
    }
}
