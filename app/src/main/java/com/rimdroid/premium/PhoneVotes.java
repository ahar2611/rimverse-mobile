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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * "Works on phone" votes for Workshop mods (D5), from the Discord server's /modcheck. Read from
 * /api/mods (every mod with votes), kept for 12 hours in files/phone-votes.json.
 */
final class PhoneVotes {
    private static final String TAG = "RimDroid/Votes";
    static final String ENDPOINT = "https://rimverse-bot.vercel.app/api/mods";
    private static final String KEY_ON = "pd_phone_votes";
    private static final long MAX_AGE = 12L * 3600_000;

    /** One mod's tally. {@code verdict} is works, slow, broken, mixed or null (under 3 votes). */
    static final class Vote {
        final int works, slow, broken;
        final String verdict;
        Vote(int works, int slow, int broken, String verdict) {
            this.works = works; this.slow = slow; this.broken = broken; this.verdict = verdict;
        }
    }

    private PhoneVotes() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** A Developer-mode switch: outside Developer mode it is always on. */
    static boolean switchedOn() { return !SettingsPage.devMode() || prefs().getBoolean(KEY_ON, true); }

    static void setSwitchedOn(boolean on) { prefs().edit().putBoolean(KEY_ON, on).apply(); }

    /** L6: the "Runs well on phones" shelf at the top of the Workshop (Developer mode switch, on by default). */
    static boolean shelfOn() { return !SettingsPage.devMode() || prefs().getBoolean("pd_phone_shelf", true); }

    static void setShelfOn(boolean on) { prefs().edit().putBoolean("pd_phone_shelf", on).apply(); }

    /** Mostly Works with at least 3 votes: earns a place on the shelf. */
    static boolean runsWell(Vote v) {
        return v != null && "works".equals(v.verdict) && v.works >= 3 && v.works * 2 > v.works + v.slow + v.broken;
    }

    private static File cacheFile(Context c) { return new File(c.getFilesDir(), "phone-votes.json"); }

    /** The badge for a tally, or null for none (mixed, too few votes, or no tally). */
    static String badge(Context c, Vote v) {
        if (v == null || v.verdict == null) return null;
        switch (v.verdict) {
            case "works": return c.getString(com.rimdroid.R.string.pd_votes_works, v.works);
            case "slow": return c.getString(com.rimdroid.R.string.pd_votes_slow);
            case "broken": return c.getString(com.rimdroid.R.string.pd_votes_broken);
            default: return null;
        }
    }

    /**
     * One phone badge: players' votes, with our own checks counted as a Works result. A mod we checked
     * shows "Works on phone" even with no votes; players' Slow or Broken still wins over our check.
     */
    static String badge(Context c, Vote v, boolean weChecked) {
        if (weChecked && !bad(v)) {
            return v != null && "works".equals(v.verdict)
                    ? c.getString(com.rimdroid.R.string.pd_votes_works, v.works)
                    : c.getString(com.rimdroid.R.string.pd_votes_works_checked);
        }
        return badge(c, v);
    }

    static int color(Vote v, boolean weChecked) { return weChecked && !bad(v) ? PdUi.OK : color(v); }

    /**
     * As {@link #badge(Context, Vote, boolean)}, where our check was of an older version when
     * {@code updatedSince}: then it no longer counts, and without players' votes the badge says
     * "Updated since tested" (Lanney, Dec 19).
     */
    static String badge(Context c, Vote v, boolean weChecked, boolean updatedSince) {
        String b = badge(c, v, weChecked && !updatedSince);
        if (b == null && weChecked && updatedSince) return c.getString(com.rimdroid.R.string.pd_votes_updated_since);
        return b;
    }

    static int color(Vote v, boolean weChecked, boolean updatedSince) {
        if (weChecked && updatedSince && (v == null || v.verdict == null
                || !("works".equals(v.verdict) || "slow".equals(v.verdict) || "broken".equals(v.verdict)))) return PdUi.MUTED;
        return color(v, weChecked && !updatedSince);
    }

    /** Works on phones, by votes or by our own check (the Workshop's "Works on phones" filter). */
    static boolean works(Vote v, boolean weChecked) {
        return weChecked ? !bad(v) : v != null && "works".equals(v.verdict);
    }

    /**
     * The "Runs well on phones" shelf: exactly the mods whose badge says "Works on phone" (our own
     * check or players' Works votes, by {@link #works}), so the shelf and the badge can never disagree.
     * Order: the must-support list (mod-notes.json "shelf"), then the rest we checked, then mods voted
     * Works by 3+ players. Never a mod we switch off or one Rimverse makes unneeded. At most {@code max}.
     */
    static List<String> shelfIds(ModNotes.Notes notes, Map<String, Vote> votes, int max) {
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>(notes.shelf);
        ids.addAll(notes.tested);
        for (Map.Entry<String, Vote> e : votes.entrySet()) if (runsWell(e.getValue())) ids.add(e.getKey());
        List<String> out = new java.util.ArrayList<>();
        for (String id : ids) {
            ModNotes.Note n = notes.find(id, null);
            if (n != null && (n.conflict() || ModNotes.COVERED.equals(n.overlap))) continue;
            if (!works(votes.get(id), notes.tested(id))) continue;
            out.add(id);
            if (out.size() >= max) break;
        }
        return out;
    }

    private static boolean bad(Vote v) {
        return v != null && ("slow".equals(v.verdict) || "broken".equals(v.verdict));
    }

    /** Badge colour for a verdict: green, amber or warm red. */
    static int color(Vote v) {
        if (v == null || v.verdict == null) return PdUi.MUTED;
        switch (v.verdict) {
            case "works": return PdUi.OK;
            case "slow": return PdUi.AMBER_TEXT;
            default: return PdUi.WARN;
        }
    }

    /** What is kept on the phone, however old (empty when nothing is). Call off the UI thread. */
    static Map<String, Vote> cached(Context c) {
        JsonObject root = readCache(c);
        return root == null ? Collections.emptyMap() : parse(root.getAsJsonObject("mods"));
    }

    /**
     * Fetches every tally (GET /api/mods: only mods with votes, a short list) when the kept copy is
     * older than 12 hours. Returns the fresh map, or null when the kept one is still good (or offline).
     * The Mods page and the Workshop share it. Call off the UI thread.
     */
    static Map<String, Vote> refresh(Context c) {
        if (!switchedOn()) return null;
        JsonObject root = readCache(c);
        long at = root != null && root.has("fetchedAt") ? root.get("fetchedAt").getAsLong() : 0;
        long now = System.currentTimeMillis();
        if (at > 0 && now - at < MAX_AGE && now >= at) return null;
        JsonObject r;
        try {
            r = get(ENDPOINT);
        } catch (Throwable t) {
            Log.i(TAG, "votes not refreshed (offline)");
            return null;
        }
        if (r == null) return null;
        JsonObject mods = r.has("mods") && r.get("mods").isJsonObject() ? r.getAsJsonObject("mods") : new JsonObject();
        JsonObject out = new JsonObject();
        out.addProperty("fetchedAt", now);
        out.add("mods", mods);
        try {
            Files.write(cacheFile(c).toPath(), out.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable e) { Log.w(TAG, "keeping the votes: " + e.getClass().getSimpleName()); }
        return parse(mods);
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

    private static Map<String, Vote> parse(JsonObject mods) {
        Map<String, Vote> out = new HashMap<>();
        if (mods == null) return out;
        for (Map.Entry<String, JsonElement> e : mods.entrySet()) {
            try {
                JsonObject o = e.getValue().getAsJsonObject();
                out.put(e.getKey(), new Vote(num(o, "works"), num(o, "slow"), num(o, "broken"),
                        o.has("verdict") && !o.get("verdict").isJsonNull() ? o.get("verdict").getAsString() : null));
            } catch (Throwable ignored) { }
        }
        return out;
    }

    private static int num(JsonObject o, String k) {
        try { return o.has(k) ? o.get(k).getAsInt() : 0; } catch (Throwable t) { return 0; }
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
            if (code != 200) { Log.i(TAG, "votes: HTTP " + code); return null; }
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
