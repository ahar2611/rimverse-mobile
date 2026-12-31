package com.rimdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.MessageDigestSpi;
import java.security.NoSuchAlgorithmException;
import java.security.Provider;
import java.security.Security;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class SteamClientsTest {

    /** A connection made anywhere else would have no "BC" provider: a download fails when it saves its manifest. */
    @Test
    public void everySteamConnectionIsMadeInOnePlace() throws IOException {
        try (Stream<Path> files = Files.walk(Paths.get("src/main/java"))) {
            List<String> with = files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> read(p).contains("new SteamClient("))
                    .map(p -> p.getFileName().toString()).collect(Collectors.toList());
            assertEquals(java.util.Collections.singletonList("SteamClients.java"), with);
        }
    }

    /** Fails when a newer JavaSteam keeps its serial number elsewhere: it would start "lshal" on phones again. */
    @Test
    public void theLibraryLooksForNoSerialNumber() throws Exception {
        SteamClients.noSerial();
        assertEquals(SteamClients.NO_SERIAL, new String(in.dragonbra.javasteam.util.HardwareUtils.getMachineID(), StandardCharsets.UTF_8));
    }

    /**
     * Android's HTTPS asks this provider for a key store at any time, on any thread: one request that gets
     * none breaks HTTPS for the rest of the process (seen on an emulator: every mod download failed).
     */
    @Test
    public void itsAnswersAreThereWhileTheProviderIsReplaced() throws Exception {
        Security.addProvider(new Swapped());
        AtomicBoolean stop = new AtomicBoolean();
        AtomicInteger asked = new AtomicInteger(), missing = new AtomicInteger();
        Thread[] others = new Thread[3];
        for (int i = 0; i < others.length; i++) {
            others[i] = new Thread(() -> {
                while (!stop.get()) {
                    asked.incrementAndGet();
                    try { MessageDigest.getInstance("ONLY-HERE"); }
                    catch (NoSuchAlgorithmException e) { missing.incrementAndGet(); }
                }
            });
            others[i].start();
        }
        try {
            while (asked.get() < 1000) Thread.yield();
            Swapped last = null;
            for (int i = 0; i < 2000; i++) SteamClients.replace(last = new Swapped());
            assertSame(last, Security.getProvider("SWAP-TEST"));
            assertNull(Security.getProvider("SWAP-TEST-stand-in"));
        } finally {
            stop.set(true);
            for (Thread t : others) t.join();
            Security.removeProvider("SWAP-TEST");
        }
        assertEquals("of " + asked.get() + " asked", 0, missing.get());
    }

    public static final class Swapped extends Provider {
        public Swapped() {
            super("SWAP-TEST", 1.0, "");
            put("MessageDigest.ONLY-HERE", Digest.class.getName());
        }
    }

    public static final class Digest extends MessageDigestSpi {
        @Override protected void engineUpdate(byte b) { }
        @Override protected void engineUpdate(byte[] b, int from, int n) { }
        @Override protected byte[] engineDigest() { return new byte[0]; }
        @Override protected void engineReset() { }
    }

    private static String read(Path p) {
        try {
            return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
