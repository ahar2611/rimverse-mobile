package com.rimdroid.premium;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.WindowManager;
import android.widget.TextView;

import com.rimdroid.AppStorage;
import com.rimdroid.BuildConfig;
import com.rimdroid.ClrActivity;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.game.DotnetEngine;
import com.rimdroid.game.GameInstance;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Rimverse Test's own start for a device lab (docs/device-lab-tests.md): Google's test phones open the app
 * with TEST_LOOP and nobody taps anything. It unpacks the game that was put on the phone next to it, opens
 * the newest save in it, lets it play ({@link TestRun}), starts it a second time, because the first start
 * after an install is the slowest one, and hands back what the game wrote down. Players' builds don't have
 * this class.
 */
public final class TestLoopActivity extends Activity {
    private static final String TAG = "RimverseTest";
    private static final File GAME_ZIP = new File("/data/local/tmp/rimverse-game.zip");
    /** Goes over the game if it is there: other mods, another save, without sending the whole game again. */
    private static final File EXTRA_ZIP = new File("/data/local/tmp/rimverse-extra.zip");
    /** How long each start plays in the colony. */
    private static final int[] PLAY_SECONDS = { 180, 60 };
    /** The game gives up after this long without the colony, unpacking not counted. */
    private static final int LIMIT_SECONDS = 720;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView text;
    private boolean resumed, handedBack, busy;
    /** The game came up over this page. Until then "no game process" only means that it is still starting. */
    private volatile boolean covered;
    private volatile long openedAt;
    private static final long NEVER_CAME_MS = 60_000;

    /** There while the game runs, with the start's number and the save's name in it: Android may drop this
     *  process for the game's sake and start it again after. */
    private File started() { return new File(getFilesDir(), "test-run/started"); }

    /** What the first start wrote down, kept because the second one writes over the game's own files. */
    private File firstStart() { return new File(getFilesDir(), "test-run/first-start.txt"); }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        text = new TextView(this);
        text.setTextSize(18);
        text.setPadding(60, 120, 60, 60);
        setContentView(text);
        covered = state != null && started().isFile();
        if (covered) return;   // the game is over: onResume hands back
        //noinspection ResultOfMethodCallIgnored
        started().delete();
        //noinspection ResultOfMethodCallIgnored
        firstStart().delete();
        //noinspection ResultOfMethodCallIgnored
        TestRun.file(this).delete();
        say("Rimverse Test " + BuildConfig.VERSION_NAME + "\n" + DeviceClass.summary(this));
        new Thread(this::begin, "rd-test-loop").start();
    }

    private void begin() {
        try {
            GameInstance gi = new GameInstance(AppStorage.DEFAULT_INSTANCE_NAME);
            File game = new File(gi.getGamePath());
            if (GAME_ZIP.canRead()) {
                long t = System.nanoTime();
                unpack(GAME_ZIP, game);
                say("Game unpacked in " + (System.nanoTime() - t) / 1_000_000_000L + " s");
            }
            if (EXTRA_ZIP.canRead()) {
                unpack(EXTRA_ZIP, game);
                say("Extra files unpacked, mods: " + names(new File(game, "Mods")));
            } else if (EXTRA_ZIP.exists()) throw new IOException("can't read " + EXTRA_ZIP);   // never run without them unnoticed
            if (new File(game, "test-pages.txt").isFile()) {   // no game: only the launcher's own pages
                ui.post(this::pages);
                return;
            }
            if (!DotnetEngine.isWaylith(gi) || !gi.missingCoreFiles().isEmpty())
                throw new IOException("no whole game here: " + GAME_ZIP + (GAME_ZIP.exists() ? " is there" : " is not there")
                        + ", missing " + gi.missingCoreFiles());
            BundledMobileUiMod.sync(getApplicationContext(), game);
            String save = newestSave(new File(gi.getUserDataDir(), "Saves"));
            if (save == null) throw new IOException("no save in the game's folder");
            if (LowMemory.low(DeviceResults.ramGb(this))) LowMemory.tryAnyway();   // as a player's "Try anyway" does
            open(gi, save, 1);
        } catch (Throwable t) {
            Log.e(TAG, "could not start", t);
            ui.post(() -> handBack("could not start: " + t));
        }
    }

    /** Mods between all others: the page a player's launcher closed on. */
    private static final String[] PAGES = { "mods", "home", "mods", "colonies", "mods", "store", "mods", "settings", "mods" };
    private static final int PAGE_MS = 7000;
    /** From this page on the phone is held upright, as most players hold it here. */
    private static final int UPRIGHT_FROM = 4;
    private Activity home;

    /** Opens the launcher as a player sees it right after the install and goes from page to page. A crash ends the
     *  whole run: the lab says so, and the last "page" line in the log names the page. */
    private void pages() {
        handedBack = true;   // nothing here waits for a game
        getApplication().registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity a) { if (a instanceof PremiumActivity) home = a; }
            @Override public void onActivityCreated(Activity a, Bundle b) { }
            @Override public void onActivityStarted(Activity a) { }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivityStopped(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
        startActivity(new Intent(this, PremiumActivity.class));
        ui.postDelayed(() -> page(0, new StringBuilder()), 12_000);
    }

    private void page(int n, StringBuilder done) {
        if (n == PAGES.length || home == null) {
            String s = "Rimverse Test " + BuildConfig.VERSION_NAME + "\n" + DeviceClass.summary(this) + "\n"
                    + (home == null ? "PROBLEM: the launcher did not open" : "pages opened:" + done) + "\n# done\n";
            Log.i(TAG, s);
            File dir = getExternalFilesDir(null);
            if (dir != null) try {
                Files.write(new File(dir, "lab-result.txt").toPath(), s.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                Log.w(TAG, "own result file not written: " + e);
            }
            if (home != null) home.finish();
            finish();
            return;
        }
        if (n == UPRIGHT_FROM && home.getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) {
            Log.i(TAG, "upright from here on");
            home.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            ui.postDelayed(() -> page(n, done), 5000);
            return;
        }
        int id = getResources().getIdentifier("pd_nav_" + PAGES[n], "id", getPackageName());
        android.view.View button = home.findViewById(id);
        Log.i(TAG, "page " + (n + 1) + " of " + PAGES.length + ": " + PAGES[n] + (button == null ? ", no button" : ""));
        if (button != null) button.performClick();
        ui.postDelayed(() -> page(n + 1, done.append(' ').append(PAGES[n])), PAGE_MS);
    }

    private void open(GameInstance gi, String save, int start) throws IOException {
        say("Start " + start + ": opening " + save);
        Intent i = DotnetEngine.launchIntent(this, gi)
                .putExtra(ClrActivity.EXTRA_LOAD_SAVE, save)
                .putExtra(TestRun.EXTRA_SECONDS, PLAY_SECONDS[start - 1])
                .putExtra(TestRun.EXTRA_LIMIT, LIMIT_SECONDS);
        covered = false;
        openedAt = SystemClock.elapsedRealtime();
        Files.deleteIfExists(TestRun.file(this).toPath());   // an earlier start's numbers must not pass for this one's
        File mark = started();
        Files.createDirectories(mark.getParentFile().toPath());
        Files.write(mark.toPath(), (start + "\n" + save).getBytes(StandardCharsets.UTF_8));
        ui.post(() -> startActivity(i));
    }

    /** The game closed: once more after a first start that reached the colony, else the results. */
    private void gameOver() {
        if (busy || handedBack) return;
        busy = true;
        new Thread(() -> {
            String problem = null;
            try {
                String[] mark = new String(Files.readAllBytes(started().toPath()), StandardCharsets.UTF_8).split("\n", 2);
                if (mark[0].equals("1") && reachedColony()) {
                    String first = written();
                    Files.write(firstStart().toPath(), first.getBytes(StandardCharsets.UTF_8));
                    toLog(1, first);
                    // The same save again, not one the first start may have saved by itself.
                    open(new GameInstance(AppStorage.DEFAULT_INSTANCE_NAME), mark[1], 2);
                    ui.post(() -> busy = false);
                    return;
                }
            } catch (Throwable t) {
                Log.e(TAG, "no second start", t);
                problem = "no second start: " + t;
            }
            String p = problem;
            ui.post(() -> handBack(p));
        }, "rd-test-next").start();
    }

    /** Why the last start isn't a whole one: the game went away before {@link TestRun} was done with it. */
    private String unfinished() {
        try {
            String all = new String(Files.readAllBytes(TestRun.file(this).toPath()), StandardCharsets.UTF_8);
            return all.contains("\n# done") ? null : "the game went away before the run was over";
        } catch (IOException e) {
            return "the game wrote nothing down";
        }
    }

    private boolean reachedColony() throws IOException {
        if (!TestRun.file(this).isFile()) return false;
        for (String l : Files.readAllLines(TestRun.file(this).toPath())) if (l.contains(",1x,")) return true;
        return false;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        ui.removeCallbacks(look);
        ui.postDelayed(look, 3000);
    }

    @Override protected void onPause() {
        resumed = false;
        if (started().isFile()) covered = true;
        ui.removeCallbacks(look);
        super.onPause();
    }

    /** In front again with the game's process gone: the game closed, by itself or not. */
    private final Runnable look = new Runnable() {
        @Override public void run() {
            if (!resumed || handedBack) return;
            if (!busy && started().isFile() && !InstanceShortcuts.isGameRunning(TestLoopActivity.this)
                    && (covered || SystemClock.elapsedRealtime() - openedAt > NEVER_CAME_MS)) gameOver();
            ui.postDelayed(this, 2000);
        }
    };

    private void handBack(String why) {
        if (handedBack) return;
        handedBack = true;
        new Thread(() -> {
            String problem = why;
            StringBuilder s = new StringBuilder("Rimverse Test " + BuildConfig.VERSION_NAME + "\n"
                    + DeviceClass.summary(this) + "\n");
            if (problem == null) problem = unfinished();
            if (problem != null) {
                s.append("PROBLEM: ").append(problem).append('\n');
                Log.w(TAG, "PROBLEM: " + problem);
            }
            boolean second = firstStart().isFile();
            if (second) add(s, "FIRST START", firstStart(), 4_000_000);
            String last = written();
            s.append("\n== ").append(second ? "SECOND START" : "FIRST START").append(" ==\n").append(last);
            toLog(second ? 2 : 1, last);
            // A copy of our own for the lab to pull: it no longer lets us write its file once Android dropped
            // this process while the game ran.
            File dir = getExternalFilesDir(null);
            if (dir != null) try {
                Files.write(new File(dir, "lab-result.txt").toPath(), s.toString().getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                Log.w(TAG, "own result file not written: " + e);
            }
            Uri to = getIntent().getData();
            if (to != null) try (OutputStream o = getContentResolver().openOutputStream(to)) {
                if (o != null) o.write(s.toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                Log.w(TAG, "result file not written: " + e);
            }
            //noinspection ResultOfMethodCallIgnored
            started().delete();
            ui.postDelayed(this::finish, 1000);
        }, "rd-test-result").start();
    }

    /** All that one start wrote down. */
    private String written() {
        File game = new File(new GameInstance(AppStorage.DEFAULT_INSTANCE_NAME).getGamePath());
        StringBuilder s = new StringBuilder();
        add(s, "every second", TestRun.file(this), 200_000);
        add(s, "session", new File(getFilesDir(), "device-results/session.json"), 20_000);
        add(s, "memory and screens", GameTrail.file(this), 40_000);
        add(s, "dotnet.log", new File(game, "dotnet.log"), 1_000_000);
        add(s, "Player.log", new File(game,
                "unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Logs/Player.log"), 1_000_000);
        return s.toString();
    }

    /** The short part in the phone's log too, which a lab always keeps (the seconds are there already). */
    private static void toLog(int start, String all) {
        Log.i(TAG, "| start " + start);
        int from = all.indexOf("== session"), end = all.indexOf("== dotnet.log", from);
        for (String l : all.substring(from, end).split("\n"))
            for (int i = 0; i < l.length(); i += 3000) Log.i(TAG, "| " + l.substring(i, Math.min(l.length(), i + 3000)));
    }

    /** The last {@code max} bytes of a file, under a heading. */
    private static void add(StringBuilder s, String name, File f, int max) {
        s.append("\n== ").append(name).append(" ==\n");
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long from = Math.max(0, r.length() - max);
            byte[] b = new byte[(int) (r.length() - from)];
            r.seek(from);
            r.readFully(b);
            s.append(new String(b, StandardCharsets.UTF_8)).append('\n');
        } catch (IOException e) {
            s.append("(none)\n");
        }
    }

    private static void unpack(File zip, File to) throws IOException {
        String root = to.getCanonicalPath() + File.separator;
        byte[] buf = new byte[1 << 17];
        try (ZipInputStream in = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip), 1 << 17))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                File f = new File(to, e.getName()).getCanonicalFile();
                if (!f.getPath().startsWith(root)) throw new IOException("bad name in the zip: " + e.getName());
                if (e.isDirectory()) { Files.createDirectories(f.toPath()); continue; }
                Files.createDirectories(f.getParentFile().toPath());
                try (OutputStream o = new FileOutputStream(f)) {
                    for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
                }
                // The newest save is picked by its date.
                //noinspection ResultOfMethodCallIgnored
                if (e.getTime() > 0) f.setLastModified(e.getTime());
            }
        }
    }

    private static String names(File dir) {
        String[] all = dir.list();
        if (all == null) return "none";
        java.util.Arrays.sort(all);
        return all.length + " (" + String.join(", ", all) + ")";
    }

    private static String newestSave(File dir) {
        File best = null;
        File[] all = dir.listFiles((d, n) -> n.endsWith(".rws"));
        if (all != null) for (File f : all) if (best == null || f.lastModified() > best.lastModified()) best = f;
        return best == null ? null : best.getName().substring(0, best.getName().length() - 4);
    }

    private void say(String s) {
        Log.i(TAG, s);
        ui.post(() -> text.append(s + "\n\n"));
    }
}
