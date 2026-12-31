package com.rimdroid.game;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.rimdroid.premium.DeviceClass;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;

/** Who compresses the pictures of new mods, the GPU or the CPU ({@link DotnetEngine#gpuCompresses}). */
public class WhoCompressesTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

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

    @Test public void onlyTheGpusPicturesAreDeleted() throws Exception {
        File cache = tmp.newFolder("TextureCache");
        File gpu = pack(cache, "v47/bc7fbfgnobc1k/pages.zip"), cpu = pack(cache, "v47/bc7fbfsnobc1k/pages.zip"),
                raw = pack(cache, "v47/rawnobc1k/a.zip"), install = pack(cache, "installs/bc7fbfg/x");
        assertEquals(5, DotnetEngine.dropGpuPictures(cache, "1.7.5041"));
        assertFalse(gpu.getParentFile().exists());
        assertTrue(cpu.isFile());
        assertTrue(raw.isFile());
        assertTrue(install.isFile());
        assertEquals(0, DotnetEngine.dropGpuPictures(cache, "1.7.5041"));
        assertEquals(0, DotnetEngine.dropGpuPictures(new File(cache, "missing"), "1.7.5041"));
    }

    @Test public void before5041TheFolderHoldsTheCpusPicturesToo() throws Exception {
        File cache = tmp.newFolder("TextureCache");
        File kept = pack(cache, "v47/bc7fbfgnobc1k/pages.zip");
        assertEquals(0, DotnetEngine.dropGpuPictures(cache, "1.7.5028"));
        assertEquals(0, DotnetEngine.dropGpuPictures(cache, null));
        assertTrue(kept.isFile());
    }

    private static File pack(File cache, String path) throws Exception {
        File f = new File(cache, path);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), new byte[5]);
        return f;
    }
}
