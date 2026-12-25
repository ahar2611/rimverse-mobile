package com.rimdroid.premium;

import android.content.Context;

import com.rimdroid.game.GameInstance;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.TreeMap;

/**
 * How long this start still takes (L20), from this phone's own last start of the same kind. Into the menu or into a
 * save, and the first start after something changed or a repeated one: four kinds that take very different times.
 * Everything stays on the phone.
 *
 * <p>Only finished starts are kept, so a start that Android closed, that crashed or that the player left says nothing.
 * The time left is what the last start needed from the same step to its end: every new step puts it right.
 */
final class StartTimes {
    /** The steps StartCover shows. */
    static final int STEPS = 4;
    /** A start that takes less shows no time. On a strong phone only an unusually long one does. */
    static final long SHORT_MS = 30_000, SHORT_STRONG_MS = 60_000;
    /** Nothing about the last seconds: "about a minute" would be wrong then. */
    static final long LAST_MS = 20_000;
    /** What a repeated start took of the first one: 0.46 to 0.85 on six real phones (Dec 25). Until there is one to go by. */
    static final float AGAIN = 0.7f;

    /** What {@link #line} says when it isn't a number of minutes. */
    static final int NOTHING = 0, FIRST = -1, VERY_FIRST = -2;

    /** A finished start: how many mods, when each step began and when the game was there, in ms after the picture came up. */
    private static final class Past {
        final int mods;
        final long[] at = new long[STEPS + 1];

        Past(int mods) { this.mods = mods; }

        long end() { return at[STEPS]; }

        /** A list that is much longer or shorter now says nothing about this start. */
        boolean fits(int now) { return Math.abs(now - mods) <= Math.max(5, mods / 4); }

        Past times(float f) {
            Past p = new Past(mods);
            for (int i = 0; i <= STEPS; i++) p.at[i] = Math.round(at[i] * f);
            return p;
        }
    }

    private final Map<String, Past> all = new TreeMap<>();
    private final String of;
    private final int mods;
    private final boolean save;
    /** The first start of this app, game, Mobile UI and mod list. */
    final boolean first;
    private final Past last;   // null: none to go by
    private int shown = Integer.MAX_VALUE;

    /**
     * @param text what {@link #finished} gave last time, or null
     * @param of   the app, the game build and copy, Mobile UI and the mod list; no line breaks
     * @param save the start goes on into a save
     */
    StartTimes(String text, String of, int mods, boolean save) {
        this.of = of;
        this.mods = mods;
        this.save = save;
        String[] lines = text == null ? new String[0] : text.split("\n");
        first = lines.length == 0 || !lines[0].equals(of);
        for (int i = 1; i < lines.length; i++) {
            String[] w = lines[i].split(" ");
            if (w.length != STEPS + 2) continue;
            try {
                Past p = new Past(Integer.parseInt(w[1]));
                for (int s = 1; s <= STEPS; s++) p.at[s] = Math.max(p.at[s - 1], Long.parseLong(w[s + 1]));
                all.put(w[0], p);
            } catch (NumberFormatException ignored) { }   // a broken line is no start
        }
        Past p = all.get(kind(first));
        if (p == null || !p.fits(mods)) {
            Past f = first ? null : all.get(kind(true));
            p = f != null && f.fits(mods) ? f.times(AGAIN) : null;
        }
        last = p;
    }

    private String kind(boolean first) { return (save ? "save" : "menu") + (first ? "-first" : "-again"); }

    /** Whether this start says anything about its time; decided once, so that the card doesn't jump. */
    boolean speaks(boolean strongPhone) {
        long worth = strongPhone ? SHORT_STRONG_MS : SHORT_MS;
        if (last != null) return last.end() >= worth;
        if (!first) return false;
        if (all.isEmpty()) return !strongPhone;
        for (Past p : all.values()) if (p.end() >= worth) return true;
        return false;   // it never takes long here
    }

    /** How long the last start like this one took, 0 when there is none. */
    long lastMs() { return last == null ? 0 : last.end(); }

    /**
     * What to say now: whole minutes left, {@link #FIRST} or {@link #VERY_FIRST} for a sentence, or {@link #NOTHING}.
     * The number never goes up, and it goes away when a step takes longer than it did.
     *
     * @param inStepMs how long this step has been going on
     */
    int line(int step, long inStepMs) {
        if (last == null) return step >= STEPS - 1 || !first ? NOTHING : all.isEmpty() ? VERY_FIRST : FIRST;
        // The menu follows within a second or two; a save still has to load.
        if (step >= STEPS - 1 && !save) return NOTHING;
        long took = last.at[step + 1] - last.at[step];
        if (inStepMs > took + Math.max(5_000, last.end() / 10)) return NOTHING;
        long left = last.end() - last.at[step + 1] + Math.max(0, took - inStepMs);
        if (left < LAST_MS) return NOTHING;
        shown = Math.min(shown, Math.max(1, Math.round(left / 60_000f)));
        return shown;
    }

    /**
     * The start is through: what to keep.
     *
     * @param at when each step began, 0 for one that never showed
     */
    String finished(long[] at, long end) {
        Past p = new Past(mods);
        p.at[STEPS] = end;
        // A step nobody saw begin (skipped, or the picture had left) is as long as nothing.
        for (int s = STEPS - 1; s > 0; s--) p.at[s] = at[s] > 0 ? Math.min(at[s], p.at[s + 1]) : p.at[s + 1];
        all.put(kind(first), p);
        StringBuilder b = new StringBuilder(of);
        for (Map.Entry<String, Past> e : all.entrySet()) {
            b.append('\n').append(e.getKey()).append(' ').append(e.getValue().mods);
            for (int s = 1; s <= STEPS; s++) b.append(' ').append(e.getValue().at[s]);
        }
        return b.toString();
    }

    // ---- on the phone ----

    private static File file(Context c) { return new File(c.getFilesDir(), "start-steps.txt"); }

    /** Reads the last starts, off the main thread; null for a start that isn't the player's own game (a light start, a test game). */
    static StartTimes read(Context c, GameInstance gi, boolean save) {
        if (gi == null || !CrashWatch.ownGame()) return null;
        File dir = new File(gi.getGamePath());
        java.util.List<String> on = CrashWatch.order(dir);
        String of = CrashWatch.copy(gi) + " " + BundledMobileUiMod.installedVersion(dir) + " " + String.join("\n", on).hashCode();
        String text = null;
        try {
            text = new String(Files.readAllBytes(file(c).toPath()), StandardCharsets.UTF_8);
        } catch (Exception ignored) { }   // the first one
        return new StartTimes(text, of.replace('\n', ' '), on.size(), save);
    }

    static void keep(Context c, String text) {
        try {
            Files.write(file(c).toPath(), text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            android.util.Log.w("RimDroid/StartCover", "start times not kept: " + e);
        }
    }
}
