package com.rimdroid.premium;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import com.rimdroid.R;
import com.rimdroid.premium.CrashWatch.Cause;
import com.rimdroid.premium.CrashWatch.Crash;
import com.rimdroid.premium.FailedStarts.Step;

import org.junit.Test;

/** L16: which words the crash sheet uses, and how the phone's battery setting is named in a result. */
public class CrashCauseTest {

    @Test public void onlyMemoryKillsGetACause() {
        assertEquals(Cause.MEMORY, Cause.of("LOW_MEMORY"));
        assertEquals(Cause.MEMORY_LIKELY, Cause.of("LOW_MEMORY_LIKELY"));
        assertEquals(Cause.MEMORY_LIMIT, Cause.of("MEMORY_LIMIT"));
        for (String other : new String[] { "CRASH", "CRASH_NATIVE", "ANR", "SIGNALED", "EXIT_SELF", "OTHER", "INITIALIZATION_FAILURE", null })
            assertEquals(Cause.OTHER, Cause.of(other));
    }

    /** The loading stopped: always the same words, and never "go back to the autosave", which needs the same mods. */
    @Test public void aFailedLoadingSaysSo() {
        assertEquals(Cause.LOADING, Cause.of(LoadFailure.REASON));
        for (Cause c : new Cause[] { Cause.LOADING, Cause.LOADING_CORE }) for (boolean save : new boolean[] { true, false })
            assertArrayEquals(new int[] { c.meta }, new Crash("g", Step.USUAL, c).lines(save));
        assertEquals(R.string.pd_load_title, new Crash("g", Step.USUAL, Cause.LOADING).title());
    }

    @Test public void aRebuiltHomeGetsTheSameCause() {
        for (Cause c : Cause.values()) assertEquals(c, Cause.named(c.name()));
        assertEquals(Cause.OTHER, Cause.named(null));   // a crash kept by an older version
        assertEquals(Cause.OTHER, Cause.named("SOMETHING_NEWER"));
    }

    @Test public void aNormalCrashReadsAsBefore() {
        assertEquals(R.string.pd_crash_title, Cause.OTHER.title);
        assertArrayEquals(new int[] { R.string.pd_crash_meta }, new Crash("g", Step.USUAL, Cause.OTHER).lines(true));
        assertArrayEquals(new int[] { R.string.pd_crash_meta_no_save }, new Crash("g", Step.USUAL, Cause.OTHER).lines(false));
    }

    @Test public void aMemoryKillSaysSoFirst() {
        for (Cause c : new Cause[] { Cause.MEMORY, Cause.MEMORY_LIKELY, Cause.MEMORY_LIMIT }) {
            assertArrayEquals(new int[] { c.meta, R.string.pd_crash_meta }, new Crash("g", Step.USUAL, c).lines(true));
            // No save to go back to: nothing about finding a mod that caused it.
            assertArrayEquals(new int[] { c.meta }, new Crash("g", Step.USUAL, c).lines(false));
        }
    }

    /** L19: from the second failed start on the card says one thing, whether or not there is a save. */
    @Test public void afterTwoFailedStarts() {
        for (boolean save : new boolean[] { true, false }) {
            assertArrayEquals(new int[] { R.string.pd_light_meta }, new Crash("g", Step.LIGHT, Cause.OTHER).lines(save));
            assertArrayEquals(new int[] { Cause.MEMORY.meta, R.string.pd_light_meta }, new Crash("g", Step.LIGHT, Cause.MEMORY).lines(save));
            assertArrayEquals(new int[] { R.string.pd_light_mods_meta }, new Crash("g", Step.LIGHT_AGAIN, Cause.OTHER).lines(save));
            assertArrayEquals(new int[] { R.string.pd_cant_meta }, new Crash("g", Step.PHONE_CANT, Cause.OTHER).lines(save));
            assertArrayEquals(new int[] { Cause.MEMORY.title, R.string.pd_notnow_meta }, new Crash("g", Step.NOT_NOW, Cause.MEMORY).lines(save));
        }
        assertEquals(Cause.MEMORY.title, new Crash("g", Step.LIGHT, Cause.MEMORY).title());
        assertEquals(R.string.pd_cant_title, new Crash("g", Step.PHONE_CANT, Cause.MEMORY).title());
        assertEquals(R.string.pd_notnow_title, new Crash("g", Step.NOT_NOW, Cause.OTHER).title());
    }

    @Test public void theBatterySettingHasThreeNames() {
        assertEquals("free", BackgroundLimit.state(false, true));
        assertEquals("limited", BackgroundLimit.state(false, false));
        assertEquals("restricted", BackgroundLimit.state(true, false));
        assertEquals("restricted", BackgroundLimit.state(true, true));   // the stricter one counts
    }
}
