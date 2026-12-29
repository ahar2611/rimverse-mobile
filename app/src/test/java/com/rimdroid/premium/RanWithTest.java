package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;

/** The mods a game started with: its result and a crash report count those, not the list for the next start. */
public class RanWithTest {
    @Test public void theListOfThisCopysLastGame() {
        assertEquals(Arrays.asList("ludeon.rimworld", "a.b"), CrashWatch.ranWith("RimWorld", "RimWorld", "ludeon.rimworld\na.b"));
    }

    @Test public void nothingWhenAnotherCopyRanOrNoneDid() {
        assertNull(CrashWatch.ranWith("RimWorld", "Second", "ludeon.rimworld"));
        assertNull(CrashWatch.ranWith("RimWorld", null, ""));
        assertNull(CrashWatch.ranWith("RimWorld", "RimWorld", ""));
    }
}
