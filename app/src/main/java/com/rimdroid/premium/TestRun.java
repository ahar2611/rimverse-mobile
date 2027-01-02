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
 * at 3x and zoomed all the way out from the beginning. With RIMVERSE_TEST_MENU=1 no save opens: it stays in the main
 * menu for its seconds and closes. Null in every other game.
 *
 * <p>The same run is the phone test a player starts ({@link PhoneTest}), in every build: in the test colony, without
 * leaving the game, and it also looks at the picture, at what the graphics driver refused and at heat and battery.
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
        /** The game's picture as it is drawn, before the phone stretches it over the screen. */
        default void picture(File to) { }
        /** A finger on the map from its middle: so far sideways and up (parts of the screen's height) in so many ms, 0 and 0 = it rests there.
         *  landsAfter: so many ms after it lifted another one lands and rests for a moment, 0 = none. */
        default void slide(float right, float up, int ms, int landsAfter) { }
        /** A small copy of the game's picture ({@link PictureCheck}), on any thread; nothing comes when it can't be had. */
        default void look(java.util.function.Consumer<int[]> then) { }
        /** What the graphics driver refused so far: submits, pictures, pipelines, memory, the first error's number. Null = not known. */
        default int[] refused() { return null; }
        /** What the busier of the game's and the drawing thread did since the last call, in ns of the fastest core; -1 = not known. */
        default long work() { return -1; }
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
    private static final int STANDS = 180;            // seconds without a colony after the start is over: a mod's own window waits for a tap
    private static final int WARMTH = 20;            // seconds between two lines about how warm the phone is
    static final String LEFT = "# left the game\n", GONE = "# the phone closed the game while another app was open\n";

    public static final int LOOK_WIDTH = PictureCheck.WIDTH, LOOK_HEIGHT = PictureCheck.HEIGHT;
    private static final int LOOK = 10;              // seconds between two looks at the picture
    static final String STOPPED = "# stopped: ", LOOKED = "# look: ", REFUSED = "# graphics: ";

    /** A phone test: a player started it. */
    private final boolean player;
    private final PictureCheck picture = new PictureCheck();
    private int lookAt;
    private String refused = "";
    private volatile boolean stopped;
    private String partNow = "start";
    private final File out;
    private final PowerManager power;
    private final Context app;
    private final boolean pictures;                  // RIMVERSE_TEST_PICTURE: one of the colony, one from far out, one with Build open
    private String pictured = "";
    private int warmthAt = -WARMTH;
    private final int seconds, limit, away, awayMb;
    private final boolean opens, far, menu;
    private final int slides, crashAt;               // crashAt: -1 = not on purpose
    private int slowedAt = -10, slidesMade;
    private int openAt = -1, opened;                 // when the last one was tapped, and how many so far
    private final boolean gone;                      // the phone closed the game while it was away, and this one came after it
    private volatile int leftAt = -1, backAt = -1;
    private int tapAt = -1, tapFrom, taps;           // after coming back: when a finger was on a speed, and what the speed was
    private boolean tapWorked;
    private final long began = System.nanoTime();
    private int startedAt = -1;
    private int colonyAt = -1, lastPress = -10, pressedPart = -1, scrolls;
    private boolean slid;
    private long lastFrames = -1, lastStutters = -1, lastNs;

    private TestRun(Context c, int seconds, int limit, int away, int awayMb, String env, boolean player) {
        app = c;
        this.player = player;
        opens = opens(env);
        far = far(env);
        menu = menu(env);
        pictures = has(env, "RIMVERSE_TEST_PICTURE=1");
        slides = slides(env);
        crashAt = crashAt(env);
        this.seconds = seconds;
        this.limit = limit;
        this.away = away;
        this.awayMb = awayMb;
        out = file(c);
        power = c.getSystemService(PowerManager.class);
        File dir = out.getParentFile();
        if (dir != null) dir.mkdirs();
        gone = !player && closedWhileAway(read(out));
        if (gone) { write(GONE + "# done\n", true); return; }   // the numbers so far stay
        write("sec,part,fps,stutters,speed,memMb,swapMb,freeMb,heat" + (player ? ",workUs" : "") + "\n", false);
        String samples = word(env, "RIMVERSE_SAMPLES");
        if (samples != null) try {   // in src/testapp, which players' builds don't have
            Class.forName("com.rimdroid.premium.StartSamples").getDeclaredMethod("begin", Context.class, String.class).invoke(null, c, samples);
        } catch (Throwable t) {
            Log.w(TAG, "no samples of this start", t);
        }
    }

    /** What the game wrote, one line a second. */
    static File file(Context c) { return new File(new File(c.getFilesDir(), "test-run"), "run.csv"); }

    public static TestRun of(Context c, Intent i) {
        PhoneTest.Kind kind = PhoneTest.asked(i);
        if (kind != null) return new TestRun(c.getApplicationContext(), kind.seconds, PhoneTest.LIMIT, 0, 0, kind.env, true);
        int s = BuildConfig.TEST_APP && i != null ? i.getIntExtra(EXTRA_SECONDS, 0) : 0;
        return s > 0 ? new TestRun(c.getApplicationContext(), s, i.getIntExtra(EXTRA_LIMIT, 900),
                i.getIntExtra(EXTRA_AWAY, 0), i.getIntExtra(EXTRA_AWAY_MB, 0), i.getStringExtra(EXTRA_ENV), false) : null;
    }

    /** A phone test, which the player can stop. */
    public boolean byPlayer() { return player; }

    /** The colony is up, so the time left is known. */
    public boolean inColony() { return colonyAt >= 0; }

    /** Seconds until it is over, once the colony is up. */
    public int left() {
        int sec = (int) ((System.nanoTime() - began) / 1_000_000_000L);
        return Math.max(0, colonyAt + length() - sec);
    }

    /** Seconds all of it takes in the colony. */
    public int length() { return SETTLE + seconds + (opens ? opensFor() : 0) + slides; }

    /** What it does right now, in the words of its lines. */
    public String part() { return partNow; }

    /** Ends a phone test early; the first reason counts. The caller closes the game. */
    public synchronized void stop(String why) {
        if (stopped) return;
        stopped = true;
        write(STOPPED + why + "\n", true);
        Log.i(TAG, "stopped: " + why);
    }

    /** The environment field with the lab's own part behind it, which wins. Rimverse Test only. */
    public static String env(Intent i, String field) {
        String more = BuildConfig.TEST_APP && i != null ? i.getStringExtra(EXTRA_ENV) : null;
        return more == null ? field : (field == null ? "" : field + " ") + more;
    }

    static boolean opens(String env) { return has(env, "RIMVERSE_TEST_OPEN=1"); }

    /** What a word like NAME=85 says, the last one if there are more. Null without it. */
    public static String word(String env, String name) {
        String found = null;
        if (env != null) for (String w : env.trim().split("\\s+")) if (w.startsWith(name + "=")) found = w.substring(name.length() + 1);
        return found;
    }

    /** Seconds of fingers sliding over the map, 0 = none. */
    static int slides(String env) {
        try { return Math.max(0, Integer.parseInt(String.valueOf(word(env, "RIMVERSE_TEST_SLIDES")))); }
        catch (NumberFormatException e) { return 0; }
    }

    /** RIMVERSE_TEST_CRASH=20: the game goes away after 20 seconds unless the graphics are lowered, to try what the test does then. */
    static int crashAt(String env) {
        String at = word(env, "RIMVERSE_TEST_CRASH");
        return at == null || "battery".equals(word(env, "RIMVERSE_TEST_PRESET")) ? -1 : Integer.parseInt(at);
    }

    static boolean far(String env) { return has(env, "RIMVERSE_TEST_FAR=1"); }

    /** No colony at all: the main menu, where a phone's graphics driver meets the planet and the stars for the first time. */
    static boolean menu(String env) { return has(env, "RIMVERSE_TEST_MENU=1"); }

    /** The menu was there long enough. {@code startedAt}: -1 = the game still loads. */
    static boolean menuSeen(int startedAt, int sec, int seconds) { return startedAt >= 0 && sec >= startedAt + SETTLE + seconds; }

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

    /** The game's own word that its start is over: the menu, a colony or a window that waits is on the screen. Before {@link #tick}. */
    public void started() {
        if (startedAt < 0) startedAt = (int) ((System.nanoTime() - began) / 1_000_000_000L);
    }

    /** Nobody here can close a mod's own window, and the save behind it never loads: the next start is worth more than the wait. */
    static boolean stands(int startedAt, int sec) { return startedAt >= 0 && sec >= startedAt + STANDS; }

    /**
     * Call once a second; true when the run is over. {@code speed}: 0 paused, 1 to 4, below 0 not known.
     * {@code frames}/{@code stutters}: the engine's counts so far, -1 when unknown.
     */
    public boolean tick(long frames, long stutters, boolean inColony, int speed, Hands hands) {
        if (gone || stopped) return true;
        long now = System.nanoTime();
        int sec = (int) ((now - began) / 1_000_000_000L);
        if (crashAt >= 0 && sec >= crashAt) {
            Log.i(TAG, "a crash on purpose");
            android.os.Process.killProcess(android.os.Process.myPid());
        }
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
            if (part == 2 && (speed == 3 || slid && sec - lastPress >= 6) && scrolls < 12) { scrolls++; hands.scroll(-3f); }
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
            partNow = backAt >= 0 ? "back" : leftAt >= 0 ? "leaving" : colonyAt < 0 ? (menu && startedAt >= 0 ? "menu" : "start") : part >= 0 ? PARTS[part] : sliding ? "slides" : opened > 0 ? OPENS[opened - 1] : "settle";
            line(sec, partNow, (frames - lastFrames) / dt, lastStutters < 0 ? 0 : Math.max(0, stutters - lastStutters), speed,
                    player ? workUs(hands.work(), frames - lastFrames) : -1);
        }
        if (player) watch(sec, part >= 0 && speed > 0 && frames > lastFrames && lastFrames >= 0, hands);
        if (stopped) return true;
        lastFrames = frames;
        lastStutters = stutters;
        lastNs = now;
        if (pictures && colonyAt >= 0 && leftAt < 0) picture(sec, hands);
        if (pictures && menu && pictured.isEmpty() && menuSeen(startedAt, sec, 0)) { pictured = "menu"; hands.picture(new File(pictureDir(app), "menu.png")); }
        warmth(sec);
        if (menu) {
            boolean seen = menuSeen(startedAt, sec, seconds);
            if (!seen && sec < limit) return false;
            write(seen ? "# done\n" : "# no menu\n", true);
            Log.i(TAG, seen ? "done, the menu stood for " + (sec - startedAt) + " s" : "gave up: no menu after " + sec + " s");
            return true;
        }
        boolean played = colonyAt >= 0 && sec >= slidesAt + slides;
        if (played && away > 0 && leftAt < 0 && sec < limit) {
            leftAt = sec;
            write(LEFT, true);
            Log.i(TAG, "leaving for " + away + " s, " + awayMb + " MB");
            hands.leave(away, awayMb);
            watchAway(sec);
            return false;
        }
        boolean stands = !player && colonyAt < 0 && stands(startedAt, sec);   // a player's own test may still make its colony
        if (stands) said("PROBLEM: no colony " + STANDS + " s after the start was over, a window may wait in the main menu");
        boolean over = leftAt < 0 ? played || stands || sec >= limit : sec >= (backAt < 0 ? leftAt + away + 60 : backAt + BACK);
        if (over && tapAt >= 0 && !tapWorked) said("PROBLEM: " + taps + " taps after coming back did nothing, the speed is still " + speed);
        if (over) write(colonyAt >= 0 ? "# done\n" : "# no colony\n", true);
        if (over) Log.i(TAG, colonyAt >= 0 ? "done" : "gave up: no colony after " + sec + " s");
        return over;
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
                if (backAt < 0 && sec > from + 1) line(sec, "away", 0, 0, -1, -1);
            }
        }, "rd-test-away");
        t.setDaemon(true);
        t.start();
    }

    /** One frame's work in microseconds, -1 when not known. */
    static long workUs(long ns, long frames) { return ns < 0 || frames <= 0 ? -1 : ns / frames / 1000; }

    /** What only a phone test looks at, and what ends it before the phone suffers. */
    private void watch(int sec, boolean moves, Hands hands) {
        int[] no = hands.refused();
        if (no != null) {
            String now = no[0] + " " + no[1] + " " + no[2] + " " + no[3] + " " + no[4];
            if (!now.equals(refused)) write(REFUSED + (refused = now) + "\n", true);
        }
        if (colonyAt >= 0 && sec >= colonyAt + SETTLE / 2 && sec >= lookAt) {
            lookAt = sec + LOOK;
            hands.look(pixels -> {
                String saw;
                synchronized (picture) { saw = picture.look(pixels, moves); }
                if (!stopped) write(LOOKED + saw + "\n", true);
            });
        }
        if (heat() >= PowerManager.THERMAL_STATUS_SEVERE) stop(PhoneTest.HEAT);
        else if (sec % 10 == 0 && PhoneTest.batteryLow(app, PhoneTest.BATTERY_STOP)) stop(PhoneTest.BATTERY);
    }

    private void line(int sec, String part, double fps, long stutters, int speed, long workUs) {
        long[] mem = memory();
        String line = String.format(Locale.ROOT, "%d,%s,%.1f,%d,%d,%d,%d,%d,%d", sec, part, fps, stutters, speed, mem[0], mem[1], mem[2], heat()) + (player ? "," + workUs : "");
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
