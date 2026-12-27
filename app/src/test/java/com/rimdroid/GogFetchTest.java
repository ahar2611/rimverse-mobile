package com.rimdroid;

import static org.junit.Assert.*;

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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

public class GogFetchTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    private final byte[] file = new byte[300_000];
    private final GogGame.Part part = new GogGame.Part(1, "RimWorld", "1.7", 290_000, "");

    // How the made-up server behaves.
    private volatile int cutAfter = Integer.MAX_VALUE, cuts, wrongFiles;
    private volatile boolean noRanges, noChecksum, down;
    private final List<String> asked = java.util.Collections.synchronizedList(new ArrayList<>());
    private ServerSocket server;

    private final List<Integer> pauses = new ArrayList<>();
    private final List<Boolean> waits = new ArrayList<>();
    private int offlineFor;
    private long done, size;

    @Before
    public void start() throws IOException {
        new Random(7).nextBytes(file);
        server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket s = server.accept()) { answer(s); } catch (IOException ignored) { }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    @After
    public void stop() throws IOException { server.close(); }

    private void answer(Socket s) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
        String path = in.readLine().split(" ")[1], range = "";
        for (String l; (l = in.readLine()) != null && !l.isEmpty(); )
            if (l.toLowerCase().startsWith("range:")) range = l.substring(6).trim();
        if (down) return;   // hangs up without a word
        OutputStream out = s.getOutputStream();
        if (path.equals("/sum")) {
            byte[] xml = ("<file name=\"x.sh\" available=\"1\" md5=\"" + md5() + "\" total_size=\"" + file.length + "\"/>").getBytes();
            head(out, noChecksum ? "404 Not Found" : "200 OK", "Content-Length: " + xml.length);
            out.write(xml);
            return;
        }
        asked.add(range);
        int from = range.isEmpty() || noRanges ? 0 : Integer.parseInt(range.replaceAll("\\D", ""));
        if (from >= file.length) {
            head(out, "416 Range Not Satisfiable", "Content-Range: bytes */" + file.length, "Content-Length: 0");
            return;
        }
        head(out, from == 0 ? "200 OK" : "206 Partial Content", "Content-Length: " + (file.length - from));
        byte[] send = file.clone();
        if (wrongFiles > 0) { wrongFiles--; send[send.length / 2] ^= 1; }
        int n = Math.min(file.length - from, cuts > 0 ? cutAfter : Integer.MAX_VALUE);
        if (cuts > 0) cuts--;
        out.write(send, from, n);
        out.flush();
    }

    private static void head(OutputStream out, String status, String... lines) throws IOException {
        out.write(("HTTP/1.1 " + status + "\r\n" + String.join("\r\n", lines) + "\r\nConnection: close\r\n\r\n").getBytes());
    }

    private String md5() throws IOException {
        File f = File.createTempFile("sum", null, tmp.getRoot().getParentFile());
        try {
            Files.write(f.toPath(), file);
            return GogFetch.md5(f);
        } finally {
            f.delete();
        }
    }

    private GogFetch fetch(File dir) {
        return new GogFetch(dir, () -> offlineFor-- <= 0, new GogFetch.Listener() {
            @Override public void onBytes(long d, long s) { done = d; size = s; }
            @Override public void onWaiting(boolean w) { waits.add(w); }
        }) {
            @Override void pause(int seconds) { pauses.add(seconds); }
            @Override GogApi.Link link(GogGame.Part p) {
                String at = "http://127.0.0.1:" + server.getLocalPort();
                return new GogApi.Link(at + "/file", at + "/sum");
            }
        };
    }

    private void assertWhole(File f) throws IOException {
        assertArrayEquals(file, Files.readAllBytes(f.toPath()));
        assertEquals("RimWorld_1.7.sh", f.getName());
        assertArrayEquals("no begun file is left", new String[]{f.getName()}, f.getParentFile().list());
    }

    @Test
    public void inOneGo() throws IOException {
        File dir = tmp.newFolder();
        assertWhole(fetch(dir).fetch(part));
        assertEquals(file.length, done);
        assertEquals("the exact size, not GOG's rounded one", file.length, size);
        assertEquals(Arrays.asList(""), asked);
        assertTrue(pauses.isEmpty());
        fetch(dir).fetch(part);
        assertEquals("a file that is here isn't asked for again", 1, asked.size());
    }

    @Test
    public void goesOnWhereItWasCut() throws IOException {
        cuts = 2;
        cutAfter = 100_000;
        assertWhole(fetch(tmp.newFolder()).fetch(part));
        assertEquals(Arrays.asList("", "bytes=100000-", "bytes=200000-"), asked);
        assertEquals("new bytes came each time: the short pause", Arrays.asList(1, 1), pauses);
    }

    @Test
    public void goesOnAfterTheAppWasClosed() throws IOException {
        File dir = tmp.newFolder();
        Files.write(new File(dir, "RimWorld_1.7.sh.part").toPath(), Arrays.copyOf(file, 123_456));
        assertWhole(fetch(dir).fetch(part));
        assertEquals(Arrays.asList("bytes=123456-"), asked);
    }

    @Test
    public void closedJustBeforeTheEnd() throws IOException {
        File dir = tmp.newFolder();
        Files.write(new File(dir, "RimWorld_1.7.sh.part").toPath(), file);
        assertWhole(fetch(dir).fetch(part));
        assertEquals(Arrays.asList("bytes=300000-"), asked);
    }

    @Test
    public void aServerThatStartsFromZeroAgain() throws IOException {
        noRanges = true;
        File dir = tmp.newFolder();
        Files.write(new File(dir, "RimWorld_1.7.sh.part").toPath(), new byte[5000]);
        assertWhole(fetch(dir).fetch(part));
    }

    @Test
    public void damagedOnceComesAgain() throws IOException {
        wrongFiles = 1;
        assertWhole(fetch(tmp.newFolder()).fetch(part));
        assertEquals(Arrays.asList("", ""), asked);
    }

    @Test
    public void damagedTwiceStops() throws IOException {
        wrongFiles = 9;
        File dir = tmp.newFolder();
        try {
            fetch(dir).fetch(part);
            fail("must stop");
        } catch (GogFetch.Damaged e) {
            assertTrue(e.getMessage(), e.getMessage().contains("crc"));
        }
        assertEquals(2, asked.size());
        assertEquals("nothing damaged stays", 0, dir.list().length);
    }

    @Test
    public void withoutAChecksumTheLengthCounts() throws IOException {
        noChecksum = true;
        cuts = 1;
        cutAfter = 10;
        assertWhole(fetch(tmp.newFolder()).fetch(part));
    }

    @Test
    public void aServerThatIsDownGivesUpInTheEnd() throws IOException {
        down = true;
        try {
            fetch(tmp.newFolder()).fetch(part);
            fail("must stop");
        } catch (IOException expected) { }
        assertEquals(Arrays.asList(1, 2, 4, 8, 15, 30, 30), pauses);
        assertEquals(Arrays.asList(true), waits);
    }

    @Test
    public void offlineWaitsAndGoesOn() throws IOException {
        cuts = 1;
        cutAfter = 50_000;
        offlineFor = 40;
        int[] calls = new int[1];
        GogFetch f = fetch(tmp.newFolder());
        String got = f.keepTrying(() -> {
            if (calls[0]++ < 40) throw new java.net.UnknownHostException("api.gog.com");
            return "here";
        }, () -> 0);
        assertEquals("here", got);
        assertEquals(40, pauses.size());
        assertEquals(Arrays.asList(true, false), waits);
    }

    @Test
    public void whatNoSecondTryCanHelp() {
        assertFalse(GogFetch.again(new GogAuth.SignedOut("over")));
        assertFalse(GogFetch.again(new GogApi.Refused(404, "x")));
        assertFalse(GogFetch.again(new GogApi.Refused(403, "x")));
        assertFalse(GogFetch.again(new IOException("write failed: ENOSPC (No space left on device)")));
        assertFalse(GogFetch.again(new java.io.InterruptedIOException("stopped")));
        assertTrue(GogFetch.again(new java.net.SocketTimeoutException("timeout")));
        assertTrue(GogFetch.again(new GogApi.Refused(502, "x")));
        assertTrue(GogFetch.again(new java.net.UnknownHostException("api.gog.com")));
    }

    @Test
    public void readsGogsChecksum() {
        assertEquals("0123456789abcdef0123456789abcdef", GogApi.md5(
                "<file name=\"rimworld.sh\" available=\"1\" notavailablemsg=\"\" md5=\"0123456789ABCDEF0123456789abcdef\" chunks=\"33\" total_size=\"1\"><chunk id=\"0\" method=\"md5\">ffffffffffffffffffffffffffffffff</chunk></file>"));
        assertNull(GogApi.md5("<html>not found</html>"));
    }
}
