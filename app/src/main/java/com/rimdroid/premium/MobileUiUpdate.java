package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.BuildConfig;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Mobile UI mod updates without a new launcher (Lanney, Dec 21: "Yes, build it").
 *
 * Each phone-checked mod tag (mod-X.Y.Z) is published by the "Mobile UI channel" workflow: the
 * mod's zip on this repository's mobile-ui-channel branch, and downloads/mobile-ui.json on master
 * saying which version is current, where the zip is, its sha256, and the oldest launcher
 * (versionCode) it runs on. At most every 2 hours, when the app opens, the launcher reads that
 * file, and {@link ReportJob} does it later for a phone that was offline then; a version newer than
 * the one inside the APK is downloaded, checked against its sha256, unpacked and kept in the app's
 * files. {@link BundledMobileUiMod} then puts the newer of the two into the game before each start.
 *
 * The channel decides: when it names another version (a newer one, or an older one after a bad
 * tag was pulled) the download that no longer matches is dropped, and with "version": null every
 * phone goes back to the APK's own copy. A downloaded copy that twice fails to start (the game's
 * process never hears the mod's INIT) is dropped too and not downloaded again by this launcher; a
 * start that ended before the game itself was running is no try. Builds whose APK
 * carries a branch rather than a tag (debuggable test builds following main) never use the channel.
 */
public final class MobileUiUpdate {
    private static final String TAG = "RimDroid/MobileUI";
    static final String MANIFEST =
            "https://raw.githubusercontent.com/ahar2611/rimverse-mobile/master/downloads/mobile-ui.json";
    /** Only zips from this repository are taken. */
    static final String URL_PREFIX = "https://raw.githubusercontent.com/ahar2611/rimverse-mobile/";
    private static final long CHECK_MS = 2L * 60 * 60 * 1000;
    private static final long MAX_ZIP = 64L * 1024 * 1024;
    /** Starts with a downloaded copy that may end without the mod's INIT before it is dropped. */
    static final int MAX_TRIES = 2;
    private static final String PREFS = "rd_mobileui", KEY_CHECKED = "checkedAt", KEY_BAD = "bad", KEY_BAD_IN = "badIn";
    private static final Pattern TAG_STAMP = Pattern.compile("^mod-([0-9]+(?:\\.[0-9]+){1,3})(?:@.*)?$");

    /** Held while the downloaded copy is swapped, or copied into a game. */
    static final Object LOCK = new Object();

    /** One look at the channel at a time. */
    private static final Object CHECK = new Object();
    private static volatile boolean markedThisProcess;

    private MobileUiUpdate() {}

    // ---- Decisions (plain Java, see MobileUiUpdateTest) ----

    /** "0.4.7" from a bundle stamp "mod-0.4.7@1a2b3c" or a tag "mod-0.4.7"; null for "main@…" and the like. */
    static String tagVersion(String stamp) {
        if (stamp == null) return null;
        Matcher m = TAG_STAMP.matcher(stamp.trim());
        return m.matches() ? m.group(1) : null;
    }

    /** True when the channel's version may replace the APK's on this launcher. */
    static boolean wanted(String channelVersion, int minLauncher, String apkStamp, int launcherCode, Set<String> bad) {
        String apk = tagVersion(apkStamp);
        if (apk == null || channelVersion == null || !channelVersion.matches("[0-9]+(\\.[0-9]+){1,3}")) return false;
        if (minLauncher > launcherCode || bad.contains(channelVersion)) return false;
        return HarmonyUpdate.compare(channelVersion, apk) > 0;
    }

    /** True when a downloaded copy of {@code dlVersion} is the one to put into the game. */
    static boolean useDownload(String dlVersion, String apkStamp, Set<String> bad) {
        String apk = tagVersion(apkStamp);
        return apk != null && dlVersion != null && !bad.contains(dlVersion) && HarmonyUpdate.compare(dlVersion, apk) > 0;
    }

    // ---- The downloaded copy ----

    private static File root(Context c) { return new File(c.getFilesDir(), "mobileui"); }
    private static File cur(Context c) { return new File(root(c), "cur"); }

    /** The downloaded mod folder, or null when there is none. */
    static File folder(Context c) {
        File f = new File(cur(c), "RimWorldMobileUI");
        return new File(f, "About/About.xml").isFile() && new File(cur(c), "stamp.txt").isFile() ? f : null;
    }

    /** The downloaded copy's stamp ("mod-0.4.8@1a2b3c4d5e6f"), or null. */
    static String stamp(Context c) {
        return folder(c) == null ? null : emptyToNull(read(new File(cur(c), "stamp.txt")));
    }

    /**
     * Which copy goes into the game: the download's stamp and folder, or the APK's stamp and null
     * (its assets). Null when this APK carries no mod. Writes what was picked, for {@link #markStarted}.
     */
    static String[] pick(Context c, String apkStamp) {
        if (apkStamp == null) return null;
        String dl = stamp(c);
        String pickStamp = apkStamp;
        File pickFolder = null;
        if (dl != null && useDownload(tagVersion(dl), apkStamp, bad(c))) {
            pickStamp = dl;
            pickFolder = folder(c);
        }
        write(new File(root(c), "running.txt"), pickStamp);
        return new String[] { pickStamp, pickFolder == null ? null : pickFolder.getPath() };
    }

    /**
     * Play, before the game starts: one more try for a downloaded copy that hasn't started yet; one
     * that already had {@link #MAX_TRIES} without the mod's INIT is dropped, and this launcher doesn't
     * take it again. {@code log}: the game's own log, which says whether the last try got to the mods.
     */
    static void beforeStart(Context context, File log) {
        try {
            Context c = context.getApplicationContext();
            synchronized (LOCK) {
                String dl = stamp(c);
                if (dl == null || new File(cur(c), "good").isFile()) return;
                if (!useDownload(tagVersion(dl), BundledMobileUiMod.bundledVersion(c), bad(c))) return;
                File tries = new File(cur(c), "tries.txt");
                if (!gameRan(tries, log)) takeBack(tries);
                int n = 0;
                try { n = Integer.parseInt(read(tries)); } catch (NumberFormatException ignored) {}
                if (n >= MAX_TRIES) {
                    String v = tagVersion(dl);
                    Set<String> bad = bad(c);
                    bad.add(v);
                    prefs(c).edit().putStringSet(KEY_BAD, bad).putInt(KEY_BAD_IN, BuildConfig.VERSION_CODE).apply();
                    HarmonyUpdate.deleteTree(cur(c));
                    Log.w(TAG, "Mobile UI " + v + " (downloaded) didn't start " + n + " times: back to the APK's copy");
                    return;
                }
                write(tries, Integer.toString(n + 1));
            }
        } catch (Throwable t) {
            Log.w(TAG, "Mobile UI start count skipped", t);
        }
    }

    /** The game's first own line, "… INFO [Verse] RimWorld 1.7.5028 rev893". The engine's lines and its log's head come before it. */
    private static final String GAME_LINE = "[Verse] RimWorld 1.";

    /**
     * False when the start counted last ended before the game's first own line: no mod was loaded, so
     * it says nothing about ours (Dec 28: nine starts in a row that ended with the sound).
     */
    static boolean gameRan(File tries, File log) {
        if (!tries.isFile() || !log.isFile()) return true;
        if (log.lastModified() < tries.lastModified()) return false;   // still the log of a game before
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(log), StandardCharsets.UTF_8))) {
            String line;
            for (int i = 0; i < 20_000 && (line = in.readLine()) != null; i++) if (line.contains(GAME_LINE)) return true;
            return false;
        } catch (java.io.IOException e) {
            return true;
        }
    }

    /** The downloaded copy didn't get into the game folder (no room): that start says nothing about it. */
    static void notCopied(Context context) {
        synchronized (LOCK) { takeBack(new File(cur(context.getApplicationContext()), "tries.txt")); }
    }

    /** One try fewer in {@code tries}. */
    static void takeBack(File tries) {
        try {
            int n = Integer.parseInt(read(tries));
            if (n > 0) write(tries, Integer.toString(n - 1));
        } catch (NumberFormatException ignored) {}   // none counted
    }

    /** The game's process, once the mod's INIT is seen: the copy that started works. Cheap after the first call. */
    public static void markStarted(Context context) {
        if (markedThisProcess) return;
        markedThisProcess = true;
        try {
            Context c = context.getApplicationContext();
            String running = emptyToNull(read(new File(root(c), "running.txt")));
            String dl = stamp(c);
            if (running != null && running.equals(dl)) write(new File(cur(c), "good"), running);
        } catch (Throwable e) { Log.w(TAG, "marking the mod's version as good: " + e.getClass().getSimpleName()); }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The versions that didn't start with this launcher. A new one may cure what stopped them. */
    private static Set<String> bad(Context c) {
        SharedPreferences p = prefs(c);
        return p.getInt(KEY_BAD_IN, 0) == BuildConfig.VERSION_CODE
                ? new HashSet<>(p.getStringSet(KEY_BAD, new HashSet<>())) : new HashSet<>();
    }

    // ---- The check ----

    /** At most every 2 hours, off the main thread. Without a connection {@link ReportJob} does it later. */
    static void checkInBackground(Context context) {
        Context app = context.getApplicationContext();
        if (!due(app)) return;
        new Thread(() -> { if (!checkNow(app)) ReportJob.schedule(app); }, "rd-mobileui-check").start();
    }

    /** Not looked at in the last 2 hours. */
    static boolean due(Context app) {
        if (TestApp.ON) return false;   // it runs what was put in
        if (tagVersion(BundledMobileUiMod.bundledVersion(app)) == null) return false;   // no mod, or a test build that follows a branch
        long now = System.currentTimeMillis();
        long at = prefs(app).getLong(KEY_CHECKED, 0);
        return at <= 0 || now < at || now - at >= CHECK_MS;
    }

    /** Looks at the channel if that is due, on this thread. False when it couldn't be reached. */
    static boolean checkNow(Context app) {
        synchronized (CHECK) {
            if (!due(app)) return true;
            try {
                check(app, BundledMobileUiMod.bundledVersion(app));
                prefs(app).edit().putLong(KEY_CHECKED, System.currentTimeMillis()).apply();
                return true;
            } catch (Throwable t) {
                Log.i(TAG, "Mobile UI channel not checked: " + t);
                return false;
            }
        }
    }

    private static void check(Context c, String apkStamp) throws Exception {
        JsonObject m = JsonParser.parseString(new String(get(MANIFEST, 64 * 1024), StandardCharsets.UTF_8)).getAsJsonObject();
        String version = str(m, "version");
        int minLauncher = m.has("minLauncher") && !m.get("minLauncher").isJsonNull() ? m.get("minLauncher").getAsInt() : 0;
        String have = tagVersion(stamp(c));
        if (!wanted(version, minLauncher, apkStamp, BuildConfig.VERSION_CODE, bad(c))) {
            // Pulled, the APK caught up, or not for this launcher: a download only takes room (and
            // must not stay in use when the channel pulled it).
            if (have != null) drop(c, have);
            return;
        }
        if (version.equals(have)) return;
        String url = str(m, "url"), want = str(m, "sha256"), commit = str(m, "commit");
        if (url == null || !url.startsWith(URL_PREFIX) || want == null || !want.toLowerCase(Locale.ROOT).matches("[0-9a-f]{64}")) {
            Log.w(TAG, "Mobile UI " + version + ": channel entry incomplete, skipped");
            return;
        }
        byte[] zip = get(url, MAX_ZIP);
        String got = hex(MessageDigest.getInstance("SHA-256").digest(zip));
        if (!want.toLowerCase(Locale.ROOT).equals(got)) { Log.w(TAG, "Mobile UI " + version + ": checksum differs, not used"); return; }

        File fresh = new File(root(c), "new");
        HarmonyUpdate.deleteTree(fresh);
        unzip(zip, fresh);
        File mod = new File(fresh, "RimWorldMobileUI");
        String about = read(new File(mod, "About/About.xml"));
        Matcher v = Pattern.compile("<modVersion>\\s*([^<]+?)\\s*</modVersion>").matcher(about);
        if (!about.toLowerCase(Locale.ROOT).contains("<packageid>" + BundledMobileUiMod.PACKAGE_ID + "</packageid>")
                || !v.find() || !version.equals(v.group(1))
                || !new File(mod, "Assemblies/RimWorldMobileUI.dll").isFile()) {
            HarmonyUpdate.deleteTree(fresh);
            Log.w(TAG, "Mobile UI " + version + ": not the mod we expect, not used");
            return;
        }
        String stamp = "mod-" + version + (commit != null && commit.matches("[0-9a-f]{7,40}") ? "@" + commit : "");
        write(new File(fresh, "stamp.txt"), stamp);
        synchronized (LOCK) {
            File cur = cur(c);
            HarmonyUpdate.deleteTree(cur);
            if (!fresh.renameTo(cur)) { HarmonyUpdate.deleteTree(fresh); throw new java.io.IOException("Cannot keep Mobile UI " + version); }
        }
        Log.i(TAG, "Mobile UI " + version + " downloaded; it goes in at the next start");
    }

    private static void drop(Context c, String version) {
        synchronized (LOCK) { HarmonyUpdate.deleteTree(cur(c)); }
        Log.i(TAG, "Mobile UI " + version + " (downloaded) no longer on the channel: the APK's copy is used");
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        if (e == null || e.isJsonNull()) return null;
        String s = e.getAsString().trim();
        return s.isEmpty() ? null : s;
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
            h.setUseCaches(false);
            h.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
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

    private static String read(File f) {
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static void write(File f, String s) {
        try {
            File parent = f.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            try (OutputStream o = new FileOutputStream(f)) { o.write(s.getBytes(StandardCharsets.UTF_8)); }
        } catch (Exception e) {
            Log.w(TAG, "cannot write " + f, e);
        }
    }

    private static String emptyToNull(String s) { return s == null || s.isEmpty() ? null : s; }
}
