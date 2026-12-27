package com.rimdroid;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** A made-up GOG cloud on this machine, for the tests. */
public final class GogCloudForTests {
    public String user = "1001";
    public int fetched, sent, oldPasses;
    public boolean broken;
    private static final class Entry { byte[] packed; String date; }
    private final Map<String, Entry> files = new TreeMap<>();
    private final ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));

    public GogCloudForTests() throws IOException {
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket s = server.accept()) { answer(s); } catch (IOException ignored) { }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    public void close() throws IOException { server.close(); }

    /** Says yes once a game starts. */
    public volatile java.util.function.BooleanSupplier over = () -> false;

    public GogCloud open() {
        return new GogCloud("http://127.0.0.1:" + server.getLocalPort(),
                anew -> new GogCloud.Pass(anew ? "new" : "old", user, "77"), 5_000, 30_000, () -> over.getAsBoolean());
    }

    public synchronized void put(String name, String text, long at) throws Exception {
        Entry e = new Entry();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(b)) { z.write(text.getBytes("UTF-8")); }
        e.packed = b.toByteArray();
        e.date = GogCloud.stamp(at);
        files.put(name, e);
    }

    public synchronized void remove(String name) { files.remove(name); }
    public synchronized void clear() { files.clear(); }
    public synchronized Set<String> names() { return files.keySet(); }
    public synchronized String date(String name) { return files.get(name).date; }

    public synchronized String text(String name) throws IOException {
        Entry e = files.get(name);
        return e == null ? null : new String(all(new GZIPInputStream(new ByteArrayInputStream(e.packed))), "UTF-8");
    }

    private static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int c; (c = in.read()) >= 0 && c != '\n'; ) if (c != '\r') out.write(c);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String md5(byte[] b) {
        try {
            StringBuilder s = new StringBuilder();
            for (byte x : MessageDigest.getInstance("MD5").digest(b)) s.append(String.format("%02x", x));
            return s.toString();
        } catch (Exception e) { throw new AssertionError(e); }
    }

    private synchronized void answer(Socket s) throws IOException {
        InputStream in = new java.io.BufferedInputStream(s.getInputStream());
        String[] ask = line(in).split(" ");
        if (ask.length < 2) return;
        Map<String, String> h = new HashMap<>();
        for (String l; !(l = line(in)).isEmpty(); ) h.put(l.substring(0, l.indexOf(':')).toLowerCase(Locale.ROOT), l.substring(l.indexOf(':') + 1).trim());
        byte[] body = new byte[Integer.parseInt(h.getOrDefault("content-length", "0"))];
        for (int n = 0, k; n < body.length && (k = in.read(body, n, body.length - n)) > 0; ) n += k;
        String root = "/v1/" + user + "/77", more = "";
        int code = 200;
        byte[] out = new byte[0];
        if (oldPasses > 0) { oldPasses--; code = 401; }
        else if (!ask[1].startsWith(root) || !h.getOrDefault("user-agent", "").startsWith("GOGGalaxy")) code = 400;
        else if (ask[1].equals(root)) {
            if (files.isEmpty()) code = 404;
            StringBuilder j = new StringBuilder("[");
            for (Map.Entry<String, Entry> e : files.entrySet())
                j.append(j.length() > 1 ? "," : "").append("{\"bytes\":1,\"name\":\"saves/").append(e.getKey()).append("\",\"hash\":\"")
                        .append(md5(e.getValue().packed)).append("\",\"last_modified\":\"").append(e.getValue().date).append("\"}");
            out = j.append("]").toString().getBytes("UTF-8");
        } else {
            String name = URLDecoder.decode(ask[1].substring((root + "/saves/").length()), "UTF-8");
            Entry e = files.get(name);
            if (ask[0].equals("PUT")) {
                sent++;
                if (!md5(body).equals(h.get("etag")) || !"gzip".equals(h.get("content-encoding"))) code = 400;
                else {
                    e = new Entry();
                    e.packed = body;
                    e.date = h.get("x-object-meta-locallastmodified");
                    files.put(name, e);
                }
            } else if (e == null) code = 404;
            else if (ask[0].equals("DELETE")) { files.remove(name); code = 204; }
            else {
                fetched++;
                out = broken ? Arrays.copyOf(e.packed, e.packed.length - 12) : e.packed;
                more = "Content-Encoding: gzip\r\nX-Object-Meta-LocalLastModified: " + e.date + "\r\n";
            }
        }
        s.getOutputStream().write(("HTTP/1.1 " + code + " X\r\nConnection: close\r\n" + more
                + "Content-Length: " + out.length + "\r\n\r\n").getBytes("UTF-8"));
        s.getOutputStream().write(out);
        s.getOutputStream().flush();
    }
}
