package com.rimdroid.premium;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * L17, "Find the mod that breaks it" (Dec 24, Lanney): which mods the next test game has, and what follows from
 * its answer. Half of the suspects are on, then half of what is left, so 100 mods take about 9 games.
 *
 * <p>What a mod needs is on with it, and off goes everything that needs it. The answers are the player's, so
 * nothing is taken as found before one game with everything else on worked. No Android here: unit-tested.
 * {@link FindMod} starts the games.
 */
final class ModSearch {
    enum Step {
        /** The next game: everything but the mod the log names. */
        LOG,
        /** The next game: everything, to see if it breaks in a test colony at all. */
        FULL,
        /** The next game: half of the suspects. */
        HALF,
        /** The next game: everything but the one left. */
        PROOF,
        /** The next game: only the one left, because without it something still breaks. */
        ALONE,
        /** The next game: what worked before, and some of the rest. */
        TOGETHER,
        /** The next game: none of them. Every game broke so far, so it may not be the mods. */
        NONE,

        /** It breaks only when mods are together that worked apart. {@link #goOn} looks for one of them. */
        ASK_TOGETHER,
        /** {@link #one} breaks it, and without it another one still does. {@link #goOn} leaves it off and looks on. */
        ASK_SECOND,

        /** Without {@link #one} everything else works. */
        FOUND,
        /** All mods on, and it worked: the search can't find it. */
        NOT_HERE,
        /** It breaks without any of the mods. */
        NOT_MODS;

        boolean game() { return ordinal() <= NONE.ordinal(); }

        boolean over() { return ordinal() >= FOUND.ordinal(); }
    }

    /** The player's own mods in their order, without the ones that are on in every game. */
    private final List<String> mods;
    /** What a mod needs of {@link #mods}. */
    private final Map<String, Set<String>> needs;

    Step step;
    /** The test games so far, answered ones only. */
    int games;
    /** The mod that breaks it; more than one only when they all need each other. */
    List<String> one = new ArrayList<>();
    /** {@link #one} breaks it only together with another mod. */
    boolean together;
    /** Broke it too and were found before {@link #one}. */
    List<String> before = new ArrayList<>();
    /** {@link #before} and what needs them: off for good. */
    private Set<String> out = new LinkedHashSet<>();
    private List<String> suspects = new ArrayList<>();
    /** What is on in the next game. */
    private Set<String> on = new LinkedHashSet<>();
    /** {@link #one} was seen to break it, with nothing else on but what it needs. */
    private boolean seen;
    /** The games that worked. */
    private List<Set<String>> worked = new ArrayList<>();
    /** TOGETHER: these worked, and with all of {@link #rest} it breaks. The first {@code low} of them still work, the first {@code high} don't. */
    private Set<String> base = new LinkedHashSet<>();
    private List<String> rest = new ArrayList<>();
    private int low, high;

    private ModSearch(List<String> mods, Map<String, Set<String>> needs) {
        this.mods = mods;
        this.needs = needs;
    }

    /**
     * @param mods the player's mods that are on, in their order, without the game, its expansions, Harmony and Mobile UI
     * @param needs what each of them needs; others than {@code mods} are left out
     * @param guess the one the log names, or null
     * @param known it breaks before the menu with all of them, so no game has to show that
     */
    static ModSearch start(List<String> mods, Map<String, ? extends Collection<String>> needs, String guess, boolean known) {
        Map<String, Set<String>> own = new HashMap<>();
        for (String m : mods) {
            Set<String> n = new LinkedHashSet<>();
            Collection<String> all = needs.get(m);
            if (all != null) for (String x : all) if (mods.contains(x) && !x.equals(m)) n.add(x);
            own.put(m, n);
        }
        ModSearch s = new ModSearch(new ArrayList<>(mods), own);
        s.seen = known;
        if (guess != null && mods.contains(guess)) {
            s.one.add(guess);
            s.game(Step.LOG, s.without(s.one));
        } else if (known && !mods.isEmpty()) {
            s.suspects.addAll(mods);
            s.next();
        } else {
            s.game(Step.FULL, new LinkedHashSet<>(mods));
        }
        return s;
    }

    /** About this many games for so many mods. */
    static int about(int mods, boolean known) { return halvings(mods) + (known ? 1 : 2); }

    private static int halvings(int n) { return n < 2 ? 0 : (int) Math.round(Math.log(n) / Math.log(2)); }

    /** About this many games to go, the next one included. */
    int left() {
        switch (step) {
            case FULL: if (!one.isEmpty()) return 1;   // else as LOG
            case LOG: return about(mods.size(), false);
            case HALF: return Math.max(1, halvings(suspects.size())) + 1;
            case PROOF: case ALONE: case NONE: return 1;
            case TOGETHER: return Math.max(1, halvings(high - low)) + 1;
            case ASK_TOGETHER: return halvings(rest.size()) + 1;
            case ASK_SECOND: return halvings(without(one).size()) + 1;
            default: return 0;
        }
    }

    /** The mods of the next game, in the player's order; the ones that are always on aren't in it. */
    List<String> list() { return ordered(on); }

    /** What goes off with {@link #one} because it needs it, in the player's order. */
    List<String> offWith() {
        Set<String> gone = gone(one);
        gone.removeAll(one);
        gone.removeAll(out);
        return ordered(gone);
    }

    /** Everything to switch off in the end: what was found, and what needs it. */
    Set<String> off() {
        Set<String> all = new LinkedHashSet<>(out);
        all.addAll(gone(one));
        return all;
    }

    /** The answer to the game just played. */
    void answer(boolean broken) {
        if (!step.game()) return;
        games++;
        if (!broken) worked.add(on);
        if (broken && on.isEmpty()) { step = Step.NOT_MODS; return; }
        switch (step) {
            case LOG:
                if (!broken) {
                    // Nobody saw it break in a test colony so far: without that, any mod would look guilty.
                    if (seen) step = Step.FOUND; else game(Step.FULL, new LinkedHashSet<>(mods));
                    return;
                }
                one.clear();
                suspects = ordered(on);   // it breaks without that one, so all of these are left
                seen = true;
                next();
                break;
            case FULL:
                if (!broken) { step = Step.NOT_HERE; return; }
                if (!one.isEmpty()) { step = Step.FOUND; return; }   // it worked without that one (LOG)
                suspects = ordered(on);
                seen = true;
                next();
                break;
            case HALF:
                if (broken) suspects.retainAll(on);
                else suspects.removeAll(on);
                seen = broken && on.equals(with(suspects));
                next();
                break;
            case PROOF:
                if (!broken) step = Step.FOUND;
                else if (!seen) game(Step.ALONE, with(one));
                else if (worked.isEmpty()) game(Step.NONE, new LinkedHashSet<>());
                else step = Step.ASK_SECOND;
                break;
            case ALONE:
                if (broken) step = Step.ASK_SECOND;
                else apart();
                break;
            case NONE:
                step = Step.ASK_SECOND;   // it worked, so it is the mods
                break;
            default:
                if (broken) high = (low + high) / 2;
                else low = (low + high) / 2;
                nextTogether();
        }
    }

    /** The player goes on after {@link Step#ASK_TOGETHER} or {@link Step#ASK_SECOND}. */
    void goOn() {
        if (step == Step.ASK_TOGETHER) {
            nextTogether();
        } else if (step == Step.ASK_SECOND) {
            before.addAll(one);
            out.addAll(gone(one));
            one.clear();
            together = false;
            seen = true;
            suspects = ordered(without(one));
            // What was on in a game that worked is no first guess.
            List<String> first = new ArrayList<>(suspects);
            for (Set<String> w : worked) first.removeAll(w);
            if (!first.isEmpty()) {
                seen = first.size() == suspects.size();
                suspects = first;
            }
            next();
        }
    }

    private void game(Step step, Set<String> on) {
        this.step = step;
        this.on = on;
    }

    /** Half of the suspects, or the proof when one is left. */
    private void next() {
        Set<String> half = half();
        if (half != null) { game(Step.HALF, with(half)); return; }
        one = new ArrayList<>(suspects);
        game(Step.PROOF, without(one));
        if (worked.contains(on)) step = Step.FOUND;   // that very game was played already
    }

    /** About half of the suspects, each with what it needs of them; null when they can't be split. */
    private Set<String> half() {
        Set<String> half = new LinkedHashSet<>();
        Set<String> smallest = null;
        for (String m : suspects) {
            Set<String> more = with(java.util.Collections.singleton(m));
            more.retainAll(suspects);
            if (more.size() < suspects.size() && (smallest == null || more.size() < smallest.size())) smallest = more;
            more.addAll(half);
            if (more.size() <= suspects.size() / 2) half = more;
        }
        return half.isEmpty() ? smallest : half;
    }

    /**
     * The last one left isn't it: alone it works, and without it it still breaks. So it takes two that were
     * never on in the same half. Between a game that worked and the one without it, which didn't, there is a
     * mod that makes the difference.
     */
    private void apart() {
        Set<String> on = without(one);
        base = new LinkedHashSet<>();
        for (Set<String> w : worked) {
            Set<String> both = new LinkedHashSet<>(w);
            both.retainAll(on);
            if (both.size() > base.size()) base = both;
        }
        rest = new ArrayList<>();
        for (String m : ordered(on)) addNeedsFirst(m);
        if (rest.isEmpty()) {
            // The same mods worked before, so the problem comes and goes. That it broke is what counts.
            suspects = ordered(on);
            seen = true;
            next();
            return;
        }
        low = 0;
        high = rest.size();
        one.clear();
        together = true;
        step = Step.ASK_TOGETHER;
    }

    private void addNeedsFirst(String m) {
        for (String x : ordered(with(java.util.Collections.singleton(m))))
            if (!x.equals(m) && !base.contains(x) && !rest.contains(x) && !with(java.util.Collections.singleton(x)).contains(m)) addNeedsFirst(x);
        if (!base.contains(m) && !rest.contains(m)) rest.add(m);
    }

    private void nextTogether() {
        if (high - low > 1) {
            Set<String> some = new LinkedHashSet<>(base);
            some.addAll(rest.subList(0, (low + high) / 2));
            game(Step.TOGETHER, with(some));
            return;
        }
        one = new ArrayList<>(rest.subList(high - 1, high));
        seen = true;   // with it, it broke; without it, it worked
        game(Step.PROOF, without(one));
    }

    /** These and everything they need. */
    private Set<String> with(Collection<String> some) {
        Set<String> all = new LinkedHashSet<>(some);
        List<String> look = new ArrayList<>(some);
        while (!look.isEmpty())
            for (String x : needs.get(look.remove(look.size() - 1))) if (all.add(x)) look.add(x);
        return all;
    }

    /** These and everything that needs them. */
    private Set<String> gone(Collection<String> some) {
        Set<String> all = new LinkedHashSet<>(some);
        for (boolean more = true; more; ) {
            more = false;
            for (String m : mods) if (!all.contains(m) && !java.util.Collections.disjoint(needs.get(m), all)) more = all.add(m);
        }
        return all;
    }

    /** Everything that is left but these. */
    private Set<String> without(Collection<String> some) {
        Set<String> all = new LinkedHashSet<>(mods);
        all.removeAll(out);
        all.removeAll(gone(some));
        return all;
    }

    private List<String> ordered(Collection<String> some) {
        List<String> in = new ArrayList<>();
        for (String m : mods) if (some.contains(m)) in.add(m);
        return in;
    }

    // ---- Kept between the games ----

    String write() {
        JsonObject o = new JsonObject();
        o.add("mods", array(mods));
        JsonObject n = new JsonObject();
        for (String m : mods) if (!needs.get(m).isEmpty()) n.add(m, array(needs.get(m)));
        o.add("needs", n);
        o.addProperty("step", step.name());
        o.addProperty("games", games);
        o.add("one", array(one));
        o.addProperty("together", together);
        o.add("before", array(before));
        o.add("out", array(out));
        o.add("suspects", array(suspects));
        o.add("on", array(on));
        o.addProperty("seen", seen);
        JsonArray w = new JsonArray();
        for (Set<String> s : worked) w.add(array(s));
        o.add("worked", w);
        o.add("base", array(base));
        o.add("rest", array(rest));
        o.addProperty("low", low);
        o.addProperty("high", high);
        return o.toString();
    }

    /** Null when there is none, or none we can read. */
    static ModSearch read(String json) {
        if (json == null) return null;
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            List<String> mods = strings(o.get("mods"));
            Map<String, Set<String>> needs = new HashMap<>();
            for (String m : mods) needs.put(m, new LinkedHashSet<>(strings(o.getAsJsonObject("needs").get(m))));
            ModSearch s = new ModSearch(mods, needs);
            s.step = Step.valueOf(o.get("step").getAsString());
            s.games = o.get("games").getAsInt();
            s.one = strings(o.get("one"));
            s.together = o.get("together").getAsBoolean();
            s.before = strings(o.get("before"));
            s.out = new LinkedHashSet<>(strings(o.get("out")));
            s.suspects = strings(o.get("suspects"));
            s.on = new LinkedHashSet<>(strings(o.get("on")));
            s.seen = o.get("seen").getAsBoolean();
            for (JsonElement w : o.getAsJsonArray("worked")) s.worked.add(new LinkedHashSet<>(strings(w)));
            s.base = new LinkedHashSet<>(strings(o.get("base")));
            s.rest = strings(o.get("rest"));
            s.low = o.get("low").getAsInt();
            s.high = o.get("high").getAsInt();
            return s;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static JsonArray array(Collection<String> some) {
        JsonArray a = new JsonArray();
        for (String s : some) a.add(s);
        return a;
    }

    private static List<String> strings(JsonElement a) {
        List<String> l = new ArrayList<>();
        if (a != null) for (JsonElement e : a.getAsJsonArray()) l.add(e.getAsString());
        return l;
    }
}
