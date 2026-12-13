package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.BuildConfig;
import com.rimdroid.LauncherPreferences;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "What's new" after an update (L8): 3 to 5 lines from this version's GitHub release notes, the
 * same notes the Discord bot posts. Shown once on Home; dismissed, it is gone until the next update.
 * A fresh install shows nothing. Offline at first start after an update, it tries again next time.
 */
final class WhatsNew {
    private static final String TAG = "RimDroid/WhatsNew";
    private static final String RELEASES = "https://api.github.com/repos/ahar2611/rimverse-mobile/releases?per_page=20";
    private static final String KEY_ON = "pd_whats_new";
    private static final String KEY_SEEN = "pd_wn_seen_code";      // version code the notes were looked up for
    private static final String KEY_TRIES = "pd_wn_tries";         // failed look-ups for the current version
    private static final String KEY_VERSION = "pd_wn_version";     // notes waiting to be shown ...
    private static final String KEY_LINES = "pd_wn_lines";         // ... one line each, '\n'-separated
    private static final String KEY_URL = "pd_wn_url";
    private static final int MAX_LINES = 5;
    private static final int MAX_TRIES = 5;

    /** Notes waiting on Home. */
    static final class Notes {
        final String version;
        final List<String> lines;
        final String url;
        Notes(String version, List<String> lines, String url) {
            this.version = version; this.lines = lines; this.url = url;
        }
    }

    private WhatsNew() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** A Developer-mode switch: outside Developer mode it is always on. */
    static boolean switchedOn() { return !SettingsPage.devMode() || prefs().getBoolean(KEY_ON, true); }

    static void setSwitchedOn(boolean on) {
        prefs().edit().putBoolean(KEY_ON, on).apply();
        if (!on) dismiss();
    }

    /** The notes to show now, or null. Cheap: preferences only. */
    static Notes pending() {
        if (!switchedOn()) return null;
        SharedPreferences p = prefs();
        String lines = p.getString(KEY_LINES, null);
        if (lines == null || lines.isEmpty()) return null;
        List<String> out = new ArrayList<>();
        Collections.addAll(out, lines.split("\n"));
        return new Notes(p.getString(KEY_VERSION, BuildConfig.VERSION_NAME), out, p.getString(KEY_URL, null));
    }

    /** "Got it": the card goes and stays gone until the next update. */
    static void dismiss() {
        prefs().edit().remove(KEY_VERSION).remove(KEY_LINES).remove(KEY_URL).apply();
    }

    /**
     * After an update, fetches this version's notes once. Call off the UI thread at app start.
     * Returns true when new notes are waiting.
     */
    static boolean check(Context c) {
        SharedPreferences p = prefs();
        int code = BuildConfig.VERSION_CODE;
        int seen = p.getInt(KEY_SEEN, -1);
        if (seen == -1 && firstInstall(c)) {
            // A fresh install: everything is new, so there is nothing to tell.
            p.edit().putInt(KEY_SEEN, code).apply();
            return false;
        }
        if (seen >= code || !switchedOn()) return false;
        Notes n;
        try {
            n = fetch(BuildConfig.VERSION_NAME);
        } catch (Exception e) {
            int tries = p.getInt(KEY_TRIES, 0) + 1;
            Log.i(TAG, "notes not reachable (" + tries + "): " + e);
            if (tries >= MAX_TRIES) p.edit().putInt(KEY_SEEN, code).remove(KEY_TRIES).apply();
            else p.edit().putInt(KEY_TRIES, tries).apply();
            return false;
        }
        SharedPreferences.Editor e = p.edit().putInt(KEY_SEEN, code).remove(KEY_TRIES);
        if (n == null || n.lines.isEmpty()) {
            Log.i(TAG, "no release notes for " + BuildConfig.VERSION_NAME);
            e.apply();
            return false;
        }
        e.putString(KEY_VERSION, n.version).putString(KEY_LINES, String.join("\n", n.lines));
        if (n.url != null) e.putString(KEY_URL, n.url); else e.remove(KEY_URL);
        e.apply();
        return true;
    }

    private static boolean firstInstall(Context c) {
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.firstInstallTime == pi.lastUpdateTime;
        } catch (Exception e) {
            return true;
        }
    }

    /** This version's published release, or null when there is none. Throws when offline. */
    private static Notes fetch(String version) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(RELEASES).openConnection();
        h.setConnectTimeout(10_000);
        h.setReadTimeout(15_000);
        h.setRequestProperty("Accept", "application/vnd.github+json");
        h.setRequestProperty("User-Agent", "RimverseMobile/" + version);
        try {
            int status = h.getResponseCode();
            if (status != 200) throw new java.io.IOException("HTTP " + status);
            JsonElement root;
            try (InputStream in = h.getInputStream()) { root = JsonParser.parseString(read(in)); }
            if (!root.isJsonArray()) return null;
            JsonArray all = root.getAsJsonArray();
            for (JsonElement el : all) {
                JsonObject r = el.getAsJsonObject();
                if (r.has("draft") && r.get("draft").getAsBoolean()) continue;
                String tag = str(r, "tag_name"), name = str(r, "name");
                if (!matches(tag, version) && !matches(name, version)) continue;
                return new Notes(version, lines(str(r, "body")), str(r, "html_url"));
            }
            return null;
        } finally {
            h.disconnect();
        }
    }

    /** "v0.3.5-mobile", "0.3.5-mobile" or "Rimverse Mobile 0.3.5-mobile" all match 0.3.5-mobile. */
    static boolean matches(String s, String version) {
        if (s == null || s.isEmpty()) return false;
        Matcher m = Pattern.compile("(?<![\\w.])v?" + Pattern.quote(version) + "(?![\\w.])").matcher(s);
        return m.find();
    }

    private static final Pattern BULLET = Pattern.compile("^\\s*(?:[-*•]|\\d+[.)])\\s+(.*)$");

    /** Up to 5 short, plain lines: the notes' bullets, or else their first sentences. */
    static List<String> lines(String body) {
        List<String> bullets = new ArrayList<>(), plain = new ArrayList<>();
        if (body == null) return bullets;
        for (String raw : body.replace("\r", "").split("\n")) {
            String t = raw.trim();
            if (t.isEmpty() || t.startsWith("#") || t.startsWith(">") || t.startsWith("|")
                    || t.startsWith("<!--") || t.startsWith("```") || t.matches("[-=*_]{3,}")) continue;
            Matcher b = BULLET.matcher(raw);
            if (b.matches()) {
                if (raw.startsWith("  ") || raw.startsWith("\t")) continue;   // sub-points
                String s = clean(b.group(1));
                if (!s.isEmpty() && bullets.size() < MAX_LINES) bullets.add(s);
            } else {
                String s = clean(t);
                if (!s.isEmpty() && plain.size() < MAX_LINES) plain.add(s);
            }
        }
        return bullets.isEmpty() ? plain : bullets;
    }

    /** Drops markdown marks and links, keeps the words; long lines end in an ellipsis. */
    static String clean(String s) {
        s = s.replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "")           // images
             .replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1")        // links
             .replaceAll("<[^>]+>", "")                               // html
             .replaceAll("\\*\\*|__|`|~~", "")
             .replaceAll("(?<![\\w*])[*_](\\S[^*_]*\\S|\\S)[*_](?![\\w*])", "$1")
             .replaceAll("\\s+", " ").trim();
        if (s.endsWith(".") && !s.endsWith("..")) s = s.substring(0, s.length() - 1);
        if (s.length() > 110) {
            int cut = s.lastIndexOf(' ', 107);
            s = s.substring(0, cut > 60 ? cut : 107).replaceAll("[,;:]$", "") + "…";
        }
        return s;
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private static String read(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > 2_000_000) break;
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
