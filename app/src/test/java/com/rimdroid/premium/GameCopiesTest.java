package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

public class GameCopiesTest {
    private static final Predicate<String> RUNS = s -> s.startsWith("1.7");

    private static String pick(String last, String... installed) {
        List<String> all = Arrays.asList(installed);
        return GameCopies.pick(all, last, RUNS);
    }

    @Test public void theLastPlayedCopyKeepsHome() {
        assertEquals("1.7 b", pick("1.7 b", "1.7 a", "1.7 b"));
        assertEquals("1.7 a", pick("1.7 a", "1.7 a", "1.7 b"));
    }

    @Test public void aCopyThatCantRunGivesWay() {
        assertEquals("the 1.7 copy it asked for", "1.7", pick("1.6", "1.6", "1.7"));
        assertEquals("nothing better here", "1.6", pick("1.6", "1.6"));
        assertEquals("1.6 b", pick("1.6 b", "1.6 a", "1.6 b"));
    }

    @Test public void withoutALastOne() {
        assertEquals("1.7", pick(null, "1.6", "1.7"));
        assertEquals("1.6", pick(null, "1.6"));
        assertNull(GameCopies.pick(Collections.<String>emptyList(), null, RUNS));
    }

    @Test public void labels() {
        assertEquals("RimWorld 2 · 1.7.5028", GameCopies.label("RimWorld2", "1.7.5028"));
        assertEquals("RimWorld · 1.7.5041", GameCopies.label("RimWorld", "1.7.5041"));
        assertEquals("Modded3", GameCopies.label("Modded3", null));
    }
}
