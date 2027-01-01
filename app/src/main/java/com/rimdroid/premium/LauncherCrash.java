package com.rimdroid.premium;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.JsonObject;
import com.rimdroid.LauncherPreferences;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * A crash of the launcher itself (Dec 25: a player's Mods page closed the app, and nothing reached us because
 * {@link CrashWatch} only looks at how a game ended). The launcher's process writes down what went wrong before it
 * goes, and the next start offers to send it, on the same card as after a game's crash.
 */
public final class LauncherCrash {
    private static final String TAG = "RimDroid/LauncherCrash";

    /** The report's crash reasons, apart from the game's ({@link CrashWatch#reasonName}). */
    static final String REASON = "LAUNCHER_CRASH", REASON_NATIVE = "LAUNCHER_CRASH_NATIVE", REASON_ANR = "LAUNCHER_ANR";

    private static final String FILE = "launcher-crash.txt";
    private static final int STACK_MAX = 64 * 1024;
    /** A crash from longer ago isn't offered any more. */
    static final long KEEP_MS = 7 * 24 * 60 * 60_000L;

    private static final String KEY_SEEN = "pd_launcher_exit_seen";     // the newest of Android's records looked at
    private static final String KEY_QUIET = "pd_launcher_crash_quiet";  // "Send what happened" was turned off for it

    /** The page the launcher shows, for "where". */
    static volatile String page = "";

    final String reason;
    final String where;     // "ModsPage.fill", or "" when there is no stack
    final String summary;
    final long at;
    private final String stack;                  // a Java crash
    private final ApplicationExitInfo record;    // a native crash or a freeze

    /** Only one page failed, the app stayed open. */
    final boolean caught;

    private LauncherCrash(String reason, String where, String summary, long at, String stack, ApplicationExitInfo record, boolean caught) {
        this.caught = caught;
        this.reason = reason;
        this.where = where;
        this.summary = summary;
        this.at = at;
        this.stack = stack;
        this.record = record;
    }

    /** A page's failure that was caught: the app is still open, and its card comes right away. */
    static LauncherCrash of(Throwable t) {
        LauncherCrash c = read(write(System.currentTimeMillis(), page, Thread.currentThread().getName(), t));
        return new LauncherCrash(c.reason, c.where, c.summary, c.at, c.stack, null, true);
    }

    /** Test builds only: a file files/pretend-fail with this word in it makes this place fail, once. */
    static void pretend(Context c, String place) {
        if ((c.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
        File f = new File(c.getFilesDir(), "pretend-fail");
        if (!f.isFile()) return;
        try {
            if (!place.equals(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim())) return;
        } catch (java.io.IOException e) {
            return;
        }
        f.delete();
        throw new IllegalStateException("pretend: " + place);
    }

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    // ---- Before the process goes ----

    /** From the uncaught-exception handler of the launcher's own process: short, and it never throws. */
    public static void keep(File filesDir, String thread, Throwable t) {
        try (FileOutputStream out = new FileOutputStream(new File(filesDir, FILE))) {
            out.write(write(System.currentTimeMillis(), page, thread, t).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable e) { Log.w(TAG, "keeping the crash: " + e.getClass().getSimpleName()); }
    }

    /** One line about it ("time|page|where|what"), then the stack. */
    static String write(long at, String page, String thread, Throwable t) {
        StringWriter s = new StringWriter();
        t.printStackTrace(new PrintWriter(s, true));
        String stack = s.toString();
        if (stack.length() > STACK_MAX) stack = stack.substring(0, STACK_MAX / 2) + "\n...\n" + stack.substring(stack.length() - STACK_MAX / 2);
        Throwable cause = cause(t);
        return at + "|" + page + "|" + where(cause) + "|" + cause.getClass().getSimpleName() + "\nthread " + thread + "\n" + stack;
    }

    private static Throwable cause(Throwable t) {
        for (int i = 0; i < 20 && t.getCause() != null; i++) t = t.getCause();
        return t;
    }

    /** The first of our own methods in the stack, else the first of all: "ModsPage.fill". */
    static String where(Throwable t) {
        StackTraceElement[] all = t.getStackTrace();
        for (StackTraceElement e : all) if (e.getClassName().startsWith("com.rimdroid.")) return name(e);
        return all.length > 0 ? name(all[0]) : "";
    }

    private static String name(StackTraceElement e) {
        String c = e.getClassName();
        c = c.substring(c.lastIndexOf('.') + 1);
        int inner = c.indexOf('$');
        String m = e.getMethodName();
        // "lambda$refresh$3" is code written in refresh.
        if (m.startsWith("lambda$") && m.indexOf('$', 7) > 0) m = m.substring(7, m.indexOf('$', 7));
        return (inner > 0 ? c.substring(0, inner) : c) + "." + m;
    }

    // ---- The next start ----

    /** The launcher's last crash while its card wasn't closed yet, or null. Reads files: off the UI thread. */
    static LauncherCrash waiting(Context c) { return waiting(c, 0); }

    /** {@code from}: where Android's records are looked at from if none ever was, 0 for now on. */
    static LauncherCrash waiting(Context c, long from) {
        long now = System.currentTimeMillis();
        SharedPreferences p = prefs();
        LauncherCrash java = null;
        File f = new File(c.getFilesDir(), FILE);
        if (f.isFile()) {
            try { java = read(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)); } catch (Throwable ignored) { }
            if (java == null || now - java.at > KEEP_MS) { f.delete(); java = null; }
        }
        if (java != null) return java;
        // A native crash or a freeze says nothing itself: Android's record does. Only ones from now on.
        if (!p.contains(KEY_SEEN)) p.edit().putLong(KEY_SEEN, from > 0 ? from : now).apply();
        long seen = p.getLong(KEY_SEEN, now);
        try {
            ActivityManager am = c.getSystemService(ActivityManager.class);
            for (ApplicationExitInfo e : am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 16)) {   // newest first
                if (e.getTimestamp() <= seen || now - e.getTimestamp() > KEEP_MS) break;
                if (!c.getPackageName().equals(e.getProcessName())) continue;
                String reason = reason(e.getReason(), e.getImportance());
                if (reason != null) return new LauncherCrash(reason, "", summary(CrashWatch.describe(e), "", ""), e.getTimestamp(), null, e, false);
            }
        } catch (Throwable t) {
            Log.w(TAG, "cannot read how the launcher ended: " + t);
        }
        return null;
    }

    /** Null for an end that is no crash, or one nobody saw. Memory kills aren't the launcher's fault. */
    static String reason(int reason, int importance) {
        boolean seen = importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE;
        switch (reason) {
            case ApplicationExitInfo.REASON_CRASH: return REASON;
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return REASON_NATIVE;
            case ApplicationExitInfo.REASON_ANR: return seen ? REASON_ANR : null;
            default: return null;
        }
    }

    /** What {@link #write} wrote, or null. */
    static LauncherCrash read(String s) {
        int end = s.indexOf('\n');
        String[] w = end < 0 ? new String[0] : s.substring(0, end).split("\\|", -1);
        if (w.length != 4) return null;
        try {
            return new LauncherCrash(REASON, w[2], summary(w[3], w[2], w[1]), Long.parseLong(w[0]), s.substring(end + 1), null, false);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** At most 80 letters, for the post's title: "Launcher: NullPointerException in ModsPage.fill (mods)". */
    static String summary(String what, String where, String page) {
        String s = "Launcher: " + what + (where.isEmpty() ? "" : " in " + where) + (page.isEmpty() ? "" : " (" + page + ")");
        return s.length() > 80 ? s.substring(0, 80) : s;
    }

    /** Its card wasn't closed yet, on this screen or on one before it. */
    boolean open(Context c) {
        if (caught) return true;
        return stack != null ? new File(c.getFilesDir(), FILE).isFile() : prefs().getLong(KEY_SEEN, 0) < at;
    }

    /** The card was closed, whichever way: this one isn't offered again. */
    void answered(Context c) {
        if (caught) { prefs().edit().remove(KEY_QUIET).apply(); return; }
        new File(c.getFilesDir(), FILE).delete();
        prefs().edit().putLong(KEY_SEEN, System.currentTimeMillis()).remove(KEY_QUIET).apply();
    }

    /** The card's send switch, as {@link CrashWatch#sends}. */
    static boolean sends() { return !prefs().getBoolean(KEY_QUIET, TestApp.ON); }

    static void setSends(boolean on) { prefs().edit().putBoolean(KEY_QUIET, !on).apply(); }

    // ---- Its report ----

    /** The report API's "crash" object. */
    JsonObject json() {
        JsonObject o = new JsonObject();
        o.addProperty("reason", reason);
        String sig = record == null ? "" : CrashWatch.signalOf(record);
        if (!sig.isEmpty()) o.addProperty("signal", sig);
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        o.addProperty("at", f.format(new Date(at)));
        if (!where.isEmpty()) o.addProperty("where", where.length() > 120 ? where.substring(0, 120) : where);
        o.addProperty("summary", summary);
        return o;
    }

    /** Whether a report is about the launcher: then the last game's log and numbers have no place in it. */
    static boolean isIn(JsonObject report) {
        if (!report.has("crash") || !report.get("crash").isJsonObject()) return false;
        JsonObject crash = report.getAsJsonObject("crash");
        return crash.has("reason") && crash.get("reason").getAsString().startsWith("LAUNCHER_");
    }

    /** The stack (or Android's trace), names and tokens masked, gzipped; null when there is none. */
    File trace(Context c) {
        File f = new File(c.getCacheDir(), "launcher-trace.gz");
        f.delete();
        if (stack == null) {
            CrashWatch.keepTrace(c, record, f);
        } else {
            try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(new FileOutputStream(f))) {
                gz.write(ReportSender.scrub(c, stack).getBytes(StandardCharsets.UTF_8));
            } catch (Throwable t) {
                f.delete();
            }
        }
        return f.isFile() ? f : null;
    }
}
