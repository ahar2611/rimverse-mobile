package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** What the app's own update waits for, and what it tells the player about. */
public class AtWorkTest {
    @Test public void nothing() { assertEquals(AtWork.Hold.NONE, AtWork.of(false, false, false, false)); }

    @Test public void eachOne() {
        assertEquals(AtWork.Hold.DOWNLOAD, AtWork.of(true, false, false, false));
        assertEquals(AtWork.Hold.RIMWORLD, AtWork.of(false, true, false, false));
        assertEquals(AtWork.Hold.SAVES, AtWork.of(false, false, true, false));
        assertEquals(AtWork.Hold.FILES, AtWork.of(false, false, false, true));
    }

    @Test public void aDownloadCountsFirstItTakesLongest() {
        assertEquals(AtWork.Hold.DOWNLOAD, AtWork.of(true, true, true, true));
        assertEquals(AtWork.Hold.RIMWORLD, AtWork.of(false, true, true, true));
    }
}
