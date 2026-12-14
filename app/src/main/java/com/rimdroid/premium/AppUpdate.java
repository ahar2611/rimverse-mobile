package com.rimdroid.premium;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.core.content.FileProvider;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.BuildConfig;
import com.rimdroid.LauncherPreferences;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The launcher's own update check: when the app opens (at most every 6 hours) it asks GitHub for
 * the newest Rimverse release. A newer one shows an "Update ready" pill on Home; the update
 * downloads inside the app and Android's installer takes it from there. Colonies, mods and
 * settings stay, since an update keeps the app's data. One state for the whole app, so the pill
 * and the sheet always agree, and a download carries on when the sheet is put away.
 */
final class AppUpdate {
    private static final String TAG = "RimDroid/AppUpdate";
    private static final String LATEST = "https://api.github.com/repos/ahar2611/rimverse-mobile/releases/latest";
    /** Beta updates: the newest few releases, pre-releases included. */
    private static final String RECENT = "https://api.github.com/repos/ahar2611/rimverse-mobile/releases?per_page=15";
    private static final long EVERY = 6L * 60 * 60 * 1000;

    private static final String KEY_ON = "pd_update_check";
    private static final String KEY_BETA = "pd_update_beta";       // also offer pre-releases (off by default)
    private static final String KEY_PRE = "pd_upd_pre";            // the known release is a pre-release
    private static final String KEY_LAST = "pd_upd_last";          // last attempt, ms
    private static final String KEY_OK = "pd_upd_ok";              // last answer from GitHub, ms
    private static final String KEY_TAG = "pd_upd_tag";            // the newer release ...
    private static final String KEY_URL = "pd_upd_url";            // ... its app file
    private static final String KEY_SIZE = "pd_upd_size";
    private static final String KEY_LINES = "pd_upd_lines";        // its notes, '\n'-separated
    private static final String KEY_ALLOW = "pd_upd_allow_asked";  // sent to Android's "install unknown apps"

    static final int IDLE = 0, DOWNLOADING = 1, READY = 2;

    /** A release newer than this app. */
    static final class Release {
        final String tag, url;
        final long size;
        final List<String> lines;
        final boolean beta;
        Release(String tag, String url, long size, List<String> lines, boolean beta) {
            this.tag = tag; this.url = url; this.size = size; this.lines = lines; this.beta = beta;
        }
        /** "0.3.5", as players see it. */
        String version() { return tag.replaceFirst("^[vV]", "").replace("-mobile", ""); }
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static int state = IDLE;
    private static long done, total;
    private static Runnable listener, settingsRow;
    private static boolean checking;
    private static volatile boolean again;   // the beta switch moved while a check was out: look once more after it

    private AppUpdate() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** A Developer-mode switch: outside Developer mode updates are always checked. */
    static boolean switchedOn() { return !SettingsPage.devMode() || prefs().getBoolean(KEY_ON, true); }

    static void setSwitchedOn(boolean on) { prefs().edit().putBoolean(KEY_ON, on).apply(); changed(); }

    static boolean beta() { return prefs().getBoolean(KEY_BETA, false); }

    /** Beta on: look again right away. Off: a beta that was waiting is dropped. */
    static void setBeta(Context c, boolean on) {
        prefs().edit().putBoolean(KEY_BETA, on).remove(KEY_LAST).apply();
        if (checking) again = true;
        Release r = known();
        if (!on && r != null && r.beta && state != DOWNLOADING) {
            forget();
            deleteDownloads(c.getApplicationContext());
        }
        changed();
        checkIfDue(c);
    }

    /** Called on the UI thread whenever anything here changes (the pill, the sheet). */
    static void listen(Runnable r) { listener = r; }

    /** The Settings page's Version row; one at a time, replaced each time the page is built. */
    static void watchFromSettings(Runnable r) { settingsRow = r; }

    static int state() { return state; }
    static long done() { return done; }
    static long total() { return total; }

    /** True once GitHub has answered and nothing newer was out. */
    /** Checked against GitHub in the last day and nothing newer: offline for longer, it says no more than the number. */
    static boolean upToDate() {
        long ok = prefs().getLong(KEY_OK, 0);
        long age = System.currentTimeMillis() - ok;
        return known() == null && ok > 0 && age >= 0 && age < 24L * 60 * 60 * 1000;
    }

    /** The newer release we know of, or null. Clears itself (and the downloaded file) after the update. */
    static Release known() {
        SharedPreferences p = prefs();
        String tag = p.getString(KEY_TAG, null);
        if (tag == null) return null;
        if (!newer(tag, BuildConfig.VERSION_NAME)) {
            forget();
            return null;
        }
        String lines = p.getString(KEY_LINES, "");
        List<String> out = new ArrayList<>();
        if (!lines.isEmpty()) Collections.addAll(out, lines.split("\n"));
        return new Release(tag, p.getString(KEY_URL, null), p.getLong(KEY_SIZE, 0), out, p.getBoolean(KEY_PRE, false));
    }

    private static void forget() {
        prefs().edit().remove(KEY_TAG).remove(KEY_URL).remove(KEY_SIZE).remove(KEY_LINES).remove(KEY_PRE).remove(KEY_ALLOW).apply();
        if (state != DOWNLOADING) state = IDLE;
    }

    /** At app start: drops an old download and, if 6 hours have passed, asks GitHub again. */
    static void checkIfDue(Context c) {
        Context app = c.getApplicationContext();
        if (known() == null) deleteDownloads(app);
        else if (state == IDLE && file(app, known()).isFile()) state = READY;
        File test = testRelease(app);
        long now = System.currentTimeMillis();
        if (!switchedOn() || checking) return;
        if (test == null && now - prefs().getLong(KEY_LAST, 0) < EVERY) return;
        checking = true;
        prefs().edit().putLong(KEY_LAST, now).apply();   // counts even when offline
        new Thread(() -> {
            try {
                JsonObject r = fetch(test);
                if (r != null) take(app, r);
            } catch (Exception e) {
                Log.i(TAG, "no answer: " + e.getClass().getSimpleName());
            } finally {
                checking = false;
                if (again) {
                    again = false;
                    UI.post(() -> checkIfDue(app));
                }
            }
        }, "rd-update-check").start();
    }

    private static JsonObject fetch(File test) throws Exception {
        if (test != null) {
            try (InputStream in = new java.io.FileInputStream(test)) {
                return JsonParser.parseString(read(in)).getAsJsonObject();
            }
        }
        boolean beta = beta();
        HttpURLConnection h = (HttpURLConnection) new URL(beta ? RECENT : LATEST).openConnection();
        h.setConnectTimeout(10_000);
        h.setReadTimeout(15_000);
        h.setRequestProperty("Accept", "application/vnd.github+json");
        h.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
        try {
            int status = h.getResponseCode();
            if (status == 404) { prefs().edit().putLong(KEY_OK, System.currentTimeMillis()).apply(); return null; }
            if (status != 200) throw new java.io.IOException("HTTP " + status);
            JsonElement root;
            try (InputStream in = h.getInputStream()) { root = JsonParser.parseString(read(in)); }
            if (!beta) return root.getAsJsonObject();
            // Beta: the newest version among releases and pre-releases (never a draft).
            JsonObject best = null;
            for (JsonElement el : root.getAsJsonArray()) {
                JsonObject r = el.getAsJsonObject();
                if (r.has("draft") && r.get("draft").getAsBoolean()) continue;
                String tag = str(r, "tag_name");
                if (tag == null) continue;
                if (best == null || newer(tag, str(best, "tag_name"))) best = r;
            }
            if (best == null) prefs().edit().putLong(KEY_OK, System.currentTimeMillis()).apply();
            return best;
        } finally {
            h.disconnect();
        }
    }

    /** Keeps the release when it is newer and carries an app file. */
    private static void take(Context app, JsonObject r) {
        prefs().edit().putLong(KEY_OK, System.currentTimeMillis()).apply();
        String tag = str(r, "tag_name");
        boolean pre = r.has("prerelease") && r.get("prerelease").getAsBoolean();
        boolean skip = (r.has("draft") && r.get("draft").getAsBoolean()) || (pre && !beta());
        if (tag == null || skip || !newer(tag, BuildConfig.VERSION_NAME)) { UI.post(AppUpdate::changed); return; }
        String url = null;
        long size = 0;
        JsonArray assets = r.has("assets") && r.get("assets").isJsonArray() ? r.getAsJsonArray("assets") : new JsonArray();
        for (JsonElement el : assets) {
            JsonObject a = el.getAsJsonObject();
            String name = str(a, "name");
            if (name == null || !name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) continue;
            boolean debug = name.toLowerCase(java.util.Locale.ROOT).contains("debug");
            if (url != null && debug) continue;   // the release build wins over a debug one
            url = str(a, "browser_download_url");
            size = a.has("size") ? a.get("size").getAsLong() : 0;
            if (!debug) break;
        }
        if (url == null) { Log.i(TAG, tag + " has no app file"); return; }
        String old = prefs().getString(KEY_TAG, null);
        if (old != null && !old.equals(tag)) deleteDownloads(app);
        prefs().edit().putString(KEY_TAG, tag).putString(KEY_URL, url).putLong(KEY_SIZE, size).putBoolean(KEY_PRE, pre)
                .putString(KEY_LINES, String.join("\n", WhatsNew.lines(str(r, "body")))).apply();
        Log.i(TAG, "update ready: " + tag);
        UI.post(AppUpdate::changed);
    }

    /** Downloads the release into the app's cache; progress reaches the listener. */
    static void download(Context c, Runnable failed) {
        Release r = known();
        if (r == null || r.url == null || state == DOWNLOADING) return;
        Context app = c.getApplicationContext();
        File dest = file(app, r);
        if (dest.isFile()) { state = READY; changed(); return; }
        state = DOWNLOADING;
        done = 0;
        total = r.size;
        changed();
        new Thread(() -> {
            File part = new File(dest.getPath() + ".part");
            boolean ok = false;
            try {
                dest.getParentFile().mkdirs();
                URLConnection u = new URL(r.url).openConnection();
                u.setConnectTimeout(15_000);
                u.setReadTimeout(30_000);   // a stall, not the whole download
                u.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
                long len = u.getContentLengthLong();
                if (len > 0) total = len;
                long lastPost = 0;
                try (InputStream in = u.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        long now = android.os.SystemClock.uptimeMillis();
                        if (now - lastPost > 120) { lastPost = now; UI.post(AppUpdate::changed); }
                    }
                }
                ok = (total <= 0 || done == total) && part.renameTo(dest);
            } catch (Exception e) {
                Log.w(TAG, "download stopped: " + e.getClass().getSimpleName());
            }
            if (!ok) part.delete();
            boolean fine = ok;
            UI.post(() -> {
                state = fine ? READY : IDLE;
                changed();
                if (!fine && failed != null) failed.run();
            });
        }, "rd-update-download").start();
    }

    /**
     * Hands the file to Android's installer. The first time, Android wants Rimverse allowed to
     * install updates: its own switch opens, and {@link #resumeInstall} carries on on return.
     */
    static boolean install(Activity a) {
        Release r = known();
        if (r == null) return false;
        File f = file(a, r);
        if (!f.isFile()) { state = IDLE; changed(); return false; }
        if (!a.getPackageManager().canRequestPackageInstalls()) {
            prefs().edit().putBoolean(KEY_ALLOW, true).apply();
            try {
                a.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + a.getPackageName())));
                return true;
            } catch (Exception e) {
                Log.w(TAG, "no install-permission screen: " + e);
            }
        }
        prefs().edit().remove(KEY_ALLOW).apply();
        Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".fileprovider", f);
        Intent i = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            a.startActivity(i);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "no installer: " + e);
            return false;
        }
    }

    /** Back from Android's "install unknown apps" switch: install, if it was turned on. */
    static void resumeInstall(Activity a) {
        if (!prefs().getBoolean(KEY_ALLOW, false)) return;
        if (!a.getPackageManager().canRequestPackageInstalls()) { prefs().edit().remove(KEY_ALLOW).apply(); return; }
        if (state == READY) install(a);
    }

    private static File dir(Context c) { return new File(c.getCacheDir(), "updates"); }

    private static File file(Context c, Release r) {
        return new File(dir(c), "rimverse-" + r.tag.replaceAll("[^\\w.\\-]", "_") + ".apk");
    }

    private static void deleteDownloads(Context c) {
        File[] old = dir(c).listFiles();
        if (old != null) for (File f : old) f.delete();
    }

    /** Debuggable builds only: files/update-test.json stands in for GitHub's answer (emulator tests). */
    private static File testRelease(Context c) {
        if ((c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) return null;
        File f = new File(c.getFilesDir(), "update-test.json");
        return f.isFile() ? f : null;
    }

    private static void changed() {
        Runnable l = listener, s = settingsRow;
        if (l != null) l.run();
        if (s != null) s.run();
    }

    /**
     * True if release tag {@code tag} is strictly newer than {@code installed} ("0.3.10" > "0.3.4").
     * Pre-releases sort before their release and by their own numbers: 0.4.0-test.1 < 0.4.0-test.2 < 0.4.0.
     */
    static boolean newer(String tag, String installed) {
        String[] pa = core(tag), pb = core(installed);
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int x = i < pa.length ? num(pa[i]) : 0, y = i < pb.length ? num(pb[i]) : 0;
            if (x != y) return x > y;
        }
        String qa = pre(tag), qb = pre(installed);
        if (qa.isEmpty() || qb.isEmpty()) return qa.isEmpty() && !qb.isEmpty();
        String[] ia = qa.split("\\."), ib = qb.split("\\.");
        for (int i = 0; i < Math.min(ia.length, ib.length); i++) {
            boolean da = ia[i].matches("\\d+"), db = ib[i].matches("\\d+");
            int c = da && db ? Long.compare(Long.parseLong(ia[i]), Long.parseLong(ib[i]))
                    : da != db ? (da ? -1 : 1) : ia[i].compareTo(ib[i]);
            if (c != 0) return c > 0;
        }
        return ia.length > ib.length;
    }

    private static String[] core(String v) {
        v = v.trim().replaceFirst("^[vV]", "");
        int cut = v.indexOf('-');
        if (cut >= 0) v = v.substring(0, cut);
        return v.split("[.+ ]");
    }

    /** The pre-release part after '-' ("test.1"), without build data after '+'; "" for a release. */
    private static String pre(String v) {
        int cut = v.indexOf('-');
        if (cut < 0) return "";
        String p = v.substring(cut + 1);
        int plus = p.indexOf('+');
        return (plus >= 0 ? p.substring(0, plus) : p).trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static int num(String s) {
        try { return Integer.parseInt(s.replaceAll("\\D.*$", "")); } catch (Exception e) { return 0; }
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private static String read(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > 2_000_000) break;
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
