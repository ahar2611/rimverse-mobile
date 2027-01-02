package com.rimdroid.premium;

import java.util.ArrayList;
import java.util.List;

/**
 * Which start of the phone test comes next (docs/device-lab-tests.md). After a check's own starts the run's last check goes on with
 * more scenarios, as long as they fit. When a start crashes it is done again: first the same, then with lower graphics, then with
 * less memory, one change at a time, so the run itself says what the crash hangs on. No Android in here, so it can be tested.
 */
final class TestPlan {
    private TestPlan() {}

    /** More than these never begin in one check. */
    static final int MOST = 12;
    /** A start with one minute of playing, on a weak phone. */
    static final long START_MS = 5 * 60_000L;
    /** The first two starts of a check always belong to it. */
    private static final int SURE = 2;

    enum Kind { OWN, MORE, SAME, GRAPHICS, MEMORY }

    /** How a start ended. LATE: it was in the colony when the game went away. NEVER: no colony, but no crash either. */
    enum End { OK, CRASH, LATE, NEVER }

    static final String LOWER_GRAPHICS = "RIMVERSE_TEST_PRESET=battery RIMVERSE_TEST_SIZE=50",
            LESS_MEMORY = "RIMVERSE_TEST_PICTURES=smallest", FRESH = "RIMVERSE_TEST_FRESH=1";

    /** Without a test-more.txt: what players do and the usual two starts don't show. */
    static final List<String> MORE = List.of("60 RIMVERSE_TEST_OPEN=1", "60 RIMVERSE_TEST_FAR=1", "60 RIMVERSE_TEST_SLIDES=60", "60 RIMVERSE_TEST_PRESET=smooth");

    /** One scenario: seconds in the colony and the start's words, null = none. */
    static final class Try {
        final int seconds;
        final String words;
        Try(int seconds, String words) { this.seconds = seconds; this.words = words; }

        /** What it may take, all the extra parts counted. */
        long ms() {
            return START_MS + 1000L * Math.max(0, seconds - 60 + (TestRun.opens(words) ? TestRun.opensFor() : 0) + TestRun.slides(words));
        }

        /** Seconds it may wait for the colony and still be over in time: the lab cuts a longer run off and then nothing of it is sure.
         *  {@code left}: of the run; 130 s are for the minute of playing, another app over the game and the way back. */
        int limit(long left, int most) { return (int) Math.max(120, Math.min(most, (left - ms() + START_MS) / 1000 - 130)); }
    }

    /** A start that is over, or the next one. */
    static final class Step {
        final Kind kind;
        final int index;          // of the scenario, the check's own ones first
        final End end;            // null: not over yet
        Step(Kind kind, int index, End end) { this.kind = kind; this.index = index; this.end = end; }

        static Step read(String line) {
            String[] w = line.trim().split(" ");
            return new Step(Kind.valueOf(w[0]), Integer.parseInt(w[1]), w.length > 2 ? End.valueOf(w[2]) : null);
        }

        @Override public String toString() { return kind + " " + index + (end == null ? "" : " " + end); }
    }

    /** What a start wrote down (TestRun) says how it ended. Null: it wrote nothing. */
    static End end(String run) {
        if (run == null) return End.CRASH;
        if (run.contains("\n# done")) return End.OK;   // also when the phone closed it behind another app
        if (run.contains("\n# no colony") || run.contains("\n# no menu")) return End.NEVER;
        return run.contains(",1x,") || run.contains(",3x") ? End.LATE : End.CRASH;
    }

    /** Lines of SECONDS WORDS. */
    static List<Try> more(List<String> lines) {
        List<Try> out = new ArrayList<>();
        for (String l : lines) {
            String[] w = l.trim().split("\\s+", 2);
            if (!w[0].isEmpty()) out.add(new Try(Integer.parseInt(w[0]), w.length > 1 ? w[1] : null));
        }
        return out;
    }

    /** The words of a step: the scenario's own and what the step changes about them, which wins. The first start again begins without
     *  what the crashed one had kept, as that one did. */
    static String words(Step s, Try t) {
        boolean own = s.kind == Kind.OWN || s.kind == Kind.MORE;
        String extra = ((own || s.index > 0 ? "" : FRESH + " ")
                + (s.kind == Kind.GRAPHICS ? LOWER_GRAPHICS : s.kind == Kind.MEMORY ? LESS_MEMORY : "")).trim();
        if (extra.isEmpty()) return t.words;
        StringBuilder out = new StringBuilder();
        if (t.words != null) for (String w : t.words.trim().split("\\s+"))
            if (TestRun.word(extra, w.split("=", 2)[0]) == null) out.append(w).append(' ');
        return out.append(extra).toString();
    }

    /**
     * @param done the check's starts so far
     * @param own how many of {@code all} are the check's own; the rest is for the time nobody needs
     * @param left what is left of the run
     * @param later what the checks after this one may need of it, 0 in the last
     * @return null when the check is over
     */
    static Step next(List<Step> done, List<Try> all, int own, boolean canSaveMemory, long left, long later) {
        if (done.isEmpty()) return own > 0 ? new Step(Kind.OWN, 0, null) : null;
        if (done.size() >= MOST) return null;
        Step last = done.get(done.size() - 1);
        boolean crashed = last.end == End.CRASH || last.end == End.LATE;
        boolean again = done.stream().anyMatch(s -> s.kind == Kind.SAME);   // one crash a check is looked into
        if (crashed && (last.kind != Kind.OWN && last.kind != Kind.MORE || !again) && left - later >= all.get(last.index).ms()) {
            Kind k = last.kind == Kind.OWN || last.kind == Kind.MORE ? Kind.SAME : last.kind == Kind.SAME ? Kind.GRAPHICS
                    : last.kind == Kind.GRAPHICS && canSaveMemory ? Kind.MEMORY : null;
            if (k != null) return new Step(k, last.index, null);
        }
        boolean cameBack = last.kind == Kind.SAME && last.end == End.OK;
        End first = first(done, last.index).end;
        // A scenario that never got to the colony, and a game that doesn't either: the next one would do the same.
        if (!cameBack && first != End.OK && first != End.LATE) return null;
        int i = last.index + 1;
        if (i < own) return done.size() < SURE || left >= START_MS ? new Step(Kind.OWN, i, null) : null;
        if (i >= all.size() || later > 0 || !cameBack && first != End.OK || left < all.get(i).ms()) return null;
        return new Step(Kind.MORE, i, null);
    }

    /** The scenario's first go, before anything was changed. */
    private static Step first(List<Step> done, int index) {
        for (Step s : done) if (s.index == index) return s;
        throw new IllegalArgumentException("no start " + index);
    }

    /** What the crashes say, null when there was none. */
    static String verdict(List<Step> done) {
        StringBuilder out = new StringBuilder();
        for (int n = 0; n < done.size(); n++) {
            Step s = done.get(n);
            if (s.kind != Kind.OWN && s.kind != Kind.MORE || s.end != End.CRASH && s.end != End.LATE) continue;
            if (out.length() > 0) out.append("; ");
            out.append("start ").append(n + 1).append(" crashed").append(s.end == End.LATE ? " in the colony" : " before the colony");
            Step last = null;
            for (Step t : done) if (t.index == s.index && t != s) last = t;
            if (last == null) out.append(", not done again");
            else if (last.end == End.NEVER) out.append(", again without a colony or a crash");
            else if (last.end != End.OK) out.append(last.kind == Kind.SAME ? ", again with the same settings" : last.kind == Kind.GRAPHICS
                    ? ", again with lower graphics" : ", again with lower graphics and with less memory");
            else out.append(last.kind == Kind.SAME ? ", but not again with the same settings" : last.kind == Kind.GRAPHICS
                    ? ", again with the same settings, not with lower graphics" : ", again with the same settings and lower graphics, not with less memory");
        }
        return out.length() == 0 ? null : out.toString();
    }
}
