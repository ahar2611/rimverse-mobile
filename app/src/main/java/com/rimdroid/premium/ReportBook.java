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
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The reports this phone sent (Dec 21, Lanney: "do all"): each one's short code, and what we answered.
 * The bot gives a code ("RV-7K3Q9M") with every report; the player can paste it anywhere, and Home asks
 * for answers to the codes kept here (GET /api/replies, at most every 6 hours). Kept 60 days, at most
 * 20, on the phone only: the request carries nothing but the codes.
 */
final class ReportBook {
    private static final String TAG = "RimDroid/ReportBook";
    private static final String ENDPOINT = "https://rimverse-bot.vercel.app/api/replies";
    private static final long EVERY = 6L * 3600_000;
    static final long KEEP = 60L * 24 * 3600_000;
    static final int MAX = 20;
    private static final String PREFS = "rd_report_book";
    static final String FIXED = "fixed_next_build";

    /** One report: what it was about, where it stands and our answers, oldest first. */
    static final class Entry {
        final JsonObject o;
        Entry(JsonObject o) { this.o = o; }
        String code() { return str(o, "code"); }
        String url() { return str(o, "url"); }
        /** bug, send or crash. */
        String kind() { return str(o, "kind"); }
        /** What the player wrote (the start of it); empty for a one-tap report. */
        String title() { return str(o, "title"); }
        String status() { return str(o, "status"); }
        long at() { return o.has("at") ? o.get("at").getAsLong() : 0; }
        List<String> answers() {
            List<String> l = new ArrayList<>();
            if (o.has("items")) for (JsonElement e : o.getAsJsonArray("items")) l.add(str(e.getAsJsonObject(), "text"));
            return l;
        }
        /** Something the player hasn't been shown: a new answer, or "Fixed in the next build". */
        boolean news() { return o.has("news") && o.get("news").getAsBoolean(); }
    }

    private ReportBook() {}

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    // ---- The list itself (no Android here: unit-tested) ----

    static JsonArray parse(String s) {
        try { return JsonParser.parseString(s).getAsJsonArray(); } catch (Throwable t) { return new JsonArray(); }
    }

    /** {@code list} with this report first; a repeat of the same code (a duplicate send) only updates its link. */
    static JsonArray add(JsonArray list, String code, String url, String kind, String title, long at) {
        for (JsonElement e : list) {
            JsonObject o = e.getAsJsonObject();
            if (!code.equals(str(o, "code"))) continue;
            if (url != null) o.addProperty("url", url);
            return list;
        }
        JsonObject n = new JsonObject();
        n.addProperty("code", code);
        if (url != null) n.addProperty("url", url);
        n.addProperty("kind", kind);
        n.addProperty("title", title.length() > 80 ? title.substring(0, 79).trim() + "…" : title);
        n.addProperty("at", at);
        JsonArray out = new JsonArray();
        out.add(n);
        for (JsonElement e : list) if (out.size() < MAX) out.add(e);
        return out;
    }

    /** Without the reports older than 60 days. */
    static JsonArray prune(JsonArray list, long now) {
        JsonArray out = new JsonArray();
        for (JsonElement e : list) {
            JsonObject o = e.getAsJsonObject();
            if (now - (o.has("at") ? o.get("at").getAsLong() : 0) <= KEEP) out.add(o);
        }
        return out;
    }

    /** Takes the bot's answer in; marks an entry as news when it holds something not seen before. True if any is. */
    static boolean merge(JsonArray list, JsonArray replies) {
        boolean any = false;
        for (JsonElement re : replies) {
            JsonObject r = re.getAsJsonObject();
            for (JsonElement e : list) {
                JsonObject o = e.getAsJsonObject();
                if (!str(r, "code").equals(str(o, "code"))) continue;
                Set<String> known = new HashSet<>();
                if (o.has("items")) for (JsonElement i : o.getAsJsonArray("items")) known.add(str(i.getAsJsonObject(), "id"));
                boolean news = false;
                if (r.has("items") && r.get("items").isJsonArray()) {
                    JsonArray items = new JsonArray();
                    for (JsonElement i : r.getAsJsonArray("items")) {
                        JsonObject it = i.getAsJsonObject();
                        if (str(it, "text").trim().isEmpty()) continue;
                        items.add(it);
                        news |= !known.contains(str(it, "id"));
                    }
                    o.add("items", items);
                }
                String status = str(r, "status");
                news |= FIXED.equals(status) && !FIXED.equals(str(o, "status"));
                if (!status.isEmpty()) o.addProperty("status", status);
                if (!str(r, "url").isEmpty()) o.addProperty("url", str(r, "url"));
                if (news) o.addProperty("news", true);
                any |= news;
            }
        }
        return any;
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    // ---- On the phone ----

    private static JsonArray load(Context c) { return parse(prefs(c).getString("list", "[]")); }

    private static void store(Context c, JsonArray list) { prefs(c).edit().putString("list", list.toString()).apply(); }

    /** A report went out and got its code (also one that had waited for the network). */
    static synchronized void sent(Context c, String code, String url, JsonObject report) {
        String kind = "bug", title = "";
        if (report != null) {
            if (report.has("kind")) kind = str(report, "kind");
            title = str(report, "what").replaceAll("\\s+", " ").trim();
        }
        store(c, add(load(c), code, url, kind, title, System.currentTimeMillis()));
        Log.i(TAG, "report " + code + " sent (" + kind + ")");
    }

    /** The reports of the last 60 days, newest first. */
    static synchronized List<Entry> entries(Context c) {
        List<Entry> l = new ArrayList<>();
        for (JsonElement e : prune(load(c), System.currentTimeMillis())) l.add(new Entry(e.getAsJsonObject()));
        return l;
    }

    /** The newest report with an answer the player hasn't seen, or null. */
    static Entry news(Context c) {
        for (Entry e : entries(c)) if (e.news()) return e;
        return null;
    }

    static synchronized void seen(Context c, String code) {
        JsonArray list = load(c);
        for (JsonElement e : list) if (code.equals(str(e.getAsJsonObject(), "code"))) e.getAsJsonObject().remove("news");
        store(c, list);
    }

    /** Asks for answers when there are codes and 6 hours have passed ({@code now}: whatever the time). Off the UI thread. */
    static void refresh(Context c, boolean now) {
        SharedPreferences p = prefs(c);
        long t = System.currentTimeMillis(), last = p.getLong("read", 0);
        if (!now && t >= last && t - last < EVERY) return;
        StringBuilder codes = new StringBuilder();
        synchronized (ReportBook.class) {
            JsonArray list = prune(load(c), t);
            store(c, list);
            for (JsonElement e : list) codes.append(codes.length() == 0 ? "" : ",").append(str(e.getAsJsonObject(), "code"));
        }
        if (codes.length() == 0) return;
        p.edit().putLong("read", t).apply();   // one try at a time, even offline
        try {
            JsonArray replies = fetch(codes.toString());
            synchronized (ReportBook.class) {
                JsonArray list = load(c);
                boolean news = merge(list, replies);
                store(c, list);
                Log.i(TAG, "answers read: " + replies.size() + (news ? ", new" : ""));
            }
        } catch (Throwable e) {
            Log.i(TAG, "answers not read: " + e);
        }
    }

    private static JsonArray fetch(String codes) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(ENDPOINT + "?codes=" + codes).openConnection();
        h.setConnectTimeout(10_000);
        h.setReadTimeout(15_000);
        h.setRequestProperty("Accept", "application/json");
        h.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
        try {
            if (h.getResponseCode() != 200) throw new java.io.IOException("HTTP " + h.getResponseCode());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < 256 * 1024) out.write(buf, 0, n);
            }
            return JsonParser.parseString(out.toString("UTF-8")).getAsJsonObject().getAsJsonArray("replies");
        } finally {
            h.disconnect();
        }
    }
}
