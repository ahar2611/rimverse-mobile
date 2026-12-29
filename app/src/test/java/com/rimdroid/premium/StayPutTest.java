package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** A shorter list keeps its place: how much empty room it needs, and until when. */
public class StayPutTest {

    @Test public void aListAtTheTopNeedsNoRoom() {
        assertEquals(0, StayPut.roomFor(0, 1200));
        assertFalse(StayPut.needed(0, 1200, 300));
    }

    @Test public void aScrolledListKeepsWhatIsOnTheScreen() {
        assertEquals(1700, StayPut.roomFor(500, 1200));
        // Two rows left: they end at 900, so without the room the list would slide up by 800.
        assertTrue(StayPut.needed(500, 1200, 900));
    }

    @Test public void theRoomGoesOnceTheRowsFillTheScreen() {
        assertTrue(StayPut.needed(500, 1200, 1699));
        assertFalse(StayPut.needed(500, 1200, 1700));
        assertFalse(StayPut.needed(300, 1200, 1600));
    }
}
