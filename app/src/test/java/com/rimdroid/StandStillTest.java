package com.rimdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StandStillTest {
    private long now = 1_000;
    private final StandStill s = new StandStill(() -> now);

    private boolean after(long sec) { now += sec * 1000; return s.now(); }

    @Test public void noConnectionFromTheStart() {
        assertFalse(after(14));
        assertTrue(after(1));
        s.moves();
        assertFalse("Steam let us in", after(0));
    }

    @Test public void aLongPieceOfWorkIsNoStandStill() {
        s.moves();
        assertFalse("nothing went wrong", after(600));
    }

    @Test public void oneServerThatFailsWhileTheRestGoesOn() {
        s.moves();
        for (int i = 0; i < 20; i++) {
            s.trouble();
            assertFalse(after(5));
            s.moves();
        }
    }

    @Test public void nobodyAnswersThenItGoesOn() {
        s.moves();
        s.trouble();
        assertFalse(after(10));
        s.trouble();   // the next server: still counted from the last piece
        assertTrue(after(5));
        s.moves();
        assertFalse(after(0));
    }

    @Test public void theTimeAPlayerTakesToApproveDoesNotCount() {
        assertTrue(after(90));
        s.answered();
        assertFalse(after(10));
        assertTrue(after(5));
    }

    /** What the library writes when a server doesn't give a piece, and what else stands in its log (DepotDownloader 1.8.0). */
    @Test public void whichLinesOfTheLibrary() {
        assertTrue(SteamLog.unanswered("Encountered error downloading manifest for depot 294101 1: Connect timeout has expired"));
        assertTrue(SteamLog.unanswered("Encountered unexpected error downloading chunk 0a1b"));
        assertFalse(SteamLog.unanswered("Depot 294112 is not available from this account."));
        assertFalse(SteamLog.unanswered(null));
        assertEquals(15_000, StandStill.AFTER_MS);
    }
}
