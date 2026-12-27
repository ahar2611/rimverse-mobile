package com.rimdroid;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * RimWorld's folder in GOG's cloud: what GOG Galaxy on a PC keeps the saves in. Lists, fetches, sends and removes a
 * save; which one goes where is {@link com.rimdroid.premium.GogCloudSync}'s business. Blocks: worker thread only.
 *
 * <p>GOG has no public description of it. The calls are the ones that Heroic's gogdl and Lutris make (both GPL-3);
 * this is written from what they send, not from their code. Every save is stored gzipped under "saves/".
 */
public final class GogCloud {
    private static final String TAG = "RimDroid/GOG";
    private static final String DIR = "saves/";
    /** GOG's servers expect Galaxy's own name here. */
    private static final String AGENT =
            "GOGGalaxyCommunicationService/2.0.13.27 (Windows_32bit) dont_sync_marker/true installation_source/gog";
    /** The checksum of an empty file: a save that was emptied, not one to play. */
    private static final String EMPTY = "aadd86936a80ee8a369579c3926f1b3c";

    /** One save as GOG lists it. {@link #hash} changes whenever the save does. */
    public static final class Save {
        public final String name, hash;
        final long at;
        Save(String name, String hash, long at) { this.name = name; this.hash = hash; this.at = at; }
    }

    /** A sign-in for RimWorld's own folder. */
    static final class Pass {
        final String token, user, client;
        Pass(String token, String user, String client) { this.token = token; this.user = user; this.client = client; }
    }

    interface Passes { Pass get(boolean anew) throws IOException; }

    private final String host;
    private final Passes passes;
    private final int idleMs;
    private final long until;
    private final BooleanSupplier over;
    private Pass pass;

    /**
     * @param maxMs after so long it gives up, whatever is under way
     * @param over  asked all the time: once it says yes, the same
     */
    GogCloud(String host, Passes passes, long idleMs, long maxMs, BooleanSupplier over) {
        this.host = host;
        this.passes = passes;
        this.idleMs = (int) idleMs;
        until = System.nanoTime() + maxMs * 1_000_000L;
        this.over = over;
    }

    public static GogCloud open(Context c, long idleMs, long maxMs, BooleanSupplier over) {
        return new GogCloud(GogHosts.cloud(), anew -> pass(c.getApplicationContext(), anew), idleMs, maxMs, over);
    }

    /** The account's number, which is part of every address. */
    public String user() throws IOException {
        if (pass == null) pass = passes.get(false);
        return pass.user;
    }

    /** Every save in the cloud. Anything there that isn't a plain save is left alone. */
    public List<Save> list() throws IOException {
        byte[] body = call("GET", null, null, null, in -> bytes(in));
        return body == null ? new ArrayList<>() : parse(new String(body, StandardCharsets.UTF_8));
    }

    static List<Save> parse(String json) throws IOException {
        List<Save> out = new ArrayList<>();
        JsonArray all;
        try {
            all = json.trim().isEmpty() ? new JsonArray() : JsonParser.parseString(json).getAsJsonArray();
        } catch (RuntimeException e) {
            throw new IOException("GOG's list of saves wasn't readable");
        }
        for (JsonElement e : all) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            String name = text(o, "name"), hash = text(o, "hash").toLowerCase(Locale.ROOT);
            if (!name.startsWith(DIR) || hash.isEmpty() || EMPTY.equals(hash)) continue;
            name = name.substring(DIR.length());
            if (plain(name)) out.add(new Save(name, hash, time(text(o, "last_modified"))));
        }
        return out;
    }

    /** A save's file name and nothing that leads elsewhere: it becomes a file here. */
    static boolean plain(String name) {
        if (!name.endsWith(".rws") || name.length() <= 4 || name.startsWith(".")) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < ' ' || c == '/' || c == '\\') return false;
        }
        return true;
    }

    /** Brings one save, whole or not at all, with the time it was saved. */
    public void get(Save s, File to) throws IOException {
        File part = new File(to.getPath() + ".part");
        try {
            Long at = call("GET", s.name, null, null, new Reader<Long>() {
                @Override public Long read(InputStream in) throws IOException {
                    BufferedInputStream b = new BufferedInputStream(in);
                    b.mark(2);
                    boolean packed = b.read() == 0x1f && b.read() == 0x8b;
                    b.reset();
                    long n = 0;
                    // A gzip that breaks off or was changed on the way doesn't unpack.
                    try (InputStream raw = packed ? new GZIPInputStream(b, 1 << 16) : b; OutputStream out = new FileOutputStream(part)) {
                        byte[] buf = new byte[1 << 16];
                        for (int k; (k = raw.read(buf)) > 0; n += k) { out.write(buf, 0, k); inTime(); }
                    }
                    if (!packed && length >= 0 && n != length || n == 0) throw new IOException("a save arrived incomplete");
                    return time(savedAt);
                }
            });
            if (at == null) throw new IOException("a save left the cloud while it was fetched");
            long when = at > 0 ? at : s.at;
            //noinspection ResultOfMethodCallIgnored
            part.setLastModified(when > 0 ? when : 1000L);   // no date at all: the one here counts as newer, both are kept
            if (!part.renameTo(to)) throw new IOException("cannot write a save");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
        }
    }

    /** Sends one save; {@code temp} is room for its packed copy. Returns what GOG will list as its hash. */
    public String put(File save, File temp) throws IOException {
        if (!plain(save.getName())) throw new IOException("not a save");
        long at = save.lastModified(), size = save.length();
        try {
            MessageDigest md;
            try { md = MessageDigest.getInstance("MD5"); } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
            long n = 0;
            try (InputStream in = new FileInputStream(save); OutputStream out = new GZIPOutputStream(
                    new java.security.DigestOutputStream(new FileOutputStream(temp), md), 1 << 16)) {
                byte[] buf = new byte[1 << 16];
                for (int k; (k = in.read(buf)) > 0; n += k) out.write(buf, 0, k);
            }
            if (n == 0 || n != size || save.lastModified() != at) throw new IOException("the save is being written");
            StringBuilder hash = new StringBuilder();
            for (byte b : md.digest()) hash.append(String.format(Locale.ROOT, "%02x", b));
            Object sent = call("PUT", save.getName(), temp, new String[]{
                    "Etag", hash.toString(),
                    "Content-Encoding", "gzip",
                    "X-Object-Meta-LocalLastModified", stamp(at)}, in -> { bytes(in); return true; });
            if (sent == null) throw new IOException("GOG didn't take a save (HTTP 404)");
            return hash.toString();
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    /** Removes a save from the cloud; one that isn't there is fine. */
    public void delete(String name) throws IOException {
        if (!plain(name)) throw new IOException("not a save");
        call("DELETE", name, null, null, in -> true);
    }

    // --- plumbing ------------------------------------------------------------------------------

    private interface Reader<T> { T read(InputStream in) throws IOException; }

    private String savedAt;   // of the answer being read
    private long length;

    /** One request, once more with a new pass when the old one isn't taken. Null for "not there" (404). */
    private <T> T call(String how, String name, File body, String[] headers, Reader<T> reader) throws IOException {
        for (int tries = 0; ; tries++) {
            inTime();
            if (pass == null) pass = passes.get(tries > 0);
            String at = host + "/v1/" + enc(pass.user) + "/" + enc(pass.client) + (name == null ? "" : "/" + DIR + enc(name));
            HttpURLConnection c = (HttpURLConnection) new URL(at).openConnection();
            try {
                c.setRequestMethod(how);
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(idleMs);
                c.setReadTimeout(idleMs);
                c.setRequestProperty("User-Agent", AGENT);
                c.setRequestProperty("X-Object-Meta-User-Agent", AGENT);
                c.setRequestProperty("Authorization", "Bearer " + pass.token);
                c.setRequestProperty("Accept-Encoding", "gzip");   // said here, Android hands the answer on as it came
                if (name == null) c.setRequestProperty("Accept", "application/json");
                if (headers != null) for (int i = 0; i < headers.length; i += 2) c.setRequestProperty(headers[i], headers[i + 1]);
                if (body != null) {
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/octet-stream");
                    c.setFixedLengthStreamingMode(body.length());
                    try (InputStream in = new FileInputStream(body); OutputStream out = c.getOutputStream()) {
                        byte[] buf = new byte[1 << 16];
                        for (int k; (k = in.read(buf)) > 0; ) { out.write(buf, 0, k); inTime(); }
                    }
                }
                int code = c.getResponseCode();
                if ((code == 401 || code == 403) && tries == 0) { pass = null; continue; }
                if (code == 404) return null;
                if (code / 100 != 2) throw new IOException("GOG's cloud answered HTTP " + code + " to " + how);
                savedAt = c.getHeaderField("X-Object-Meta-LocalLastModified");
                length = c.getContentLengthLong();
                return reader.read(c.getInputStream());
            } finally {
                c.disconnect();
            }
        }
    }

    /** Also asked before anything is changed on the phone. */
    public void inTime() throws IOException {
        if (over.getAsBoolean()) throw new IOException("a game starts");
        if (System.nanoTime() > until) throw new IOException("GOG's cloud took too long");
    }

    static byte[] bytes(InputStream in) throws IOException {
        if (in == null) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 14];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return unpack(out.toByteArray());
    }

    /** GOG packs some answers without saying so: gzip, zlib, or neither. */
    static byte[] unpack(byte[] b) throws IOException {
        boolean gzip = b.length > 2 && b[0] == 0x1f && b[1] == (byte) 0x8b, zlib = b.length > 2 && b[0] == 0x78;
        if (!gzip && !zlib) return b;
        InputStream in = new java.io.ByteArrayInputStream(b);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream raw = gzip ? new GZIPInputStream(in) : new InflaterInputStream(in)) {
            byte[] buf = new byte[1 << 14];
            for (int n; (n = raw.read(buf)) > 0; ) out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /** "2026-12-26T10:00:00.123456+00:00" in milliseconds; 0 when it isn't one. */
    static long time(String s) {
        if (s == null || s.isEmpty()) return 0;
        try {
            return OffsetDateTime.parse(s.trim().replace(' ', 'T')).toInstant().toEpochMilli();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    static String stamp(long ms) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).withZone(ZoneOffset.UTC)
                .format(Instant.ofEpochMilli(ms)) + "+00:00";
    }

    private static String text(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || !e.isJsonPrimitive() ? "" : e.getAsString();
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    // --- the pass ------------------------------------------------------------------------------

    /**
     * RimWorld has its own number and key at GOG, in the description of its newest build, which anybody may read.
     * They are asked for once and kept, and asked for again when GOG stops taking them.
     */
    private static Pass pass(Context c, boolean anew) throws IOException {
        SharedPreferences sp = c.getSharedPreferences("gog_cloud", Context.MODE_PRIVATE);
        String id = sp.getString("client", null), key = sp.getString("key", null);
        boolean kept = id != null && key != null && !anew;
        while (true) {
            if (!kept) {
                String[] found = client();
                id = found[0];
                key = found[1];
                sp.edit().putString("client", id).putString("key", key).apply();
            }
            try {
                return GogAuth.pass(id, key);
            } catch (GogApi.Refused e) {
                if (!kept) throw e;
                kept = false;
            }
        }
    }

    private static String[] client() throws IOException {
        try {
            JsonObject builds = JsonParser.parseString(open(GogHosts.content() + "/products/" + GogGame.RIMWORLD
                    + "/os/windows/builds?generation=2")).getAsJsonObject();
            JsonObject game = JsonParser.parseString(open(
                    text(builds.getAsJsonArray("items").get(0).getAsJsonObject(), "link"))).getAsJsonObject();
            String id = text(game, "clientId"), key = text(game, "clientSecret");
            if (id.isEmpty() || key.isEmpty()) throw new IOException("RimWorld's number at GOG wasn't there");
            return new String[]{id, key};
        } catch (RuntimeException e) {
            Log.w(TAG, "RimWorld's build at GOG: " + e.getClass().getSimpleName());
            throw new IOException("RimWorld's build at GOG wasn't readable");
        }
    }

    private static String open(String url) throws IOException {
        HttpURLConnection c = GogApi.open(url);
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new GogApi.Refused(code, "RimWorld's build");
            return new String(bytes(c.getInputStream()), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }
}
