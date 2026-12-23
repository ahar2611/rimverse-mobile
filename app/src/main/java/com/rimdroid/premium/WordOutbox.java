package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.BuildConfig;
import com.rimdroid.LauncherPreferences;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Sends the wordings players suggest (L15): the launcher's own line, the new wording, the language, the
 * app version and the random install number, nothing else. Only after Send was tapped. A suggestion
 * waits on the phone while it is offline. Contract: data-api.md, "Wording suggestions".
 */
final class WordOutbox {
    private static final String TAG = "RimDroid/WordOutbox";
    private static final String ENDPOINT = "https://rimverse-bot.vercel.app/api/wording";
    private static final String KEY = "pd_words_waiting";
    private static final long KEEP = 14 * 24 * 3600_000L;
    private static final int MAX = 20;   // the server takes 20 a day from one install
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> new Thread(r, "rd-words"));

    enum Result { SENT, LATER, ENOUGH, REFUSED }

    private WordOutbox() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** Sends one suggestion; {@code then} hears on the main thread how it went. */
    static void send(Context context, WordMatch.Line line, String better, String lang, Consumer<Result> then) {
        Context c = context.getApplicationContext();
        JsonObject o = new JsonObject();
        o.addProperty("installId", ReportSender.installId());
        o.addProperty("app", "launcher");
        o.addProperty("lang", lang);
        JsonArray keys = new JsonArray();
        for (String k : line.keys) keys.add(k);
        o.add("keys", keys);
        o.addProperty("english", line.english);
        o.addProperty("now", line.now);
        o.addProperty("better", better);
        o.addProperty("appVersion", BuildConfig.VERSION_NAME.replace("-mobile", "") + " (" + BuildConfig.VERSION_CODE + ")");
        if (emulator()) o.addProperty("emulator", true);   // checked by the server, not kept
        IO.execute(() -> {
            Result r = post(o);
            if (r == Result.LATER) {
                keep(o);
                ReportJob.schedule(c);
            }
            new Handler(Looper.getMainLooper()).post(() -> then.accept(r));
        });
    }

    private static Result post(JsonObject o) {
        try {
            int code = JsonPost.send(ENDPOINT, o);
            Log.i(TAG, o.get("keys") + ": " + code);
            return code >= 500 ? Result.LATER : code == 429 ? Result.ENOUGH : code >= 400 ? Result.REFUSED : Result.SENT;
        } catch (IOException e) {
            return Result.LATER;
        }
    }

    private static synchronized JsonArray list() {
        try { return JsonParser.parseString(prefs().getString(KEY, "[]")).getAsJsonArray(); }
        catch (Throwable t) { return new JsonArray(); }
    }

    private static synchronized void keep(JsonObject o) {
        JsonArray w = list();
        JsonObject e = new JsonObject();
        e.addProperty("at", System.currentTimeMillis());
        e.add("body", o);
        w.add(e);
        while (w.size() > MAX) w.remove(0);
        prefs().edit().putString(KEY, w.toString()).apply();
    }

    private static synchronized void drop(JsonElement e) {
        JsonArray w = list();
        if (w.size() > 0 && w.get(0).equals(e)) w.remove(0);
        if (w.size() == 0) prefs().edit().remove(KEY).apply();
        else prefs().edit().putString(KEY, w.toString()).apply();
    }

    static boolean waiting() { return prefs().contains(KEY); }

    static void flush(Context c) {
        if (waiting()) IO.execute(WordOutbox::flushNow);
    }

    /** Sends what waits, oldest first, and stops at the first one that doesn't get through. */
    static void flushNow() {
        while (waiting()) {
            JsonArray w = list();
            if (w.size() == 0) { prefs().edit().remove(KEY).apply(); return; }
            JsonElement first = w.get(0);
            try {
                JsonObject e = first.getAsJsonObject();
                if (System.currentTimeMillis() - e.get("at").getAsLong() < KEEP
                        && post(e.getAsJsonObject("body")) == Result.LATER) return;
            } catch (RuntimeException ignored) { }   // a broken entry just goes
            drop(first);
        }
    }

    private static boolean emulator() {
        String h = Build.HARDWARE == null ? "" : Build.HARDWARE, p = Build.PRODUCT == null ? "" : Build.PRODUCT;
        return h.contains("ranchu") || h.contains("goldfish") || p.startsWith("sdk_");
    }
}
