package com.rimdroid;

import com.rimdroid.game.GameInstance;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Collects an instance's diagnostic logs into a single zip for sharing/support.
 *
 * <p>In our in-process setup box64 has no separate file — its output folds into Unity's
 * Player.log — so the most useful artifacts are Player.log + Player-prev.log (the
 * previous run, which often holds the crash). We also include box64.log / rimdroid.log
 * if present and Config/Prefs.xml (handy for resolution / settings issues), plus
 * exit_info.txt — the system's record of WHY our previous processes died (ANR / native
 * crash / LMK / user swipe), with the stored ANR thread dump when one exists. Missing
 * files are skipped silently.
 *
 * <p>One set for both ways out (Lanney, Dec 21): "Share instead" hands this zip to another app, and
 * "Send to devs", the report form and crash reports send the same zip to us, only cut to a size that
 * fits the report service. Personal details are taken out of every entry first ({@link LogScrub}).
 */
public final class LogExporter {

    /** Ship only this much of the end of a sigsegv_fault log (a fault storm can grow it to tens of MB). */
    private static final int SIGSEGV_TAIL_BYTES = 256 * 1024;
    private static final int NATIVE_LOG_TAIL_BYTES = 2 * 1024 * 1024;
    private static final int LOG_TAIL_BYTES = 4 * 1024 * 1024;
    /** A full tombstone is about 470 KB (90 KB zipped); a cut one can't be read at all. */
    private static final int TRACE_BYTES = 1024 * 1024;

    private LogExporter() {}

    public static final class Result {
        public final List<String> items = new ArrayList<>();
        public long bytes;
        public String error;
        public boolean ok() { return error == null && !items.isEmpty(); }
    }

    /** The zip at most {@code maxZip} bytes big: the oldest part of every long log goes first. Null when it can't be made. */
    public static byte[] fitted(android.content.Context ctx, GameInstance gi, int maxZip) {
        for (int cap = LOG_TAIL_BYTES; cap >= 32 * 1024; cap /= 2) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            Result r = export(ctx, gi, bo, cap);
            if (!r.ok()) return null;
            if (bo.size() <= maxZip) return bo.toByteArray();
        }
        return null;
    }

    public static Result export(android.content.Context ctx, GameInstance gi, OutputStream rawOut) {
        return export(ctx, gi, rawOut, LOG_TAIL_BYTES);
    }

    /** @param cap at most this much of the end of any one log */
    private static Result export(android.content.Context ctx, GameInstance gi, OutputStream rawOut, int cap) {
        Result r = new Result();
        if (gi == null) { r.error = "No game instance selected."; return r; }

        File gamePath = new File(gi.getGamePath());
        File userDir  = gi.getUserDataDir();
        File configDir = new File(userDir, "Config");

        // Global (not instance-scoped) uncaught-crash log — e.g. an in-app Steam download that
        // hard-crashed the app. Lives in the app's private files dir.
        File crashLog = new File(AppStorage.requireSingleton().getHomePath(),
                RimDroidApplication.CRASH_LOG);

        File[] candidates = {
                new File(userDir, "Player.log"),
                new File(userDir, "Player-prev.log"),
                new File(gamePath, "box64.log"),
                new File(gamePath, "rimdroid.log"),
                // box64 appends one line per SIGSEGV here (raw write(), so it survives a hard crash)
                // with the guest RIP/RSP, the native pc and the tid — often the only crash locator we
                // get, since rimdroid.log can lose its tail and a non-root app cannot read the system
                // tombstone. Written to $HOME = the instance dir. GameLauncher rotates it per launch
                // (.prev = the run before), and the copy below ships only the tail: the GC/dynarec
                // hotpage dance can repeat one fault endlessly (91 MB in a field report), and for a
                // crash locator only the end of the file matters.
                new File(gamePath, "sigsegv_fault.log"),
                new File(gamePath, "sigsegv_fault.prev.log"),
                // The native engine's own log (game.NativeLog): the game process's logcat for this run
                // and the one before, with the launch config at the top. Nothing else in this list
                // comes from that engine: rimdroid.log, box64.log and Player.log are the box64 launch's.
                new File(gamePath, com.rimdroid.game.NativeLog.FILE),
                new File(gamePath, com.rimdroid.game.NativeLog.PREV),
                new File(configDir, "Prefs.xml"),
                new File(configDir, "ModsConfig.xml"),   // active mods + load order — vital for mod/Harmony issues
                crashLog,
        };

        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(rawOut))) {
            String account = ctx == null ? null : com.rimdroid.premium.SteamAccount.accountName(ctx);
            // report.txt first: the one-page summary with the diagnosis (ReportSummary).
            if (ctx != null) text(zos, r, "report.txt", ReportSummary.build(ctx, gi), account);
            for (File f : candidates) {
                if (f == null || !f.isFile()) continue;
                // Tail cap for the per-fault SIGSEGV logs (see the candidates note above) and for
                // the native engine's logs (a long session is mostly frames; the end has the crash).
                int max = f.getName().startsWith("sigsegv_fault") ? SIGSEGV_TAIL_BYTES
                        : f.getName().startsWith("native_engine") ? NATIVE_LOG_TAIL_BYTES : LOG_TAIL_BYTES;
                text(zos, r, f.getName(), tail(f, Math.min(cap, max)), account);
            }
            addGame17Logs(zos, r, gamePath, userDir, cap, account);
            text(zos, r, "logcat.txt", logcat(cap), account);
            if (ctx != null) addExitInfo(ctx, zos, r, Math.min(cap, TRACE_BYTES), account);
        } catch (Exception e) {
            r.error = e.getMessage();
            return r;
        }
        if (r.items.isEmpty()) r.error = "No logs found yet (run the game first).";
        return r;
    }

    /** One text entry, scrubbed. */
    private static void text(ZipOutputStream zos, Result r, String name, String text, String account)
            throws java.io.IOException {
        put(zos, r, name, LogScrub.text(text, account).getBytes(StandardCharsets.UTF_8));
    }

    private static void put(ZipOutputStream zos, Result r, String name, byte[] data) throws java.io.IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(data);
        zos.closeEntry();
        r.bytes += data.length;
        r.items.add(name);
    }

    /** The end of a log, from a line's start; a file that can't be read says so. */
    private static String tail(File f, int max) {
        try (java.io.RandomAccessFile in = new java.io.RandomAccessFile(f, "r")) {
            long len = in.length(), from = Math.max(0, len - max);
            byte[] b = new byte[(int) (len - from)];
            in.seek(from);
            in.readFully(b);
            String s = new String(b, StandardCharsets.UTF_8);
            int nl = from > 0 ? s.indexOf('\n') : -1;
            return nl >= 0 ? s.substring(nl + 1) : s;
        } catch (java.io.IOException e) {
            return "cannot read " + f.getName() + ": " + e + "\n";
        }
    }

    /**
     * RimWorld 1.7 (Waylith on .NET) writes its own log to Logs/Player.log under the user data dir,
     * not where the box64 engine's Player.log is, plus dotnet.log (the runtime's) in the instance and
     * one crash-*.txt per crash. None of it was in the report: a Mali tester's broken icons came with
     * nothing from the game (2026-10-17). Entries are prefixed "rw17_" so they cannot clash with the
     * box64 engine's names; logs are tail-capped, and only the newest crash report goes in.
     */
    private static void addGame17Logs(ZipOutputStream zos, Result r, File gamePath, File userDir, int cap,
                                      String account) throws java.io.IOException {
        File logs = new File(userDir, "Logs");
        java.util.List<File> files = new java.util.ArrayList<>(java.util.Arrays.asList(
                new File(logs, "Player.log"), new File(logs, "Player-prev.log"), new File(gamePath, "dotnet.log"),
                new File(gamePath, ClrActivity.MEMORY_FILE),        // what the memory was made of, up to the end
                new File(gamePath, ClrActivity.MEMORY_FILE_PREV),
                new File(gamePath, "vk_bcdiag.log"),     // libvulkan.so's BC-conversion diagnosis (Mali)
                new File(gamePath, "vk_pipe.log")));     // libvulkan.so's pipeline/draw diagnosis (Mali icons)
        File[] crashes = new File(userDir, "Crashes").listFiles((d, n) -> n.startsWith("crash-") && n.endsWith(".txt"));
        if (crashes != null && crashes.length > 0) {
            File newest = crashes[0];
            for (File c : crashes) if (c.lastModified() > newest.lastModified()) newest = c;
            files.add(newest);
        }
        for (File f : files) if (f.isFile()) text(zos, r, "rw17_" + f.getName(), tail(f, cap), account);
    }

    /**
     * Adds the system's ApplicationExitInfo history (API 30+ == our minSdk): timestamp, process,
     * decoded reason (ANR / CRASH_NATIVE / LOW_MEMORY / USER_REQUESTED / ...), signal, and memory
     * at death for the last dozen deaths of our package's processes. For entries where the system
     * stored a trace (ANR thread dumps, native tombstones) the trace goes in as a file of its own, capped, so
     * a "game froze then closed" report carries the actual stack of the hang — the missing piece
     * in the map-generation-freeze reports, where Player.log ends mid-flight with no cause at all.
     * Capture failure is recorded inside the entry and never blocks the rest of the export.
     */
    private static void addExitInfo(android.content.Context ctx, ZipOutputStream zos, Result r, int traceCap,
                                    String account) throws java.io.IOException {
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US);
        StringBuilder sb = new StringBuilder(1024);
        List<byte[]> traces = new ArrayList<>();
        List<String> names = new ArrayList<>();
        try {
            android.app.ActivityManager am = (android.app.ActivityManager)
                    ctx.getSystemService(android.content.Context.ACTIVITY_SERVICE);
            List<android.app.ApplicationExitInfo> exits =
                    am.getHistoricalProcessExitReasons(ctx.getPackageName(), 0, 12);
            sb.append("Process exit history (newest first) for ").append(ctx.getPackageName())
              .append(" — Android ").append(android.os.Build.VERSION.RELEASE)
              .append(" / API ").append(android.os.Build.VERSION.SDK_INT).append('\n').append('\n');
            if (exits.isEmpty()) sb.append("(none recorded)\n");
            for (android.app.ApplicationExitInfo e : exits) {
                sb.append(fmt.format(new java.util.Date(e.getTimestamp())))
                  .append("  proc=").append(e.getProcessName())
                  .append("  reason=").append(exitReasonName(e.getReason()))
                  .append("  status=").append(e.getStatus()).append(signalName(e))
                  .append("  importance=").append(e.getImportance())
                  .append("  pss=").append(e.getPss()).append("kB rss=").append(e.getRss())
                  .append("kB\n");
                if (ReportSummary.isSilentMemoryKill(e)) sb.append("    probably killed for memory (this phone can't name it)\n");
                String d = e.getDescription();
                if (d != null && !d.isEmpty()) sb.append("    desc: ").append(d).append('\n');
                if (traces.size() >= 2) continue;   // the two most recent stored traces are plenty
                if (!ReportSummary.isOurs(ctx.getPackageName(), e.getProcessName())) continue;
                try (InputStream in = e.getTraceInputStream()) {
                    if (in == null) continue;
                    // An ANR's is text and stays readable when cut; a native crash's is a protobuf
                    // tombstone, which goes along whole or not at all.
                    boolean anr = e.getReason() == android.app.ApplicationExitInfo.REASON_ANR;
                    byte[] b = first(in, anr ? traceCap : traceCap + 1);
                    if (b.length == 0) continue;
                    if (!anr && b.length > traceCap) {
                        sb.append("    trace: too big to add\n");
                        continue;
                    }
                    String name = "exit_trace_" + (traces.size() + 1) + (anr ? ".txt" : ".pb");
                    traces.add(anr ? LogScrub.text(new String(b, StandardCharsets.UTF_8), account)
                            .getBytes(StandardCharsets.UTF_8) : LogScrub.binary(b, account));
                    names.add(name);
                    sb.append("    trace: ").append(name).append('\n');
                } catch (Exception ignored) { /* per-entry trace is best-effort */ }
            }
        } catch (Exception e) {
            sb.append("exit-info capture failed: ").append(e).append('\n');
        }
        text(zos, r, "exit_info.txt", sb.toString(), account);
        for (int i = 0; i < traces.size(); i++) put(zos, r, names.get(i), traces.get(i));
    }

    private static byte[] first(InputStream in, int max) throws java.io.IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while (bo.size() < max && (n = in.read(buf, 0, Math.min(buf.length, max - bo.size()))) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }

    private static String exitReasonName(int reason) {
        switch (reason) {
            case android.app.ApplicationExitInfo.REASON_ANR: return "ANR (hang)";
            case android.app.ApplicationExitInfo.REASON_CRASH: return "CRASH (java)";
            case android.app.ApplicationExitInfo.REASON_CRASH_NATIVE: return "CRASH_NATIVE";
            case android.app.ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "DEPENDENCY_DIED";
            case android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "EXCESSIVE_RESOURCE_USAGE";
            case android.app.ApplicationExitInfo.REASON_EXIT_SELF: return "EXIT_SELF";
            case android.app.ApplicationExitInfo.REASON_FREEZER: return "FREEZER";
            case android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "INITIALIZATION_FAILURE";
            case android.app.ApplicationExitInfo.REASON_LOW_MEMORY: return "LOW_MEMORY (LMK)";
            case android.app.ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "PERMISSION_CHANGE";
            case android.app.ApplicationExitInfo.REASON_SIGNALED: return "SIGNALED";
            case android.app.ApplicationExitInfo.REASON_USER_REQUESTED: return "USER_REQUESTED (swipe/force-stop)";
            case android.app.ApplicationExitInfo.REASON_USER_STOPPED: return "USER_STOPPED";
            case android.app.ApplicationExitInfo.REASON_OTHER: return "OTHER";
            default: return "UNKNOWN(" + reason + ")";
        }
    }

    /** Human name for the kill signal, appended after the raw status where it applies. */
    private static String signalName(android.app.ApplicationExitInfo e) {
        if (e.getReason() != android.app.ApplicationExitInfo.REASON_SIGNALED
                && e.getReason() != android.app.ApplicationExitInfo.REASON_CRASH_NATIVE) return "";
        switch (e.getStatus()) {
            case 3:  return " (SIGQUIT)";
            case 6:  return " (SIGABRT)";
            case 9:  return " (SIGKILL)";
            case 11: return " (SIGSEGV)";
            default: return "";
        }
    }

    /**
     * Recent logcat lines visible to this app UID. Android normally hides other apps' logs,
     * but Java, native and box64 output from RimDroid remains available. A capture failure is
     * said in the entry instead of preventing the regular log files from being exported.
     */
    private static String logcat(int cap) {
        Process process = null;
        try {
            process = new ProcessBuilder(
                    "logcat", "-b", "all", "-d", "-v", "threadtime", "-t", "8000")
                    .redirectErrorStream(true)
                    .start();
            String s;
            try (InputStream in = process.getInputStream()) {
                s = new String(first(in, 16 * 1024 * 1024), StandardCharsets.UTF_8);
            }
            int exitCode = process.waitFor();
            if (s.isEmpty()) return "logcat returned no accessible entries (exit " + exitCode + ").\n";
            return s.length() > cap ? s.substring(s.length() - cap) : s;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "logcat capture interrupted.\n";
        } catch (Exception e) {
            return "logcat capture failed: " + e + "\n";
        } finally {
            if (process != null) process.destroy();
        }
    }
}
