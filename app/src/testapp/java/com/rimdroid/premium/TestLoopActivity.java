package com.rimdroid.premium;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.WindowManager;
import android.widget.TextView;

import com.rimdroid.AppStorage;
import com.rimdroid.BuildConfig;
import com.rimdroid.ClrActivity;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.LauncherPreferences;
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
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Rimverse Test's own start for a device lab (docs/device-lab-tests.md): Google's test phones open the app
 * with TEST_LOOP and nobody taps anything. It unpacks the game that was put on the phone next to it, opens
 * the newest save in it, lets it play ({@link TestRun}), starts it a second time, because the first start
 * after an install is the slowest one, and hands back what the game wrote down. With more than one extra zip on
 * the phone it does all that once for each, every time as after a new install. Players' builds don't have
 * this class.
 */
public final class TestLoopActivity extends Activity {
    private static final String TAG = "RimverseTest";
    private static final File GAME_ZIP = new File("/data/local/tmp/rimverse-game.zip");
    /** Goes over the game if it is there: other mods, another save, without sending the whole game again. */
    private static final String EXTRA_ZIP = "/data/local/tmp/rimverse-extra.zip";
    /** More checks in the same run: rimverse-extra-2.zip and so on, each over a fresh copy of the game. A number
     *  without a file below the highest one is a check of the game alone. */
    private static final int MOST_CHECKS = 3;
    /** The lab ends a run after 45 minutes and then nothing of it is sure, so no check begins that may not fit. */
    private static final long RUN_MS = 43 * 60_000L;
    /** Between two checks the phone rests, longer while it says it is hot. */
    private static final long REST_MS = 45_000, REST_MOST_MS = 240_000;
    /** The next check may take as long as the longest so far, but not more than two starts do: a check with six is no measure. */
    private static final long CHECK_MOST_MS = 12 * 60_000L;
    /** In the game's folder, from any of the zips: "fps" puts the frame-rate counter on the screen, "full" the whole
     *  performance bar, for a video that shows its own numbers. Without the file neither is there. */
    private static final String HUD_FILE = "test-hud.txt";
    /** How long each start plays in the colony. */
    private static final int[] PLAY_SECONDS = { 180, 60 };
    /** In the game's folder, from either zip: other lengths, one number a line, and with it how many starts there are (up to six). */
    private static final String PLAY_FILE = "test-play.txt";
    private static final String[] WHICH = { "FIRST", "SECOND", "THIRD", "FOURTH", "FIFTH", "SIXTH" };
    /** No start begins with less of the run left than this. */
    private static final long START_MS = 5 * 60_000L;
    /** After that another app is open for so long, and takes so much memory. */
    private static final int AWAY_SECONDS = 40, AWAY_MB = 400;
    /** In the game's folder, from either zip: line 1 is the first start's environment, line 2 the second's and so on.
     *  RIMVERSE_TEST_FRESH=1 makes one more first start of it ({@link #forgetMods}),
     *  RIMVERSE_TEST_MODS=more takes the mod list Config/ModsConfig-more.xml for it ({@link #modList}). */
    private static final String ENV_FILE = "test-env.txt";
    /** The game gives up after this long without the colony, unpacking not counted. */
    private static final int LIMIT_SECONDS = 720;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView text;
    private boolean resumed, handedBack, busy;
    /** The game came up over this page. Until then "no game process" only means that it is still starting. */
    private volatile boolean covered;
    private volatile long openedAt;
    private static final long NEVER_CAME_MS = 60_000;

    private static File extra(int check) {
        return new File(check == 1 ? EXTRA_ZIP : EXTRA_ZIP.replace(".zip", "-" + check + ".zip"));
    }

    private static int checks() {
        int n = MOST_CHECKS;
        while (n > 1 && !extra(n).exists()) n--;
        return n;
    }

    /** When the run began (the clock's time), and each check after it, one line each. */
    private File began() { return new File(getFilesDir(), "test-run/began"); }

    private File before() { return new File(getFilesDir(), "test-run/before"); }

    /** There while the game runs, with the start's and the check's number and the save's name in it: Android may drop this
     *  process for the game's sake and start it again after. */
    private File started() { return new File(getFilesDir(), "test-run/started"); }

    /** What a start wrote down, kept because the next one writes over the game's own files. */
    private File kept(int start) { return new File(getFilesDir(), "test-run/start-" + start + ".txt"); }

    private void forgetStarts() {
        //noinspection ResultOfMethodCallIgnored
        for (int i = 1; i <= WHICH.length; i++) kept(i).delete();
    }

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
        forgetStarts();
        //noinspection ResultOfMethodCallIgnored
        TestRun.file(this).delete();
        say("Rimverse Test " + BuildConfig.VERSION_NAME + "\n" + DeviceClass.summary(this));
        new Thread(() -> {
            try {
                Files.createDirectories(began().getParentFile().toPath());
                Files.deleteIfExists(began().toPath());
                if (checks() > 1) FreshApp.remember(this, before());
            } catch (Throwable t) {
                Log.e(TAG, "could not start", t);
                ui.post(() -> handBack(1, "could not start: " + t));
                return;
            }
            begin(1);
        }, "rd-test-loop").start();
    }

    private void begin(int check) {
        try {
            Files.write(began().toPath(), (System.currentTimeMillis() + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            say("Check " + check + " of " + checks());
            GameInstance gi = new GameInstance(AppStorage.DEFAULT_INSTANCE_NAME);
            File game = new File(gi.getGamePath());
            if (GAME_ZIP.canRead()) {
                long t = System.nanoTime();
                unpack(GAME_ZIP, game);
                say("Game unpacked in " + (System.nanoTime() - t) / 1_000_000_000L + " s");
            }
            File extra = extra(check);
            if (extra.canRead()) {
                unpack(extra, game);
                say("Extra files unpacked, mods: " + names(new File(game, "Mods")));
            } else if (extra.exists()) throw new IOException("can't read " + extra);   // never run without them unnoticed
            showNumbers(new File(game, HUD_FILE));
            if (!DotnetEngine.isWaylith(gi) || !gi.missingCoreFiles().isEmpty())
                throw new IOException("no whole game here: " + GAME_ZIP + (GAME_ZIP.exists() ? " is there" : " is not there")
                        + ", missing " + gi.missingCoreFiles());
            BundledMobileUiMod.sync(getApplicationContext(), game);
            String save = newestSave(new File(gi.getUserDataDir(), "Saves"));
            if (save == null) throw new IOException("no save in the game's folder");
            if (LowMemory.low(DeviceResults.ramGb(this))) LowMemory.tryAnyway();   // as a player's "Try anyway" does
            open(gi, save, 1, check);
        } catch (Throwable t) {
            Log.e(TAG, "could not start", t);
            ui.post(() -> handBack(check, "could not start: " + t));
        }
    }

    private void showNumbers(File f) throws IOException {
        String what = f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim() : "";
        LauncherPreferences prefs = LauncherPreferences.requireSingleton();
        boolean full = what.equals("full");
        prefs.setHudMode(full ? LauncherPreferences.HUD_FULL : what.equals("fps") ? LauncherPreferences.HUD_FPS : LauncherPreferences.HUD_OFF);
        // Written out before the game's process reads it. The bar is a Developer-mode tool.
        prefs.getSharedPrefs().edit().putBoolean(SettingsPage.KEY_DEV, full).commit();
        if (!what.isEmpty()) say("Numbers on the screen: " + what);
    }

    private void open(GameInstance gi, String save, int start, int check) throws IOException {
        say("Start " + start + ": opening " + save);
        String words = words(new File(gi.getGamePath(), ENV_FILE), start);
        say(TestLook.set(words) + (words == null ? "" : ", with " + words));   // before the intent, which carries the size
        TestLook.forgetPictures(this);
        if ("1".equals(TestRun.word(words, "RIMVERSE_TEST_FRESH"))) forgetMods(gi);
        boolean otherMods = modList(new File(gi.getConfigDataDir(), "Config"), TestRun.word(words, "RIMVERSE_TEST_MODS"));
        Intent i = DotnetEngine.launchIntent(this, gi)
                .putExtra(ClrActivity.EXTRA_LOAD_SAVE, save)
                .putExtra(TestRun.EXTRA_SECONDS, playSeconds(new File(gi.getGamePath(), PLAY_FILE))[start - 1])
                .putExtra(TestRun.EXTRA_LIMIT, LIMIT_SECONDS)
                .putExtra(TestRun.EXTRA_AWAY, AWAY_SECONDS)
                .putExtra(TestRun.EXTRA_AWAY_MB, AWAY_MB);
        if (words != null) i.putExtra(TestRun.EXTRA_ENV, words);
        if (otherMods) i.putExtra(ClrActivity.EXTRA_LOAD_MODS_OK, true);
        covered = false;
        openedAt = SystemClock.elapsedRealtime();
        Files.deleteIfExists(TestRun.file(this).toPath());   // an earlier start's numbers must not pass for this one's
        File mark = started();
        Files.createDirectories(mark.getParentFile().toPath());
        Files.write(mark.toPath(), (start + "\n" + check + "\n" + save).getBytes(StandardCharsets.UTF_8));
        ui.post(() -> startActivity(i));
    }

    /** RIMVERSE_TEST_FRESH=1 in a start's line: it begins as if all mods had just been added. What earlier starts kept of them goes, their
     *  pictures, unpacked files, lists of code and the two notes in the cache folder. The game, the save and the chip's own programs stay. */
    private void forgetMods(GameInstance gi) throws IOException {
        for (String kept : new String[] { "TextureCache", "BundleCache", "CodeLists", "ShaderCache" }) FreshApp.delete(new File(gi.getConfigDataDir(), kept));
        File[] notes = getCacheDir().listFiles((dir, name) -> name.equals("small-methods.txt") || name.startsWith("early-harmony-"));
        if (notes != null) for (File f : notes) FreshApp.delete(f);
        say("As if the mods were new");
    }

    /** RIMVERSE_TEST_MODS=NAME in a start's line: as if the player had changed the mod list to Config/ModsConfig-NAME.xml before it. A start without
     *  the word has the package's own list again. True: the list isn't the colony's own, and the game mustn't ask, nobody answers here. */
    private boolean modList(File config, String name) throws IOException {
        Path list = new File(config, "ModsConfig.xml").toPath(), own = new File(config, "ModsConfig.xml.package").toPath();
        if (name == null && !Files.exists(own)) return false;
        if (!Files.exists(own)) Files.copy(list, own);
        Path from = name == null ? own : new File(config, "ModsConfig-" + name + ".xml").toPath();
        Files.copy(from, list, StandardCopyOption.REPLACE_EXISTING);
        say("Mod list: " + from.getFileName());
        return name != null;
    }

    /** This start's line, null when there is none. */
    private static String words(File env, int start) throws IOException {
        if (!env.isFile()) return null;
        List<String> lines = Files.readAllLines(env.toPath());
        return lines.size() < start ? null : lines.get(start - 1);
    }

    /** One number for each start. */
    private static int[] playSeconds(File f) throws IOException {
        if (!f.isFile()) return PLAY_SECONDS;
        return Files.readAllLines(f.toPath()).stream().map(String::trim).filter(l -> !l.isEmpty())
                .limit(WHICH.length).mapToInt(Integer::parseInt).toArray();
    }

    /** The game closed: once more after a start that reached the colony, as long as there is another, else the results. */
    private void gameOver() {
        if (busy || handedBack) return;
        busy = true;
        new Thread(() -> {
            String problem = null;
            int check = 1;
            try {
                String[] mark = new String(Files.readAllBytes(started().toPath()), StandardCharsets.UTF_8).split("\n", 3);
                check = Integer.parseInt(mark[1]);
                GameInstance gi = new GameInstance(AppStorage.DEFAULT_INSTANCE_NAME);
                int start = Integer.parseInt(mark[0]);
                boolean more = start < playSeconds(new File(gi.getGamePath(), PLAY_FILE)).length && reachedColony();
                if (more && start > 1 && gone() > RUN_MS - START_MS) {
                    say("PROBLEM: no time left for start " + (start + 1) + ", " + gone() / 60_000 + " minutes are gone");
                    more = false;
                }
                if (more) {
                    String all = written();
                    Files.write(kept(start).toPath(), all.getBytes(StandardCharsets.UTF_8));
                    toLog(start, all);
                    TestLook.keepPictures(this, check, start);
                    // The same save again, not one an earlier start may have saved by itself.
                    open(gi, mark[2], start + 1, check);
                    ui.post(() -> busy = false);
                    return;
                }
            } catch (Throwable t) {
                Log.e(TAG, "no further start", t);
                problem = "no further start: " + t;
            }
            String p = problem;
            int n = check;
            ui.post(() -> handBack(n, p));
        }, "rd-test-next").start();
    }

    /** How long the whole run has gone on. */
    private long gone() throws IOException {
        return System.currentTimeMillis() - Long.parseLong(Files.readAllLines(began().toPath()).get(0));
    }

    /** Why the last start isn't a whole one: the game went away before {@link TestRun} was done with it. */
    private String unfinished() {
        try {
            String all = new String(Files.readAllBytes(TestRun.file(this).toPath()), StandardCharsets.UTF_8);
            if (all.contains(TestRun.GONE)) return "the phone closed the game while another app was open";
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

    /** Writes this check's results down, then the next check, else the end. */
    private void handBack(int check, String why) {
        if (handedBack) return;
        handedBack = true;
        new Thread(() -> {
            String problem = why;
            StringBuilder s = new StringBuilder("Rimverse Test " + BuildConfig.VERSION_NAME + "\n"
                    + DeviceClass.summary(this) + "\n");
            int checks = checks();
            if (checks > 1) s.append("Check ").append(check).append(" of ").append(checks).append('\n');
            if (problem == null) problem = unfinished();
            if (problem != null) {
                s.append("PROBLEM: ").append(problem).append('\n');
                Log.w(TAG, "PROBLEM: " + problem);
            }
            int start = 1;
            for (; kept(start).isFile(); start++) add(s, WHICH[start - 1] + " START", kept(start), 4_000_000);
            String last = written();
            s.append("\n== ").append(WHICH[start - 1]).append(" START ==\n").append(last);
            toLog(start, last);
            TestLook.keepPictures(this, check, start);
            // A copy of our own for the lab to pull: it no longer lets us write its file once Android dropped
            // this process while the game ran.
            File dir = getExternalFilesDir(null);
            if (dir != null) try {
                Files.write(new File(dir, check == 1 ? "lab-result.txt" : "lab-result-" + check + ".txt").toPath(), s.toString().getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                Log.w(TAG, "own result file not written: " + e);
            }
            Uri to = getIntent().getData();
            if (to != null) try (OutputStream o = getContentResolver().openOutputStream(to, check == 1 ? "w" : "wa")) {
                if (o != null) o.write(s.toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                Log.w(TAG, "result file not written: " + e);
            }
            //noinspection ResultOfMethodCallIgnored
            started().delete();
            if (check < checks && next(check + 1)) return;
            ui.postDelayed(this::finish, 1000);
        }, "rd-test-result").start();
    }

    /** One more check in this run, as after a new install. False when it can't be, and the log says why. */
    private boolean next(int check) {
        try {
            List<String> times = Files.readAllLines(began().toPath());
            long now = System.currentTimeMillis(), first = Long.parseLong(times.get(0)), longest = 0;
            for (int i = 0; i < times.size(); i++)
                longest = Math.max(longest, (i + 1 < times.size() ? Long.parseLong(times.get(i + 1)) : now) - Long.parseLong(times.get(i)));
            long spare = first + RUN_MS - now - Math.min(longest, CHECK_MOST_MS);   // what is left for resting
            if (spare < REST_MS) {
                say("PROBLEM: no time left for check " + check + ", " + (now - first) / 60_000 + " minutes are gone");
                return false;
            }
            FreshApp.restore(this, before());
            forgetStarts();
            Files.deleteIfExists(TestRun.file(this).toPath());
            PowerManager power = getSystemService(PowerManager.class);
            long rested = SystemClock.elapsedRealtime();
            do Thread.sleep(REST_MS);
            while (power.getCurrentThermalStatus() > PowerManager.THERMAL_STATUS_NONE
                    && SystemClock.elapsedRealtime() - rested + REST_MS <= Math.min(REST_MOST_MS, spare));
            say("Rested for " + (SystemClock.elapsedRealtime() - rested) / 1000 + " s, heat " + power.getCurrentThermalStatus());
            ui.post(() -> {
                handedBack = busy = false;
                ui.removeCallbacks(look);
                ui.postDelayed(look, 3000);
            });
            begin(check);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "PROBLEM: no check " + check, t);
            return false;
        }
    }

    /** All that one start wrote down. */
    private String written() {
        File game = new File(new GameInstance(AppStorage.DEFAULT_INSTANCE_NAME).getGamePath());
        StringBuilder s = new StringBuilder();
        add(s, "every second", TestRun.file(this), 200_000);
        add(s, "session", new File(getFilesDir(), "device-results/session.json"), 20_000);
        add(s, "memory and screens", GameTrail.file(this), 40_000);
        add(s, "memory.log", new File(game, ClrActivity.MEMORY_FILE), 200_000);
        add(s, "dotnet.log", new File(game, "dotnet.log"), 1_000_000);
        add(s, "Player.log", new File(game,
                "unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Logs/Player.log"), 1_000_000);
        return s.toString();
    }

    /** The short part in the phone's log too, which a lab always keeps (the seconds are there already). */
    private static void toLog(int start, String all) {
        Log.i(TAG, "| start " + start);
        int from = all.indexOf("== session"), end = all.indexOf("== memory.log", from);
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
