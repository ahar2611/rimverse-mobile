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
 * ClrActivity in the game's process. The save plays at 1x, then 3x, then 3x zoomed all the way out. Then
 * another app covers it for a while and takes memory, as a messenger with its keyboard does, and the game
 * comes back for some seconds before it closes. With RIMVERSE_TEST_OPEN=1 in the start's environment it also
 * opens the world and Build, each a first and a second time, before it leaves; with RIMVERSE_TEST_FAR=1 it is
 * at 3x and zoomed all the way out from the beginning. Null in every other game.
 */
public final class TestRun {
    private static final String TAG = "RimverseTest";
    static final String EXTRA_SECONDS = "rimverse.test_seconds";
    static final String EXTRA_LIMIT = "rimverse.test_limit";
    static final String EXTRA_AWAY = "rimverse.test_away", EXTRA_AWAY_MB = "rimverse.test_away_mb";
    static final String EXTRA_ENV = "rimverse.test_env";

    /** What a player's fingers would do (ClrActivity's own input path). */
    public interface Hands {
        /** Taps a speed on the right rail (1 to 3); the game's speed keys do nothing while Mobile UI shows its rail. */
        void tapSpeed(int speed);
        /** Lands on the rail's speeds and slides down past the last one: 3x at any size of the screen's buttons. */
        void slideToFastest();
        void scroll(float dy);
        /** Taps the left rail at this height (part of the screen's). */
        void tapLeft(float y);
        /** Another app comes up over the game for so long and takes so much memory. */
        void leave(int seconds, int mb);
        /** From now on: how long Android's main thread was held at the longest, in ms. */
        default void watchMain() { }
        default long longestHold() { return -1; }
        /** The game's picture as it is drawn, before the phone stretches it over the screen. */
        default void picture(File to) { }
        /** A finger on the map from its middle: so far sideways and up (parts of the screen's height) in so many ms, 0 and 0 = it rests there.
         *  landsAfter: so many ms after it lifted another one lands and rests for a moment, 0 = none. */
        default void slide(float right, float up, int ms, int landsAfter) { }
    }

    private static final int SETTLE = 10;            // seconds in the colony before the first part counts
    private static final String[] PARTS = { "1x", "3x", "3x far" };
    private static final int[] SPEEDS = { 1, 3, 3 };
    // What it opens, where on the left rail, and for how long. The world's button leads back to the colony too.
    private static final String[] OPENS = { "world", "colony", "build", "world 2", "colony 2", "build 2" };
    private static final float WORLD = 0.882f, BUILD = 0.296f;
    private static final float[] OPENS_AT = { WORLD, WORLD, BUILD, WORLD, WORLD, BUILD };
    private static final int[] OPENS_FOR = { 20, 10, 8, 10, 10, 8 };
    // RIMVERSE_TEST_SLIDES=SECONDS, at the very end at 1x: how far and how long each finger goes, one after the other. The last number: so many
    // ms after the finger is up the next one lands and rests, while the map may still glide.
    private static final float[][] SLIDES = { { -0.35f, 0f, 350, 0 }, { 0.35f, 0f, 350, 0 }, { 0f, 0.25f, 900, 0 }, { 0f, -0.25f, 900, 0 }, { 0f, 0f, 900, 0 },
            { -0.35f, 0.1f, 90, 0 }, { 0.35f, -0.1f, 90, 0 }, { -0.35f, 0.1f, 90, 250 }, { 0.35f, -0.1f, 90, 250 } };
    private static final int BACK = 20;              // seconds in the game again before the run is over
    private static final int WARMTH = 20;            // seconds between two lines about how warm the phone is
    static final String LEFT = "# left the game\n", GONE = "# the phone closed the game while another app was open\n";

    private final File out;
    private final PowerManager power;
    private final Context app;
    private final boolean pictures;                  // RIMVERSE_TEST_PICTURE: one of the colony, one from far out, one with Build open
    private String pictured = "";
    private int warmthAt = -WARMTH;
    private final int seconds, limit, away, awayMb;
    private final boolean opens, far;
    private final int slides;
    private int slowedAt = -10, slidesMade;
    private int openAt = -1, opened;                 // when the last one was tapped, and how many so far
    private final boolean gone;                      // the phone closed the game while it was away, and this one came after it
    private volatile int leftAt = -1, backAt = -1;
    private int tapAt = -1, tapFrom, taps;           // after coming back: when a finger was on a speed, and what the speed was
    private boolean tapWorked;
    private final long began = System.nanoTime();
    private int colonyAt = -1, lastPress = -10, pressedPart = -1, scrolls;
    private boolean slid;
    private int heldTapAt = -1, heldFrom, heldGoing; // a tap made while .NET stood still, the speed then, and how many seconds the game has gone on since
    private int tripAt = -1, tripGoing;              // out of the game and back within one standstill of .NET, and the seconds the game has gone on since
    private boolean heldTapWorked, tripDone;
    private boolean holds;                           // RIMVERSE_TEST_HOLD: .NET stands still once a minute, and a finger has to reach the game each second anyway
    private long lastFrames = -1, lastStutters = -1, lastNs;

    private TestRun(Context c, int seconds, int limit, int away, int awayMb, String env) {
        app = c;
        opens = opens(env);
        far = far(env);
        pictures = has(env, "RIMVERSE_TEST_PICTURE=1");
        slides = slides(env);
        this.seconds = seconds;
        this.limit = limit;
        this.away = away;
        this.awayMb = awayMb;
        out = file(c);
        power = c.getSystemService(PowerManager.class);
        File dir = out.getParentFile();
        if (dir != null) dir.mkdirs();
        gone = closedWhileAway(read(out));
        if (gone) { write(GONE + "# done\n", true); return; }   // the numbers so far stay
        write("sec,part,fps,stutters,speed,memMb,swapMb,freeMb,heat\n", false);
    }

    /** What the game wrote, one line a second. */
    static File file(Context c) { return new File(new File(c.getFilesDir(), "test-run"), "run.csv"); }

    public static TestRun of(Context c, Intent i) {
        int s = BuildConfig.TEST_APP && i != null ? i.getIntExtra(EXTRA_SECONDS, 0) : 0;
        if (s <= 0) return null;
        String env = i.getStringExtra(EXTRA_ENV);
        TestRun t = new TestRun(c.getApplicationContext(), s, i.getIntExtra(EXTRA_LIMIT, 900), i.getIntExtra(EXTRA_AWAY, 0), i.getIntExtra(EXTRA_AWAY_MB, 0), env);
        t.holds = env != null && env.contains("RIMVERSE_TEST_HOLD=");
        return t;
    }

    /** The environment field with the lab's own part behind it, which wins. Rimverse Test only. */
    public static String env(Intent i, String field) {
        String more = BuildConfig.TEST_APP && i != null ? i.getStringExtra(EXTRA_ENV) : null;
        return more == null ? field : (field == null ? "" : field + " ") + more;
    }

    static boolean opens(String env) { return has(env, "RIMVERSE_TEST_OPEN=1"); }

    /** What a word like NAME=85 says, the last one if there are more. Null without it. */
    static String word(String env, String name) {
        String found = null;
        if (env != null) for (String w : env.trim().split("\\s+")) if (w.startsWith(name + "=")) found = w.substring(name.length() + 1);
        return found;
    }

    /** Seconds of fingers sliding over the map, 0 = none. */
    static int slides(String env) {
        try { return Math.max(0, Integer.parseInt(String.valueOf(word(env, "RIMVERSE_TEST_SLIDES")))); }
        catch (NumberFormatException e) { return 0; }
    }

    static boolean far(String env) { return has(env, "RIMVERSE_TEST_FAR=1"); }

    private static boolean has(String env, String word) { return env != null && (" " + env + " ").contains(" " + word + " "); }

    /** Seconds all of it takes. */
    static int opensFor() {
        int all = 0;
        for (int s : OPENS_FOR) all += s;
        return all;
    }

    /** The game went away and never came back: Android ended it, and starts it anew when it is in front again. */
    static boolean closedWhileAway(String written) {
        return written.contains(LEFT) && !written.contains("# back") && !written.contains(GONE);
    }

    /**
     * Call once a second; true when the run is over. {@code speed}: 0 paused, 1 to 4, below 0 not known.
     * {@code frames}/{@code stutters}: the engine's counts so far, -1 when unknown.
     */
    public boolean tick(long frames, long stutters, boolean inColony, int speed, Hands hands) {
        if (gone) return true;
        long now = System.nanoTime();
        int sec = (int) ((now - began) / 1_000_000_000L);
        if (inColony && colonyAt < 0) {
            colonyAt = sec;
            Log.i(TAG, "colony up after " + sec + " s");
        }
        // No ticks come while the game is away, so the first one after a gap is the return.
        if (leftAt >= 0 && backAt < 0 && now - lastNs > 5_000_000_000L) {
            backAt = sec;
            write("# back after " + (sec - leftAt) + " s\n", true);
            Log.i(TAG, "back after " + (sec - leftAt) + " s");
        }
        if (holds) {
            long at = System.nanoTime();
            // It also puts the pointer in the middle of the screen. Not after a tap that still waits: at one picture a second
            // the game sees the lift and that way in one picture, and the button isn't let go where it was pressed.
            if (heldTapAt < 0) hands.scroll(0f);
            long ms = (System.nanoTime() - at) / 1_000_000;
            if (ms >= 200 || now - lastNs > 1_500_000_000L && lastNs != 0)
                write("# held: this touch took " + ms + " ms, " + (now - lastNs) / 1_000_000 + " ms since the last second\n", true);
            // Not in a colony's first seconds: the buttons aren't there yet. Once a tap has worked, the next standstill is for
            // going out and back: both in one would only ever be the tap.
            if (colonyAt >= 0 && leftAt < 0 && sec >= colonyAt + 20) {
                if (heldTapWorked && !tripDone && heldTapAt < 0) tripWhileHeld(sec, frames, hands);
                else tapWhileHeld(sec, frames, speed, hands);
            }
        }
        int part = -1;
        int slidesAt = colonyAt + SETTLE + seconds + (opens ? opensFor() : 0);
        boolean sliding = slides > 0 && leftAt < 0 && colonyAt >= 0 && sec >= slidesAt;
        if (leftAt < 0 && colonyAt >= 0 && sec >= colonyAt + SETTLE && !((opens || slides > 0) && sec >= colonyAt + SETTLE + seconds))
            part = far ? PARTS.length - 1 : Math.min(PARTS.length - 1, (sec - colonyAt - SETTLE) * PARTS.length / Math.max(1, seconds));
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
            if (part == 2 && (speed == 3 || slid && sec - lastPress >= 6) && scrolls < 12 && heldTapAt < 0) { scrolls++; hands.scroll(-3f); }   // the pointer stays on a tap that waits
        }
        if (opens && leftAt < 0 && colonyAt >= 0 && sec >= colonyAt + SETTLE + seconds
                && opened < OPENS.length && (opened == 0 || sec >= openAt + OPENS_FOR[opened - 1])) {
            openAt = sec;
            Log.i(TAG, "tap for " + OPENS[opened]);
            hands.tapLeft(OPENS_AT[opened++]);
        }
        if (backAt >= 0) tapAgain(sec, speed, hands);
        if (sliding) slide(sec, speed, hands);
        double dt = (now - lastNs) / 1e9;
        if (lastFrames >= 0 && frames >= lastFrames && dt > 0) {
            line(sec, backAt >= 0 ? "back" : leftAt >= 0 ? "leaving" : colonyAt < 0 ? "start" : part >= 0 ? PARTS[part] : sliding ? "slides" : opened > 0 ? OPENS[opened - 1] : "settle",
                    (frames - lastFrames) / dt, lastStutters < 0 ? 0 : Math.max(0, stutters - lastStutters), speed);
        }
        lastFrames = frames;
        lastStutters = stutters;
        lastNs = now;
        if (pictures && colonyAt >= 0 && leftAt < 0) picture(sec, hands);
        warmth(sec);
        boolean played = colonyAt >= 0 && sec >= slidesAt + slides;
        if (played && away > 0 && leftAt < 0 && sec < limit) {
            leftAt = sec;
            write(LEFT, true);
            Log.i(TAG, "leaving for " + away + " s, " + awayMb + " MB");
            hands.leave(away, awayMb);
            watchAway(sec);
            return false;
        }
        boolean over = leftAt < 0 ? played || sec >= limit : sec >= (backAt < 0 ? leftAt + away + 60 : backAt + BACK);
        if (over && tapAt >= 0 && !tapWorked) said("PROBLEM: " + taps + " taps after coming back did nothing, the speed is still " + speed);
        if (over) write(colonyAt >= 0 ? "# done\n" : "# no colony\n", true);
        if (over) Log.i(TAG, colonyAt >= 0 ? "done" : "gave up: no colony after " + sec + " s");
        return over;
    }

    /** A finger taps another speed while the game stands still: once it goes on, that has to have been a click. */
    private void tapWhileHeld(int sec, long frames, int speed, Hands hands) {
        if (heldTapAt < 0) {
            if (speed <= 0 || lastFrames < 0 || frames != lastFrames || sec - lastPress < 10) return;
            heldTapAt = sec;
            heldFrom = speed;
            heldGoing = 0;
            Log.i(TAG, "tap while the game stands still, the speed is " + speed);
            hands.tapSpeed(speed == 1 ? 3 : 1);
        } else if (lastPress > heldTapAt) heldTapAt = -1;   // our own tap came between
        else if (speed != heldFrom) {
            said("a tap made while the game stood still works: the speed went from " + heldFrom + " to " + speed + " within " + (sec - heldTapAt) + " s");
            heldTapAt = -1;
            heldTapWorked = true;
        } else if (frames != lastFrames && ++heldGoing >= 4) {
            said("PROBLEM: a tap made while the game stood still did nothing, the speed is still " + speed);
            heldTapAt = -1;
        }
    }

    /** Out of the game and back in a second while it stands still: it has to go on after that, and Android must never wait. */
    private void tripWhileHeld(int sec, long frames, Hands hands) {
        if (tripAt < 0) {
            if (lastFrames < 0 || frames != lastFrames || heldTapAt >= 0 || sec - lastPress < 3) return;
            tripAt = sec;
            Log.i(TAG, "out and back while the game stands still");
            hands.watchMain();
            hands.leave(1, 0);
        } else if (frames != lastFrames && ++tripGoing >= 5) {
            tripDone = true;
            said("out and back while the game stood still works: it goes on, " + (sec - tripAt) + " s later, and Android waited " + hands.longestHold() + " ms at the longest");
        } else if (sec - tripAt > 40) {
            tripDone = true;
            said("PROBLEM: out and back while the game stood still, and it doesn't go on; Android waited " + hands.longestHold() + " ms at the longest");
        }
    }

    /** Do touches still reach the game after coming back? It pauses itself when it comes back, so a finger on 1x has to start it. */
    private void tapAgain(int sec, int speed, Hands hands) {
        if (tapWorked || speed < 0) return;   // a Mobile UI that doesn't tell its speed can't answer
        if (tapAt >= 0 && speed != tapFrom) {
            tapWorked = true;
            said("a tap after coming back works: the speed went from " + tapFrom + " to " + speed + " within " + (sec - tapAt) + " s");
        } else if (sec >= (tapAt < 0 ? backAt + 4 : tapAt + 5) && taps < 3) {
            if (taps++ == 0) tapFrom = speed;
            tapAt = sec;
            Log.i(TAG, "tap after coming back, the speed is " + speed);
            hands.tapSpeed(tapFrom == 1 ? 3 : 1);
        }
    }

    /** The map close again and 1x, then a finger every other second. */
    private void slide(int sec, int speed, Hands hands) {
        if (scrolls > 0) {   // half the way back from "3x far", a notch a second
            hands.scroll(3f);
            scrolls -= 2;
        } else if (speed != 1 && sec - slowedAt >= 6) {
            slowedAt = sec;
            hands.tapSpeed(1);
        } else if (sec - slowedAt >= 2 && sec - lastPress >= 2) {
            lastPress = sec;
            float[] way = SLIDES[slidesMade++ % SLIDES.length];
            Log.i(TAG, "slide " + slidesMade + ": " + way[0] + ", " + way[1] + " in " + (int) way[2] + " ms" + (way[3] > 0 ? ", another finger " + (int) way[3] + " ms later" : ""));
            hands.slide(way[0], way[1], (int) way[2], (int) way[3]);
        }
    }

    /** One of each kind, in a second whose numbers don't matter or near a part's end: a slow phone writes on it for some seconds. */
    private void picture(int sec, Hands hands) {
        String what = opened > 0 ? (OPENS[opened - 1].equals("build") && sec >= openAt + 5 ? "build" : "")
                : sec >= colonyAt + SETTLE + seconds - 8 ? "far" : sec >= colonyAt + SETTLE - 3 && sec < colonyAt + SETTLE ? "map" : "";
        if (what.isEmpty() || pictured.contains(what)) return;
        pictured += what + " ";
        hands.picture(new File(pictureDir(app), what + ".png"));
    }

    static File pictureDir(Context c) { return new File(c.getFilesDir(), "test-run/pictures"); }

    /** The battery's own warmth, and how near Android is to slowing the phone down (1 = it does). */
    private void warmth(int sec) {
        if (sec - warmthAt < WARMTH) return;
        warmthAt = sec;
        Intent b = app.registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        float near = Float.NaN;
        try { if (power != null) near = power.getThermalHeadroom(0); } catch (RuntimeException ignored) { }
        said(String.format(Locale.ROOT, "warmth: battery %.1f C, %.2f of the way to slowing down",
                b == null ? 0f : b.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) / 10f, near));
    }

    private void said(String what) {
        write("# " + what + "\n", true);
        Log.i(TAG, what);
    }

    // The game gets no ticks while it is away, but its memory is what this part is about.
    private void watchAway(int from) {
        Thread t = new Thread(() -> {
            while (backAt < 0) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                int sec = (int) ((System.nanoTime() - began) / 1_000_000_000L);
                if (backAt < 0 && sec > from + 1) line(sec, "away", 0, 0, -1);
            }
        }, "rd-test-away");
        t.setDaemon(true);
        t.start();
    }

    private void line(int sec, String part, double fps, long stutters, int speed) {
        long[] mem = memory();
        String line = String.format(Locale.ROOT, "%d,%s,%.1f,%d,%d,%d,%d,%d,%d", sec, part, fps, stutters, speed, mem[0], mem[1], mem[2], heat());
        write(line + "\n", true);
        Log.i(TAG, line);
    }

    private static String read(File f) {
        try { return f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : ""; }
        catch (Exception e) { return ""; }
    }

    private int heat() {
        try { return power == null ? -1 : power.getCurrentThermalStatus(); } catch (RuntimeException e) { return -1; }
    }

    private synchronized void write(String s, boolean append) {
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
