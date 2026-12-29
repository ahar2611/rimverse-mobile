package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.BuildConfig;
import com.rimdroid.LauncherPreferences;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The "Works on phone" tag of Workshop mods (D5). It comes from the games players share: our server gives it to a
 * mod that enough of them play without extra crashes, and takes it back while reports of {@link LooksWrong} are
 * being checked. Read from /api/mods, kept for 12 hours in files/phone-votes.json. Never a number of players (Lanney, Dec 28).
 */
final class PhoneVotes {
    private static final String TAG = "RimDroid/Votes";
    static final String ENDPOINT = "https://rimverse-bot.vercel.app/api/mods";
    private static final String KEY_ON = "pd_phone_votes";
    private static final long MAX_AGE = 12L * 3600_000;

    /** What the server says about a mod; anything else, or nothing, is no word on it. */
    static final String WORKS = "works", HOLD = "hold";

    private PhoneVotes() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** A Developer-mode switch: outside Developer mode it is always on. */
    static boolean switchedOn() { return !SettingsPage.devMode() || prefs().getBoolean(KEY_ON, true); }

    static void setSwitchedOn(boolean on) { prefs().edit().putBoolean(KEY_ON, on).apply(); }

    /** L6: the "Runs well on phones" shelf at the top of the Workshop (Developer mode switch, on by default). */
    static boolean shelfOn() { return !SettingsPage.devMode() || prefs().getBoolean("pd_phone_shelf", true); }

    static void setShelfOn(boolean on) { prefs().edit().putBoolean("pd_phone_shelf", on).apply(); }

    private static File cacheFile(Context c) { return new File(c.getFilesDir(), "phone-votes.json"); }

    /** Runs on phones: players' games say so or we tried it, and nobody's report is being checked. */
    static boolean works(String tag, boolean weChecked) { return !HOLD.equals(tag) && (weChecked || WORKS.equals(tag)); }

    /** The one phone tag of a mod, or null for none. */
    static String badge(Context c, String tag, boolean weChecked) { return badge(c, tag, weChecked, false); }

    /**
     * As above, where our check was of an older version when {@code updatedSince}: then it no longer counts, and
     * without players' games the tag says "Updated since tested" (Lanney, Dec 19).
     */
    static String badge(Context c, String tag, boolean weChecked, boolean updatedSince) {
        if (works(tag, weChecked && !updatedSince)) return c.getString(com.rimdroid.R.string.pd_votes_works_checked);
        return weChecked && updatedSince && !HOLD.equals(tag) ? c.getString(com.rimdroid.R.string.pd_votes_updated_since) : null;
    }

    static int color(String tag, boolean weChecked, boolean updatedSince) {
        return works(tag, weChecked && !updatedSince) ? PdUi.OK : PdUi.MUTED;
    }

    /** Nobody has said anything about it yet; a mod whose reports are being checked isn't that. */
    static boolean untested(String tag, boolean weChecked) { return !weChecked && !WORKS.equals(tag) && !HOLD.equals(tag); }

    /**
     * The "Runs well on phones" shelf: exactly the mods whose tag says "Works on phone" ({@link #works}), so the
     * shelf and the tag can never disagree. Order: the must-support list (mod-notes.json "shelf"), then the rest
     * we checked, then those from players' games. Never a mod we switch off or one Rimverse makes unneeded. At most {@code max}.
     */
    static List<String> shelfIds(ModNotes.Notes notes, Map<String, String> tags, int max) {
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>(notes.shelf);
        ids.addAll(notes.tested);
        for (Map.Entry<String, String> e : tags.entrySet()) if (WORKS.equals(e.getValue())) ids.add(e.getKey());
        List<String> out = new java.util.ArrayList<>();
        for (String id : ids) {
            ModNotes.Note n = notes.find(id, null);
            if (n != null && (n.conflict() || ModNotes.COVERED.equals(n.overlap))) continue;
            if (!works(tags.get(id), notes.tested(id))) continue;
            out.add(id);
            if (out.size() >= max) break;
        }
        return out;
    }

    /** What is kept on the phone, however old (empty when nothing is). Call off the UI thread. */
    static Map<String, String> cached(Context c) {
        JsonObject root = readCache(c);
        return LooksWrong.over(root == null ? new LinkedHashMap<>() : parse(root.getAsJsonObject("mods")));
    }

    /**
     * Fetches every tag (GET /api/mods, a short list) when the kept copy is
     * older than 12 hours. Returns the fresh map, or null when the kept one is still good (or offline).
     * The Mods page and the Workshop share it. Call off the UI thread.
     */
    static Map<String, String> refresh(Context c) {
        if (!switchedOn()) return null;
        JsonObject root = readCache(c);
        long at = root != null && root.has("fetchedAt") ? root.get("fetchedAt").getAsLong() : 0;
        long now = System.currentTimeMillis();
        if (at > 0 && now - at < MAX_AGE && now >= at) return null;
        JsonObject r;
        try {
            r = get(ENDPOINT);
        } catch (Throwable t) {
            Log.i(TAG, "tags not refreshed (offline)");
            return null;
        }
        if (r == null) return null;
        JsonObject mods = r.has("mods") && r.get("mods").isJsonObject() ? r.getAsJsonObject("mods") : new JsonObject();
        JsonObject out = new JsonObject();
        out.addProperty("fetchedAt", now);
        out.add("mods", mods);
        try {
            Files.write(cacheFile(c).toPath(), out.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable e) { Log.w(TAG, "keeping the tags: " + e.getClass().getSimpleName()); }
        return LooksWrong.over(parse(mods));
    }

    /** The Workshop id of a downloaded mod: About/PublishedFileId.txt, else a numeric folder name. */
    static String workshopId(File modFolder) {
        if (modFolder == null) return null;
        try {
            File f = new File(modFolder, "About/PublishedFileId.txt");
            if (f.isFile()) {
                String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
                if (s.matches("\\d{4,20}")) return s;
            }
        } catch (Throwable ignored) { }
        String n = modFolder.getName();
        return n.matches("\\d{4,20}") ? n : null;
    }

    static Map<String, String> parse(JsonObject mods) {
        Map<String, String> out = new LinkedHashMap<>();   // the server's order: most played first
        if (mods == null) return out;
        for (Map.Entry<String, JsonElement> e : mods.entrySet()) {
            try {
                String tag = e.getValue().getAsJsonObject().get("tag").getAsString();
                if (WORKS.equals(tag) || HOLD.equals(tag)) out.put(e.getKey(), tag);
            } catch (Throwable ignored) { }   // no tag: nothing is known about it
        }
        return out;
    }

    private static JsonObject readCache(Context c) {
        File f = cacheFile(c);
        if (!f.isFile()) return null;
        try {
            return JsonParser.parseString(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Throwable t) {
            return null;
        }
    }

    private static JsonObject get(String url) throws java.io.IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setConnectTimeout(10_000);
            h.setReadTimeout(15_000);
            h.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
            int code = h.getResponseCode();
            if (code != 200) { Log.i(TAG, "tags: HTTP " + code); return null; }
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && bo.size() < 2 * 1024 * 1024) bo.write(buf, 0, n);
                return JsonParser.parseString(bo.toString("UTF-8")).getAsJsonObject();
            }
        } finally {
            h.disconnect();
        }
    }
}
