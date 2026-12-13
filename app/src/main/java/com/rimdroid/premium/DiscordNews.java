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
import java.nio.charset.StandardCharsets;

/**
 * The newest post in the Discord server's announcements, for the Thrumbo page's news
 * (rimverse-bot GET /api/news: {"news":{"title","text","url","at","kind"}} or {"news":null}).
 * Read at most every 6 hours, kept in prefs; a failure keeps the last answer and shows nothing new.
 */
final class DiscordNews {
    private static final String TAG = "RimDroid/DiscordNews";
    private static final String ENDPOINT = "https://rimverse-bot.vercel.app/api/news";
    private static final long EVERY = 6L * 60 * 60 * 1000;
    /** Older announcements stay off the page: the Thrumbo brings news, not history. */
    private static final long FRESH = 30L * 24 * 60 * 60 * 1000;
    private static final String PREFS = "rd_discord_news";

    static final class Post {
        final String title, text, url, kind;
        final long at;
        Post(String title, String text, String url, String kind, long at) {
            this.title = title; this.text = text; this.url = url; this.kind = kind; this.at = at;
        }
    }

    private DiscordNews() {}

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    /** The last announcement read, or null when there is none or it is over 30 days old. */
    static Post latest(Context c) {
        SharedPreferences p = prefs(c);
        String title = p.getString("title", null);
        long at = p.getLong("at", 0);
        if (title == null || title.isEmpty() || at <= 0) return null;
        if (System.currentTimeMillis() - at > FRESH) return null;
        return new Post(title, p.getString("text", ""), p.getString("url", null), p.getString("kind", ""), at);
    }

    /** Asks the bot when the answer is older than 6 hours; then {@code done} on the main thread if it changed. */
    static void refreshIfDue(Context c, Runnable done) {
        SharedPreferences p = prefs(c);
        if (System.currentTimeMillis() - p.getLong("read", 0) < EVERY) return;
        p.edit().putLong("read", System.currentTimeMillis()).apply();   // one try at a time, even offline
        Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                JsonObject n = fetch();
                SharedPreferences.Editor e = prefs(app).edit();
                long before = prefs(app).getLong("at", 0);
                if (n == null) {
                    e.remove("title").remove("text").remove("url").remove("kind").remove("at");
                } else {
                    e.putString("title", str(n, "title")).putString("text", str(n, "text"))
                            .putString("url", str(n, "url")).putString("kind", str(n, "kind"))
                            .putLong("at", time(str(n, "at")));
                }
                e.apply();
                long after = n == null ? 0 : time(str(n, "at"));
                if (done != null && after != before)
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(done);
            } catch (Throwable t) {
                Log.i(TAG, "not read: " + t);
            }
        }, "rd-discord-news").start();
    }

    private static JsonObject fetch() throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        h.setConnectTimeout(10_000);
        h.setReadTimeout(15_000);
        h.setRequestProperty("Accept", "application/json");
        try {
            if (h.getResponseCode() != 200) throw new java.io.IOException("HTTP " + h.getResponseCode());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) > 0 && out.size() < 64 * 1024) out.write(buf, 0, r);
            }
            JsonObject root = JsonParser.parseString(out.toString(StandardCharsets.UTF_8.name())).getAsJsonObject();
            JsonElement n = root.get("news");
            return n != null && n.isJsonObject() ? n.getAsJsonObject() : null;
        } finally {
            h.disconnect();
        }
    }

    private static String str(JsonObject o, String key) {
        try { return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString().trim() : ""; }
        catch (RuntimeException e) { return ""; }
    }

    private static long time(String iso) {
        try { return java.time.Instant.parse(iso).toEpochMilli(); } catch (RuntimeException e) { return 0; }
    }

    /**
     * Where a tap goes: the post itself once the player has been sent to the server, the invite
     * before that (the post link says "no access" to someone who hasn't joined yet).
     */
    static String tapTarget(Context c, Post post) {
        String invite = CommunityLinks.load(c).get("discord");
        boolean sent = prefs(c).getBoolean("sent_to_server", false);
        if (post.url != null && post.url.startsWith("https://") && (sent || invite == null || invite.isEmpty()))
            return post.url;
        prefs(c).edit().putBoolean("sent_to_server", true).apply();
        return invite;
    }
}
