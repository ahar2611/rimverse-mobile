package com.rimdroid.premium;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import com.rimdroid.ClrActivity;
import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;
import com.rimdroid.game.GameInstance;
import com.rimdroid.Haptics;
import com.rimdroid.InstanceShortcuts;
import com.rimdroid.mods.ModList;

import java.io.BufferedReader;
import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * L17, "Find the mod that breaks it" (Dec 24, Lanney): a few test games, each with only some of the player's
 * mods, and after each one the question if it worked. {@link ModSearch} says which mods and what follows.
 *
 * <p>A test game is a small throwaway colony: the Mobile UI opens it (RIMVERSE_TEST_COLONY) and never saves
 * anything in it, no save goes to or comes from Steam, and nothing about it is counted or sent. Between the
 * games the player's own list is back ({@link CrashWatch#restoreMods}); the search waits as long as it takes.
 */
final class FindMod {
    private static final String TAG = "RimDroid/FindMod";
    /** The first Mobile UI that knows the test colony. With an older one a test game would open the player's own menu. */
    private static final String NEEDS_MOBILE_UI = "0.4.12";
    /** A log longer than this is mostly one error over and over; the search does without it. */
    private static final long LOG_MAX = 64L << 20;

    private static final String KEY_SEARCH = "pd_find";      // ModSearch.write
    private static final String KEY_OF = "pd_find_of";       // instance, then what its mods were
    private static final String KEY_END = "pd_find_end";     // an End's name, of a test game not talked about yet
    private static final String KEY_DUE = "pd_find_due";     // Home should open the sheet by itself

    /** How the test game ended. */
    private enum End {
        /** The player closed it, and has to say if it worked. */
        PLAYED,
        /** It crashed: answered already. */
        CRASHED,
        /** Android closed it to get memory back, which says nothing about a mod. */
        MEMORY
    }

    private FindMod() {}

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** A search has begun in this game copy and isn't over. */
    private static boolean begun(GameInstance gi) {
        return prefs().contains(KEY_SEARCH) && prefs().getString(KEY_OF, "").startsWith(gi.getName() + "\n");
    }

    /** It waits for the player. */
    static boolean waiting(GameInstance gi) { return begun(gi) && possible(gi); }

    /**
     * There are at least two mods to choose between, and a Mobile UI that can open a test colony. Asked again
     * for a search that has begun: the Mobile UI can go back to an older version, and the list can get shorter.
     */
    static boolean possible(GameInstance gi) {
        File dir = new File(gi.getGamePath());
        List<String> order = CrashWatch.order(dir);
        return order.contains(BundledMobileUiMod.PACKAGE_ID) && (CrashWatch.extras(order).size() > 1 || begun(gi))
                && HarmonyUpdate.compare(BundledMobileUiMod.installedVersion(dir), NEEDS_MOBILE_UI) >= 0;
    }

    // ---- The test game ----

    /** Play of a test game, off the main thread: its mods on, the player's own list kept aside. */
    static void starting(GameInstance gi) {
        ModSearch s = ModSearch.read(prefs().getString(KEY_SEARCH, null));
        if (s == null) return;
        prefs().edit().remove(KEY_END).remove(KEY_DUE).apply();
        CrashWatch.modsOffForOneRun(gi, s.list());
    }

    /** The start's picture names the test game instead of a colony. */
    static void cover(Context c, Intent game) {
        ModSearch s = ModSearch.read(prefs().getString(KEY_SEARCH, null));
        if (s == null) return;
        game.putExtra(ClrActivity.EXTRA_START_TITLE, c.getString(R.string.pd_find_title));
        game.putExtra(StartCover.EXTRA_META, game(c, s));
    }

    /** {@link CrashWatch#check}: the test game is over. A crash is an answer. */
    static void ended(boolean crashed, boolean memory) {
        SharedPreferences p = prefs();
        ModSearch s = ModSearch.read(p.getString(KEY_SEARCH, null));
        if (s == null || !s.step.game()) return;
        End end = !crashed ? End.PLAYED : memory ? End.MEMORY : End.CRASHED;
        if (end == End.CRASHED) s.answer(true);
        Log.i(TAG, "test game ended: " + end + ", next: " + s.step);
        p.edit().putString(KEY_SEARCH, s.write()).putString(KEY_END, end.name()).putBoolean(KEY_DUE, true).apply();
    }

    /** Home is back after a test game, and the player hasn't seen the sheet about it. */
    static boolean due(GameInstance gi) { return prefs().getBoolean(KEY_DUE, false) && begun(gi); }

    // ---- What to say ----

    /** Every rebuilt Home looks for a test game: one sheet on this one. */
    private static java.lang.ref.WeakReference<PremiumActivity> on = new java.lang.ref.WeakReference<>(null);

    static void openDue(PremiumActivity a, GameInstance gi) {
        if (on.get() == a) return;
        on = new java.lang.ref.WeakReference<>(a);
        open(a, gi);
    }

    /** The sheet for where the search is now, or what it is when none has begun. */
    static void open(PremiumActivity a, GameInstance gi) {
        if (gi == null || !possible(gi)) return;
        // Its list may be a test game's, and a search among those mods would replace the real one.
        if (InstanceShortcuts.isGameRunning(a)) { a.say(a.getString(R.string.update_game_running), Haptics.WARNING); return; }
        new Thread(() -> {
            CrashWatch.restoreMods(gi);
            File dir = new File(gi.getGamePath());
            Map<String, ModList.Mod> mods = ModList.byId(ModList.installed(dir));
            List<String> own = CrashWatch.extras(CrashWatch.order(dir));
            own.retainAll(mods.keySet());
            String of = gi.getName() + "\n" + stamp(own, mods);
            ModSearch kept = begun(gi) ? ModSearch.read(prefs().getString(KEY_SEARCH, null)) : null;
            boolean same = kept != null && of.equals(prefs().getString(KEY_OF, null));
            ModSearch s = same ? kept : fresh(gi, own, mods);
            Talk t = new Talk(a, gi, of, mods, s);
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (same) t.now(End.valueOf(prefs().getString(KEY_END, End.PLAYED.name())), prefs().contains(KEY_END));
                else t.begin(kept != null);
            });
        }, "rd-find-mod").start();
    }

    /** Which mods are on, and which version of each: a search among other ones would prove nothing. */
    private static String stamp(List<String> own, Map<String, ModList.Mod> mods) {
        StringBuilder sb = new StringBuilder();
        for (String id : own) sb.append(id).append(' ').append(new File(mods.get(id).folder, "About/About.xml").lastModified()).append('\n');
        return Integer.toHexString(sb.toString().hashCode());
    }

    private static ModSearch fresh(GameInstance gi, List<String> own, Map<String, ModList.Mod> mods) {
        Map<String, List<String>> needs = new HashMap<>();
        for (String id : own) {
            List<String> n = new ArrayList<>();
            for (ModList.Dependency d : mods.get(id).dependencies) n.add(d.among(own) != null ? d.among(own) : d.packageId);
            needs.put(id, n);
        }
        return ModSearch.start(own, needs, suspect(gi, own, mods), CrashWatch.stopsBeforeMenu(gi));
    }

    /** The mod that the last game's log names, or null. */
    private static String suspect(GameInstance gi, List<String> own, Map<String, ModList.Mod> mods) {
        File log = ReportSender.playerLog(gi);
        if (!log.isFile() || log.length() > LOG_MAX) return null;
        Map<String, String> code = new HashMap<>();
        Set<String> shared = new HashSet<>();
        for (String id : own)
            for (String file : codeFiles(mods.get(id).folder, 3, false, new HashSet<>()))
                if (code.putIfAbsent(file, id) != null) shared.add(file);   // which of them it is, a log can't say
        code.keySet().removeAll(shared);
        try (BufferedReader r = java.nio.file.Files.newBufferedReader(log.toPath(), java.nio.charset.StandardCharsets.ISO_8859_1)) {
            String id = LogSuspect.find(r, code);
            Log.i(TAG, "the log names " + (id == null ? "no mod" : id));
            return id;
        } catch (java.io.IOException e) {
            return null;
        }
    }

    /** The names of a mod's code files (Assemblies, 1.7/Assemblies, Common/Assemblies), in lower case without ".dll". */
    private static Set<String> codeFiles(File dir, int deep, boolean code, Set<String> out) {
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) {
            String name = f.getName().toLowerCase(java.util.Locale.ROOT);
            if (f.isDirectory()) {
                if (deep > 0) codeFiles(f, deep - 1, code || name.equals("assemblies"), out);
            } else if (code && name.endsWith(".dll")) {
                out.add(name.substring(0, name.length() - 4));
            }
        }
        return out;
    }

    private static String game(Context c, ModSearch s) { return c.getString(R.string.pd_find_game, s.games + 1, s.games + s.left()); }

    /** The sheets. Closing one by a tap beside it leaves the search where it is; the Mods page has the way back. */
    private static final class Talk {
        private final PremiumActivity a;
        private final GameInstance gi;
        private final String of;
        private final Map<String, ModList.Mod> mods;
        private final ModSearch s;

        Talk(PremiumActivity a, GameInstance gi, String of, Map<String, ModList.Mod> mods, ModSearch s) {
            this.a = a;
            this.gi = gi;
            this.of = of;
            this.mods = mods;
            this.s = s;
        }

        void begin(boolean changed) {
            StringBuilder m = new StringBuilder();
            if (changed) m.append(a.getString(R.string.pd_find_changed)).append("\n\n");
            m.append(a.getString(R.string.pd_find_intro, s.left())).append("\n\n").append(a.getString(R.string.pd_find_safe));
            Sheet sh = sheet(R.string.pd_find_title, m).cancelLabel(a.getString(R.string.pd_crash_not_now));
            if (changed) stop(sh);
            sh.confirm(a.getString(R.string.pd_find_go), false, () -> { save(); next(false); }).show();
        }

        /** @param end how the last test game ended, if {@code played} */
        void now(End end, boolean played) {
            if (played && s.step.game() && end != End.CRASHED) ask(end == End.MEMORY);
            else next(played && end == End.CRASHED);
        }

        private void ask(boolean memory) {
            stop(sheet(R.string.pd_find_ask, a.getString(memory ? R.string.pd_find_memory : R.string.pd_find_ask_meta))
                    .item(R.drawable.ic_pd_s_restore, a.getString(R.string.pd_find_again), this::play))
                    .other(a.getString(R.string.pd_find_broken), () -> answer(true))
                    .confirm(a.getString(R.string.pd_find_works), false, () -> answer(false)).show();
        }

        private void answer(boolean broken) {
            s.answer(broken);
            save();
            next(false);
        }

        private void next(boolean crashed) {
            if (s.step.over()) { over(); return; }
            if (!s.step.game()) { goOn(); return; }
            StringBuilder m = new StringBuilder();
            if (crashed) m.append(a.getString(R.string.pd_find_crashed)).append("\n\n");
            switch (s.step) {
                case LOG: m.append(a.getString(R.string.pd_find_log, names(s.one))); break;
                case FULL: m.append(a.getString(R.string.pd_find_full)); break;
                case PROOF: m.append(a.getString(R.string.pd_find_last, names(s.one))); break;
                case NONE: m.append(a.getString(R.string.pd_find_none)); break;
                default: m.append(a.getString(R.string.pd_find_some, s.list().size(), CrashWatch.extras(CrashWatch.order(new File(gi.getGamePath()))).size()));
            }
            stop(new Sheet(a, game(a, s)).icon(R.drawable.ic_pd_search, Sheet.TINT_AMBER).message(m).onClose(FindMod::seen))
                    .cancelLabel(a.getString(R.string.pd_crash_not_now))
                    .confirm(a.getString(R.string.pd_play), false, this::play).show();
        }

        /** More than one mod is in it: that costs more games, so the player says if. */
        private void goOn() {
            boolean second = s.step == ModSearch.Step.ASK_SECOND;
            Sheet sh = sheet(second ? R.string.pd_find_second : R.string.pd_find_two,
                    second ? a.getString(R.string.pd_find_second_meta, names(s.one), s.left()) : a.getString(R.string.pd_find_two_meta, s.left()));
            if (second) sh.item(R.drawable.ic_pd_s_off, a.getString(R.string.pd_find_leave), this::leaveOff);
            stop(sh).cancelLabel(a.getString(R.string.pd_crash_not_now))
                    .confirm(a.getString(R.string.pd_find_go), false, () -> { s.goOn(); save(); next(false); }).show();
        }

        private void over() {
            if (s.step == ModSearch.Step.NOT_HERE) {
                sheet(R.string.pd_find_nothere, a.getString(R.string.pd_find_nothere_meta))
                        .ok(a.getString(R.string.pd_x_close), this::end).show();
            } else if (s.step == ModSearch.Step.NOT_MODS) {
                sheet(R.string.pd_find_notmods, a.getString(R.string.pd_find_notmods_meta))
                        .other(a.getString(R.string.pd_x_close), this::end)
                        .confirm(a.getString(R.string.pd_set_report), false, () -> { end(); a.openReportForm(null); }).show();
            } else {
                List<String> bad = new ArrayList<>(s.before);
                bad.addAll(s.one);
                StringBuilder m = new StringBuilder(a.getString(!s.before.isEmpty() ? R.string.pd_find_found_more
                        : s.together ? R.string.pd_find_found_two : R.string.pd_find_found_meta, names(bad)));
                List<String> more = new ArrayList<>(s.off());
                more.removeAll(bad);
                if (!more.isEmpty()) m.append("\n\n").append(a.getString(R.string.pd_find_found_with, names(more)));
                Sheet sh = sheet(R.string.pd_find_found, m);
                for (String id : bad) {
                    long ws = ModListLink.workshopId(mods.get(id));
                    if (ws > 0) sh.item(R.drawable.ic_pd_s_open, a.getString(R.string.pd_mf_open_desc, name(id)),
                            () -> a.openWorkshop("https://steamcommunity.com/sharedfiles/filedetails/?id=" + ws));
                }
                sh.other(a.getString(R.string.pd_find_keep), this::end)
                        .confirm(a.getString(R.string.pd_find_leave), false, this::leaveOff).show();
            }
        }

        private Sheet sheet(int title, CharSequence message) {
            return new Sheet(a, a.getString(title)).icon(R.drawable.ic_pd_search, Sheet.TINT_AMBER).message(message).onClose(FindMod::seen);
        }

        private Sheet stop(Sheet sh) { return sh.danger(R.drawable.ic_pd_s_off, a.getString(R.string.pd_find_stop), this::end); }

        private void play() { a.play(null, CrashWatch.Run.SEARCH); }

        private void leaveOff() {
            Collection<String> off = s.off();
            String names = names(off);
            end();
            new Thread(() -> {
                File dir = new File(gi.getGamePath());
                List<String> order = CrashWatch.order(dir);
                order.removeAll(off);
                boolean ok = !order.isEmpty() && ModList.writeOrder(dir, order);
                a.runOnUiThread(() -> {
                    if (a.isFinishing() || a.isDestroyed()) return;
                    a.modsChanged();
                    if (ok) a.say(a.getString(R.string.pd_find_off, names), Haptics.SUCCESS);
                    else a.say(a.getString(R.string.pd_m_failed), Haptics.ERROR);
                });
            }, "rd-find-mod").start();
        }

        private void save() {
            prefs().edit().putString(KEY_SEARCH, s.write()).putString(KEY_OF, of).remove(KEY_END).remove(KEY_DUE).apply();
            a.modsChanged();
        }

        private void end() {
            prefs().edit().remove(KEY_SEARCH).remove(KEY_OF).remove(KEY_END).remove(KEY_DUE).apply();
            a.modsChanged();
        }

        private String name(String id) {
            ModList.Mod m = mods.get(id);
            return m == null || m.name.isEmpty() ? id : m.name;
        }

        private String names(Collection<String> ids) {
            List<String> n = new ArrayList<>();
            for (String id : ids) n.add(name(id));
            return String.join(", ", n);
        }
    }

    /** A sheet was closed, whichever way: Home doesn't bring it back by itself. */
    private static void seen() {
        on = new java.lang.ref.WeakReference<>(null);
        prefs().edit().remove(KEY_DUE).apply();
    }
}
