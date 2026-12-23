package com.rimdroid.mods;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/** ModsConfig.xml cut off by a killed game: the last good list comes back (ModList.rescue). */
public class RescueConfigTest {
    private static final String FULL = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<ModsConfigData>\n  <version>1.7.5041</version>\n"
            + "  <activeMods>\n    <li>brrainz.harmony</li>\n    <li>ludeon.rimworld</li>\n    <li>some.mod</li>\n  </activeMods>\n</ModsConfigData>";

    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File dir, config;

    @Before public void setUp() throws Exception {
        dir = tmp.newFolder();
        config = ModList.configFile(dir);
        assertTrue(config.getParentFile().mkdirs());
    }

    private void write(String text) throws Exception { Files.write(config.toPath(), text.getBytes(StandardCharsets.UTF_8)); }

    private String read(File f) throws Exception { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }

    @Test public void halfAFileGetsTheLastGoodListBack() throws Exception {
        write(FULL);
        assertEquals(ModList.Rescue.NOT_NEEDED, ModList.rescue(dir));
        String half = FULL.substring(0, FULL.length() / 2);
        write(half);
        assertEquals(ModList.Rescue.PUT_BACK, ModList.rescue(dir));
        assertEquals(FULL, read(config));
        assertEquals(half, read(new File(config.getPath() + ".broken")));
    }

    @Test public void anEmptyFileAndAnEmptyListAreBrokenToo() throws Exception {
        write(FULL);
        ModList.rescue(dir);
        write("");
        assertEquals(ModList.Rescue.PUT_BACK, ModList.rescue(dir));
        write("<ModsConfigData><activeMods></activeMods></ModsConfigData>");
        assertEquals(ModList.Rescue.PUT_BACK, ModList.rescue(dir));
        assertEquals(FULL, read(config));
    }

    @Test public void theCopyFollowsThePlayersChanges() throws Exception {
        write(FULL);
        ModList.rescue(dir);
        String fewer = FULL.replace("    <li>some.mod</li>\n", "");
        write(fewer);
        assertEquals(ModList.Rescue.NOT_NEEDED, ModList.rescue(dir));
        assertEquals(fewer, read(config));
        write("<ModsConf");
        assertEquals(ModList.Rescue.PUT_BACK, ModList.rescue(dir));
        assertEquals(fewer, read(config));
    }

    @Test public void aMissingFileIsLeftAlone() throws Exception {
        write(FULL);
        ModList.rescue(dir);
        assertTrue(config.delete());
        assertEquals(ModList.Rescue.NOT_NEEDED, ModList.rescue(dir));
        assertFalse(config.exists());
    }

    @Test public void withoutACopyTheListStartsOverSoOtherStepsCanReadIt() throws Exception {
        write("<ModsConfigData><activeMods><li>lude");
        assertEquals(ModList.Rescue.NEW_LIST, ModList.rescue(dir));
        assertEquals(Arrays.asList(ModList.CORE), ModList.activeOrder(dir));
    }
}
