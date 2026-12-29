package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** "Fix and play": what it can download of a save's missing mods. */
public class ModFixSheetTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    private static SaveMods.Entry mod(String id, long ws) { return new SaveMods.Entry(id, id, ws, false); }

    private static WorkshopApi.Item item(long id, long size) {
        WorkshopApi.Item i = new WorkshopApi.Item();
        i.id = id;
        i.fileSize = size;
        return i;
    }

    private static final Map<String, String> NONE = Collections.emptyMap();

    @Test public void takesTheSavesIdOrOneFoundBefore() {
        Map<String, String> known = new HashMap<>();
        known.put("b.two", "22");
        ModFixSheet.Plan p = ModFixSheet.plan(Arrays.asList(mod("a.one", 11), mod("b.two", 0), mod("c.three", 0)), known,
                Arrays.asList(item(11, 5), item(22, 7)));
        assertEquals(Arrays.asList(11L, 22L), new ArrayList<>(p.get.keySet()));   // in the save's order
        assertEquals(12, p.bytes);
        assertEquals(Long.valueOf(22), p.byPackage.get("b.two"));
        assertFalse(p.offline);
    }

    @Test public void leavesOutWhatIsGoneFromTheWorkshop() {
        WorkshopApi.Item banned = item(22, 7);
        banned.banned = true;
        ModFixSheet.Plan p = ModFixSheet.plan(Arrays.asList(mod("a.one", 11), mod("b.two", 22), mod("c.three", 33)), NONE,
                Arrays.asList(item(33, 5), banned));
        assertEquals(Collections.singletonList(33L), new ArrayList<>(p.get.keySet()));
        assertEquals(5, p.bytes);
    }

    /** Steam didn't answer about them: the download is still tried, with a size nobody knows. */
    @Test public void triesWithoutTheSizes() {
        ModFixSheet.Plan p = ModFixSheet.plan(Collections.singletonList(mod("a.one", 11)), NONE, null);
        assertEquals(1, p.get.size());
        assertEquals(-1, p.bytes);
        assertTrue(p.offline);
    }

    /** A Workshop mod may be called "Odyssey" too. */
    @Test public void neverLooksForAnExpansion() {
        Map<String, String> known = new HashMap<>();
        known.put("ludeon.rimworld.odyssey", "44");
        ModFixSheet.Plan p = ModFixSheet.plan(Collections.singletonList(mod("ludeon.rimworld.odyssey", 44)), known, Collections.singletonList(item(44, 1)));
        assertTrue(p.get.isEmpty());
    }

    /** The game may only skip its question when nothing but the mods the player was told about is missing. */
    @Test public void theGameAsksAboutAnythingElse() {
        java.util.Set<String> none = Collections.emptySet(), told = Collections.singleton("a.gone");
        SaveMods.Check c = new SaveMods.Check();
        assertTrue(SaveMods.settled(c, none));
        c.missing.add(new SaveMods.Entry("a.gone", "Gone", 1, false));
        assertTrue(SaveMods.settled(c, told));
        assertFalse(SaveMods.settled(c, none));   // nobody told the player
        c.missing.add(new SaveMods.Entry("b.new", "New", 2, false));
        assertFalse(SaveMods.settled(c, told));
        c.missing.set(1, new SaveMods.Entry("b.off", "Off", 0, true));
        assertFalse(SaveMods.settled(c, told));
        c.missing.remove(1);
        c.extra.add(new SaveMods.Entry("c.more", "More", 0, true));   // on, and the save doesn't know it
        assertFalse(SaveMods.settled(c, told));
        assertFalse(SaveMods.settled(null, none));
    }

    private static void mod(File game, String folder, String id) throws Exception {
        File about = new File(game, folder + "/About/About.xml");
        assertTrue(about.getParentFile().mkdirs());
        Files.write(about.toPath(), ("<ModMetaData><packageId>" + id + "</packageId><name>" + id + "</name></ModMetaData>").getBytes(StandardCharsets.UTF_8));
    }

    /** A new phone with saves from the PC: Harmony comes with the app at Play, so the save doesn't miss it. */
    @Test public void harmonyIsNotMissingBeforeTheFirstStart() throws Exception {
        File game = tmp.newFolder();
        mod(game, "Data/Core", "Ludeon.RimWorld");
        mod(game, "Mods/Lamps", "check.lamps");
        File config = new File(game, "unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");
        assertTrue(config.getParentFile().mkdirs());
        Files.write(config.toPath(), "<ModsConfigData><activeMods><li>ludeon.rimworld</li></activeMods></ModsConfigData>".getBytes(StandardCharsets.UTF_8));
        SaveFiles.Save save = new SaveFiles.Save(new File(game, "Colony.rws"), "Colony", 1);
        save.modIds.addAll(Arrays.asList("brrainz.harmony", "ludeon.rimworld", "ahar2611.rimworldmobileui", "check.lamps", "check.gone"));
        SaveMods.Check c = SaveMods.check(game, save);
        assertEquals(Arrays.asList("check.lamps", "check.gone"), Arrays.asList(c.missing.get(0).packageId, c.missing.get(1).packageId));
        assertEquals(2, c.missing.size());
        assertEquals("check.gone", ModFixSheet.names(c.absent()));
        assertEquals(Arrays.asList("ludeon.rimworld", "check.lamps"), c.fixed);
    }

    /** A game copy that never started has no mod list: the save is compared with what the game would switch on itself. */
    @Test public void aCopyThatNeverStarted() throws Exception {
        File game = tmp.newFolder();
        mod(game, "Data/Core", "Ludeon.RimWorld");
        mod(game, "Data/Royalty", "Ludeon.RimWorld.Royalty");
        mod(game, "Data/Biotech", "Ludeon.RimWorld.Biotech");
        mod(game, "Mods/Lamps", "check.lamps");
        SaveFiles.Save save = new SaveFiles.Save(new File(game, "Colony.rws"), "Colony", 1);
        save.modIds.addAll(Arrays.asList("brrainz.harmony", "ludeon.rimworld", "ludeon.rimworld.royalty", "check.lamps", "check.gone"));
        SaveMods.Check c = SaveMods.check(game, save);
        assertEquals("check.gone", ModFixSheet.names(c.absent()));
        assertEquals(1, c.extra.size());
        assertEquals("ludeon.rimworld.biotech", c.extra.get(0).packageId);
        assertTrue(SaveMods.fix(game, c));
        assertEquals(Arrays.asList("ludeon.rimworld", "ludeon.rimworld.royalty", "check.lamps"), com.rimdroid.mods.ModList.loadedOrder(game));
        assertTrue(SaveMods.settled(game, save, java.util.Collections.singleton("check.gone")));
    }

    @Test public void namesTheFirstThree() {
        List<SaveMods.Entry> five = Arrays.asList(mod("a", 1), mod("b", 1), mod("c", 1), mod("d", 1), mod("e", 1));
        assertEquals("a, b, c +2", ModFixSheet.names(five));
        assertEquals("a, b", ModFixSheet.names(five.subList(0, 2)));
    }
}
