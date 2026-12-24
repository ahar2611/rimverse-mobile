package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.BuildConfig;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Keeps our Harmony at Harmony's latest release (Lanney, Dec 13): at most every 6 hours, when the
 * app opens, it asks Harmony's own GitHub releases (pardeike/HarmonyRimWorld, MIT) for the latest
 * one, and a newer one than we have (out for at least 3 days) is downloaded, checked against its published sha256, unpacked
 * and kept in the app's files. {@link BundledMobileUiMod} puts the newest copy we have (this one
 * or the one inside the APK) into the game before each start. Offline, nothing changes.
 */
final class HarmonyUpdate {
    private static final String TAG = "RimDroid/Harmony";
    private static final String LATEST = "https://api.github.com/repos/pardeike/HarmonyRimWorld/releases/latest";
    private static final long CHECK_MS = 6L * 60 * 60 * 1000;
    private static final long SETTLE_MS = 3L * 24 * 60 * 60 * 1000;
    private static final long MAX_ZIP = 20L * 1024 * 1024;
    private static final String PREFS = "rd_harmony", KEY_CHECKED = "checkedAt";

    /** Held while the downloaded copy is swapped, or read for a start. */
    static final Object LOCK = new Object();

    private static volatile boolean checking;

    private HarmonyUpdate() {}

    private static File root(Context c) { return new File(c.getFilesDir(), "harmony"); }

    /** The downloaded HarmonyMod folder, or null when there is none (yet). */
    static File folder(Context c) {
        File f = new File(root(c), "cur/HarmonyMod");
        return new File(f, "About/About.xml").isFile() ? f : null;
    }

    /** The downloaded copy's version ("3.0.4.0"), or null. */
    static String version(Context c) {
        if (folder(c) == null) return null;
        try {
            String v = new String(Files.readAllBytes(new File(root(c), "cur/version.txt").toPath()), StandardCharsets.UTF_8).trim();
            return v.isEmpty() ? null : v;
        } catch (Exception e) {
            return null;
        }
    }

    /** Numeric compare of dotted versions ("3.0.10.0" > "3.0.4.0"); a missing part counts as 0. */
    static int compare(String a, String b) {
        String[] x = a == null ? new String[0] : a.replaceAll("[^0-9.]", "").split("\\.");
        String[] y = b == null ? new String[0] : b.replaceAll("[^0-9.]", "").split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            long p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return p < q ? -1 : 1;
        }
        return 0;
    }

    /** The stamp in our Harmony folder: this and the version. */
    static final String STAMP_START = "harmony@";

    /** Whether the Harmony with this stamp is newer than {@code best}, the newest there is to put in (null: none). */
    static boolean newerStamp(String stamp, String best) {
        return stamp != null && stamp.startsWith(STAMP_START) && compare(stamp.substring(STAMP_START.length()), best) > 0;
    }

    private static long num(String s) {
        try { return s.isEmpty() ? 0 : Long.parseLong(s); } catch (NumberFormatException e) { return 0; }
    }

    /** At most every 6 hours, off the main thread. {@code have}: the version the APK carries. */
    static void checkInBackground(Context context, String have) {
        if (TestApp.ON) return;   // it runs what was put in
        Context app = context.getApplicationContext();
        SharedPreferences p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long at = p.getLong(KEY_CHECKED, 0);
        if (checking || (at > 0 && now >= at && now - at < CHECK_MS)) return;
        checking = true;
        new Thread(() -> {
            try {
                check(app, have);
                p.edit().putLong(KEY_CHECKED, System.currentTimeMillis()).apply();
            } catch (Throwable t) {
                Log.i(TAG, "Harmony not checked: " + t);
            } finally {
                checking = false;
            }
        }, "rd-harmony-check").start();
    }

    private static void check(Context c, String bundled) throws Exception {
        JsonObject rel = JsonParser.parseString(new String(get(LATEST, 1024 * 1024), StandardCharsets.UTF_8)).getAsJsonObject();
        if (rel.has("prerelease") && rel.get("prerelease").getAsBoolean()) return;
        String tag = rel.get("tag_name").getAsString().trim();
        String latest = tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
        if (!latest.matches("[0-9]+(\\.[0-9]+){1,4}")) return;
        // A release must be out for SETTLE_MS first: a broken one is usually pulled or fixed by then.
        if (rel.has("published_at") && !rel.get("published_at").isJsonNull()) {
            long age = System.currentTimeMillis() - java.time.Instant.parse(rel.get("published_at").getAsString()).toEpochMilli();
            if (age < SETTLE_MS) { Log.i(TAG, "Harmony " + latest + " is newer than 3 days, waiting"); return; }
        }
        String mine = version(c);
        String best = mine != null && compare(mine, bundled) > 0 ? mine : bundled;
        if (best != null && compare(latest, best) <= 0) {
            // The APK caught up: a downloaded copy that is no newer only takes room.
            if (mine != null && compare(mine, bundled) <= 0) synchronized (LOCK) { deleteTree(new File(root(c), "cur")); }
            return;
        }
        String zipUrl = null, shaUrl = null;
        JsonArray assets = rel.getAsJsonArray("assets");
        for (JsonElement e : assets) {
            JsonObject a = e.getAsJsonObject();
            String name = a.get("name").getAsString();
            String url = a.get("browser_download_url").getAsString();
            if (!url.startsWith("https://github.com/pardeike/HarmonyRimWorld/")) continue;
            if ("HarmonyMod.zip".equals(name)) zipUrl = url;
            else if ("HarmonyMod.zip.sha256".equals(name)) shaUrl = url;
        }
        if (zipUrl == null || shaUrl == null) { Log.i(TAG, "Harmony " + latest + ": no zip or no checksum, skipped"); return; }
        String want = new String(get(shaUrl, 4096), StandardCharsets.UTF_8).trim().split("\\s+")[0].toLowerCase(Locale.ROOT);
        if (!want.matches("[0-9a-f]{64}")) return;
        byte[] zip = get(zipUrl, MAX_ZIP);
        String got = hex(MessageDigest.getInstance("SHA-256").digest(zip));
        if (!want.equals(got)) { Log.w(TAG, "Harmony " + latest + ": checksum differs, not used"); return; }

        File base = root(c);
        File fresh = new File(base, "new");
        deleteTree(fresh);
        unzip(zip, fresh);
        File mod = new File(fresh, "HarmonyMod");
        String about = new String(Files.readAllBytes(new File(mod, "About/About.xml").toPath()), StandardCharsets.UTF_8);
        if (!about.toLowerCase(Locale.ROOT).contains("<packageid>brrainz.harmony</packageid>")
                || !new File(mod, "1.7/Assemblies/0Harmony.dll").isFile()) {
            deleteTree(fresh);
            Log.w(TAG, "Harmony " + latest + ": not the mod we expect, not used");
            return;
        }
        try (OutputStream o = new FileOutputStream(new File(fresh, "version.txt"))) {
            o.write(latest.getBytes(StandardCharsets.UTF_8));
        }
        synchronized (LOCK) {
            File cur = new File(base, "cur");
            deleteTree(cur);
            if (!fresh.renameTo(cur)) { deleteTree(fresh); throw new java.io.IOException("Cannot keep Harmony " + latest); }
        }
        Log.i(TAG, "Harmony " + latest + " downloaded; it goes in at the next start");
    }

    private static void unzip(byte[] zip, File out) throws Exception {
        String root = out.getCanonicalPath() + File.separator;
        try (ZipInputStream z = new ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            ZipEntry e;
            byte[] buf = new byte[16 * 1024];
            while ((e = z.getNextEntry()) != null) {
                File f = new File(out, e.getName());
                if (!f.getCanonicalPath().startsWith(root)) throw new java.io.IOException("Bad path in zip: " + e.getName());
                if (e.isDirectory()) { if (!f.isDirectory() && !f.mkdirs()) throw new java.io.IOException("Cannot create " + f); continue; }
                File parent = f.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new java.io.IOException("Cannot create " + parent);
                try (OutputStream o = new FileOutputStream(f)) {
                    int n;
                    while ((n = z.read(buf)) > 0) o.write(buf, 0, n);
                }
            }
        }
    }

    private static byte[] get(String url, long max) throws java.io.IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setConnectTimeout(10_000);
            h.setReadTimeout(30_000);
            h.setInstanceFollowRedirects(true);
            h.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
            h.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream");
            int code = h.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > max) throw new java.io.IOException("Too large");
                }
                return bo.toByteArray();
            }
        } finally {
            h.disconnect();
        }
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x));
        return s.toString();
    }

    static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
