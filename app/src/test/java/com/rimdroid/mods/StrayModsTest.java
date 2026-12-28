package com.rimdroid.mods;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** 64 mods added as an expansion lay in the game's Data folder, and the game never started again (Dec 28). */
public class StrayModsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private void put(String path, String text) throws IOException {
        File f = new File(tmp.getRoot(), path);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private void mod(String folder, String id, String more) throws IOException {
        put(folder + "/About/About.xml", "<ModMetaData><packageId>" + id + "</packageId><name>" + id + "</name>" + more + "</ModMetaData>");
    }

    private void on(String... ids) throws IOException {
        StringBuilder li = new StringBuilder();
        for (String id : ids) li.append("<li>").append(id).append("</li>");
        put("unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml",
                "<ModsConfigData><activeMods>" + li + "</activeMods><knownExpansions/></ModsConfigData>");
    }

    private boolean is(String path) { return new File(tmp.getRoot(), path).exists(); }

    private int home() { return StrayMods.bringHome(tmp.getRoot(), Collections::emptyMap); }

    private List<String> order() { return ModList.activeOrder(tmp.getRoot()); }

    private void game() throws IOException {
        put("Version.txt", "1.7.5028 rev1");
        mod("Data/Core", "ludeon.rimworld", "");
        mod("Data/Royalty", "Ludeon.RimWorld.Royalty", "");
    }

    @Test public void modsComeHomeAndStayOn() throws IOException {
        game();
        mod("Data/Big Pack", "some.pack", "<loadAfter><li>brrainz.harmony</li></loadAfter>");
        mod("Data/Harmony", "brrainz.harmony", "<loadBefore><li>ludeon.rimworld</li></loadBefore>");
        put("Data/Harmony/Assemblies/0Harmony.dll", "dll");
        on("ludeon.rimworld", "ludeon.rimworld.royalty", "some.pack", "brrainz.harmony");
        assertEquals(2, home());
        assertTrue(is("Mods/Harmony/Assemblies/0Harmony.dll"));
        assertTrue(is("Mods/Big Pack/About/About.xml"));
        assertFalse(is("Data/Harmony") || is("Data/Big Pack"));
        assertTrue("the game's own content stays", is("Data/Core/About/About.xml") && is("Data/Royalty/About/About.xml"));
        assertEquals("on as before, and sorted", Arrays.asList("brrainz.harmony", "ludeon.rimworld", "ludeon.rimworld.royalty", "some.pack"), order());
        assertEquals("nothing left to do", 0, home());
    }

    @Test public void theSameModInBothPlacesIsKeptOnce() throws IOException {
        game();
        mod("Data/A", "some.a", "");
        put("Data/A/Assemblies/A.dll", "as it came");
        put("Data/A/.rd_mod", "launcher's note");
        mod("Mods/A renamed", "Some.A", "");
        put("Mods/A renamed/Assemblies/A.dll", "made ready for the phone");
        on("ludeon.rimworld", "some.a", "some.a");
        // Same length of About.xml: the ids differ only in capitals.
        assertEquals(1, home());
        assertFalse(is("Data/A") || is("Mods/A") || is(StrayMods.ASIDE) || is(StrayMods.GOING));
        assertTrue(is("Mods/A renamed/Assemblies/A.dll"));
        assertEquals("on once", Arrays.asList("ludeon.rimworld", "some.a"), order());
    }

    @Test public void whatIsMissingInModsIsNeverThrownAway() throws IOException {
        game();
        mod("Data/A", "some.a", "");
        put("Data/A/Textures/only-here.png", "png");
        mod("Mods/A", "some.a", "");
        on("ludeon.rimworld", "some.a");
        assertEquals(1, home());
        assertFalse(is("Data/A"));
        assertTrue(is(StrayMods.ASIDE + "/A/Textures/only-here.png"));
        assertTrue(is("Mods/A/About/About.xml"));
        assertFalse(is("Mods/A/Textures"));
    }

    @Test public void anotherModOfThatFolderNameStays() throws IOException {
        game();
        mod("Data/Pack", "some.a", "");
        mod("Mods/Pack", "some.b", "");
        assertEquals(1, home());
        assertEquals("some.b", ModList.idOf(new File(tmp.getRoot(), "Mods/Pack")));
        assertEquals("some.a", ModList.idOf(new File(tmp.getRoot(), "Mods/Pack-2")));
    }

    @Test public void whatIsNoModStaysWhereItIs() throws IOException {
        game();
        put("Data/Odyssey/About/About.xml", "cut sho");        // an expansion whose copy broke off
        put("Data/Something/readme.txt", "no mod");
        mod("Data/Ideology (1)", "ludeon.rimworld.ideology", "");
        on("ludeon.rimworld");
        assertEquals(0, home());
        assertTrue(is("Data/Odyssey") && is("Data/Something") && is("Data/Ideology (1)"));
        assertFalse(is("Mods"));
        assertEquals("a folder without a game", 0, StrayMods.bringHome(new File(tmp.getRoot(), "none"), Collections::emptyMap));
    }

    @Test public void onlyLudeonsIdsAreOfficial() {
        assertTrue(StrayMods.official("ludeon.rimworld"));
        assertTrue(StrayMods.official("Ludeon.RimWorld.Odyssey"));
        assertFalse(StrayMods.official("ludeon.rimworldish.mod"));
        assertFalse(StrayMods.official(""));
    }
}
