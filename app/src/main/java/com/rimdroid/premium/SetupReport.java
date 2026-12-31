package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.LauncherPreferences;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The steps of getting the first game ready (Dec 21, Lanney: "do all"): each one as it opens, how long
 * it took and which fixed error word stopped it (for a picked file also its kind, "windows" or "mod"): no names, paths or messages. Contract: report-api.md,
 * "Setup". It has no switch of its own (Dec 23, Lanney: "One switch, only in settings, and the welcome
 * to beta turns it on automatically"): "Share how the game runs" covers it ({@link DeviceResults}).
 * The steps wait on the phone until the player has closed a text that names them ({@link #fate}), and
 * while the phone is offline. Switched off, what waited goes away unsent.
 */
final class SetupReport {
    private static final String TAG = "RimDroid/SetupReport";
    private static final String ENDPOINT = "https://rimverse-bot.vercel.app/api/setup";
    private static final String KEY_WAITING = "pd_share_setup_waiting", KEY_ID = "pd_share_setup_id";
    static final String STEAM = "steam", GOG = "gog", COPY = "copy";
    private static final long DAY = 24 * 3600_000L, KEEP = 3 * DAY;

    /** One setup, from the first page to a game that is ready. No Android here: unit-tested. */
    static final class Run {
        static final int MAX = 30;   // the bot takes 40 a day from one install

        final long start;
        private final Set<String> seen = new HashSet<>();
        private String source, step;
        private boolean failed;
        private int sent;

        Run(long start) { this.start = start; }

        /** A step opened: what to send, or null when it was told already (approve and code can come again). */
        JsonObject enter(long now, String source, String step) {
            boolean same = step.equals(this.step) && !failed;
            this.source = source;
            this.step = step;
            failed = false;
            if (same || !seen.add(step) && !step.equals("approve") && !step.equals("code")) return null;
            return event(now, step, "enter", null);
        }

        JsonObject failed(long now, String error) { return failed(now, error, null); }

        /** The step that is open didn't work; once, until a step opens again. A retry tells its steps anew.
         *  {@code file}: what kind of file the picked one was ({@link GameFileKind#word}), or null. */
        JsonObject failed(long now, String error, String file) {
            if (step == null || failed) return null;
            failed = true;
            seen.clear();
            JsonObject o = event(now, step, "failed", error);
            if (o != null && file != null) o.addProperty("file", file);
            return o;
        }

        JsonObject done(long now) { return step == null ? null : event(now, "finish", "done", null); }

        private JsonObject event(long now, String step, String state, String error) {
            if (++sent > MAX && !"done".equals(state)) return null;
            JsonObject o = new JsonObject();
            o.addProperty("setup", start);
            o.addProperty("step", step);
            o.addProperty("state", state);
            o.addProperty("sec", Math.max(0, (now - start) / 1000));
            if (error != null) o.addProperty("error", error);
            o.addProperty("source", source);
            return o;
        }
    }

    /** The player stopped it. (Steam's library calls some of its own failures cancelled, too.) */
    static boolean cancelled(String message) {
        return message != null && message.toLowerCase(java.util.Locale.ROOT).contains("cancel")
                && !message.startsWith(com.rimdroid.SteamDownloadSpike.FAILED);
    }

    /** The fixed word for what went wrong. {@code file}: the game came from a file, not from Steam. */
    static String error(String message, boolean file, boolean sessionRejected) {
        String m = message == null ? "" : message;
        String l = m.toLowerCase(java.util.Locale.ROOT);
        if (cancelled(m)) return "cancelled";
        if (m.startsWith(PremiumSetup.NO_ROOM) || m.contains("ENOSPC") || l.contains("no space left")) return "no_room";
        if (sessionRejected) return "signin_refused";
        if (l.contains("could not connect") || l.contains("connection lost") || m.contains("ConnectFailed")
                || m.contains("NoConnection") || m.contains("UnknownHost") || l.contains("unable to resolve host")
                || l.contains("timeout") && !l.contains("auth error") || l.contains("timed out") || m.contains("SocketException")
                || m.contains("SSLException") || l.contains("connection abort") || l.contains("connection reset")) return "network";
        if (l.contains("auth error") || m.startsWith("logOn failed") || m.contains("InvalidPassword")
                || m.contains("RateLimitExceeded")) return "signin_refused";
        if (l.contains("not available from this account") || m.contains("NoLicense")) return "no_game";
        return file ? "bad_file" : "other";
    }

    private static Run run;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "rd-setup-report");
        t.setDaemon(true);
        return t;
    });

    private SetupReport() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    static final int DROP = 0, WAIT = 1, GO = 2;

    /** What happens to the steps kept on the phone. {@code told}: a text that names them was closed. */
    static int fate(boolean switchedOn, boolean welcomeDue, boolean told) {
        return !switchedOn ? DROP : told && DeviceResults.mayGo(true, welcomeDue) ? GO : WAIT;
    }

    private static int fate() {
        return fate(DeviceResults.switchedOn(), DeviceResults.betaWelcomeDue(), PlayedMods.told());
    }

    /** Sharing was switched off: nothing that waited goes either. */
    static synchronized void drop() {
        prefs().edit().remove(KEY_WAITING).remove(KEY_ID).apply();
        run = null;
    }

    /** A step of the first setup opened. Not for a second copy, or expansions added to a game. */
    static synchronized void enter(Context c, String source, String step) {
        SetupCount.step(c, step);
        if (!DeviceResults.switchedOn()) return;
        long now = System.currentTimeMillis();
        if (run == null) {
            if (HomeModel.hasGame()) return;
            // The app was closed halfway: the same setup goes on, for a day.
            long id = prefs().getLong(KEY_ID, 0);
            if (id <= 0 || now < id || now - id > DAY) prefs().edit().putLong(KEY_ID, id = now).apply();
            run = new Run(id);
        }
        add(c, run.enter(now, source, step));
    }

    static void failed(Context c, String error) { failed(c, error, null); }

    static synchronized void failed(Context c, String error, String file) {
        if (run != null && DeviceResults.switchedOn()) add(c, run.failed(System.currentTimeMillis(), error, file));
    }

    static synchronized void done(Context c) {
        SetupCount.step(c, SetupCount.FINISH);
        if (run == null) return;
        JsonObject e = run.done(System.currentTimeMillis());
        run = null;
        prefs().edit().remove(KEY_ID).apply();
        if (DeviceResults.switchedOn()) add(c, e);
    }

    private static void add(Context c, JsonObject event) {
        if (event == null || c == null) return;
        event.addProperty("appVersion", DeviceResults.appVersion());   // it may wait through an update
        JsonArray w = waiting();
        w.add(event);
        while (w.size() > 40) w.remove(0);
        prefs().edit().putString(KEY_WAITING, w.toString()).apply();
        flush(c);
    }

    private static JsonArray waiting() {
        try { return JsonParser.parseString(prefs().getString(KEY_WAITING, "[]")).getAsJsonArray(); }
        catch (Throwable t) { return new JsonArray(); }
    }

    /** Sends what waits, oldest first, in the background; stops at the first one that finds no network. */
    static void flush(Context context) {
        Context c = context.getApplicationContext();
        if (!prefs().contains(KEY_WAITING)) return;
        IO.execute(() -> {
            while (true) {
                JsonElement first;
                synchronized (SetupReport.class) {
                    int fate = fate();
                    if (fate == WAIT) return;
                    JsonArray w = waiting();
                    if (fate == DROP || w.size() == 0) { prefs().edit().remove(KEY_WAITING).apply(); return; }
                    first = w.get(0);
                }
                try {
                    JsonObject o = first.getAsJsonObject();
                    if (System.currentTimeMillis() - o.get("setup").getAsLong() < KEEP) {
                        int code = JsonPost.send(ENDPOINT, body(c, o));
                        if (code >= 500) return;   // the next step, or the next start, tries again
                        Log.i(TAG, o.get("step").getAsString() + " " + o.get("state").getAsString() + ": " + code);
                    }
                } catch (java.io.IOException e) {
                    return;
                } catch (RuntimeException ignored) { }   // a broken entry just goes
                synchronized (SetupReport.class) {
                    JsonArray w = waiting();
                    if (w.size() > 0 && w.get(0).equals(first)) w.remove(0);
                    prefs().edit().putString(KEY_WAITING, w.toString()).apply();
                }
            }
        });
    }

    private static JsonObject body(Context c, JsonObject event) {
        JsonObject o = event.deepCopy();
        OurPhone.sign(c, o);
        if (!o.has("appVersion")) o.addProperty("appVersion", DeviceResults.appVersion());
        if (AppUpdate.beta()) o.addProperty("channel", "beta");
        o.addProperty("device", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
        if (android.os.Build.VERSION.SDK_INT >= 31) o.addProperty("soc", android.os.Build.SOC_MODEL);
        int ram = DeviceResults.ramGb(c);
        if (ram > 0) o.addProperty("ramGb", ram);
        o.addProperty("android", android.os.Build.VERSION.RELEASE);
        return o;
    }
}
