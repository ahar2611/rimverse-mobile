package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Which phones the Welcome warns about their memory (L18). */
public class LowMemoryTest {
    @Test
    public void underFourGigabytesIsLow() {
        assertTrue(LowMemory.low(2));
        assertTrue(LowMemory.low(3));
    }

    @Test
    public void fourAndMoreNeverSeeIt() {
        for (int gb : new int[] { 4, 6, 8, 12, 16 }) assertFalse(gb + " GB", LowMemory.low(gb));
    }

    /** What "Try anyway" did for a phone with 4 GB happens by itself now that nobody asks there. */
    @Test
    public void fourGigabytesStartWithTheSmallestPictures() {
        for (int gb : new int[] { 2, 3, 4 }) assertTrue(gb + " GB", LowMemory.tight(gb));
        for (int gb : new int[] { 6, 8, 12, 16, -1, 0 }) assertFalse(gb + " GB", LowMemory.tight(gb));
    }

    @Test
    public void unknownMemoryIsNoReasonToWarn() {
        assertFalse(LowMemory.low(-1));
        assertFalse(LowMemory.low(0));
    }

    /** Kilobytes, as /proc/meminfo has them. The 4 GB ones are what must never pass for more. */
    @Test public void theSizeAsSold() {
        assertEquals(4, DeviceResults.soldGb(4_014_404L << 10));   // 4.11 thousand million bytes, seen on an emulator with 4 GB
        assertEquals(4, DeviceResults.soldGb(3_650_000L << 10));
        assertEquals(3, DeviceResults.soldGb(2_850_000L << 10));
        assertEquals(6, DeviceResults.soldGb(5_620_000L << 10));
        assertEquals(8, DeviceResults.soldGb(7_640_000L << 10));
        assertEquals(12, DeviceResults.soldGb(11_350_000L << 10));
        assertEquals(16, DeviceResults.soldGb(15_600_000L << 10));
    }
}
