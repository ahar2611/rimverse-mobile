package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.rimdroid.premium.PlayTime.Do;

import org.junit.Test;

/** When Steam is told that RimWorld is being played ({@link PlayTime}). */
public class PlayTimeTest {
    private final PlayTime p = new PlayTime();

    /** Connected at {@code t} and signed on a second later, the game owned. */
    private long signedOn(long t) {
        assertEquals(Do.CONNECT, p.next(t, true));
        p.signedOn(t + 1_000);
        p.owned(true);
        return t + 1_000;
    }

    @Test public void tellsOnceAfterListening() {
        long t = signedOn(0);
        assertEquals("Steam may still say that another device plays", Do.NOTHING, p.next(t + PlayTime.LISTEN_MS - 1, true));
        assertEquals(Do.TELL, p.next(t + PlayTime.LISTEN_MS, true));
        assertTrue(p.told());
        p.playing(t + 5_000, false);   // Steam's own answer to it
        assertEquals(Do.NOTHING, p.next(t + 600_000, true));
        assertTrue(p.told());
    }

    @Test public void silentWhileAnotherDevicePlays() {
        long t = signedOn(0);
        p.playing(t + 500, true);
        assertEquals(Do.NOTHING, p.next(t + 3_600_000, true));
        p.playing(t + 3_600_000, false);
        assertEquals("the PC may only be restarting its game", Do.NOTHING, p.next(t + 3_600_001, true));
        assertEquals(Do.TELL, p.next(t + 3_600_000 + PlayTime.LISTEN_MS, true));
    }

    @Test public void theOtherDeviceTakesOver() {
        long t = signedOn(0) + PlayTime.LISTEN_MS;
        assertEquals(Do.TELL, p.next(t, true));
        p.playing(t + 1, true);
        assertFalse(p.told());
        assertEquals(Do.NOTHING, p.next(t + 60_000, true));
    }

    @Test public void pushedOutStaysOut() {
        long t = signedOn(0) + PlayTime.LISTEN_MS;
        assertEquals(Do.TELL, p.next(t, true));
        p.end();
        assertTrue(p.over());
        assertFalse(p.told());
        assertEquals(Do.NOTHING, p.next(t + 86_400_000, true));
    }

    @Test public void notWithoutTheGameOnSteam() {
        assertEquals(Do.CONNECT, p.next(0, true));
        p.signedOn(0);
        assertEquals("no word yet on whether the game is theirs", Do.NOTHING, p.next(30_000, true));
        p.owned(false);
        assertTrue(p.over());
        assertEquals(Do.NOTHING, p.next(60_000, true));
    }

    @Test public void waitsForTheNetwork() {
        assertEquals(Do.NOTHING, p.next(0, false));
        assertEquals(Do.CONNECT, p.next(5_000, true));
        assertEquals("one connection at a time", Do.NOTHING, p.next(6_000, true));
    }

    @Test public void triesAgainLaterAndLater() {
        long t = 0;
        long[] waits = {10_000, 30_000, 60_000, 120_000, 300_000, 300_000};
        for (long w : waits) {
            assertEquals(Do.CONNECT, p.next(t, true));
            p.lost(t);
            p.lost(t);   // the end of a connection can come in twice
            assertEquals(Do.NOTHING, p.next(t + w - 1, true));
            t += w;
        }
        // Once it counted, a new break starts with the short wait again.
        t = signedOn(t) + PlayTime.LISTEN_MS;
        assertEquals(Do.TELL, p.next(t, true));
        p.lost(t);
        assertFalse(p.told());
        assertEquals(Do.CONNECT, p.next(t + 10_000, true));
    }

    @Test public void aConnectionThatNeverSignsOnIsDropped() {
        assertEquals(Do.CONNECT, p.next(0, true));
        assertEquals(Do.NOTHING, p.next(PlayTime.GIVE_UP_MS - 1, true));
        assertEquals(Do.HANG_UP, p.next(PlayTime.GIVE_UP_MS, true));
        assertEquals(Do.CONNECT, p.next(PlayTime.GIVE_UP_MS + 10_000, true));
    }
}
