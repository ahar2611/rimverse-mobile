package com.rimdroid.premium;

import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import android.util.Log;

import com.rimdroid.BuildConfig;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

/**
 * Rimverse Test only: a game that plays itself for a few minutes and writes down how it went, for phones
 * nobody can touch (docs/device-lab-tests.md; started by TestLoopActivity in src/testapp). Fed once a second by
 * ClrActivity in the game's process. The save plays at 1x, then 3x, then 3x zoomed all the way out; then
 * the game closes. Null in every other game.
 */
public final class TestRun {
    private static final String TAG = "RimverseTest";
    static final String EXTRA_SECONDS = "rimverse.test_seconds";
    static final String EXTRA_LIMIT = "rimverse.test_limit";

    /** What a player's fingers would do (ClrActivity's own input path). */
    public interface Hands {
        /** Taps a speed on the right rail (1 to 3); the game's speed keys do nothing while Mobile UI shows its rail. */
        void tapSpeed(int speed);
        /** Lands on the rail's speeds and slides down past the last one: 3x at any size of the screen's buttons. */
        void slideToFastest();
        void scroll(float dy);
    }

    private static final int SETTLE = 10;            // seconds in the colony before the first part counts
    private static final String[] PARTS = { "1x", "3x", "3x far" };
    private static final int[] SPEEDS = { 1, 3, 3 };

    private final File out;
    private final PowerManager power;
    private final int seconds, limit;
    private final long began = System.nanoTime();
    private int colonyAt = -1, lastPress = -10, pressedPart = -1, scrolls;
    private boolean slid;
    private long lastFrames = -1, lastStutters = -1, lastNs;

    private TestRun(Context c, int seconds, int limit) {
        this.seconds = seconds;
        this.limit = limit;
        out = file(c);
        power = c.getSystemService(PowerManager.class);
        File dir = out.getParentFile();
        if (dir != null) dir.mkdirs();
        write("sec,part,fps,stutters,speed,memMb,swapMb,freeMb,heat\n", false);
    }

    /** What the game wrote, one line a second. */
    static File file(Context c) { return new File(new File(c.getFilesDir(), "test-run"), "run.csv"); }

    public static TestRun of(Context c, Intent i) {
        int s = BuildConfig.TEST_APP && i != null ? i.getIntExtra(EXTRA_SECONDS, 0) : 0;
        return s > 0 ? new TestRun(c.getApplicationContext(), s, i.getIntExtra(EXTRA_LIMIT, 900)) : null;
    }

    /**
     * Call once a second; true when the run is over. {@code speed}: 0 paused, 1 to 4, below 0 not known.
     * {@code frames}/{@code stutters}: the engine's counts so far, -1 when unknown.
     */
    public boolean tick(long frames, long stutters, boolean inColony, int speed, Hands hands) {
        long now = System.nanoTime();
        int sec = (int) ((now - began) / 1_000_000_000L);
        if (inColony && colonyAt < 0) {
            colonyAt = sec;
            Log.i(TAG, "colony up after " + sec + " s");
        }
        int part = -1;
        if (colonyAt >= 0 && sec >= colonyAt + SETTLE)
            part = Math.min(PARTS.length - 1, (sec - colonyAt - SETTLE) * PARTS.length / Math.max(1, seconds));
        if (part >= 0) {
            int want = SPEEDS[part];
            // Each part's start: a tap, then (at 3x) the slide, which needs a few frames a second. A Mobile UI
            // that tells its speed (0 and up) is asked again until it is right.
            boolean first = pressedPart != part;
            if (speed != want && (first || speed >= 0 && sec - lastPress >= 6)) {
                pressedPart = part;
                lastPress = sec;
                slid = false;
                Log.i(TAG, "tap " + want + "x");
                hands.tapSpeed(want);
            } else if (want == 3 && !slid && speed != 3 && pressedPart == part && sec - lastPress >= 3) {
                slid = true;
                Log.i(TAG, "slide to 3x");
                hands.slideToFastest();
            }
            if (part == 2 && (speed == 3 || slid && sec - lastPress >= 6) && scrolls < 12) { scrolls++; hands.scroll(-3f); }
        }
        double dt = (now - lastNs) / 1e9;
        if (lastFrames >= 0 && frames >= lastFrames && dt > 0) {
            long[] mem = memory();
            String line = String.format(Locale.ROOT, "%d,%s,%.1f,%d,%d,%d,%d,%d,%d", sec,
                    colonyAt < 0 ? "start" : part < 0 ? "settle" : PARTS[part], (frames - lastFrames) / dt,
                    lastStutters < 0 ? 0 : Math.max(0, stutters - lastStutters), speed, mem[0], mem[1], mem[2], heat());
            write(line + "\n", true);
            Log.i(TAG, line);
        }
        lastFrames = frames;
        lastStutters = stutters;
        lastNs = now;
        boolean over = (colonyAt >= 0 && sec >= colonyAt + SETTLE + seconds) || sec >= limit;
        if (over) write(colonyAt >= 0 ? "# done\n" : "# no colony\n", true);
        if (over) Log.i(TAG, colonyAt >= 0 ? "done" : "gave up: no colony after " + sec + " s");
        return over;
    }

    private int heat() {
        try { return power == null ? -1 : power.getCurrentThermalStatus(); } catch (RuntimeException e) { return -1; }
    }

    private void write(String s, boolean append) {
        try (FileOutputStream o = new FileOutputStream(out, append)) {
            o.write(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.w(TAG, "not written: " + e);
        }
    }

    /** The game's memory in RAM and in swap, and what the phone has left, in MB (-1 not known). */
    private static long[] memory() {
        return new long[] { kb("/proc/self/status", "VmRSS:"), kb("/proc/self/status", "VmSwap:"), kb("/proc/meminfo", "MemAvailable:") };
    }

    private static long kb(String file, String key) {
        try {
            for (String l : Files.readAllLines(new File(file).toPath()))
                if (l.startsWith(key)) return Long.parseLong(l.replaceAll("[^0-9]", "")) / 1024;
        } catch (Exception ignored) { }
        return -1;
    }
}
