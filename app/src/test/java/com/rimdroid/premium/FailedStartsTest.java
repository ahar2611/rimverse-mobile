package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.rimdroid.premium.FailedStarts.End;
import com.rimdroid.premium.FailedStarts.Step;

import org.junit.Test;

/** L19: which stops count as a failed start, and what the crash card offers then. */
public class FailedStartsTest {
    private static final long QUICK = 20_000, SLOW = 200_000;

    private static End crash(long ms, boolean menu) { return new End(true, ms, menu, true, false); }
    private static End light(boolean crashed, boolean menu) { return new End(crashed, SLOW, menu, true, true); }
    private static End left(boolean menu) { return new End(false, SLOW, menu, true, false); }

    private static FailedStarts after(End... ends) {
        FailedStarts s = new FailedStarts();
        s.starting("game", "a");
        for (End e : ends) s = again(s, e);
        return s;
    }

    /** Through the preferences each time, as on the phone. */
    private static FailedStarts again(FailedStarts s, End e) {
        s.ended(e);
        return FailedStarts.read(s.write());
    }

    @Test public void aSlowStartCounts() {
        End e = crash(SLOW, false);   // our 4 GB phone needs 147 to 208 s to get into a colony
        assertEquals(Step.USUAL, after(e).step(e, true, false));
        assertEquals(Step.LIGHT, after(e, e).step(e, true, false));
        assertEquals(Step.LIGHT, after(crash(QUICK, false), e).step(e, true, false));
    }

    @Test public void aCrashInAGameThatRanIsNoFailedStart() {
        End e = crash(SLOW, true);
        assertEquals(Step.USUAL, after(e, e, e).step(e, true, true));
        assertEquals(0, after(crash(QUICK, false), e).count);
        // Right after the menu it still counts, as it did before.
        assertEquals(Step.LIGHT, after(crash(QUICK, true), crash(QUICK, true)).step(crash(QUICK, true), true, true));
    }

    @Test public void withoutMobileUiOnlyTheTimeCounts() {
        End quick = new End(true, QUICK, false, false, false), slow = new End(true, SLOW, false, false, false);
        assertEquals(Step.LIGHT, after(quick, quick).step(quick, true, false));
        assertEquals(Step.USUAL, after(slow, slow).step(slow, true, false));
        assertEquals(0, after(quick, slow).count);
    }

    @Test public void leavingWhileItLoadsChangesNothing() {
        End e = crash(SLOW, false);
        assertEquals(1, after(e, left(false)).count);
        assertEquals(Step.LIGHT, after(e, left(false), e).step(e, true, false));
        assertEquals(0, after(e, left(true)).count);
        // A light start that was left neither worked nor failed.
        FailedStarts s = after(e, e, light(false, false));
        assertFalse(s.lightFailed || s.lightWorked);
        assertEquals(Step.LIGHT, again(s, e).step(e, true, false));
    }

    @Test public void theLightStartGetsInAndTheModsAreTheReason() {
        End e = crash(SLOW, false);
        FailedStarts s = after(e, e, light(false, true));
        assertTrue(s.lightWorked);
        s = again(s, e);
        assertEquals(Step.USUAL, s.step(e, true, true));
        s = again(s, e);
        assertEquals(Step.LIGHT_AGAIN, s.step(e, true, true));
        s = again(s, light(false, true));
        s = again(s, left(true));   // then the player's own list gets in: all is well
        assertFalse(s.lightWorked);
        assertEquals(0, s.count);
    }

    @Test public void theLightStartFailsToo() {
        End e = crash(SLOW, false), l = light(true, false);
        FailedStarts s = after(e, e, l);
        assertEquals(Step.PHONE_CANT, s.step(l, true, false));
        assertEquals(Step.NOT_NOW, s.step(l, true, true));
        // It stays that way for the tries after it, until something gets in.
        s = again(s, e);
        assertEquals(Step.PHONE_CANT, s.step(e, true, false));
        s = again(again(s, left(true)), e);
        assertEquals(Step.USUAL, s.step(e, true, true));
    }

    @Test public void nothingLeftToMakeLighter() {
        End e = crash(SLOW, false);
        assertEquals(Step.USUAL, after(e).step(e, false, false));
        assertEquals(Step.PHONE_CANT, after(e, e).step(e, false, false));
        assertEquals(Step.NOT_NOW, after(e, e).step(e, false, true));
    }

    /** A player's 4 GB phone, Dec 25: closed with 74 mods, with 70 and with 66. */
    @Test public void takingModsOutBetweenTriesKeepsTheCount() {
        End e = crash(SLOW, false);
        FailedStarts s = after(e);
        assertEquals(Step.USUAL, s.step(e, true, false));
        s.starting("game", "70 mods");
        s = again(s, e);
        assertEquals(Step.LIGHT, s.step(e, true, false));
        s.starting("game", "66 mods");
        s = again(s, e);
        assertEquals(Step.LIGHT, s.step(e, true, false));
        // The light start gets in: with fewer mods it still says that it is the mods.
        s = again(s, light(false, true));
        s.starting("game", "60 mods");
        s = again(again(s, e), e);
        assertEquals(Step.LIGHT_AGAIN, s.step(e, true, true));
        // A list that gets in ends it.
        s.starting("game", "20 mods");
        s = again(s, left(true));
        assertEquals(0, s.count);
        assertFalse(s.lightWorked);
    }

    /** Kept by an older version of the app, which had no word for the game. */
    @Test public void anOlderCountStartsFresh() {
        FailedStarts s = FailedStarts.read("{\"count\":1,\"worked\":false,\"failed\":false,\"of\":\"a\"}");
        s.starting("game", "b");
        assertEquals(0, s.count);
    }

    @Test public void somethingNewStartsAFreshCount() {
        End e = crash(SLOW, false);
        FailedStarts s = after(e, e, light(true, false));
        s.starting("game", "a");
        assertEquals(3, s.count);
        s.starting("game", "b");   // the light start failed as well, so other mods are worth a fresh look
        assertEquals(0, s.count);
        assertFalse(s.lightFailed);
        assertEquals("b", FailedStarts.read(s.write()).of);
        s = after(e, e);
        s.starting("game 2", "a 2");
        assertEquals(0, s.count);
        assertEquals("game 2", FailedStarts.read(s.write()).game);
        assertEquals(0, FailedStarts.read("").count);
        assertEquals(Step.USUAL, Step.named(null));
        for (Step x : Step.values()) assertEquals(x, Step.named(x.name()));
    }
}
