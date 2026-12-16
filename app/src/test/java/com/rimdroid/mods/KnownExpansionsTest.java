package com.rimdroid.mods;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * The game never writes ModsConfig.xml's knownExpansions back on the phone, so a DLC missing from
 * it was "new" on every start: menu background reset to the newest DLC, a switched-off DLC back on
 * (Dec 16, found in a promo recording run). The launcher lists them before each launch.
 */
public class KnownExpansionsTest {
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

    private String read(File dir) throws Exception {
        return new String(Files.readAllBytes(ModList.configFile(dir).toPath()), StandardCharsets.UTF_8);
    }

    @Test public void listsNewDlcOnceAndKeepsThePlayersChoice() throws Exception {
        File dir = instance("Core", "Royalty", "Biotech", "Odyssey");
        // Biotech is known and switched off by the player; Royalty and Odyssey were installed later.
        config(dir, "<ModsConfigData><version>1.7</version><activeMods>"
                + "<li>brrainz.harmony</li><li>ludeon.rimworld</li><li>some.mod</li></activeMods>"
                + "<knownExpansions><li>ludeon.rimworld.biotech</li></knownExpansions></ModsConfigData>");

        assertEquals(Arrays.asList("ludeon.rimworld.royalty", "ludeon.rimworld.odyssey"),
                ModList.rememberExpansions(dir));
        assertEquals(Arrays.asList("brrainz.harmony", "ludeon.rimworld", "ludeon.rimworld.royalty",
                "ludeon.rimworld.odyssey", "some.mod"), ModList.activeOrder(dir));
        String xml = read(dir);
        assertTrue(xml.contains("<li>ludeon.rimworld.royalty</li>"));
        assertTrue(xml.contains("<version>1.7</version>"));

        // Second launch: nothing new, and switching Odyssey off sticks.
        List<String> order = ModList.activeOrder(dir);
        order.remove("ludeon.rimworld.odyssey");
        ModList.writeOrder(dir, order);
        assertEquals(Collections.emptyList(), ModList.rememberExpansions(dir));
        assertTrue(!ModList.activeOrder(dir).contains("ludeon.rimworld.odyssey"));
    }

    @Test public void emptyListGetsEveryInstalledDlc() throws Exception {
        File dir = instance("Core", "Ideology", "Anomaly");
        config(dir, "<ModsConfigData><activeMods><li>ludeon.rimworld</li><li>ludeon.rimworld.ideology</li>"
                + "<li>ludeon.rimworld.anomaly</li></activeMods><knownExpansions /></ModsConfigData>");
        assertEquals(Arrays.asList("ludeon.rimworld.ideology", "ludeon.rimworld.anomaly"),
                ModList.rememberExpansions(dir));
        assertEquals(Arrays.asList("ludeon.rimworld", "ludeon.rimworld.ideology", "ludeon.rimworld.anomaly"),
                ModList.activeOrder(dir));
    }

    @Test public void noConfigYetChangesNothing() throws Exception {
        File dir = instance("Core", "Biotech");
        assertEquals(Collections.emptyList(), ModList.rememberExpansions(dir));
        assertTrue(!ModList.configFile(dir).exists());
    }
}
