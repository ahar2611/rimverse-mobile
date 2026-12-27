package com.rimdroid.mods;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.Test;

/**
 * "What is on" has ONE source: ModList.loadedOrder (ModsConfig.xml's list, only mods that are
 * installed). ModsConfig can keep naming deleted mods (a restored Config, a removed folder); the
 * game skips those, and a screen that reads the raw list shows a mod as on that the Mods list
 * doesn't have (Dec 14: "Off while Nice Plants Menu is on" with no Nice Plants installed).
 */
public class ModStateGuardTest {

    private static Map<String, ModList.Mod> installed(String... ids) {
        Map<String, ModList.Mod> m = new HashMap<>();
        for (String id : ids) m.put(id, new ModList.Mod(null, id, id, "", "", Arrays.asList(), false));
        return m;
    }

    @Test public void loadedOrderDropsModsThatAreNotInstalled() {
        List<String> active = Arrays.asList("brrainz.harmony", "ludeon.rimworld", "andromeda.niceplantsmenu",
                "memegoddess.pickupandhaul", "ahar2611.rimworldmobileui");
        List<String> loaded = ModList.loadedOrder(active, installed("brrainz.harmony", "ludeon.rimworld",
                "memegoddess.pickupandhaul", "ahar2611.rimworldmobileui"));
        assertEquals(Arrays.asList("brrainz.harmony", "ludeon.rimworld", "memegoddess.pickupandhaul",
                "ahar2611.rimworldmobileui"), loaded);
    }

    @Test public void noConfigStaysNull() {
        assertNull(ModList.loadedOrder(null, installed("ludeon.rimworld")));
    }

    /**
     * The raw list (activeOrder) is only for code that REWRITES ModsConfig (so a mod put back later
     * comes back on, as in the game). Anything that shows, counts or reports what is on must read
     * loadedOrder. A new reader of the raw list fails here: use loadedOrder, or, if it really writes
     * the list or needs the ids with no folder, add it below / mark the line "raw list:" with why.
     */
    private static final Set<String> WRITERS = new HashSet<>(Arrays.asList(
            "mods/ModList.java", "mods/ModCopier.java",
            "premium/ModsPage.java", "premium/ModSwitch.java", "premium/CrashWatch.java",
            "premium/WorkshopDownload.java", "premium/LanguagePack.java", "premium/ModNotes.java", "premium/ModListLink.java",
            "premium/PresetLine.java",
            "fragments/ModsFragment.java", "fragments/DownloadFragment.java"));

    @Test public void onlyListWritersReadTheRawModsConfigList() throws IOException {
        Path root = Paths.get("src/main/java/com/rimdroid");
        assertTrue("run from the app module: " + root.toAbsolutePath(), Files.isDirectory(root));
        List<String> bad = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                String rel = root.relativize(f).toString().replace('\\', '/');
                if (WRITERS.contains(rel)) continue;
                List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String l = lines.get(i);
                    if (!l.contains("activeOrder(") || l.contains("loadedOrder(") || l.contains("raw list:")) continue;
                    bad.add(rel + ":" + (i + 1) + ": " + l.trim());
                }
            }
        }
        assertTrue("Read ModList.loadedOrder for what is ON, not the raw ModsConfig list:\n"
                + String.join("\n", bad), bad.isEmpty());
    }
}
