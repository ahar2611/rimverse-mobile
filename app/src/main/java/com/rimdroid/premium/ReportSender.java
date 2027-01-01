package com.rimdroid.premium;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.BuildConfig;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.ModList;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

/**
 * Report a problem (D1): sends what the player wrote, a short info block, the game's log (gzipped,
 * scrubbed) and optionally a screenshot to the Rimverse bot, which posts it in the Discord
 * bug-reports forum. No secrets live here; the bot holds the Discord credentials.
 *
 * Contract: /api/report (multipart: report JSON, log = player.log.gz <= 2 MB, logs = logs.zip, the same
 * full set "Share instead" hands over, screenshot <= 1.5 MB, whole request < 4.4 MB). No network or a server error: the report waits in files/report-queue and
 * goes later (Home tries again), for up to 24 hours.
 */
final class ReportSender {
    private static final String TAG = "RimDroid/Report";
    static final String ENDPOINT = "https://rimverse-bot.vercel.app/api/report";
    private static final String KEY_INSTALL = "pd_report_install_id";
    private static final String KEY_NEXT_TRY = "pd_report_next_try";
    private static final int LOG_MAX = 2 * 1024 * 1024;
    private static final int DOTNET_TAIL = 96 * 1024;
    private static final int MEMORY_TAIL = 32 * 1024;     // about ten minutes
    private static final int LOGS_MAX = 3400 * 1024;
    /** The whole request: the report service takes at most 4.5 MB. */
    private static final int ALL_MAX = 4300 * 1024;
    private static final int SHOT_MAX = 1536 * 1024;
    private static final long QUEUE_MAX_AGE = 24L * 3600_000;

    /** What happened to a send. */
    static final class Outcome {
        enum Kind { SENT, QUEUED, REFUSED }
        final Kind kind;
        final String url;       // SENT: the Discord post
        final String message;   // REFUSED: the bot's own words (rate limit, bad request)
        final String code;      // SENT: the report's short code ("RV-7K3Q9M"), or null (a rating, an older bot)
        Outcome(Kind kind, String url, String message) { this(kind, url, message, null); }
        Outcome(Kind kind, String url, String message, String code) {
            this.kind = kind; this.url = url; this.message = message; this.code = code;
        }
    }

    private ReportSender() {}

    static String installId() {
        android.content.SharedPreferences p = LauncherPreferences.requireSingleton().getSharedPrefs();
        String id = p.getString(KEY_INSTALL, null);
        if (id == null) { id = UUID.randomUUID().toString(); p.edit().putString(KEY_INSTALL, id).apply(); }
        return id;
    }

    /** The info block, as shown in "What gets sent" and sent with the report. */
    static JsonObject info(Context c, GameInstance gi) { return info(c, gi, null); }

    /** {@code ran}: the mods the game ran with, when the list on disk is another one by now; null = the one on disk. */
    private static JsonObject info(Context c, GameInstance gi, java.util.List<String> ran) {
        JsonObject o = new JsonObject();
        // The exact version (Discord titles a beta report with it, e.g. "[0.4.0-beta.2] ..."), and
        // the beta channel for a pre-release build or with "Get beta updates" on (Beta tag).
        String version = BuildConfig.VERSION_NAME.replace("-mobile", "");
        o.addProperty("appVersion", version);
        o.addProperty("build", BuildConfig.VERSION_CODE);
        boolean pre = version.matches(".*-(alpha|beta|rc|pre)[.0-9]*$");
        o.addProperty("channel", pre || AppUpdate.beta() ? "beta" : "stable");
        String mod = gi != null ? modVersion(gi) : null;
        if (mod != null) o.addProperty("modVersion", mod);
        // The RimWorld build: a report counts against it when deciding whether a build goes to everyone.
        String game = gi != null ? com.rimdroid.GameBuilds.installedVersion(new java.io.File(gi.getGamePath())) : null;
        if (game != null) o.addProperty("gameVersion", game);
        o.addProperty("device", device());
        o.addProperty("android", android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")");
        if (android.os.Build.VERSION.SDK_INT >= 31 && !"unknown".equals(android.os.Build.SOC_MODEL))
            o.addProperty("chip", android.os.Build.SOC_MANUFACTURER + " " + android.os.Build.SOC_MODEL);
        try {
            android.app.ActivityManager am = c.getSystemService(android.app.ActivityManager.class);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            o.addProperty("ramGb", Math.round(mi.totalMem / 1073741824.0));
        } catch (Throwable ignored) { }
        try {
            com.rimdroid.GpuInfo g = com.rimdroid.GpuInfo.query();
            if (g != null && g.renderer != null) o.addProperty("gpuDriver", g.renderer);
        } catch (Throwable ignored) { }
        if (gi != null) {
            try {
                File dir = new File(gi.getGamePath());
                Map<String, ModList.Mod> mods = ModList.byId(ModList.installed(dir));
                JsonArray a = new JsonArray();
                for (String id : ModList.loadedOrder(ran != null ? ran : ModList.activeOrder(dir), mods)) {
                    ModList.Mod m = mods.get(id);
                    if (m != null && m.official) continue;
                    a.add(m != null && m.name != null ? m.name : id);
                    if (a.size() >= 300) break;
                }
                o.add("mods", a);
            } catch (Throwable ignored) { }
        }
        return o;
    }

    /** "Samsung SM-S938B". */
    static String device() { return cap(android.os.Build.MANUFACTURER) + " " + android.os.Build.MODEL; }

    private static String cap(String s) {
        return s == null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    static String modVersion(GameInstance gi) {
        File about = new File(gi.getGamePath(), "Mods/RimWorldMobileUI/About/About.xml");
        try {
            String x = new String(Files.readAllBytes(about.toPath()), StandardCharsets.UTF_8);
            java.util.regex.Matcher m = Pattern.compile("<modVersion>([^<]{1,40})</modVersion>").matcher(x);
            return m.find() ? m.group(1).trim() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    // ---- One-tap reports (Dec 19, beta.3): Send to devs, a crash, How did it run? ----

    static final String KIND_SEND = "send", KIND_CRASH = "crash", KIND_RATING = "rating";

    /**
     * Builds and sends a report of {@code kind} with no form: the phone's details, the last
     * session, and for send/crash the game's log (crash: also Android's trace of the crash, when
     * there is one). {@code extra} is added to the report JSON (crash object, rating, note). Queued
     * when offline, like the form's. Call off the UI thread; null when it couldn't be built.
     */
    static Outcome quick(Context c, GameInstance gi, String kind, JsonObject extra) {
        JsonObject report = new JsonObject();
        OurPhone.sign(c, report);
        report.addProperty("kind", kind);
        if (KIND_CRASH.equals(kind)) report.addProperty("area", "crash");
        else if (KIND_SEND.equals(kind)) report.addProperty("area", "performance");
        if (extra != null) for (Map.Entry<String, com.google.gson.JsonElement> e : extra.entrySet()) report.add(e.getKey(), e.getValue());
        // A run without extra mods is over by now, and the player's own list is back on disk.
        report.add("info", info(c, gi, KIND_CRASH.equals(kind) ? CrashWatch.crashMods() : null));
        JsonObject session = DeviceResults.sessionObject(c, KIND_SEND.equals(kind));
        if (KIND_CRASH.equals(kind) && CrashWatch.crashBackground() != null)
            session.addProperty("background", CrashWatch.crashBackground());
        report.add("session", session);
        // What a person sends says what they changed; an answer to "How did it run?" doesn't.
        if (!KIND_RATING.equals(kind)) {
            ChangedSettings.addTo(report, c, gi);
            ModHistory.addTo(report, gi);
        }
        File trace = KIND_CRASH.equals(kind) ? CrashWatch.traceFile(c) : null;
        File dir = build(c, gi, report, !KIND_RATING.equals(kind), null, trace);
        if (trace != null) trace.delete();
        if (dir == null) return null;
        Outcome o = sendBuilt(c, dir);
        if (o.kind == Outcome.Kind.QUEUED) ReportJob.schedule(c);
        return o;
    }

    /** A crash of the launcher itself: what went wrong, the phone and the full logs; nothing about the last game. */
    static Outcome launcherCrash(Context c, GameInstance gi, LauncherCrash crash) {
        JsonObject report = new JsonObject();
        OurPhone.sign(c, report);
        report.addProperty("kind", KIND_CRASH);
        report.addProperty("area", "launcher");
        report.add("crash", crash.json());
        report.add("info", info(c, gi));
        ChangedSettings.addTo(report, c, gi);
        ModHistory.addTo(report, gi);
        File trace = crash.trace(c);
        File dir = build(c, gi, report, true, null, trace);
        if (trace != null) trace.delete();
        if (dir == null) return null;
        Outcome o = sendBuilt(c, dir);
        if (o.kind == Outcome.Kind.QUEUED) ReportJob.schedule(c);
        return o;
    }

    static final int TRACE_MAX = 512 * 1024;

    // ---- Building a report on disk (so a queued one survives the app closing) ----

    /**
     * Writes the report into its own folder under files/report-queue: report.json, log gz, the
     * screenshot, Android's crash trace and the full set of logs in what room is left. Returns the folder, or null on failure. Call off the UI thread.
     */
    static File build(Context c, GameInstance gi, JsonObject report, boolean withLog, Uri screenshot, File trace) {
        File queue = new File(c.getFilesDir(), "report-queue");
        File dir = null;
        for (long t = System.currentTimeMillis(); dir == null; t++) {
            File d = new File(queue, String.valueOf(t));
            if (!d.exists()) dir = d;
        }
        // Ours until the caller's send() is over: Home's queue run starts at the same moment as the
        // crash sheet's send and took the same folder, so one crash was posted 3 times (Dec 20).
        if (!claim(dir)) return null;
        if (!dir.mkdirs()) { release(dir); return null; }
        try {
            // The bot can drop a repeat of the same report (one that went out while the phone gave
            // up waiting for the answer, then went again from the queue).
            report.addProperty("reportId", installId() + "-" + dir.getName());
            boolean game = !LauncherCrash.isIn(report);   // else the last game has nothing to do with it
            if (withLog && game) {
                report.add("exits", CrashWatch.exits(c));
                // The game the log is from: how it ran, its memory each minute and the last things it did.
                if (!report.has("session")) report.add("session", DeviceResults.sessionObject(c, false));
                GameTrail.addTo(report, report.has("crash") ? CrashWatch.trail(c) : GameTrail.read(GameTrail.file(c)), true);
            }
            write(new File(dir, "report.json"), new Gson().toJson(report).getBytes(StandardCharsets.UTF_8));
            if (withLog && game && gi != null) {
                byte[] log = gzLog(c, gi);
                if (log != null) write(new File(dir, "player.log.gz"), log);
            }
            if (screenshot != null) {
                byte[] shot = shrinkShot(c, screenshot);
                if (shot != null) write(new File(dir, "screenshot.jpg"), shot);
            }
            if (trace != null && trace.isFile() && trace.length() <= TRACE_MAX)
                try { Files.copy(trace.toPath(), new File(dir, "trace.gz").toPath()); } catch (Throwable e) { Log.w(TAG, "adding Android's trace: " + e.getClass().getSimpleName()); }
            if (withLog && gi != null) {
                long used = 0;
                File[] parts = dir.listFiles();
                if (parts != null) for (File f : parts) used += f.length();
                byte[] logs = null;   // a report without the full set beats no report
                try { logs = com.rimdroid.LogExporter.fitted(c, gi, (int) Math.min(LOGS_MAX, ALL_MAX - used)); }
                catch (Throwable t) { Log.w(TAG, "full logs left out: " + t); }
                if (logs != null) write(new File(dir, "logs.zip"), logs);
            }
            return dir;
        } catch (Throwable t) {
            Log.w(TAG, "cannot build the report: " + t);
            deleteTree(dir);
            release(dir);
            return null;
        }
    }

    /** Report folders being built or sent right now: never sent twice at once. */
    private static final java.util.Set<String> BUSY = new java.util.HashSet<>();

    private static boolean claim(File dir) {
        synchronized (BUSY) { return BUSY.add(dir.getAbsolutePath()); }
    }

    private static void release(File dir) {
        synchronized (BUSY) { BUSY.remove(dir.getAbsolutePath()); }
    }

    private static void write(File f, byte[] b) throws java.io.IOException {
        try (FileOutputStream out = new FileOutputStream(f)) { out.write(b); }
    }

    private static File userDir(GameInstance gi) {
        return new File(gi.getGamePath(), "unity3d/Ludeon Studios/RimWorld by Ludeon Studios");
    }

    /** The game's newest log, whether or not it is there. */
    static File playerLog(GameInstance gi) {
        File userDir = userDir(gi);
        File log = new File(userDir, "Player.log");
        return log.isFile() ? log : new File(userDir, "Logs/Player.log");
    }

    /**
     * The game's newest Player.log, last part only, then the error that closed it if the game wrote
     * one down, why .NET aborted ("Aborting process." leaves only native frames in Android's tombstone;
     * both CrashNote) and the end of the runtime's dotnet.log, scrubbed and gzipped to at most 2 MB.
     */
    private static byte[] gzLog(Context c, GameInstance gi) throws java.io.IOException {
        File log = playerLog(gi);
        File dotnet = new File(gi.getGamePath(), "dotnet.log");
        String error = com.rimdroid.CrashNote.error(userDir(gi), log);
        String runtime = error.isEmpty() ? "" : "\n\n===== the game's own crash note =====\n" + error;
        String words = com.rimdroid.CrashNote.lastWords(log);
        if (!words.isEmpty()) runtime += "\n\n===== why .NET ended the game =====\n" + words;
        if (dotnet.isFile()) runtime += "\n\n===== dotnet.log (last part) =====\n" + tail(dotnet, DOTNET_TAIL);
        File memory = new File(gi.getGamePath(), com.rimdroid.ClrActivity.MEMORY_FILE);   // a game Android killed says nothing itself
        if (memory.isFile()) runtime += "\n\n===== memory.log (last part) =====\n" + tail(memory, MEMORY_TAIL);
        if (!log.isFile() && runtime.isEmpty()) return null;
        int take = 6 * 1024 * 1024;   // text compresses ~5-10x; trimmed again below if needed
        for (int round = 0; round < 4; round++) {
            String text = scrub(c, (log.isFile() ? tail(log, take) : "") + runtime);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(bo)) { gz.write(text.getBytes(StandardCharsets.UTF_8)); }
            if (bo.size() <= LOG_MAX) return bo.toByteArray();
            take /= 2;
        }
        return null;
    }

    static String tail(File f, int max) throws java.io.IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long len = r.length();
            long from = Math.max(0, len - max);
            byte[] b = new byte[(int) (len - from)];
            r.seek(from);
            r.readFully(b);
            String s = new String(b, StandardCharsets.UTF_8);
            if (from > 0) { int nl = s.indexOf('\n'); if (nl >= 0) s = s.substring(nl + 1); }
            return s;
        }
    }

    /** Takes out the Steam account name, e-mails, Steam ids and anything that looks like a token. */
    static String scrub(Context c, String s) {
        return com.rimdroid.LogScrub.text(s, SteamAccount.accountName(c));
    }

    /** At most 1600 px on the long side, JPEG 85, under 1.5 MB. */
    private static byte[] shrinkShot(Context c, Uri uri) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = c.getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
            int longSide = Math.max(o.outWidth, o.outHeight);
            if (longSide <= 0) return null;
            o = new BitmapFactory.Options();
            o.inSampleSize = 1;
            while (longSide / (o.inSampleSize * 2) >= 1600) o.inSampleSize *= 2;
            Bitmap b;
            try (InputStream in = c.getContentResolver().openInputStream(uri)) { b = BitmapFactory.decodeStream(in, null, o); }
            if (b == null) return null;
            float scale = 1600f / Math.max(b.getWidth(), b.getHeight());
            if (scale < 1f) b = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * scale), Math.round(b.getHeight() * scale), true);
            for (int q = 85; q >= 50; q -= 10) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                b.compress(Bitmap.CompressFormat.JPEG, q, bo);
                if (bo.size() <= SHOT_MAX) return bo.toByteArray();
            }
            return null;
        } catch (Throwable t) {
            Log.w(TAG, "screenshot left out: " + t);
            return null;
        }
    }

    // ---- Sending ----

    /**
     * Sends a report {@link #build} made (still claimed by it, then let go). Sent or refused: its folder
     * is removed. Otherwise it stays queued.
     */
    static Outcome sendBuilt(Context c, File dir) {
        try {
            return sendClaimed(c, dir);
        } finally {
            release(dir);
        }
    }

    private static Outcome sendClaimed(Context c, File dir) {
        File json = new File(dir, "report.json"), log = new File(dir, "player.log.gz"), shot = new File(dir, "screenshot.jpg");
        File trace = new File(dir, "trace.gz"), logs = new File(dir, "logs.zip");
        try {
            Result r = post(json, log, shot, trace, logs);
            for (File extra : new File[]{ shot, logs })   // too big: once more without the picture, then the zip
                if (r.code == 413 && extra.isFile()) {
                    extra.delete();
                    r = post(json, log, shot, trace, logs);
                }
            JsonObject body = r.body != null ? parse(r.body) : null;
            if (r.code == 200) {
                String url = body != null && body.has("url") && !body.get("url").isJsonNull() ? body.get("url").getAsString() : null;
                String code = body != null && body.has("code") && !body.get("code").isJsonNull() ? body.get("code").getAsString() : null;
                if (code != null) ReportBook.sent(c, code, url, readJson(json));
                deleteTree(dir);
                return new Outcome(Outcome.Kind.SENT, url, null, code);
            }
            if (r.code == 429 || r.code == 400 || r.code == 413) {
                deleteTree(dir);
                return new Outcome(Outcome.Kind.REFUSED, null, body != null && body.has("message") ? body.get("message").getAsString() : null);
            }
            Log.w(TAG, "report kept for later: HTTP " + r.code);
        } catch (Throwable t) {
            Log.w(TAG, "report kept for later: " + t.getClass().getSimpleName());
        }
        return new Outcome(Outcome.Kind.QUEUED, null, null);
    }

    private static JsonObject readJson(File f) {
        try { return parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)); } catch (Throwable t) { return null; }
    }

    private static JsonObject parse(String s) {
        try { return JsonParser.parseString(s).getAsJsonObject(); } catch (Throwable t) { return null; }
    }

    private static final class Result { int code; String body; }

    private static Result post(File json, File log, File shot, File trace, File logs) throws java.io.IOException {
        String boundary = "----rimverse" + UUID.randomUUID().toString().replace("-", "");
        HttpURLConnection h = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        h.setConnectTimeout(15_000);
        h.setReadTimeout(30_000);
        h.setDoOutput(true);
        h.setRequestMethod("POST");
        h.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        h.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
        h.setChunkedStreamingMode(64 * 1024);
        try (OutputStream out = h.getOutputStream()) {
            part(out, boundary, "report", null, "application/json", Files.readAllBytes(json.toPath()));
            if (log.isFile()) part(out, boundary, "log", "player.log.gz", "application/gzip", Files.readAllBytes(log.toPath()));
            if (shot.isFile()) part(out, boundary, "screenshot", "screenshot.jpg", "image/jpeg", Files.readAllBytes(shot.toPath()));
            if (trace.isFile()) part(out, boundary, "trace", "trace.gz", "application/gzip", Files.readAllBytes(trace.toPath()));
            if (logs.isFile()) part(out, boundary, "logs", "logs.zip", "application/zip", Files.readAllBytes(logs.toPath()));
            out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        }
        Result r = new Result();
        r.code = h.getResponseCode();
        try (InputStream in = r.code < 400 ? h.getInputStream() : h.getErrorStream()) {
            if (in != null) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && bo.size() < 64 * 1024) bo.write(buf, 0, n);
                r.body = bo.toString("UTF-8");
            }
        } finally {
            h.disconnect();
        }
        return r;
    }

    private static void part(OutputStream out, String boundary, String name, String file, String type, byte[] data)
            throws java.io.IOException {
        StringBuilder sb = new StringBuilder("--").append(boundary).append("\r\n")
                .append("Content-Disposition: form-data; name=\"").append(name).append('"');
        if (file != null) sb.append("; filename=\"").append(file).append('"');
        sb.append("\r\nContent-Type: ").append(type).append("\r\n\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        out.write(data);
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Home: sends reports that waited for the network, oldest first, with growing pauses between
     * tries; drops ones older than a day. Returns how many went out. Call off the UI thread.
     */
    static int flushQueue(Context c) { return flushQueue(c, false); }

    /** @param online the system says a network is up (ReportJob), so skip the wait after a failed try. */
    static int flushQueue(Context c, boolean online) {
        if (!FLUSHING.compareAndSet(false, true)) return 0;   // Home and the network job at once
        try {
            return flushOnce(c, online);
        } finally {
            FLUSHING.set(false);
        }
    }

    private static final java.util.concurrent.atomic.AtomicBoolean FLUSHING = new java.util.concurrent.atomic.AtomicBoolean();

    private static int flushOnce(Context c, boolean online) {
        android.content.SharedPreferences p = LauncherPreferences.requireSingleton().getSharedPrefs();
        File[] dirs = new File(c.getFilesDir(), "report-queue").listFiles(File::isDirectory);
        if (dirs == null || dirs.length == 0) return 0;
        long now = System.currentTimeMillis();
        if (!online && now < p.getLong(KEY_NEXT_TRY, 0)) return 0;
        java.util.Arrays.sort(dirs, (a, b) -> a.getName().compareTo(b.getName()));
        int sent = 0;
        for (File d : dirs) {
            long made;
            try { made = Long.parseLong(d.getName()); } catch (NumberFormatException e) { made = 0; }
            if (now - made > QUEUE_MAX_AGE || !new File(d, "report.json").isFile()) { deleteTree(d); continue; }
            if (!claim(d)) continue;   // being built or sent elsewhere right now (the crash sheet's)
            Outcome o = sendBuilt(c, d);
            if (o.kind == Outcome.Kind.QUEUED) {
                long wait = Math.min(6 * 3600_000L, Math.max(60_000L, (now - made) / 2));
                p.edit().putLong(KEY_NEXT_TRY, now + wait).apply();
                if (!online) ReportJob.schedule(c);
                break;
            }
            if (o.kind == Outcome.Kind.SENT) sent++;
        }
        return sent;
    }

    static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    static String lower(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT); }
}
