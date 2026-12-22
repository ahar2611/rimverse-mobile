package com.rimdroid.mods;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The Store page's per-expansion switch (Lanney, Dec 18) and how it lives with the pre-launch check. */
public class ExpansionSwitchTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private File instance(String... dlcFolders) throws Exception {
        File dir = tmp.newFolder("game");
        for (String f : dlcFolders) {
            File about = new File(dir, "Data/" + f + "/About/About.xml");
            about.getParentFile().mkdirs();
            Files.write(about.toPath(), "<ModMetaData/>".getBytes(StandardCharsets.UTF_8));
        }
        return dir;
    }

    private void config(File dir, String xml) throws Exception {
        File c = ModList.configFile(dir);
        c.getParentFile().mkdirs();
        Files.write(c.toPath(), xml.getBytes(StandardCharsets.UTF_8));
    }

    @Test public void offStaysOffAndOnGoesBackInItsPlace() throws Exception {
        File dir = instance("Core", "Royalty", "Biotech", "Odyssey");
        config(dir, "<ModsConfigData><version>1.7</version><activeMods>"
                + "<li>brrainz.harmony</li><li>ludeon.rimworld</li><li>ludeon.rimworld.royalty</li>"
                + "<li>ludeon.rimworld.biotech</li><li>some.mod</li></activeMods>"
                + "<knownExpansions><li>ludeon.rimworld.royalty</li><li>ludeon.rimworld.biotech</li></knownExpansions>"
                + "</ModsConfigData>");
        String royalty = ModList.expansionId("Royalty");
        assertEquals("ludeon.rimworld.royalty", royalty);

        assertTrue(ModList.setExpansionActive(dir, royalty, false));
        assertFalse(ModList.expansionOn(dir, royalty));
        // Odyssey was never seen: the launch check turns it on once, Royalty stays off.
        assertEquals(Collections.singletonList("ludeon.rimworld.odyssey"), ModList.rememberExpansions(dir));
        assertFalse(ModList.expansionOn(dir, royalty));

        // Back on: between Core and Biotech, not at the end.
        assertTrue(ModList.setExpansionActive(dir, royalty, true));
        assertEquals(Arrays.asList("brrainz.harmony", "ludeon.rimworld", "ludeon.rimworld.royalty",
                "ludeon.rimworld.biotech", "ludeon.rimworld.odyssey", "some.mod"), ModList.activeOrder(dir));
        // On twice changes nothing.
        assertTrue(ModList.setExpansionActive(dir, royalty, true));
        assertEquals(6, ModList.activeOrder(dir).size());
    }

    @Test public void switchingOffANeverSeenExpansionIsNotUndone() throws Exception {
        File dir = instance("Core", "Anomaly");
        // An older list with no knownExpansions at all, Anomaly installed and on.
        config(dir, "<ModsConfigData><version>1.7</version><activeMods>"
                + "<li>ludeon.rimworld</li><li>ludeon.rimworld.anomaly</li></activeMods></ModsConfigData>");
        assertTrue(ModList.expansionOn(dir, "ludeon.rimworld.anomaly"));
        assertTrue(ModList.setExpansionActive(dir, "ludeon.rimworld.anomaly", false));
        assertTrue(ModList.rememberExpansions(dir).isEmpty());
        assertFalse(ModList.expansionOn(dir, "ludeon.rimworld.anomaly"));
    }

    @Test public void coreAndUnknownIdsAreRefused() throws Exception {
        File dir = instance("Core");
        config(dir, "<ModsConfigData><activeMods><li>ludeon.rimworld</li></activeMods></ModsConfigData>");
        assertFalse(ModList.setExpansionActive(dir, ModList.CORE, false));
        assertFalse(ModList.setExpansionActive(dir, "some.mod", false));
    }

    @Test public void aBareFolderIsNotAnInstalledExpansion() throws Exception {
        File data = tmp.newFolder("game", "Data");
        assertTrue(new File(data, "Biotech").mkdirs());
        assertFalse(ModList.expansionInstalled(data, "Biotech"));
        File about = new File(data, "Biotech/About/About.xml");
        assertTrue(about.getParentFile().mkdirs());
        Files.write(about.toPath(), "<ModMetaData/>".getBytes(StandardCharsets.UTF_8));
        assertTrue(ModList.expansionInstalled(data, "Biotech"));
        assertFalse(ModList.expansionInstalled(null, "Biotech"));
    }
}
