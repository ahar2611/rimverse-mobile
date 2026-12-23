package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The bar while the game is too busy to say how far it is. */
public class StartCoverTest {
    @Test public void staysUntilTheModHasBeenSilentForAWhile() {
        assertEquals(0.4f, StartCover.creep(0.4f, 0, 60_000), 0f);
        assertEquals(0.4f, StartCover.creep(0.4f, -5, 60_000), 0f);
    }

    @Test public void alwaysMovesForwardAndNeverArrives() {
        float before = 0.35f;
        for (long ms = 1_000; ms <= 49_000; ms += 1_000) {
            float now = StartCover.creep(0.35f, ms, 60_000);
            // A bar of 300 dp: every second moves it by at least a dp or so.
            assertTrue("at " + ms, now - before > 0.003f);
            assertTrue(now < StartCover.CREEP_END);
            before = now;
        }
        assertTrue(StartCover.creep(0.35f, 600_000, 60_000) <= StartCover.CREEP_END);
    }

    @Test public void aStartThatTakesLongerThanTheLastStillMoves() {
        float a = StartCover.creep(0.6f, 20_000, -30_000), b = StartCover.creep(0.6f, 21_000, -30_000);
        assertTrue(b > a);
        assertTrue(a > 0.6f);
    }

    @Test public void aBarPastTheEndStaysWhereItIs() {
        assertEquals(0.99f, StartCover.creep(0.99f, 30_000, 60_000), 0f);
    }

    @Test public void aTapCannotUncoverAGameThatIsStillLoading() {
        assertFalse(StartCover.tapLeaves(true, true, 120_000, 0));      // loading files or mods, for two minutes
        assertFalse(StartCover.tapLeaves(true, true, 120_000, 1_400));  // the menu is being built
        assertFalse(StartCover.tapLeaves(false, true, 20_000, 0));      // the mod isn't up yet
    }

    @Test public void aTapUncoversAStartThatStandsStill() {
        assertTrue(StartCover.tapLeaves(true, true, 60_000, 9_000));
        assertTrue(StartCover.tapLeaves(false, false, 26_000, 0));
        assertTrue(StartCover.tapLeaves(true, false, 9_000, 0));        // an old mod that says nothing
    }

    @Test public void theTestSwitchChangesOnlyHowOftenTheBarIsDrawn() {
        assertEquals(50, StartCover.pictureMs(null));
        assertEquals(50, StartCover.pictureMs("fast"));
        assertEquals(50, StartCover.pictureMs("-1"));
        assertEquals(200, StartCover.pictureMs(" 200 "));
        assertTrue(StartCover.drawsLine(50, 50));
        assertFalse(StartCover.drawsLine(200, 150));
        assertTrue(StartCover.drawsLine(200, 200));
        assertFalse(StartCover.drawsLine(StartCover.pictureMs("0"), 600_000));   // stands still until the end
    }

    @Test public void theBarHasRoomBeforeTheModAnswers() {
        float from = 0.07f;
        assertEquals(from, StartCover.opening(from, 0f), 1e-4f);
        float before = from;
        for (float x = 0.1f; x <= 1f; x += 0.1f) {
            float now = StartCover.opening(from, x);
            assertTrue("at " + x, now > before);
            before = now;
        }
        // It stops where the mod takes over, also when the start takes longer than last time.
        assertEquals(StartCover.ANSWER, StartCover.opening(from, 5f), 1e-4f);
        assertEquals(StartCover.ANSWER, StartCover.spread(0.08f), 1e-4f);
        assertEquals(1f, StartCover.spread(1f), 1e-4f);
        assertTrue(StartCover.spread(0.62f) > StartCover.spread(0.61f));
    }

    @Test public void theBarNeverJumpsAfterAPause() {
        // The mods' step ends early: from 69 % to 90 %, and the picture before that was half a second ago.
        float shown = 0.69f, dt = 0.1f;
        float now = StartCover.move(shown, 0.9f, dt, false);
        assertTrue(now - shown <= StartCover.MAX_SPEED * dt + 1e-5f);
        assertTrue(now > shown);
        assertEquals(0.69f, StartCover.move(0.69f, 0.5f, dt, false), 0f);   // never back
        // On its way out it may hurry.
        assertTrue(StartCover.move(shown, 1f, dt, true) - shown > 0.2f);
    }
}
