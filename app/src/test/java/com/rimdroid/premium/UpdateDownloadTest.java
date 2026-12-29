package com.rimdroid.premium;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** With a small server of its own, which breaks off where it is told to. */
public class UpdateDownloadTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    private final byte[] file = new byte[300_000];
    private String sha;
    private ServerSocket server;
    private final List<String> ranges = new ArrayList<>();
    private volatile int breakAfter = -1, status;   // status 0: 200 or 206, as asked
    private volatile boolean ranged = true;
    private File part, dest;
    private volatile boolean stop;

    @Before public void start() throws Exception {
        new Random(7).nextBytes(file);
        StringBuilder s = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(file)) s.append(String.format("%02x", b));
        sha = s.toString();
        dest = new File(tmp.getRoot(), "updates/rimverse.apk");
        part = new File(dest.getPath() + ".part");
        server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        Thread t = new Thread(() -> {
            while (!server.isClosed()) try (Socket c = server.accept()) { serve(c); } catch (IOException ignored) { }
        });
        t.setDaemon(true);
        t.start();
    }

    @After public void end() throws IOException { server.close(); }

    private void serve(Socket c) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.ISO_8859_1));
        String range = null;
        for (String l; (l = in.readLine()) != null && !l.isEmpty(); ) if (l.startsWith("Range: ")) range = l.substring(7);
        ranges.add(range);
        int from = range != null && ranged ? Integer.parseInt(range.replaceAll("\\D", "")) : 0;
        OutputStream out = c.getOutputStream();
        if (status != 0) { out.write(("HTTP/1.1 " + status + " No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes()); return; }
        out.write(((from > 0 ? "HTTP/1.1 206 Partial\r\nContent-Range: bytes " + from + "-" + (file.length - 1) + "/" + file.length : "HTTP/1.1 200 OK")
                + "\r\nContent-Length: " + (file.length - from) + "\r\nConnection: close\r\n\r\n").getBytes());
        out.write(file, from, breakAfter >= 0 ? Math.min(breakAfter, file.length - from) : file.length - from);
        out.flush();
    }

    private UpdateDownload.End get(long size, String sha) {
        return UpdateDownload.get("http://127.0.0.1:" + server.getLocalPort() + "/a.apk", size, sha, part, dest, "Test", new UpdateDownload.Watch() {
            @Override public boolean stop() { return stop; }
            @Override public void progress(long done, long total) { }
        });
    }

    @Test public void inOneGo() throws IOException {
        assertEquals(UpdateDownload.End.DONE, get(file.length, sha));
        assertArrayEquals(file, Files.readAllBytes(dest.toPath()));
        assertFalse(part.exists());
        assertNull(ranges.get(0));
    }

    @Test public void goesOnWhereItStopped() throws IOException {
        breakAfter = 100_000;
        assertEquals(UpdateDownload.End.FAILED, get(file.length, sha));
        long had = part.length();
        assertTrue(had > 0 && had <= 100_000);
        assertFalse(dest.exists());
        breakAfter = -1;
        assertEquals(UpdateDownload.End.DONE, get(file.length, sha));
        assertEquals("bytes=" + had + "-", ranges.get(1));
        assertArrayEquals(file, Files.readAllBytes(dest.toPath()));
    }

    @Test public void aServerThatOnlyGivesTheWholeFile() throws IOException {
        dest.getParentFile().mkdirs();
        Files.write(part.toPath(), new byte[5000]);
        ranged = false;
        assertEquals(UpdateDownload.End.DONE, get(file.length, sha));
        assertArrayEquals(file, Files.readAllBytes(dest.toPath()));
    }

    @Test public void anotherFileThanGitHubNames() throws IOException {
        dest.getParentFile().mkdirs();
        byte[] wrong = Arrays.copyOf(file, 1000);
        wrong[3]++;
        Files.write(part.toPath(), wrong);   // the start of some other file
        assertEquals(UpdateDownload.End.WRONG, get(file.length, sha));
        assertFalse(part.exists());
        assertFalse(dest.exists());
        assertEquals(UpdateDownload.End.DONE, get(file.length, sha));
    }

    @Test public void allThereAlready() throws IOException {
        dest.getParentFile().mkdirs();
        Files.write(part.toPath(), file);
        assertEquals(UpdateDownload.End.DONE, get(file.length, sha));
        assertTrue(ranges.isEmpty());
        assertTrue(dest.isFile());
    }

    @Test public void stopped() {
        stop = true;
        assertEquals(UpdateDownload.End.STOPPED, get(file.length, sha));
        assertTrue(ranges.isEmpty());
    }

    @Test public void theServerSaysNo() throws IOException {
        status = 404;
        assertEquals(UpdateDownload.End.FAILED, get(file.length, sha));
        dest.getParentFile().mkdirs();
        Files.write(part.toPath(), new byte[1000]);
        status = 416;
        assertEquals(UpdateDownload.End.FAILED, get(file.length, sha));
        assertFalse(part.exists());
    }

    @Test public void anotherSizeThanGitHubSays() {
        assertEquals(UpdateDownload.End.FAILED, get(file.length + 1, sha));
        assertFalse(dest.exists());
    }

    @Test public void sizeAndHashNotKnown() { assertEquals(UpdateDownload.End.DONE, get(0, null)); }

    @Test public void gitHubsDigest() {
        assertEquals(sha, UpdateDownload.sha("sha256:" + sha));
        assertNull(UpdateDownload.sha(null));
        assertNull(UpdateDownload.sha("sha512:abc"));
        assertNull(UpdateDownload.sha("sha256:abc"));
    }
}
