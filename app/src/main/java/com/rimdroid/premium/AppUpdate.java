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
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The launcher's own update check: when the app opens (at most every 2 hours) it asks GitHub for
 * the newest Rimverse release. A newer one shows an "Update ready" pill on Home; the update
 * downloads inside the app and {@link AppInstall} puts it in. A few times a day the same happens
 * by itself on Wi-Fi ({@link UpdateJob}), so the new version is there already. Colonies, mods and
 * settings stay, since an update keeps the app's data. One state for the whole app, so the pill
 * and the sheet always agree, and a download carries on when the sheet is put away.
 */
final class AppUpdate {
    private static final String TAG = "RimDroid/AppUpdate";
    private static final String LATEST = "https://api.github.com/repos/ahar2611/rimverse-mobile/releases/latest";
    /** Beta updates: the newest few releases, pre-releases included. */
    private static final String RECENT = "https://api.github.com/repos/ahar2611/rimverse-mobile/releases?per_page=15";
    private static final long EVERY = 2L * 60 * 60 * 1000;   // Lanney, Dec 19: 2 h, not 6

    private static final String KEY_ON = "pd_update_check";
    private static final String KEY_BETA = "pd_update_beta";       // also offer pre-releases (see beta())
    private static final String KEY_PRE = "pd_upd_pre";            // the known release is a pre-release
    private static final String KEY_LAST = "pd_upd_last";          // last attempt, ms
    private static final String KEY_OK = "pd_upd_ok";              // last answer from GitHub, ms
    private static final String KEY_TAG = "pd_upd_tag";            // the newer release ...
    private static final String KEY_URL = "pd_upd_url";            // ... its app file
    private static final String KEY_SIZE = "pd_upd_size";
    private static final String KEY_LINES = "pd_upd_lines";        // its notes, '\n'-separated
    private static final String KEY_ALLOW = "pd_upd_allow_asked";  // sent to Android's "install unknown apps"
    private static final String KEY_SHA = "pd_upd_sha";            // the app file's SHA-256, as GitHub names it
    private static final String KEY_AUTO = "pd_update_auto";       // Settings > Downloads: by itself, on Wi-Fi (on)
    private static final String KEY_TOLD = "pd_upd_told";          // the release the notification was about
    private static final String KEY_TRIES = "pd_upd_tries";        // how often its download was started by itself
    private static final String KEY_GOING = "pd_upd_going";        // the release that is being installed
    private static final int TRIES = 12;

    static final int IDLE = 0, DOWNLOADING = 1, READY = 2, INSTALLING = 3;

    /** A release newer than this app. */
    static final class Release {
        final String tag, url, sha;
        final long size;
        final List<String> lines;
        final boolean beta;
        Release(String tag, String url, String sha, long size, List<String> lines, boolean beta) {
            this.tag = tag; this.url = url; this.sha = sha; this.size = size; this.lines = lines; this.beta = beta;
        }
        /** "0.3.5", as players see it. */
        String version() { return tag.replaceFirst("^[vV]", "").replace("-mobile", ""); }
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static volatile int state = IDLE;
    private static volatile long done, total;
    private static Runnable listener, settingsRow;
    private static volatile boolean checking;
    private static volatile boolean again;   // the beta switch moved while a check was out: look once more after it

    private AppUpdate() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** A Developer-mode switch: outside Developer mode updates are always checked. */
    static boolean switchedOn() { return !SettingsPage.devMode() || prefs().getBoolean(KEY_ON, true); }

    static void setSwitchedOn(boolean on) { prefs().edit().putBoolean(KEY_ON, on).apply(); changed(); }

    /** Settings > Downloads: a new version is looked for and downloaded by itself, on Wi-Fi. */
    static boolean autoSwitch() { return prefs().getBoolean(KEY_AUTO, true); }

    static void setAuto(Context c, boolean on) {
        prefs().edit().putBoolean(KEY_AUTO, on).apply();
        UpdateJob.keepSoon(c.getApplicationContext());
    }

    static boolean auto() { return !TestApp.ON && switchedOn() && autoSwitch(); }

    /** This is a beta build (0.4.0-beta.1): it always takes beta updates, and Settings hides the switch. */
    static boolean onBetaBuild() { return AppVersions.isPre(BuildConfig.VERSION_NAME); }

    /** Get beta updates: always on a beta build; on a full release, the player's switch (off by default). */
    static boolean beta() { return onBetaBuild() || prefs().getBoolean(KEY_BETA, false); }

    /** Beta on: look again right away. Off: a beta that was waiting is dropped. */
    static void setBeta(Context c, boolean on) {
        prefs().edit().putBoolean(KEY_BETA, on).remove(KEY_LAST).apply();
        if (checking) again = true;
        Release r = known();
        if (!on && r != null && r.beta && !busy()) {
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
        return new Release(tag, p.getString(KEY_URL, null), p.getString(KEY_SHA, null), p.getLong(KEY_SIZE, 0), out, p.getBoolean(KEY_PRE, false));
    }

    private static void forget() {
        prefs().edit().remove(KEY_TAG).remove(KEY_URL).remove(KEY_SIZE).remove(KEY_LINES).remove(KEY_PRE).remove(KEY_ALLOW).remove(KEY_SHA).remove(KEY_TRIES).apply();
        if (!busy()) state = IDLE;
    }

    /** At app start: drops an old download and, if 2 hours have passed, asks GitHub again. */
    static void checkIfDue(Context c) {
        if (TestApp.ON) return;   // it runs what was put in
        Context app = c.getApplicationContext();
        UpdateJob.keepSoon(app);
        settle(app);
        if (!claim(app)) return;
        new Thread(() -> ask(app), "rd-update-check").start();
    }

    /** Whether the file for the release we know of is here; what belongs to no release goes. */
    private static void settle(Context app) {
        Release r = known();
        if (r == null) { if (!busy()) deleteDownloads(app); }
        else if (state == IDLE && file(app, r).isFile()) state = READY;
    }

    /** True when it is time to ask GitHub, and nobody else does it right now. */
    private static synchronized boolean claim(Context app) {
        long now = System.currentTimeMillis();
        if (!switchedOn() || checking) return false;
        if (testRelease(app) == null && now - prefs().getLong(KEY_LAST, 0) < EVERY) return false;
        checking = true;
        prefs().edit().putLong(KEY_LAST, now).apply();   // counts even when offline
        return true;
    }

    private static void ask(Context app) {
        try {
            JsonObject r = fetch(testRelease(app));
            if (r != null) take(app, r); else gone(app);
        } catch (Exception e) {
            Log.i(TAG, "no answer: " + e.getClass().getSimpleName());
        } finally {
            checking = false;
            if (again) {
                again = false;
                UI.post(() -> checkIfDue(app));
            }
        }
    }

    /**
     * {@link UpdateJob}'s part, on its own thread: ask, download, tell. {@code stop} is true once Android wants the job
     * to end. Returns true when there is more to do soon.
     */
    static boolean background(Context app, java.util.function.BooleanSupplier stop) {
        if (!auto()) return false;
        java.util.function.BooleanSupplier no = () -> stop.getAsBoolean() || com.rimdroid.InstanceShortcuts.isGameRunning(app);
        if (no.getAsBoolean()) return true;
        if (claim(app)) ask(app);
        settle(app);
        Release r = known();
        if (r == null || r.url == null || busy()) return false;
        if (!file(app, r).isFile()) {
            int tries = prefs().getInt(KEY_TRIES, 0);
            if (tries >= TRIES || DataGuard.metered(app)) return false;
            // Android copies the file once more while it installs, and unpacks it.
            if (app.getCacheDir().getUsableSpace() < Math.max(r.size, 100_000_000L) * 4) return false;
            if (!begin(app, r)) return false;
            prefs().edit().putInt(KEY_TRIES, tries + 1).apply();
            UpdateDownload.End end = get(app, r, no);
            Log.i(TAG, "by itself: " + end);
            if (end == UpdateDownload.End.WRONG) { prefs().edit().putInt(KEY_TRIES, TRIES).apply(); return false; }
            if (end != UpdateDownload.End.DONE) return true;
        }
        if (!r.tag.equals(prefs().getString(KEY_TOLD, null)) && UpdateNote.ready(app, r.version()))
            prefs().edit().putString(KEY_TOLD, r.tag).apply();
        return false;
    }

    /** The new version is in (or an older one was put back): tidy up, and say so when the app itself did it. */
    static void replaced(Context app) {
        if (TestApp.ON) return;
        settle(app);
        AppInstall.clear(app);
        UpdateJob.keep(app);
        UpdateNote.cancel(app);
        if (prefs().getString(KEY_GOING, null) == null) return;
        prefs().edit().remove(KEY_GOING).apply();
        UpdateNote.done(app, BuildConfig.VERSION_NAME.replace("-mobile", ""));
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
        if (tag == null || skip || !newer(tag, BuildConfig.VERSION_NAME)) { gone(app); return; }
        String url = null, sha = null;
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
            sha = UpdateDownload.sha(str(a, "digest"));
            if (!debug) break;
        }
        if (url == null) { Log.i(TAG, tag + " has no app file"); return; }
        String old = prefs().getString(KEY_TAG, null), oldSha = prefs().getString(KEY_SHA, null);
        // Another version, or this one with another file: what is here of the old one is of no use.
        if (old != null && (!old.equals(tag) || sha != null && oldSha != null && !sha.equalsIgnoreCase(oldSha))) {
            if (busy()) return;   // the one before it is on its way: next time
            deleteDownloads(app);
            prefs().edit().remove(KEY_TRIES).apply();
            state = IDLE;
        }
        prefs().edit().putString(KEY_TAG, tag).putString(KEY_SHA, sha).putString(KEY_URL, url).putLong(KEY_SIZE, size).putBoolean(KEY_PRE, pre)
                .putString(KEY_LINES, String.join("\n", WhatsNew.lines(str(r, "body")))).apply();
        Log.i(TAG, "update ready: " + tag);
        UI.post(AppUpdate::changed);
    }

    /** GitHub has nothing newer (any more): one that was taken back isn't offered on. */
    private static void gone(Context app) {
        if (prefs().getString(KEY_TAG, null) != null && !busy()) {
            forget();
            deleteDownloads(app);
            UpdateNote.cancel(app);
        }
        UI.post(AppUpdate::changed);
    }

    /** The new version goes in: Android closes the app any moment. */
    static boolean installing() { return state == INSTALLING; }

    private static boolean busy() { return state == DOWNLOADING || state == INSTALLING; }

    /** Downloads the release into the app's cache; progress reaches the listener. */
    static void download(Context c, Runnable failed) {
        Release r = known();
        if (r == null || r.url == null || busy()) return;
        Context app = c.getApplicationContext();
        if (file(app, r).isFile()) { state = READY; changed(); return; }
        if (!begin(app, r)) return;
        changed();
        new Thread(() -> {
            boolean fine = get(app, r, () -> false) == UpdateDownload.End.DONE;
            UI.post(() -> { if (!fine && failed != null) failed.run(); });
        }, "rd-update-download").start();
    }

    private static synchronized boolean begin(Context app, Release r) {
        if (busy()) return false;
        state = DOWNLOADING;
        done = part(app, r).length();
        total = r.size;
        return true;
    }

    private static UpdateDownload.End get(Context app, Release r, java.util.function.BooleanSupplier stop) {
        UpdateDownload.End end = UpdateDownload.End.FAILED;
        try {
            end = UpdateDownload.get(r.url, r.size, r.sha, part(app, r), file(app, r), "RimverseMobile/" + BuildConfig.VERSION_NAME, new UpdateDownload.Watch() {
                private long lastPost;
                @Override public boolean stop() { return stop.getAsBoolean(); }
                @Override public void progress(long now, long all) {
                    done = now;
                    total = all;
                    long t = android.os.SystemClock.uptimeMillis();
                    if (t - lastPost > 120) { lastPost = t; UI.post(AppUpdate::changed); }
                }
            });
            if (end != UpdateDownload.End.DONE) Log.w(TAG, "download: " + end);
        } finally {
            state = end == UpdateDownload.End.DONE ? READY : IDLE;
            UI.post(AppUpdate::changed);
        }
        return end;
    }

    /**
     * Puts the downloaded version in. The first time, Android wants Rimverse allowed to install
     * updates: its own switch opens, and {@link #allowedNow} is true on return. {@code held}: at the last moment
     * something else was at work, and nothing was installed.
     */
    static boolean install(Activity a, Runnable held) {
        Release r = known();
        if (r == null) return false;
        if (busy()) return true;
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
        // Written now: Android ends this process without a word once the new version is in.
        prefs().edit().remove(KEY_ALLOW).putString(KEY_GOING, r.tag).commit();
        UpdateNote.cancel(a);
        state = INSTALLING;
        done = 0;
        total = f.length();
        changed();
        AppInstall.start(a, f, new AppInstall.Ends() {
            @Override public void progress(float part) { done = (long) (total * part); changed(); }
            @Override public void back() { state = READY; changed(); }
            @Override public void refused() { state = READY; changed(); hand(a, f); }
            @Override public boolean may() { return !gameOpens(a) && AtWork.now() == AtWork.Hold.NONE; }
            @Override public void held() {
                Log.i(TAG, "held back: " + AtWork.now());
                state = READY;
                changed();
                held.run();
            }
        });
        return true;
    }

    /** Android ends the game together with the app. */
    static boolean gameOpens(Context c) {
        return com.rimdroid.InstanceShortcuts.isGameRunning(c) || GameUpdate.get().gameOnItsWay();
    }

    /** The phone's own installer, with its question. */
    private static void hand(Activity a, File f) {
        if (a.isFinishing() || a.isDestroyed()) return;
        Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".fileprovider", f);
        Intent i = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            a.startActivity(i);
        } catch (Exception e) {
            Log.w(TAG, "no installer: " + e);
        }
    }

    /** Back from Android's "install unknown apps" switch, and it was turned on: the install goes on. Once. */
    static boolean allowedNow(Context c) {
        if (!prefs().getBoolean(KEY_ALLOW, false)) return false;
        settle(c);   // the app may have been closed meanwhile
        // Also when the file is gone: a later version goes in with a tap of its own only.
        prefs().edit().remove(KEY_ALLOW).apply();
        return state == READY && c.getPackageManager().canRequestPackageInstalls();
    }

    private static File dir(Context c) { return new File(c.getCacheDir(), "updates"); }

    private static File file(Context c, Release r) {
        return new File(dir(c), "rimverse-" + r.tag.replaceAll("[^\\w.\\-]", "_") + ".apk");
    }

    private static File part(Context c, Release r) { return new File(file(c, r).getPath() + ".part"); }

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

    /** True if release tag {@code tag} is strictly newer than {@code installed}: see {@link AppVersions#newer}. */
    static boolean newer(String tag, String installed) { return AppVersions.newer(tag, installed); }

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
