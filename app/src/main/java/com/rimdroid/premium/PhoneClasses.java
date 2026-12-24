package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.rimdroid.BuildConfig;
import com.rimdroid.LauncherPreferences;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * X8 (Dec 19): the phone class list, phone-classes.json (chips with benchmark scores and their
 * HIGH / MID / LOW class; the Performance thread keeps it, tuned from real runs). rimverse.app serves
 * the current one; the APK ships a copy (assets/phone-classes.json) for an offline first start.
 * Checked at most once a day; the copy with the higher "version" wins. {@link DeviceClass} reads it.
 */
public final class PhoneClasses {
    private static final String TAG = "RimDroid/PhoneClasses";
    static final String URL_LIST = "https://rimverse.app/phone-classes.json";
    private static final String ASSET = "phone-classes.json";
    private static final long REFRESH_MS = 24L * 60 * 60 * 1000;
    private static volatile boolean refreshing;

    private PhoneClasses() {}

    private static File cacheFile(Context c) { return new File(c.getFilesDir(), "phone-classes.json"); }

    /** The newest list as text (downloaded or the APK's), or null when neither reads. Small: fine on any thread. */
    public static String json(Context c) {
        String bundled = null, downloaded = null;
        try (InputStream in = c.getAssets().open(ASSET)) { bundled = read(in); } catch (Exception ignored) { }
        File f = cacheFile(c);
        if (f.isFile()) {
            try { downloaded = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }
            catch (Exception ignored) { }
        }
        long vb = version(bundled), vd = version(downloaded);
        if (vd < 0) return vb < 0 ? null : bundled;
        return vd >= vb ? downloaded : bundled;
    }

    /** The list's "version", or -1 when the text is missing or isn't a list. */
    static long version(String text) {
        if (text == null) return -1;
        try { return new JSONObject(text).optLong("version", 0); } catch (Exception e) { return -1; }
    }

    // D14 (Dec 23, Lanney): two yes/no answers in the list's address, so we know how many phones open a
    // version for the first time and how many get as far as a game. Nothing else, and only twice per version:
    // the first open, and once more when a phone that had no game then has one. Every other request is plain.
    // Not from someone who switched the sharing of results off.
    private static final String KEY_OPEN_VERSION = "pd_open_version", KEY_OPEN_TOLD = "pd_open_told";
    static final int TOLD_NOTHING = 0, TOLD_NO_GAME = 1, TOLD_GAME = 2;

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** What the site heard from this version of the app so far; another version's answers don't count. */
    static int told(String version, String toldVersion, int told) { return version.equals(toldVersion) ? told : TOLD_NOTHING; }

    /** What to add to the list's address now, or null for a plain request. */
    static String answers(int told, boolean game) {
        if (told == TOLD_NOTHING) return "?first=1&game=" + (game ? 1 : 0);
        return told == TOLD_NO_GAME && game ? "?first=0&game=1" : null;
    }

    private static int told() {
        SharedPreferences p = prefs();
        return told(BuildConfig.VERSION_NAME, p.getString(KEY_OPEN_VERSION, null), p.getInt(KEY_OPEN_TOLD, TOLD_NOTHING));
    }

    /**
     * Fetches rimverse.app's list when the kept one is a day old (or missing), or at once when there is an
     * answer to give. Quiet on failure: the next open tries again.
     */
    public static void refreshInBackground(Context context) {
        if (TestApp.ON) return;   // the site counts these requests
        Context app = context.getApplicationContext();
        File f = cacheFile(app);
        boolean due = !f.isFile() || System.currentTimeMillis() - f.lastModified() >= REFRESH_MS;
        int told = DeviceResults.answered() && !DeviceResults.switchedOn() ? TOLD_GAME : told();
        if (refreshing || !due && told == TOLD_GAME) return;
        refreshing = true;
        new Thread(() -> {
            try {
                boolean game = told != TOLD_GAME && HomeModel.hasGame();   // reads files: not on the main thread
                String answers = answers(told, game);
                if (!due && answers == null) return;
                HttpURLConnection h = (HttpURLConnection) new URL(answers == null ? URL_LIST : URL_LIST + answers).openConnection();
                try {
                    h.setConnectTimeout(10_000);
                    h.setReadTimeout(15_000);
                    h.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
                    int code = h.getResponseCode();
                    if (code != 200) {
                        // Not on the site (yet): try again tomorrow, not on every open.
                        if (f.isFile()) //noinspection ResultOfMethodCallIgnored
                            f.setLastModified(System.currentTimeMillis());
                        Log.i(TAG, "phone list not on the site: HTTP " + code);
                        return;
                    }
                    if (answers != null) prefs().edit().putString(KEY_OPEN_VERSION, BuildConfig.VERSION_NAME)
                            .putInt(KEY_OPEN_TOLD, game ? TOLD_GAME : TOLD_NO_GAME).apply();
                    String body;
                    try (InputStream in = h.getInputStream()) { body = read(in); }
                    if (version(body) < 0) { Log.w(TAG, "phone list from the site doesn't read; kept the old one"); return; }
                    File tmp = new File(f.getPath() + ".tmp");
                    try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
                    if (!tmp.renameTo(f)) //noinspection ResultOfMethodCallIgnored
                        tmp.delete();
                    else Log.i(TAG, "phone list version " + version(body));
                } finally {
                    h.disconnect();
                }
            } catch (Exception e) {
                Log.i(TAG, "phone list not refreshed: " + e);
            } finally {
                refreshing = false;
            }
        }, "rd-phone-classes").start();
    }

    private static String read(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > 2_000_000) throw new java.io.IOException("phone list too big");
        }
        return out.toString("UTF-8");
    }
}
