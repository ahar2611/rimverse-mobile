package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.rimdroid.mods.ModList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** D15: what a game's result says about its mods, and when. */
public class PlayedModsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static void mod(File dir, String folder, String packageId, String name, String workshopId) throws Exception {
        File about = new File(dir, folder + "/About");
        assertTrue(about.mkdirs());
        Files.write(new File(about, "About.xml").toPath(), ("<ModMetaData><packageId>" + packageId + "</packageId><name>" + name
                + "</name></ModMetaData>").getBytes(StandardCharsets.UTF_8));
        if (workshopId != null)
            Files.write(new File(about, "PublishedFileId.txt").toPath(), workshopId.getBytes(StandardCharsets.UTF_8));
    }

    @Test public void onlyWorkshopModsThatWereOnInLoadOrder() throws Exception {
        File game = tmp.newFolder("game");
        mod(game, "Data/Core", "ludeon.rimworld", "Core", null);
        mod(game, "Mods/B", "some.second", "Second", "818773962");
        mod(game, "Mods/A", "some.first", "First", "2023507013");
        mod(game, "Mods/Off", "some.off", "Switched off", "735106432");
        mod(game, "Mods/Own", "real.name.secret", "My private mod", null);
        mod(game, "Mods/20240101", "backup.of.mine", "A folder named after a date", null);
        mod(game, "Mods/Harmony", "brrainz.harmony", "Harmony", "2009463077");
        mod(game, "Mods/RimWorldMobileUI", BundledMobileUiMod.PACKAGE_ID, "Mobile UI", null);
        Map<String, ModList.Mod> byId = ModList.byId(ModList.installed(game));
        List<String> loaded = Arrays.asList("brrainz.harmony", "ludeon.rimworld", "some.first", "real.name.secret",
                "backup.of.mine", "some.second", BundledMobileUiMod.PACKAGE_ID);
        List<String> ids = PlayedMods.ids(ModListLink.fromLoaded(loaded, byId));
        assertEquals("[2023507013, 818773962]", ids.toString());
    }

    @Test public void theListSurvivesBeingKept() {
        assertEquals("[\"2023507013\",\"818773962\"]", PlayedMods.array("2023507013,818773962").toString());
        assertEquals("[]", PlayedMods.array("").toString());   // a game with no Workshop mods says so
    }

    @Test public void nothingBeforeThePlayerHasSeenTheNewText() {
        JsonObject session = new JsonObject();
        session.add(PlayedMods.FIELD, PlayedMods.array("2023507013"));
        JsonObject body = new JsonObject();
        PlayedMods.addTo(body, session, false);
        assertFalse(body.has(PlayedMods.FIELD));
        PlayedMods.addTo(body, session, true);
        assertEquals("[\"2023507013\"]", body.get(PlayedMods.FIELD).toString());
        // A record without a list (a game started another way) has no field at all.
        JsonObject none = new JsonObject();
        PlayedMods.addTo(none, new JsonObject(), true);
        assertFalse(none.has(PlayedMods.FIELD));
    }

    @Test public void aLongListIsCutAndFits() {
        List<ModListLink.Entry> on = new ArrayList<>();
        for (int i = 0; i < 400; i++) on.add(new ModListLink.Entry(3_000_000_000L + i, "Mod " + i));
        List<String> ids = PlayedMods.ids(on);
        assertEquals(PlayedMods.MAX, ids.size());
        assertEquals("3000000000", ids.get(0));
        // The server takes 24 KB for the whole result.
        assertTrue(PlayedMods.array(String.join(",", ids)).toString().length() < 5_000);
    }

    @Test public void theSheetComesTwiceAtMost() {
        assertTrue(PlayedMods.sheetDue(0, false, 7, 0));    // after the update, on Home
        assertTrue(PlayedMods.sheetDue(0, true, 7, 0));
        assertFalse(PlayedMods.sheetDue(1, false, 8, 7));   // closed once: not just for opening the app
        assertFalse(PlayedMods.sheetDue(1, true, 7, 7));    // nor again after the same game
        assertTrue(PlayedMods.sheetDue(1, true, 8, 7));     // but after a later one
        assertFalse(PlayedMods.sheetDue(2, true, 9, 7));
    }
}
