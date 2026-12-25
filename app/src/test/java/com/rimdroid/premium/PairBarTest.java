package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** How two buttons share a line. */
public class PairBarTest {
    @Test public void bothFitTheirShare() {
        assertEquals(150, PairBar.first(300, 0.5f, 90, 140));
        assertEquals(200, PairBar.first(300, 2f / 3, 200, 100));
    }

    @Test public void theLongLabelTakesWhatTheOtherCanSpare() {
        assertEquals(120, PairBar.first(300, 0.5f, 90, 180));
        assertEquals(180, PairBar.first(300, 0.5f, 180, 90));
    }

    @Test public void tooLittleForBothIsSharedByNeed() {
        assertEquals(100, PairBar.first(300, 0.5f, 200, 400));
        assertEquals(150, PairBar.first(300, 0.5f, 400, 400));
    }

    @Test public void noRoomYet() {
        assertEquals(0, PairBar.first(0, 0.5f, 90, 90));
    }
}
