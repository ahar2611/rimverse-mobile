package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.rimdroid.mods.ModList;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Mods on in ModsConfig.xml but not installed: found, named from the saves, downloaded or removed. */
public class MissingModsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static String save(String ids, String names, String steam) {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<savegame>\n<meta>\n<gameVersion>1.7</gameVersion>\n"
                + "<modIds>" + ids + "</modIds>\n<modSteamIds>" + steam + "</modSteamIds>\n<modNames>" + names + "</modNames>\n"
                + "</meta>\n<game>\n</game>\n</savegame>\n";
    }

    private static String li(String... v) {
        StringBuilder sb = new StringBuilder();
        for (String s : v) sb.append("<li>").append(s).append("</li>");
        return sb.toString();
    }

    private static Map<String, ModList.Mod> installed(String... ids) {
        Map<String, ModList.Mod> m = new HashMap<>();
        for (String id : ids) m.put(id, null);
        return m;
    }

    @Test
    public void notInstalledKeepsOrderOnceEach() {
        List<String> order = Arrays.asList("ludeon.rimworld", "a.mod", "brrainz.harmony", "a.mod", "b.mod");
        assertEquals(Arrays.asList("a.mod", "b.mod"),
                ModList.notInstalled(order, installed("ludeon.rimworld", "brrainz.harmony")));
        assertTrue(ModList.notInstalled(null, installed()).isEmpty());
    }

    @Test
    public void namesAndWorkshopIdsComeFromTheNewestSave() throws Exception {
        File saves = tmp.newFolder("Saves");
        File old = new File(saves, "Old.rws");
        Files.write(old.toPath(), save(li("Ludeon.RimWorld", "foo.bar"), li("Core", "Foo"), li("0", "111"))
                .getBytes(StandardCharsets.UTF_8));
        old.setLastModified(1_000_000L);
        File fresh = new File(saves, "Gobilon.rws");
        Files.write(fresh.toPath(), save(li("ludeon.rimworld", "foo.bar_steam", "ludeon.rimworld.ideology"),
                li("Core", "Foo &amp; Bar", "Ideology"), li("0", "222", "0")).getBytes(StandardCharsets.UTF_8));
        fresh.setLastModified(2_000_000L);

        List<String> order = Arrays.asList("ludeon.rimworld", "brrainz.harmony", "foo.bar",
                "ludeon.rimworld.ideology", "unknown.mod");
        List<MissingMods.Entry> missing = MissingMods.find(saves, order, installed("ludeon.rimworld", "brrainz.harmony"));
        assertEquals(3, missing.size());

        assertEquals("foo.bar", missing.get(0).packageId);
        assertEquals("Foo & Bar", missing.get(0).name);
        assertEquals(222L, missing.get(0).workshopId);
        assertFalse(missing.get(0).dlc);

        // Workshop mods first, then ones to find, then DLCs.
        assertEquals("unknown.mod", missing.get(1).name);
        assertEquals(0L, missing.get(1).workshopId);

        assertEquals("Ideology", missing.get(2).name);
        assertTrue(missing.get(2).dlc);
        assertEquals(0L, missing.get(2).workshopId);

        Map<Long, String> get = MissingMods.downloadable(missing);
        assertEquals(1, get.size());
        assertEquals("Foo & Bar", get.get(222L));

        assertEquals(Arrays.asList("ludeon.rimworld", "brrainz.harmony"), MissingMods.without(order, missing));
    }

    @Test
    public void nothingMissingReadsNoSaves() {
        List<String> order = Arrays.asList("ludeon.rimworld", "brrainz.harmony");
        assertTrue(MissingMods.find(new File("/does/not/exist"), order, installed("ludeon.rimworld", "brrainz.harmony")).isEmpty());
    }

    @Test
    public void notesFillInWorkshopIdsAndWorkshopModsComeFirst() throws Exception {
        File saves = tmp.newFolder("Saves");
        // A save made with local copies: every Workshop id is 0.
        Files.write(new File(saves, "Gobilon.rws").toPath(), save(
                li("ludeon.rimworld", "ludeon.rimworld.royalty", "jaxe.rimhud", "mehni.numbers"),
                li("Core", "Royalty", "RimHUD", "Numbers"), li("0", "0", "0", "0")).getBytes(StandardCharsets.UTF_8));
        Map<String, String> notes = new HashMap<>();
        notes.put("mehni.numbers", "1414302321");
        List<String> order = Arrays.asList("ludeon.rimworld", "ludeon.rimworld.royalty", "jaxe.rimhud", "mehni.numbers");
        List<MissingMods.Entry> missing = MissingMods.find(saves, order, installed("ludeon.rimworld"), notes);
        assertEquals(3, missing.size());
        assertEquals("Numbers", missing.get(0).name);
        assertEquals(1414302321L, missing.get(0).workshopId);
        assertEquals("RimHUD", missing.get(1).name);
        assertEquals(0L, missing.get(1).workshopId);
        assertEquals("Royalty", missing.get(2).name);
        assertTrue(missing.get(2).dlc);
        List<MissingMods.Entry> look = MissingMods.findable(missing);
        assertEquals(1, look.size());
        assertEquals("RimHUD", look.get(0).name);
    }
}
