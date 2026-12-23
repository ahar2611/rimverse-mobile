package com.rimdroid.premium;

import android.os.Debug;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;

/**
 * Says in the log what the app's main thread was doing when it didn't answer: for builds for tests only, and only while the
 * start picture is up. On a Galaxy S25 the bar stood still for 0.3 to 0.6 seconds about a second before the menu, with the main
 * thread late and nothing being drawn (Dec 23).
 *
 * <p>Each look gives the thread's state (R = running or waiting for a core, S = waits, D = the kernel holds it, for example for
 * memory), how long it ran and how long it waited for a core since it was last heard of, and the top of its Java stack.
 */
final class MainThreadWatch {
    private static final String TAG = "RimDroid/StartCover";
    private static final long LATE_MS = 150, LOOK_MS = 50;
    private static final int LOOKS = 12, FRAMES = 9;

    private final Handler h;
    private final Thread main = Looper.getMainLooper().getThread();
    private final String task = "/proc/self/task/" + android.os.Process.myPid() + "/";   // the main thread's id is the process's
    private volatile long aliveMs;
    private volatile boolean stopped;
    // Only on the handler's thread:
    private long pauseOf, ranNs, waitedNs, gcMs, lastLookMs;
    private int looks;
    private String lastStack = "";

    MainThreadWatch(Handler h) {
        this.h = h;
        h.postDelayed(this::look, LOOK_MS);
    }

    /** From the main thread: it's there. */
    void alive(long now) { aliveMs = now; }

    void stop() { stopped = true; }

    private void look() {
        if (stopped) return;
        long now = SystemClock.uptimeMillis(), since = aliveMs;
        if (since != 0) {
            if (now - since < LATE_MS) {
                if (looks > 0) Log.i(TAG, "main thread back after " + (since - pauseOf) + " ms, its garbage collection took " + (gcMs() - gcMs) + " ms");
                looks = 0;
                pauseOf = since;
                long[] t = times(read(task + "schedstat"));
                ranNs = t[0];
                waitedNs = t[1];
                gcMs = gcMs();
            } else if (looks < LOOKS) {
                looks++;
                long[] t = times(read(task + "schedstat"));
                String stack = top(main.getStackTrace(), FRAMES);
                Log.i(TAG, "main thread late " + (now - since) + " ms: state " + state(read(task + "stat"))
                        + ", ran " + (t[0] - ranNs) / 1_000_000L + " ms, waited for a core " + (t[1] - waitedNs) / 1_000_000L
                        + " ms, this look came after " + (now - lastLookMs) + " ms; " + (stack.equals(lastStack) ? "same place" : stack));
                lastStack = stack;
            }
        }
        lastLookMs = now;
        h.postDelayed(this::look, LOOK_MS);
    }

    private static long gcMs() {
        try { return Long.parseLong(Debug.getRuntimeStat("art.gc.blocking-gc-time")); } catch (RuntimeException e) { return 0; }
    }

    /** The first two numbers of schedstat: nanoseconds on a core, nanoseconds waiting for one. */
    static long[] times(String line) {
        long[] t = new long[2];
        String[] p = line.trim().split(" ");
        try {
            for (int i = 0; i < 2 && i < p.length; i++) t[i] = Long.parseLong(p[i]);
        } catch (NumberFormatException ignored) {}
        return t;
    }

    /** The state letter of a stat line; the name before it is in brackets and may hold anything. */
    static char state(String line) {
        int end = line.lastIndexOf(')');
        return end >= 0 && end + 2 < line.length() ? line.charAt(end + 2) : '?';
    }

    static String top(StackTraceElement[] stack, int frames) {
        if (stack.length == 0) return "no Java frames";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < stack.length && i < frames; i++) {
            StackTraceElement e = stack[i];
            String c = e.getClassName();
            b.append(i == 0 ? "" : " < ").append(c.substring(c.lastIndexOf('.') + 1)).append('.').append(e.getMethodName());
            if (e.getLineNumber() > 0) b.append(':').append(e.getLineNumber());
        }
        return b.toString();
    }

    private static String read(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String line = r.readLine();
            return line == null ? "" : line;
        } catch (java.io.IOException | RuntimeException e) {
            return "";
        }
    }
}
