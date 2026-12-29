package com.rimdroid.game;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/** Concord's backend for the game's own .NET makes room for its MonoMod one (DotnetEngine.concordBackend). */
public class ConcordBackendTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static final byte[] MONOMOD = java.util.Arrays.copyOf(Only32BitTest.dll(0x14c, 0x10b, 1), 8192), WAYLITH = { 1, 2, 3 };

    private File put(String path, byte[] b) throws IOException {
        File f = new File(folder.getRoot(), path);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), b);
        return f;
    }

    @Test public void theMonoModOneTakesItsPlace() throws IOException {
        File waylith = put("3758333473/1.7/Backend/Concord.Waylith.dll", WAYLITH), monoMod = put("3758333473/1.6/Backend/Concord.MonoMod.dll", MONOMOD);
        assertTrue(DotnetEngine.concordBackend(waylith));
        assertArrayEquals(MONOMOD, Files.readAllBytes(waylith.toPath()));
        assertArrayEquals(MONOMOD, Files.readAllBytes(monoMod.toPath()));
        assertTrue("again after an update of the app", DotnetEngine.concordBackend(waylith));
    }

    @Test public void withoutItNothingChanges() throws IOException {
        File waylith = put("3758333473/1.7/Backend/Concord.Waylith.dll", WAYLITH);
        assertFalse(DotnetEngine.concordBackend(waylith));
        assertArrayEquals(WAYLITH, Files.readAllBytes(waylith.toPath()));
    }

    @Test public void halfADownloadIsNotTaken() throws IOException {
        File waylith = put("3758333473/1.7/Backend/Concord.Waylith.dll", WAYLITH);
        put("3758333473/1.6/Backend/Concord.MonoMod.dll", java.util.Arrays.copyOf(MONOMOD, 4096));
        assertFalse(DotnetEngine.concordBackend(waylith));
        assertArrayEquals(WAYLITH, Files.readAllBytes(waylith.toPath()));
    }
}
