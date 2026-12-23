package com.rimdroid.premium;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** When the Battery mode offer comes up after a game. */
public class SlowGameTest {
    @Test public void slowOnAverage() {
        assertTrue(DeviceResults.ranSlow(22, 14));
        assertTrue(DeviceResults.ranSlow(29, 0));
    }

    @Test public void dipsCountOnlyWhenTheAverageIsLowToo() {
        assertTrue(DeviceResults.ranSlow(38, 6));
        assertFalse(DeviceResults.ranSlow(38, 10));
        assertFalse(DeviceResults.ranSlow(45, 6));
    }

    @Test public void oneLongSaveOnAFastPhone() {
        assertFalse(DeviceResults.ranSlow(117, 1));
        assertFalse(DeviceResults.ranSlow(60, 0));
        assertFalse(DeviceResults.ranSlow(38, 0));
    }
}
