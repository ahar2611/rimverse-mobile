package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * D8: how the RimWorld build a beta player is on is doing, from rimverse-bot's results
 * (GET /api/builds?game=VERSION: phones with a 5+ minute game on it, phones that reported a problem,
 * each phone counted once). Read at most every 6 hours,
 * kept in prefs; a failure shows nothing.
 */
final class BuildHealth {
    private static final String TAG = "RimDroid/BuildHealth";
    private static final String ENDPOINT = "https://rimverse-bot.vercel.app/api/builds?game=";
    private static final long EVERY = 6L * 60 * 60 * 1000;
    private static final String PREFS = "rd_build_health";

    /** What the bot knows about one build. */
    static final class Health {
        final String version;
        /** Phones with a 5+ minute game on it; -1 when the bot has no entry yet. */
        final int phones;
        final int reports;
        Health(String version, int phones, int reports) { this.version = version; this.phones = phones; this.reports = reports; }
    }

    private BuildHealth() {}

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    /** The last answer for this version, or null when there is none (or it was for another build). */
    static Health cached(Context c, String version) {
        if (version == null) return null;
        SharedPreferences p = prefs(c);
        if (!version.equals(p.getString("version", null))) return null;
        return new Health(version, p.getInt("phones", -1), p.getInt("reports", 0));
    }

    /** Asks the bot when the answer is older than 6 hours (or for another build); then {@code done} on the main thread. */
    static void refreshIfDue(Context c, String version, Runnable done) {
        if (version == null) return;
        SharedPreferences p = prefs(c);
        if (version.equals(p.getString("version", null))
                && System.currentTimeMillis() - p.getLong("at", 0) < EVERY) return;
        Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                Health h = fetch(version);
                prefs(app).edit().putString("version", version).putInt("phones", h.phones)
                        .putInt("reports", h.reports).putLong("at", System.currentTimeMillis()).apply();
                if (done != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(done);
            } catch (Throwable t) {
                Log.i(TAG, "not read: " + t);
            }
        }, "rd-build-health").start();
    }

    private static Health fetch(String version) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(ENDPOINT + URLEncoder.encode(version, "UTF-8")).openConnection();
        h.setConnectTimeout(10_000);
        h.setReadTimeout(15_000);
        h.setRequestProperty("Accept", "application/json");
        try {
            if (h.getResponseCode() != 200) throw new java.io.IOException("HTTP " + h.getResponseCode());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < 256 * 1024) out.write(buf, 0, n);
            }
            JsonObject root = JsonParser.parseString(out.toString(StandardCharsets.UTF_8.name())).getAsJsonObject();
            JsonObject builds = root.has("builds") && root.get("builds").isJsonObject() ? root.getAsJsonObject("builds") : null;
            JsonElement e = builds != null ? builds.get(version) : null;
            if (e == null || !e.isJsonObject()) return new Health(version, -1, 0);
            JsonObject b = e.getAsJsonObject();
            return new Health(version, num(b, "phones"), Math.max(0, num(b, "reported")));
        } finally {
            h.disconnect();
        }
    }

    private static int num(JsonObject o, String key) {
        try { return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsInt() : 0; }
        catch (RuntimeException e) { return 0; }
    }

    /** The line under "Get beta updates", or null when there is nothing to say. */
    static String line(Context c, Health h) {
        if (h == null) return null;
        if (h.phones <= 0 && h.reports == 0) return c.getString(com.rimdroid.R.string.pd_bh_first, h.version);
        String phones = c.getResources().getQuantityString(com.rimdroid.R.plurals.pd_bh_phones, Math.max(0, h.phones), Math.max(0, h.phones));
        String reports = h.reports == 0 ? c.getString(com.rimdroid.R.string.pd_bh_no_reports)
                : c.getResources().getQuantityString(com.rimdroid.R.plurals.pd_bh_reports, h.reports, h.reports);
        return c.getString(com.rimdroid.R.string.pd_bh_line, h.version, phones, reports);
    }
}
