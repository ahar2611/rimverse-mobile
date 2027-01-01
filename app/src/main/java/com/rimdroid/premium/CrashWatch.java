package com.rimdroid.premium;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.rimdroid.InstanceSettings;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.UnmetNeeds;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Crash recovery (L2): notices that the last game ended badly and offers a way back in.
 *
 * Play marks the game as started. When Home opens again and the game's process is gone, Android's
 * record of how that process ended (ApplicationExitInfo, Android 11+) tells a crash from a clean
 * Quit: the game leaves with exit code 0; a crash is a fatal signal, an abort (.NET's unhandled
 * exception), an ANR, an exit with an error code ({@link OwnCrash}), or the system killing it for memory
 * while it was on screen. Swiping it away from Recents, or Android tidying up a game left in the background, is
 * not a crash.
 *
 * "Start without extra mods" is one run with only the game, its expansions, Harmony and Mobile UI.
 * The player's own mod list is kept aside and put back as soon as that run is over. A light start (L19)
 * is such a run with the smallest pictures as well: {@link FailedStarts} says when the card offers it. The
 * test games of "Find the mod" (L17, {@link FindMod}) keep the list aside in the same way, and no crash card,
 * no count and no report comes from them.
 */
public final class CrashWatch {
    private static final String TAG = "RimDroid/CrashWatch";

    private static final String KEY_ON = "pd_crash_recovery";
    private static final String KEY_STARTED = "pd_crash_started_at";
    private static final String KEY_INSTANCE = "pd_crash_instance";
    /** L19: the failed starts so far, about the game that runs now, and what a light start left behind. */
    private static final String KEY_STARTS = "pd_failed_starts";
    private static final String KEY_RUN_APP = "pd_run_app";           // the app version it started in
    private static final String KEY_RUN_MODS = "pd_run_mods";         // the mods it started with, in order
    private static final String KEY_RUN_IN = "pd_run_instance";       // the game copy it started
    private static final String KEY_RUN_BIGGER = "pd_run_bigger";     // drawn at more than Automatic's size (Sharpness)
    private static final String KEY_RUN_FINER = "pd_run_finer";       // drawn at Automatic's finer size
    private static final String KEY_RUN = "pd_run";                   // a Run's name
    private static final String KEY_NO_MENU = "pd_no_menu";           // the player's own list stopped before the menu: what it was, as FailedStarts.of
    private static final String KEY_LIGHT_PICTURES = "pd_light_pictures";   // the picture size before it, "instance\nsize"
    private static final String KEY_LIGHT_TELL = "pd_light_tell";     // it worked: say once that the pictures stay small
    private static final String KEY_CRASH_MODS = "pd_crash_mods";     // the mods of the last game that crashed
    private static final String KEY_MENU_EVER = "pd_menu_reached";    // the game got to its menu on this phone
    /** A crash whose sheet the player hasn't closed yet: its instance, when, and what it offers. */
    private static final String KEY_OPEN = "pd_crash_open_instance";
    private static final String KEY_OPEN_AT = "pd_crash_open_at";
    private static final String KEY_OPEN_STEP = "pd_crash_open_step";   // a FailedStarts.Step's name
    private static final String KEY_OPEN_QUIET = "pd_crash_open_quiet";   // "Send what happened" was turned off for it
    private static final String KEY_OPEN_PICTURES = "pd_crash_open_pictures";   // it has the "Smaller pictures" switch
    private static final String KEY_OPEN_CAUSE = "pd_crash_open_cause";   // a Cause's name
    /** How the phone limited us in the background when Play was tapped ({@link BackgroundLimit}): of the
     *  running game, the one just ended, and the last one that crashed (for its report). */
    private static final String KEY_BACKGROUND = "pd_crash_background";
    private static final String KEY_END_BACKGROUND = "pd_crash_last_background";
    private static final String KEY_CRASH_BACKGROUND = "pd_crash_report_background";
    /** The offer is about the game just played: a day later it isn't made any more. */
    private static final long OPEN_MS = 24 * 60 * 60_000L;
    private static final String KEY_SAFE_ORDER = "pd_crash_safe_order";
    private static final String KEY_SAFE_INSTANCE = "pd_crash_safe_instance";

    private static final String GAME_PROCESS = ":clr";

    /** The mods kept in a run without extra mods, besides the game and its expansions. */
    private static final String[] KEEP = { "brrainz.harmony", BundledMobileUiMod.PACKAGE_ID };

    /**
     * L16: why the game was closed, as far as the sheet says it. Memory comes in three kinds: Android
     * says so, a phone that can't name it (then it is only likely), and Android 17's limit for one app.
     * And a game that could not finish loading ({@link LoadFailure}): with mods one of them, else the game itself.
     */
    enum Cause {
        OTHER(R.string.pd_crash_title, 0),
        LOADING(R.string.pd_load_title, R.string.pd_load_meta),
        LOADING_CORE(R.string.pd_load_title, R.string.pd_load_core_meta),
        MEMORY(R.string.pd_crash_mem_title, R.string.pd_crash_mem_meta),
        MEMORY_LIKELY(R.string.pd_crash_memp_title, R.string.pd_crash_memp_meta),
        MEMORY_LIMIT(R.string.pd_crash_lim_title, R.string.pd_crash_lim_meta);

        final int title, meta;
        Cause(int title, int meta) { this.title = title; this.meta = meta; }

        /** From {@link CrashWatch#reasonName}. */
        static Cause of(String reason) {
            if ("LOW_MEMORY".equals(reason)) return MEMORY;
            if ("LOW_MEMORY_LIKELY".equals(reason)) return MEMORY_LIKELY;
            if ("MEMORY_LIMIT".equals(reason)) return MEMORY_LIMIT;
            if (LoadFailure.REASON.equals(reason)) return LOADING;
            return OTHER;
        }

        boolean memory() { return this == MEMORY || this == MEMORY_LIKELY || this == MEMORY_LIMIT; }

        boolean loading() { return this == LOADING || this == LOADING_CORE; }

        /** From its own name, as kept in the preferences. */
        static Cause named(String name) {
            for (Cause c : values()) if (c.name().equals(name)) return c;
            return OTHER;
        }
    }

    /** What Play starts. */
    enum Run {
        OWN,
        /** Only the game, its expansions, Harmony and Mobile UI. */
        CORE_ONLY,
        /** The same, with the smallest pictures (L19). */
        LIGHT,
        /** A test game of "Find the mod" (L17). */
        SEARCH,
        /** "Test my phone": the game plays by itself in the test colony ({@link PhoneTest}). */
        PHONE_TEST;

        /** A throwaway colony: it has no saves and counts nowhere. */
        boolean test() { return this == SEARCH || this == PHONE_TEST; }

        static Run named(String name) {
            for (Run r : values()) if (r.name().equals(name)) return r;
            return OWN;
        }
    }

    /** What the last game's end looked like. */
    static final class Crash {
        final String instance;
        final FailedStarts.Step step;
        final Cause cause;
        Crash(String instance, FailedStarts.Step step, Cause cause) {
            this.instance = instance;
            this.step = step;
            this.cause = cause;
        }

        int title() {
            return step == FailedStarts.Step.PHONE_CANT ? R.string.pd_cant_title
                    : step == FailedStarts.Step.NOT_NOW ? R.string.pd_notnow_title : cause.title;
        }

        /** The sheet's sentences, a line each: why it closed, when we know, then the way back in. */
        int[] lines(boolean autosave) {
            if (cause.loading()) return new int[] { cause.meta };
            if (step.last()) {
                int say = step == FailedStarts.Step.PHONE_CANT ? R.string.pd_cant_meta : R.string.pd_notnow_meta;
                // No advice any more; that it was the memory is still worth knowing.
                return cause == Cause.OTHER ? new int[] { say } : new int[] { cause.title, say };
            }
            int next = step == FailedStarts.Step.LIGHT ? R.string.pd_light_meta
                    : step == FailedStarts.Step.LIGHT_AGAIN ? R.string.pd_light_mods_meta
                    : autosave ? R.string.pd_crash_meta
                    // After a memory kill there is nothing to find out about a mod.
                    : cause == Cause.OTHER ? R.string.pd_crash_meta_no_save : 0;
            return cause.meta == 0 ? new int[] { next } : next == 0 ? new int[] { cause.meta } : new int[] { cause.meta, next };
        }
    }

    private CrashWatch() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** Developer mode only can switch it off; everyone else always gets the offer. */
    static boolean switchedOn() { return !SettingsPage.devMode() || prefs().getBoolean(KEY_ON, true); }

    static void setSwitchedOn(boolean on) { prefs().edit().putBoolean(KEY_ON, on).apply(); }

    /**
     * Play, before {@link #started} and off the main thread: which mods this game has, for a report about it,
     * and for a light start the smallest pictures. The mods that this run leaves out are off by now.
     */
    static void starting(GameInstance gi, Run run) {
        SharedPreferences p = prefs();
        File dir = new File(gi.getGamePath());
        String now = String.join("\n", order(dir));
        SharedPreferences.Editor e = p.edit().putString(KEY_RUN_MODS, now).putString(KEY_RUN_IN, gi.getName()).putString(KEY_RUN, run.name())
                .putString(KEY_RUN_APP, DeviceResults.appVersion())
                .putBoolean(KEY_RUN_BIGGER, Sharpness.bigger(com.rimdroid.RimDroidApplication.APP, gi.settings()))
                .putBoolean(KEY_RUN_FINER, Sharpness.finer(com.rimdroid.RimDroidApplication.APP, gi.settings()));
        if (!run.test()) {
            FailedStarts s = FailedStarts.read(p.getString(KEY_STARTS, ""));
            s.starting(copy(gi), ownRun(gi));
            e.putString(KEY_STARTS, s.write());
        }
        if (run == Run.LIGHT) {
            int size = gi.settings().getTexTier();
            if (size != InstanceSettings.TEX_ULTRA) {
                gi.settings().setTexTier(InstanceSettings.TEX_ULTRA);
                e.putString(KEY_LIGHT_PICTURES, gi.getName() + "\n" + size);
            }
        }
        e.commit();   // the game reads them in its own process
    }

    /** The last start drew the game bigger than this phone's Automatic would ({@link Sharpness}). */
    static boolean ranBigger() { return prefs().getBoolean(KEY_RUN_BIGGER, false); }

    /** The last start took the finer size Automatic has on a strong phone ({@link Sharpness}). */
    static boolean ranFiner() { return prefs().getBoolean(KEY_RUN_FINER, false); }

    /** The last start is the player's own game with all their mods, not one without them and no test game. */
    static boolean ownGame() { return Run.named(prefs().getString(KEY_RUN, "")) == Run.OWN; }

    /** The app version the last game was started in: an update may have come after it. */
    static String ranIn() { return prefs().getString(KEY_RUN_APP, DeviceResults.appVersion()); }

    /** The app, the game build and the game copy. */
    static String copy(GameInstance gi) {
        return com.rimdroid.BuildConfig.VERSION_CODE + " " + com.rimdroid.GameBuilds.installedVersion(new File(gi.getGamePath()))
                + " " + gi.getName();
    }

    /** The same and the player's own mod list, also while a run without some of them has it aside. */
    private static String ownRun(GameInstance gi) {
        return copy(gi) + " " + String.join("\n", ownOrder(gi)).hashCode();
    }

    /** The player's own list, in order, also while a run without some of them has it aside. */
    static List<String> ownOrder(GameInstance gi) {
        SharedPreferences p = prefs();
        String kept = gi.getName().equals(p.getString(KEY_SAFE_INSTANCE, null)) ? p.getString(KEY_SAFE_ORDER, null) : null;
        return kept == null ? order(new File(gi.getGamePath())) : new ArrayList<>(java.util.Arrays.asList(kept.split("\n")));
    }

    /** The last game with exactly these mods crashed before its menu. */
    static boolean stopsBeforeMenu(GameInstance gi) { return ownRun(gi).equals(prefs().getString(KEY_NO_MENU, null)); }

    /**
     * After a light start: the pictures stay small when it got in, which Home then says once; otherwise they
     * get their old size back. Safe to call any time.
     */
    static void lightOver(Context c, GameInstance gi) {
        SharedPreferences p = prefs();
        String[] kept = p.getString(KEY_LIGHT_PICTURES, "").split("\n");
        if (kept.length != 2 || gi == null || !gi.getName().equals(kept[0])) return;
        boolean gotIn = StartMark.reached(c);
        if (!gotIn) gi.settings().setTexTier(Integer.parseInt(kept[1]));
        p.edit().remove(KEY_LIGHT_PICTURES).putBoolean(KEY_LIGHT_TELL, gotIn).apply();
    }

    /** Once after a light start that worked: true when Home should say that the pictures stay small. */
    static boolean takeLightTell() {
        boolean tell = prefs().getBoolean(KEY_LIGHT_TELL, false);
        if (tell) prefs().edit().remove(KEY_LIGHT_TELL).apply();
        return tell;
    }

    /** The mods the last crashed game ran with, for its report: by now the player's own list is back. Null: not known. */
    static List<String> crashMods() {
        String m = prefs().getString(KEY_CRASH_MODS, null);
        return m == null ? null : java.util.Arrays.asList(m.split("\n"));
    }

    /** What the player's own list needs and doesn't have. Reads every mod's About.xml: off the main thread. */
    static List<UnmetNeeds.Need> needs(GameInstance gi) { return needs(gi, ownOrder(gi)); }

    private static List<UnmetNeeds.Need> needs(GameInstance gi, List<String> order) {
        return UnmetNeeds.of(order, ModList.byId(ModList.installed(new File(gi.getGamePath()))));
    }

    /** For a report's diagnosis: what the last game's mods needed and didn't have, as its logs come from that game. Null: nothing. */
    public static String needsLine(GameInstance gi) {
        List<String> ran = ranWith(gi);
        return UnmetNeeds.finding(needs(gi, ran == null ? ownOrder(gi) : ran));
    }

    /** The mods the last game of this copy started with, in order; null when unknown. The game's own mod page and
     *  "Off next time" write the next start's list while the game runs, so the file can say something else by then. */
    static List<String> ranWith(GameInstance gi) {
        SharedPreferences p = prefs();
        return ranWith(gi.getName(), p.getString(KEY_RUN_IN, null), p.getString(KEY_RUN_MODS, ""));
    }

    static List<String> ranWith(String copy, String ranIn, String mods) {
        return copy.equals(ranIn) && !mods.isEmpty() ? java.util.Arrays.asList(mods.split("\n")) : null;
    }

    /** Play: the game is about to start. */
    static void started(Context c, GameInstance gi) {
        StartMark.clear(c);
        UiFault.clear(c);
        prefs().edit().putLong(KEY_STARTED, System.currentTimeMillis()).putString(KEY_INSTANCE, gi.getName())
                .putString(KEY_BACKGROUND, BackgroundLimit.state(c))
                .remove(KEY_OPEN).remove(KEY_OPEN_QUIET).remove(KEY_OPEN_PICTURES).apply();
    }

    /** How the phone limited us in the game just ended, once ({@link BackgroundLimit}); null when unknown. */
    static String takeBackground() {
        String b = prefs().getString(KEY_END_BACKGROUND, null);
        prefs().edit().remove(KEY_END_BACKGROUND).apply();
        return b;
    }

    /** The same for the last crash, for its report. */
    static String crashBackground() { return prefs().getString(KEY_CRASH_BACKGROUND, null); }

    /** The player closed the crash sheet, whichever way: it doesn't come back. */
    static void answered() { prefs().edit().remove(KEY_OPEN).remove(KEY_OPEN_QUIET).remove(KEY_OPEN_PICTURES).apply(); }

    /** The sheet's send switch, kept until it is closed: a sheet the turning screen brings back stays off. Off at first in the test app. */
    static boolean sends() { return !prefs().getBoolean(KEY_OPEN_QUIET, TestApp.ON); }

    static void setSends(boolean on) { prefs().edit().putBoolean(KEY_OPEN_QUIET, !on).apply(); }

    /**
     * Whether the sheet has the "Smaller pictures" switch: only when they aren't small yet, but once it had
     * it, it keeps it. Otherwise it was gone after switching it on and turning the phone.
     */
    static boolean offersPictures(boolean smallNow) {
        if (!smallNow) prefs().edit().putBoolean(KEY_OPEN_PICTURES, true).apply();
        return !smallNow || prefs().getBoolean(KEY_OPEN_PICTURES, false);
    }

    /**
     * The crash whose sheet still waits for an answer, or null. Back from the game Android can build Home
     * several times in a second, as the screen turns, and a sheet opened on one of them goes with it
     * (Dec 21, on the emulator: no sheet and no report after a real crash).
     */
    static Crash open() {
        SharedPreferences p = prefs();
        String instance = p.getString(KEY_OPEN, null);
        if (instance == null || !switchedOn()) return null;
        if (System.currentTimeMillis() - p.getLong(KEY_OPEN_AT, 0) > OPEN_MS) { answered(); return null; }
        return new Crash(instance, FailedStarts.Step.named(p.getString(KEY_OPEN_STEP, null)), Cause.named(p.getString(KEY_OPEN_CAUSE, null)));
    }

    /**
     * Home is back and the game is not running: how did the last one end? Returns the crash until its
     * sheet was closed ({@link #answered}), or null for a clean end, nothing to check, or recovery switched off.
     * Call it with the player's own mods and pictures back ({@link #restoreMods}, {@link #lightOver}).
     */
    static synchronized Crash check(Context c, GameInstance gi) {
        SharedPreferences p = prefs();
        long started = p.getLong(KEY_STARTED, 0);
        String instance = p.getString(KEY_INSTANCE, null);
        if (started == 0 || instance == null) return open();
        String background = p.getString(KEY_BACKGROUND, null);
        p.edit().remove(KEY_STARTED).remove(KEY_INSTANCE).remove(KEY_END).remove(KEY_END_AT)
                .remove(KEY_BACKGROUND).putString(KEY_END_BACKGROUND, background).apply();

        ApplicationExitInfo end = lastGameExit(c, started);
        Run run = Run.named(p.getString(KEY_RUN, null));
        if (end == null) {   // no record: say nothing rather than guess
            if (run == Run.SEARCH) FindMod.ended(false, false);
            if (run == Run.PHONE_TEST) PhoneTest.ended(c, gi, false, false, null);
            return null;
        }
        String loadError = StartMark.loadError(c);
        String reason = loadError != null ? LoadFailure.REASON : reasonName(end);
        long after = end.getTimestamp() - started;
        String pretend = pretend(c);
        if (pretend != null) {
            String[] w = pretend.split(" ");   // "LOW_MEMORY_LIKELY 150": as if it had run for 150 s
            reason = w[0];
            if (w.length > 1) after = Long.parseLong(w[1]) * 1000;
        }
        boolean loading = LoadFailure.REASON.equals(reason);
        boolean crashed = pretend != null ? !"FINE".equals(reason) : loading || isCrash(end);
        if (crashed && !Cause.of(reason).memory()) KeptProfile.forget(c);
        if (run == Run.SEARCH) {
            FindMod.ended(crashed, Cause.of(reason).memory());
            return null;
        }
        if (run == Run.PHONE_TEST) {
            PhoneTest.ended(c, gi, crashed, Cause.of(reason).memory(), crashed ? loading ? reason : describe(end) : null);
            return null;
        }
        boolean light = run == Run.LIGHT, menu = !loading && StartMark.reached(c);
        String mods = p.getString(KEY_RUN_MODS, "");
        List<String> ran = java.util.Arrays.asList(mods.split("\n"));
        // A game that could not finish loading surely never got to its menu, however long it took.
        FailedStarts.End how = new FailedStarts.End(crashed, after, menu, loading || ran.contains(BundledMobileUiMod.PACKAGE_ID), light);
        FailedStarts starts = FailedStarts.read(p.getString(KEY_STARTS, ""));
        starts.ended(how);
        if (run == Run.OWN && (how.gotIn() || how.failed() && how.menuKnown && !menu))
            p.edit().putString(KEY_NO_MENU, how.gotIn() ? null : starts.of).apply();
        p.edit().putString(KEY_STARTS, starts.write()).putBoolean(KEY_MENU_EVER, menu || p.getBoolean(KEY_MENU_EVER, false)).apply();
        LoadFailure failure = loading ? new LoadFailure(loadError) : crashed ? ownCrash(end, gi, instance, started) : null;
        String said = (loading ? failure.summary() : describe(end) + (failure == null ? "" : ": " + failure.inShort())) + (light ? ", light start" : "");
        // For the session summary and a crash report: how this game ended, in a few words.
        p.edit().putString(KEY_END, crashed ? said : "")
                .putLong(KEY_END_AT, after).apply();
        keepTrace(c, crashed ? end : null);
        keepTrail(c, crashed, started);
        if (crashed) p.edit().putString(KEY_CRASH_BACKGROUND, background).putString(KEY_END_REASON, reason).putString(KEY_END_SUMMARY, said)
                .putString(KEY_CRASH_MODS, mods.isEmpty() ? null : mods)
                .putString(KEY_END_WHERE, failure == null ? null : failure.where())
                .putString(KEY_END_SIGNAL, signalOf(end))
                .putLong(KEY_END_TIME, end.getTimestamp()).apply();
        Log.i(TAG, "last game ended: reason " + end.getReason() + ", status " + end.getStatus()
                + ", importance " + end.getImportance() + (crashed ? " -> crash" : "")
                + (menu ? ", got in" : "") + (light ? ", light start" : "") + "; failed starts: " + starts.count);
        if (!crashed || !switchedOn()) return null;
        boolean ours = gi != null && gi.getName().equals(instance);
        FailedStarts.Step step = starts.step(how, !ours || canBeLighter(gi), ours && menuEver(gi));
        Cause cause = Cause.of(reason);
        if (loading) {   // smaller pictures don't help, and the card stays the same however often it happens
            step = FailedStarts.Step.USUAL;
            if (mods.isEmpty() || extras(ran).isEmpty()) cause = Cause.LOADING_CORE;
        }
        p.edit().putString(KEY_OPEN, instance).putLong(KEY_OPEN_AT, System.currentTimeMillis())
                .putString(KEY_OPEN_STEP, step.name()).putString(KEY_OPEN_CAUSE, cause.name())
                .remove(KEY_OPEN_QUIET).apply();
        return new Crash(instance, step, cause);
    }

    /** What the game wrote about an error it ended itself for, or null: another end, another game copy, an older log. */
    private static LoadFailure ownCrash(ApplicationExitInfo end, GameInstance gi, String instance, long started) {
        if (end.getReason() != ApplicationExitInfo.REASON_EXIT_SELF || gi == null || !gi.getName().equals(instance)) return null;
        File log = ReportSender.playerLog(gi);
        if (log.lastModified() < started) return null;
        try {
            return OwnCrash.in(ReportSender.tail(log, OwnCrash.TAIL));
        } catch (java.io.IOException e) {
            Log.w(TAG, "the game's log can't be read: " + e);
            return null;
        }
    }

    /** A light start would leave something out: there are extra mods, or the pictures aren't the smallest. */
    private static boolean canBeLighter(GameInstance gi) {
        File dir = new File(gi.getGamePath());
        List<String> order = order(dir);
        return gi.settings().getTexTier() != InstanceSettings.TEX_ULTRA
                || !extras(order).isEmpty();
    }

    /** The game got to its menu on this phone before: seen by us, or the file it writes there itself (see SafeStart). */
    private static boolean menuEver(GameInstance gi) {
        return prefs().getBoolean(KEY_MENU_EVER, false) || new File(gi.getUserDataDir(), "Config/LastPlayedVersion.txt").isFile();
    }

    /**
     * Test builds only: files/pretend-crash names the reason ("LOW_MEMORY_LIKELY") the next end of the game
     * counts as, once, and how many seconds it ran if a number follows; FINE is no crash. An emulator never runs out of memory,
     * and it may name its memory kills.
     */
    private static String pretend(Context c) {
        if ((c.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return null;
        File f = new File(c.getFilesDir(), "pretend-crash");
        if (!f.isFile()) return null;
        try {
            String s = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8).trim();
            return s.isEmpty() ? null : s;
        } catch (Throwable t) {
            return null;
        } finally {
            f.delete();
        }
    }

    private static final String KEY_END = "pd_crash_last_end";
    private static final String KEY_END_AT = "pd_crash_last_end_after";

    /**
     * How the last checked game ended: null when unknown (no record yet), "" for a clean end, else
     * a few words such as "native crash (signal 11)". Set by {@link #check}.
     */
    static String lastEnd() { return prefs().getString(KEY_END, null); }

    /** Used up by the session summary, so it never sticks to a later game. */
    static void forgetEnd() { prefs().edit().remove(KEY_END).apply(); }

    /** Minutes the last checked game ran before it ended, or -1. */
    static int lastEndMinutes() {
        long ms = prefs().getLong(KEY_END_AT, -1);
        return ms < 0 ? -1 : (int) (ms / 60_000);
    }

    /**
     * The crashed game's trail (memory each minute, the last things it did), kept aside by {@link #check}:
     * the next game writes its own as soon as it starts, often before the crash report is built. A game
     * that crashed before it wrote anything has none, and never gets an older game's.
     */
    static com.google.gson.JsonObject trail(Context c) { return GameTrail.read(trailFile(c)); }

    private static File trailFile(Context c) { return new File(c.getCacheDir(), "crash-trail.json"); }

    private static void keepTrail(Context c, boolean crashed, long started) {
        File kept = trailFile(c);
        kept.delete();
        com.google.gson.JsonObject t = crashed ? GameTrail.read(GameTrail.file(c)) : null;
        if (GameTrail.from(t, started)) GameTrail.write(kept, t.toString());
    }

    private static final String KEY_END_REASON = "pd_crash_last_reason";
    private static final String KEY_END_SIGNAL = "pd_crash_last_signal";
    private static final String KEY_END_TIME = "pd_crash_last_time";

    /** Android's trace of the last crash (ANR stack, native tombstone), gzipped, for the crash report. */
    static File traceFile(Context c) { return new File(c.getCacheDir(), "crash-trace.gz"); }

    private static void keepTrace(Context c, ApplicationExitInfo e) { keepTrace(c, e, traceFile(c)); }

    /** Android's trace of an end into {@code f}, gzipped; no file when there is none (or no end). */
    static void keepTrace(Context c, ApplicationExitInfo e, File f) {
        f.delete();
        if (e == null) return;
        try (java.io.InputStream in = e.getTraceInputStream()) {
            if (in == null) return;
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0 && bo.size() < 4 * 1024 * 1024) bo.write(b, 0, n);
            // It lands on a public post: names, ids and tokens are masked, the trace still decodes.
            byte[] clean = com.rimdroid.LogScrub.binary(bo.toByteArray(), SteamAccount.accountName(c));
            try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(new java.io.FileOutputStream(f))) {
                gz.write(clean);
            }
            if (f.length() > ReportSender.TRACE_MAX) f.delete();
        } catch (Throwable t) {
            f.delete();
            Log.w(TAG, "no crash trace: " + t);
        }
    }

    /**
     * The report API's "crash" object for the last crash: reason, signal, when, minutes in, and a
     * one-line summary for the post's title.
     */
    static com.google.gson.JsonObject crashObject() {
        SharedPreferences p = prefs();
        com.google.gson.JsonObject o = new com.google.gson.JsonObject();
        String reason = p.getString(KEY_END_REASON, null);
        if (reason != null) o.addProperty("reason", reason);
        String sig = p.getString(KEY_END_SIGNAL, "");
        if (!sig.isEmpty()) o.addProperty("signal", sig);
        long at = p.getLong(KEY_END_TIME, 0);
        if (at > 0) {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.ROOT);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            o.addProperty("at", f.format(new java.util.Date(at)));
        }
        int min = lastEndMinutes();
        if (min >= 0) o.addProperty("minutes", min);
        String where = p.getString(KEY_END_WHERE, null);
        if (where != null && !where.isEmpty()) o.addProperty("where", where.length() > 120 ? where.substring(0, 120) : where);
        String end = p.getString(KEY_END_SUMMARY, null);
        if (end != null && !end.isEmpty()) o.addProperty("summary", end.length() > 80 ? end.substring(0, 80) : end);
        return o;
    }

    /** Android's record of the game's last closes, newest first, for a report's "exits" list. */
    static com.google.gson.JsonArray exits(Context c) {
        com.google.gson.JsonArray all = new com.google.gson.JsonArray();
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.ROOT);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            ActivityManager am = c.getSystemService(ActivityManager.class);
            for (ApplicationExitInfo e : am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 12)) {
                String name = e.getProcessName();
                if (name == null || !name.endsWith(GAME_PROCESS)) continue;   // the launcher's own closes say nothing about the game
                if (com.rimdroid.ClrActivity.hadNoGame(e)) continue;
                com.google.gson.JsonObject o = new com.google.gson.JsonObject();
                o.addProperty("at", f.format(new java.util.Date(e.getTimestamp())));
                o.addProperty("process", "game");
                o.addProperty("reason", reasonName(e));
                String sig = signalOf(e);
                if (!sig.isEmpty()) o.addProperty("signal", sig);
                if (e.getRss() > 0) o.addProperty("rssMb", e.getRss() / 1024);
                o.addProperty("importance", e.getImportance());
                all.add(o);
            }
        } catch (Throwable t) {
            Log.w(TAG, "no exit list: " + t);
        }
        return all;
    }

    private static final String KEY_END_SUMMARY = "pd_crash_last_summary";
    private static final String KEY_END_WHERE = "pd_crash_last_where";

    static String reasonName(int r) {
        switch (r) {
            case ApplicationExitInfo.REASON_CRASH: return "CRASH";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "CRASH_NATIVE";
            case ApplicationExitInfo.REASON_ANR: return "ANR";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "INITIALIZATION_FAILURE";
            case ApplicationExitInfo.REASON_SIGNALED: return "SIGNALED";
            case ApplicationExitInfo.REASON_EXIT_SELF: return "EXIT_SELF";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "LOW_MEMORY";
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "USER_REQUESTED";
            case ApplicationExitInfo.REASON_USER_STOPPED: return "USER_STOPPED";
            case ApplicationExitInfo.REASON_FREEZER: return "FREEZER";
            case ApplicationExitInfo.REASON_PACKAGE_UPDATED: return "PACKAGE_UPDATED";
            case ApplicationExitInfo.REASON_OTHER: return "OTHER";
            default: return "REASON_" + r;
        }
    }

    /** As {@link #reasonName(int)}, but Android 17's per-app memory limit (REASON_OTHER) gets its own name. */
    static String reasonName(ApplicationExitInfo e) {
        // A memory kill the phone can't name (SIGKILL on screen); the signal goes along in the report.
        if (com.rimdroid.ReportSummary.isSilentMemoryKill(e)) return "LOW_MEMORY_LIKELY";
        return com.rimdroid.ReportSummary.isMemoryLimit(e) ? "MEMORY_LIMIT" : reasonName(e.getReason());
    }

    /** The signal that ended the game, for a signal or a native crash; "" otherwise. */
    static String signalOf(ApplicationExitInfo e) {
        int st = e.getStatus();
        boolean known = st == 4 || st == 6 || st == 7 || st == 8 || st == 11;
        if (e.getReason() == ApplicationExitInfo.REASON_SIGNALED) return signalName(st);
        return e.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE && known ? signalName(st) : "";
    }

    static String signalName(int s) {
        switch (s) {
            case 4: return "SIGILL";
            case 6: return "SIGABRT";
            case 7: return "SIGBUS";
            case 8: return "SIGFPE";
            case 9: return "SIGKILL";
            case 11: return "SIGSEGV";
            default: return "signal " + s;
        }
    }

    static String describe(ApplicationExitInfo e) {
        String what;
        switch (e.getReason()) {
            case ApplicationExitInfo.REASON_CRASH: what = "crash"; break;
            case ApplicationExitInfo.REASON_CRASH_NATIVE: what = "native crash"; break;
            case ApplicationExitInfo.REASON_ANR: what = "not responding (ANR)"; break;
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: what = "failed to start"; break;
            case ApplicationExitInfo.REASON_SIGNALED:
                what = com.rimdroid.ReportSummary.isSilentMemoryKill(e)
                        ? "probably out of memory (killed by the phone)" : "signal " + e.getStatus();
                break;
            case ApplicationExitInfo.REASON_EXIT_SELF: what = "exit code " + e.getStatus(); break;
            case ApplicationExitInfo.REASON_LOW_MEMORY: what = "out of memory"; break;
            default:
                what = com.rimdroid.ReportSummary.isMemoryLimit(e)
                        ? "out of memory (Android's per-app memory limit)" : "reason " + e.getReason();
                break;
        }
        // A native crash is a signal too (status); say which, e.g. "native crash (SIGSEGV)".
        int st = e.getStatus();
        if (e.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE && (st == 4 || st == 6 || st == 7 || st == 8 || st == 11))
            what += " (" + signalName(st) + ")";
        String d = e.getDescription();
        // Android's own words, unless they only repeat the reason ("crash").
        if (d != null && !d.isEmpty() && !what.toLowerCase(java.util.Locale.ROOT).contains(d.trim().toLowerCase(java.util.Locale.ROOT)))
            what += ": " + (d.length() > 160 ? d.substring(0, 160) : d);
        return what.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + what.substring(1);
    }

    private static ApplicationExitInfo lastGameExit(Context c, long since) {
        try {
            ActivityManager am = c.getSystemService(ActivityManager.class);
            if (am == null) return null;
            List<ApplicationExitInfo> list = am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 16);
            for (ApplicationExitInfo e : list) {   // newest first
                if (e.getTimestamp() < since) break;
                String name = e.getProcessName();
                if (name != null && name.endsWith(GAME_PROCESS) && !com.rimdroid.ClrActivity.hadNoGame(e)) return e;
            }
        } catch (Throwable t) {
            Log.w(TAG, "cannot read how the game ended: " + t);
        }
        return null;
    }

    static boolean isCrash(ApplicationExitInfo e) {
        switch (e.getReason()) {
            case ApplicationExitInfo.REASON_CRASH:
            case ApplicationExitInfo.REASON_CRASH_NATIVE:
            case ApplicationExitInfo.REASON_ANR:
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE:
                return true;
            case ApplicationExitInfo.REASON_SIGNALED:
                int s = e.getStatus();   // SIGILL, SIGABRT, SIGBUS, SIGFPE, SIGSEGV
                return s == 4 || s == 6 || s == 7 || s == 8 || s == 11
                        || com.rimdroid.ReportSummary.isSilentMemoryKill(e);   // phones that can't report memory kills
            case ApplicationExitInfo.REASON_EXIT_SELF:
                return e.getStatus() != 0;
            case ApplicationExitInfo.REASON_LOW_MEMORY:
                // Out of memory on screen feels like a crash; tidied up in the background it doesn't.
                return e.getImportance() <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
            case ApplicationExitInfo.REASON_OTHER:
            case com.rimdroid.ReportSummary.REASON_MEMORY_LIMITER:
                // Android 17's per-app memory limit: the same as a memory kill.
                return com.rimdroid.ReportSummary.isMemoryLimit(e)
                        && e.getImportance() <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
            default:
                return false;   // swiped away, force-stopped, app update, ...
        }
    }

    /** The newest autosave's name (without .rws), or null when there is none. */
    static String newestAutosave(GameInstance gi) {
        File[] files = SaveFiles.savesDir(gi).listFiles();
        File best = null;
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (!f.isFile() || !n.endsWith(".rws") || !n.toLowerCase(java.util.Locale.ROOT).startsWith("autosave")) continue;
                if ((best == null || f.lastModified() > best.lastModified()) && WholeSave.is(f)) best = f;
            }
        }
        return best == null ? null : best.getName().substring(0, best.getName().length() - 4);
    }

    /**
     * One run with only the game, its expansions, Harmony and Mobile UI: the player's list is kept
     * aside until {@link #restoreMods} puts it back. Returns false (and changes nothing) on failure.
     */
    static boolean modsOffForOneRun(GameInstance gi) { return modsOffForOneRun(gi, java.util.Collections.emptyList()); }

    /** The same with these mods on as well, in the player's order. */
    static boolean modsOffForOneRun(GameInstance gi, java.util.Collection<String> but) {
        File dir = new File(gi.getGamePath());
        restoreMods(gi);   // never stack two runs: the kept list is the player's own
        List<String> order = order(dir);
        if (order.isEmpty()) return false;
        List<String> extras = extras(order);
        extras.removeAll(but);
        List<String> safe = new ArrayList<>(order);
        safe.removeAll(extras);
        if (safe.size() == order.size()) return true;   // nothing extra to switch off
        prefs().edit().putString(KEY_SAFE_ORDER, String.join("\n", order))
                .putString(KEY_SAFE_INSTANCE, gi.getName()).commit();
        if (!ModList.writeOrder(dir, safe)) {
            prefs().edit().remove(KEY_SAFE_ORDER).remove(KEY_SAFE_INSTANCE).apply();
            return false;
        }
        Log.i(TAG, "one run without extra mods: " + (order.size() - safe.size()) + " switched off");
        return true;
    }

    /** The mods that are on, in order; none before the game's first start wrote its list. */
    static List<String> order(File dir) {
        List<String> on = ModList.activeOrder(dir);
        return on == null ? new ArrayList<>() : on;
    }

    /** All but the game, its expansions, Harmony and Mobile UI. */
    static List<String> extras(List<String> order) {
        List<String> extras = new ArrayList<>(order);
        extras.removeAll(java.util.Arrays.asList(KEEP));
        extras.removeIf(id -> id.startsWith(ModList.CORE));   // an expansion is "ludeon.rimworld.royalty"
        return extras;
    }

    /** Puts the player's mod list back after a run without extra mods. Safe to call any time. */
    static void restoreMods(GameInstance gi) {
        SharedPreferences p = prefs();
        String kept = p.getString(KEY_SAFE_ORDER, null);
        if (kept == null || gi == null || !gi.getName().equals(p.getString(KEY_SAFE_INSTANCE, null))) return;
        List<String> order = new ArrayList<>(java.util.Arrays.asList(kept.split("\n")));
        if (ModList.writeOrder(new File(gi.getGamePath()), order)) {
            p.edit().remove(KEY_SAFE_ORDER).remove(KEY_SAFE_INSTANCE).apply();
            Log.i(TAG, "mod list put back (" + order.size() + " mods)");
        }
    }
}
