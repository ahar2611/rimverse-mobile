package com.rimdroid.premium;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Which phones the Welcome warns about their memory (L18). */
public class LowMemoryTest {
    @Test
    public void underSixGigabytesIsLow() {
        assertTrue(LowMemory.low(2));
        assertTrue(LowMemory.low(3));
        assertTrue(LowMemory.low(4));
    }

    @Test
    public void sixAndMoreNeverSeeIt() {
        for (int gb : new int[] { 6, 8, 12, 16 }) assertFalse(gb + " GB", LowMemory.low(gb));
    }

    @Test
    public void unknownMemoryIsNoReasonToWarn() {
        assertFalse(LowMemory.low(-1));
        assertFalse(LowMemory.low(0));
    }
}
