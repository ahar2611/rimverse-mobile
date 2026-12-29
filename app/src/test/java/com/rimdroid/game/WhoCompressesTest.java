package com.rimdroid.game;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.rimdroid.premium.DeviceClass;

import org.junit.Test;

/** Who compresses the pictures of new mods, the GPU or the CPU ({@link DotnetEngine#gpuCompresses}). */
public class WhoCompressesTest {
    @Test public void onlyStrongPhonesUseTheGpu() {
        assertFalse(DotnetEngine.gpuCompresses(false, DeviceClass.LOW));
        assertFalse(DotnetEngine.gpuCompresses(false, DeviceClass.MID));
        assertTrue(DotnetEngine.gpuCompresses(false, DeviceClass.HIGH));
    }

    @Test public void gpusWithoutBcNeverDoIt() {
        for (int k : new int[] { DeviceClass.LOW, DeviceClass.MID, DeviceClass.HIGH })
            assertFalse(DotnetEngine.gpuCompresses(true, k));
    }
}
