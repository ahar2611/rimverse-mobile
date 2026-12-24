package com.rimdroid.premium;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

public class ModSearchTest {
    private static List<String> mods(int n) {
        List<String> l = new ArrayList<>();
        for (int i = 0; i < n; i++) l.add("m" + i);
        return l;
    }

    private final Map<String, List<String>> needs = new HashMap<>();

    private void needs(String mod, String... what) { needs.put(mod, Arrays.asList(what)); }

    /** Plays it through, with a phone that is switched off between any two games; says yes to going on. */
    private ModSearch play(ModSearch s, List<String> mods, Predicate<Set<String>> breaks) {
        for (int i = 0; i < 60 && !s.step.over(); i++) {
            s = ModSearch.read(s.write());
            if (!s.step.game()) { s.goOn(); continue; }
            List<String> on = s.list();
            for (String m : on) if (needs.containsKey(m)) assertTrue(m + " without what it needs", on.containsAll(needs.get(m)));
            List<String> own = new ArrayList<>(mods);
            own.retainAll(on);
            assertEquals("the player's own order", own, on);
            s.answer(breaks.test(new HashSet<>(on)));
        }
        assertTrue("never ends", s.step.over());
        return s;
    }

    private static Predicate<Set<String>> bad(String... any) { return on -> !Collections.disjoint(on, Arrays.asList(any)); }

    private static Predicate<Set<String>> pair(String... all) { return on -> on.containsAll(Arrays.asList(all)); }

    @Test public void oneBadModAmongAHundred() {
        List<String> mods = mods(100);
        int most = 0;
        for (String m : mods) {
            ModSearch s = play(ModSearch.start(mods, needs, null, false), mods, bad(m));
            assertEquals(ModSearch.Step.FOUND, s.step);
            assertEquals(Collections.singletonList(m), s.one);
            assertFalse(s.together);
            assertEquals(Collections.singleton(m), s.off());
            most = Math.max(most, s.games);
        }
        assertEquals(9, most);
        assertEquals(9, ModSearch.about(100, false));
        assertEquals(8, ModSearch.about(68, false));
        assertEquals(7, ModSearch.about(68, true));
    }

    @Test public void aGameThatStopsBeforeTheMenuSavesOne() {
        List<String> mods = mods(68);
        ModSearch s = ModSearch.start(mods, needs, null, true);
        assertEquals(ModSearch.Step.HALF, s.step);
        assertEquals(34, s.list().size());
        assertEquals(Collections.singletonList("m50"), play(s, mods, bad("m50")).one);
    }

    @Test public void theLogKnewIt() {
        List<String> mods = mods(40);
        needs("m9", "m7");
        ModSearch s = ModSearch.start(mods, needs, "m7", false);
        assertEquals(ModSearch.Step.LOG, s.step);
        assertFalse(s.list().contains("m7"));
        assertFalse("it needs m7", s.list().contains("m9"));
        s.answer(false);
        assertEquals("nobody saw it break in a test colony yet", ModSearch.Step.FULL, s.step);
        assertEquals(mods, s.list());
        assertEquals(1, s.left());
        s = ModSearch.read(s.write());
        s.answer(true);
        assertEquals(ModSearch.Step.FOUND, s.step);
        assertEquals(2, s.games);
        assertEquals(Collections.singletonList("m9"), s.offWith());

        s = ModSearch.start(mods, needs, "m7", true);
        s.answer(false);
        assertEquals("it stops before the menu, that was seen", ModSearch.Step.FOUND, s.step);
        assertEquals(1, s.games);
    }

    /** The log names a mod, but the problem isn't in the test colony: that mod must not be blamed. */
    @Test public void theLogNamesAModThatIsFine() {
        List<String> mods = mods(40);
        assertEquals(ModSearch.Step.NOT_HERE, play(ModSearch.start(mods, needs, "m7", false), mods, on -> false).step);
    }

    /** Without the second one the first was on alone, and that worked: nothing left to try. */
    @Test public void noGameTwice() {
        List<String> mods = mods(2);
        ModSearch s = play(ModSearch.start(mods, needs, null, false), mods, bad("m1"));
        assertEquals(Collections.singletonList("m1"), s.one);
        assertEquals(2, s.games);
    }

    @Test public void noModAtAll() {
        assertEquals(ModSearch.Step.NOT_MODS, play(ModSearch.start(mods(0), needs, null, true), mods(0), on -> true).step);
    }

    @Test public void theLogWasWrong() {
        List<String> mods = mods(40);
        ModSearch s = play(ModSearch.start(mods, needs, "m7", false), mods, bad("m31"));
        assertEquals(Collections.singletonList("m31"), s.one);
        assertEquals("nothing else is switched off", Collections.singleton("m31"), s.off());
    }

    @Test public void aBadModThatOthersNeed() {
        List<String> mods = mods(50);
        needs("m20", "m3");
        needs("m30", "m20");
        needs("m45", "m3", "m8");
        ModSearch s = play(ModSearch.start(mods, needs, null, false), mods, bad("m3"));
        assertEquals(Collections.singletonList("m3"), s.one);
        assertEquals(Arrays.asList("m20", "m30", "m45"), s.offWith());
    }

    /** What it needs comes along into every half, and still the right one of the two is found. */
    @Test public void aBadModThatNeedsOthers() {
        List<String> mods = mods(50);
        for (int i = 10; i < 50; i++) needs("m" + i, "m0", "m1");
        for (String bad : new String[] { "m0", "m1", "m5", "m33" })
            assertEquals(Collections.singletonList(bad), play(ModSearch.start(mods, needs, null, false), mods, bad(bad)).one);
    }

    @Test public void modsThatNeedEachOther() {
        List<String> mods = mods(6);
        needs("m2", "m3");
        needs("m3", "m2");
        ModSearch s = play(ModSearch.start(mods, needs, null, false), mods, bad("m3"));
        assertEquals(Arrays.asList("m2", "m3"), s.one);
    }

    @Test public void twoBadMods() {
        List<String> mods = mods(80);
        Random r = new Random(17);
        for (int i = 0; i < 200; i++) {
            String a = "m" + r.nextInt(80), b = "m" + r.nextInt(80);
            ModSearch s = play(ModSearch.start(mods, needs, null, false), mods, bad(a, b));
            assertEquals(ModSearch.Step.FOUND, s.step);
            assertEquals(new HashSet<>(Arrays.asList(a, b)), s.off());
            List<String> named = new ArrayList<>(s.before);
            named.addAll(s.one);
            assertEquals("both are named", s.off(), new HashSet<>(named));
        }
    }

    @Test public void aPairThatOnlyBreaksTogether() {
        List<String> mods = mods(80);
        Random r = new Random(17);
        for (int i = 0; i < 300; i++) {
            String a = "m" + r.nextInt(80), b = "m" + r.nextInt(80);
            if (a.equals(b)) continue;
            ModSearch s = play(ModSearch.start(mods, needs, null, false), mods, pair(a, b));
            assertEquals(ModSearch.Step.FOUND, s.step);
            assertEquals("one of the two is enough", 1, s.off().size());
            assertTrue(a + " " + b + " " + s.one, Arrays.asList(a, b).containsAll(s.one));
            assertTrue(s.games + " games", s.games <= 17);
        }
    }

    /** With any mix of needs, one, two or three culprits: what is left in the end works. */
    @Test public void whatIsLeftAlwaysWorks() {
        Random r = new Random(4);
        for (int i = 0; i < 2000; i++) {
            int n = 2 + r.nextInt(40);
            List<String> mods = mods(n);
            Collections.shuffle(mods, r);
            needs.clear();
            for (int k = 0; k < n; k++) if (r.nextInt(3) == 0) needs("m" + r.nextInt(n), "m" + r.nextInt(n), "m" + r.nextInt(n));
            List<Predicate<Set<String>>> all = new ArrayList<>();
            for (int k = r.nextInt(3); k >= 0; k--)
                all.add(r.nextBoolean() ? bad("m" + r.nextInt(n)) : pair("m" + r.nextInt(n), "m" + r.nextInt(n)));
            Predicate<Set<String>> breaks = on -> { for (Predicate<Set<String>> p : all) if (p.test(on)) return true; return false; };
            ModSearch s = play(ModSearch.start(mods, needs, r.nextInt(4) == 0 ? "m" + r.nextInt(n) : null, r.nextBoolean()), mods, breaks);
            assertEquals(ModSearch.Step.FOUND, s.step);
            Set<String> left = new HashSet<>(mods);
            left.removeAll(s.off());
            assertFalse(breaks.test(left));
            for (String m : left) if (needs.containsKey(m)) assertTrue(left.containsAll(needs.get(m)));
        }
    }

    /** Some problems come and go, so the answers can contradict each other: it still ends, and never falls over. */
    @Test public void answersThatMakeNoSense() {
        Random r = new Random(8);
        for (int i = 0; i < 5000; i++) {
            int n = 1 + r.nextInt(12);
            List<String> mods = mods(n);
            needs.clear();
            for (int k = 0; k < n; k++) if (r.nextInt(3) == 0) needs("m" + r.nextInt(n), "m" + r.nextInt(n));
            int often = 1 + r.nextInt(9);
            play(ModSearch.start(mods, needs, r.nextInt(4) == 0 ? "m0" : null, r.nextBoolean()), mods, on -> r.nextInt(10) < often);
        }
    }

    @Test public void notInATestColony() {
        ModSearch s = ModSearch.start(mods(20), needs, null, false);
        assertEquals(20, s.list().size());
        s.answer(false);
        assertEquals(ModSearch.Step.NOT_HERE, s.step);
    }

    @Test public void noModDoesIt() {
        List<String> mods = mods(20);
        assertEquals(ModSearch.Step.NOT_MODS, play(ModSearch.start(mods, needs, null, false), mods, on -> true).step);
    }

    @Test public void theCountGoesDown() {
        List<String> mods = mods(68);
        ModSearch s = ModSearch.start(mods, needs, null, false);
        int left = s.left();
        assertEquals(8, left);
        while (!s.step.over()) {
            s.answer(bad("m41").test(new HashSet<>(s.list())));
            assertTrue(s.left() <= left);
            left = s.left();
        }
        assertEquals(0, left);
    }

    @Test public void nothingKeptIsNoSearch() {
        assertNull(ModSearch.read(null));
        assertNull(ModSearch.read(""));
        assertNull(ModSearch.read("{}"));
    }
}
