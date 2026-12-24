package com.rimdroid.premium;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** No result leaves the phone before the beta welcome, which says that results are shared, was closed. */
public class ResultsWaitTest {
    @Test public void waitsForTheWelcome() {
        assertFalse(DeviceResults.mayGo(true, true));
        assertTrue(DeviceResults.mayGo(true, false));
    }

    @Test public void neverWithSharingOff() {
        assertFalse(DeviceResults.mayGo(false, true));
        assertFalse(DeviceResults.mayGo(false, false));
    }
}
