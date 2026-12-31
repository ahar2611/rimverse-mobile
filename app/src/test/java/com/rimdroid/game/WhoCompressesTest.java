package com.rimdroid.game;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.rimdroid.premium.DeviceClass;

import org.junit.Test;

/** Who compresses the pictures of new mods, the GPU or the CPU ({@link DotnetEngine#gpuCompresses}). */
public class WhoCompressesTest {
    @Test public void onlyStrongPhonesUseTheGpu() {
        assertFalse(DotnetEngine.gpuCompresses(false, DeviceClass.LOW, false));
        assertFalse(DotnetEngine.gpuCompresses(false, DeviceClass.MID, false));
        assertTrue(DotnetEngine.gpuCompresses(false, DeviceClass.HIGH, false));
    }

    @Test public void gpusWithoutBcNeverDoIt() {
        for (int k : new int[] { DeviceClass.LOW, DeviceClass.MID, DeviceClass.HIGH })
            assertFalse(DotnetEngine.gpuCompresses(true, k, false));
    }

    @Test public void noAdrenoFrom5041() {
        assertTrue(DotnetEngine.leavesBlocksOut("1.7.5041", "Adreno (TM) 830"));
        assertTrue(DotnetEngine.leavesBlocksOut("1.7.5100", "Adreno (TM) 610"));
        assertFalse(DotnetEngine.leavesBlocksOut("1.7.5028", "Adreno (TM) 830"));
        assertFalse(DotnetEngine.leavesBlocksOut("1.7.5041", "Samsung Xclipse 940"));
        assertFalse(DotnetEngine.gpuCompresses(false, DeviceClass.HIGH, true));
    }

    @Test public void whatIsNotKnownCountsAsAffected() {
        assertTrue(DotnetEngine.leavesBlocksOut("1.7.5041", null));
        assertTrue(DotnetEngine.leavesBlocksOut(null, "Adreno (TM) 830"));
        assertFalse(DotnetEngine.leavesBlocksOut(null, "Samsung Xclipse 940"));
    }
}
