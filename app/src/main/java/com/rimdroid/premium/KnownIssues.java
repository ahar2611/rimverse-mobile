package com.rimdroid.premium;

import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.BuildConfig;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * D9 "Is it this one?": the open bug posts on the Discord server that match what the player is
 * typing in the report form, and a one-tap +1 on one of them (rimverse-bot /api/issues).
 */
final class KnownIssues {
    private static final String TAG = "RimDroid/KnownIssues";
    private static final String ENDPOINT = "https://rimverse-bot.vercel.app/api/issues";

    static final class Issue {
        final String id, title, status, url;
        final int plusOnes;
        Issue(String id, String title, String status, String url, int plusOnes) {
            this.id = id; this.title = title; this.status = status; this.url = url; this.plusOnes = plusOnes;
        }
    }

    /** What a +1 came to. */
    static final class PlusOne {
        enum Kind { ADDED, ALREADY, GONE, REFUSED }
        final Kind kind;
        final String url, message;
        PlusOne(Kind kind, String url, String message) { this.kind = kind; this.url = url; this.message = message; }
    }

    private KnownIssues() {}

    /** Up to {@code max} matches, best first; empty when nothing matches or the bot can't be reached. */
    static List<Issue> match(String typed, int max) {
        List<Issue> out = new ArrayList<>();
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(ENDPOINT + "?q=" + URLEncoder.encode(typed, "UTF-8")).openConnection();
            h.setConnectTimeout(6_000);
            h.setReadTimeout(8_000);
            h.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
            if (h.getResponseCode() != 200) return out;
            JsonArray a = JsonParser.parseString(read(h.getInputStream())).getAsJsonObject().getAsJsonArray("issues");
            if (a == null) return out;
            for (JsonElement e : a) {
                JsonObject o = e.getAsJsonObject();
                String id = str(o, "id"), title = str(o, "title");
                if (id.isEmpty() || title.isEmpty()) continue;
                out.add(new Issue(id, title, str(o, "status"), str(o, "url"),
                        o.has("plusOnes") && !o.get("plusOnes").isJsonNull() ? o.get("plusOnes").getAsInt() : 0));
                if (out.size() >= max) break;
            }
        } catch (Exception e) {
            Log.i(TAG, "No matches: " + e);
        } finally {
            if (h != null) h.disconnect();
        }
        return out;
    }

    /** "This is it": a +1 on the issue, with the same device info a report carries. */
    static PlusOne plusOne(String issueId, JsonObject info) {
        JsonObject body = new JsonObject();
        body.addProperty("installId", ReportSender.installId());
        body.addProperty("id", issueId);
        for (String k : new String[] { "appVersion", "gameVersion", "device", "channel" })
            if (info != null && info.has(k)) body.add(k, info.get(k));
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(ENDPOINT).openConnection();
            h.setConnectTimeout(8_000);
            h.setReadTimeout(12_000);
            h.setDoOutput(true);
            h.setRequestMethod("POST");
            h.setRequestProperty("Content-Type", "application/json");
            h.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
            try (OutputStream o = h.getOutputStream()) { o.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
            int code = h.getResponseCode();
            String text = read(code < 400 ? h.getInputStream() : h.getErrorStream());
            JsonObject r = null;
            try { r = JsonParser.parseString(text).getAsJsonObject(); } catch (Exception ignored) { }
            if (code == 200) {
                boolean already = r != null && r.has("already") && r.get("already").getAsBoolean();
                return new PlusOne(already ? PlusOne.Kind.ALREADY : PlusOne.Kind.ADDED, r == null ? null : str(r, "url"), null);
            }
            if (code == 404) return new PlusOne(PlusOne.Kind.GONE, null, null);
            String msg = r == null ? null : str(r, "message");
            if (msg == null || msg.isEmpty()) msg = r == null ? null : str(r, "error");
            return new PlusOne(PlusOne.Kind.REFUSED, null, msg == null || msg.isEmpty() ? null : msg);
        } catch (Exception e) {
            Log.i(TAG, "+1 not sent: " + e);
            return new PlusOne(PlusOne.Kind.REFUSED, null, null);
        } finally {
            if (h != null) h.disconnect();
        }
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    private static String read(InputStream in) throws java.io.IOException {
        if (in == null) return "";
        try (InputStream i = in) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = i.read(buf)) > 0 && bo.size() < 256 * 1024) bo.write(buf, 0, n);
            return bo.toString("UTF-8");
        }
    }
}
