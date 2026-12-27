package com.rimdroid;

import static org.junit.Assert.*;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class GogGameTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    static final long ROYALTY = 1233017772L, ODYSSEY = 1940312433L;

    private static String installer(String os, String lang, long size, String file) {
        return "{\"id\":\"installer_" + os + "_" + lang + "\",\"os\":\"" + os + "\",\"language\":\"" + lang
                + "\",\"version\":\"1.7.5041 rev1065\",\"total_size\":" + size + ",\"files\":[{\"id\":\"" + file
                + "\",\"size\":" + size + ",\"downlink\":\"https://api.gog.com/products/1/downlink/installer/" + file + "\"}]}";
    }

    private static String product(long id, String title, String... installers) {
        return "\"id\":" + id + ",\"title\":\"" + title + "\",\"downloads\":{\"installers\":[" + String.join(",", installers) + "]}";
    }

    /** GOG's public page, with what counts of it (Dec 25, 2026). */
    static String page() {
        return "{" + product(GogGame.RIMWORLD, "RimWorld", installer("windows", "en", 319815680, "en1installer0"),
                installer("mac", "en", 317718528, "en2installer0"), installer("linux", "en", 329252864, "en3installer0"))
                + ",\"expanded_dlcs\":["
                + "{" + product(ROYALTY, "RimWorld - Royalty", installer("linux", "en", 67108864, "en3installer0")) + "},"
                + "{" + product(5, "RimWorld - Soundtrack") + "},"
                + "{" + product(6, "RimWorld - Artbook", installer("windows", "en", 1, "x")) + "},"
                + "{\"id\":7,\"title\":\"RimWorld - Nothing yet\"},"
                + "{" + product(8, "RimWorld - Newer Than This App", installer("linux", "de", 5, "de"), installer("linux", "en", 6, "en")) + "},"
                + "{" + product(ODYSSEY, "RimWorld - Odyssey", installer("linux", "en", 94371840, "en3installer0")) + "}]}";
    }

    private static List<String> names(List<GogGame.Part> parts) {
        List<String> out = new ArrayList<>();
        for (GogGame.Part p : parts) out.add(p.name);
        return out;
    }

    @Test
    public void onlyLinuxInstallersCount() {
        List<GogGame.Part> all = GogGame.parse(page());
        assertEquals(Arrays.asList("RimWorld", "Royalty", "Newer Than This App", "Odyssey"), names(all));
        assertEquals(329252864, all.get(0).size);
        assertEquals("https://api.gog.com/products/1/downlink/installer/en3installer0", all.get(0).link);
        assertEquals("RimWorld_1.7.5041_rev1065.sh", all.get(0).fileName());
        assertEquals("the English one of several", 6, all.get(2).size);
        assertEquals("Newer_Than_This_App_1.7.5041_rev1065.sh", all.get(2).fileName());
    }

    @Test
    public void onlyWhatTheAccountHas() {
        List<GogGame.Part> all = GogGame.parse(page());
        assertEquals(Arrays.asList("RimWorld", "Odyssey"), names(GogGame.owned(all, Arrays.asList(ODYSSEY, 77L, GogGame.RIMWORLD))));
        assertEquals(Collections.singletonList("RimWorld"), names(GogGame.owned(all, Collections.singletonList(GogGame.RIMWORLD))));
        assertTrue("an expansion alone can't be played", GogGame.owned(all, Collections.singletonList(ROYALTY)).isEmpty());
        assertTrue(GogGame.owned(all, new ArrayList<>()).isEmpty());
        assertEquals(Arrays.asList("Royalty", "Newer Than This App", "Odyssey"), GogGame.expansions(all));
    }

    @Test
    public void aPageWithoutDownloadsIsNoGame() {
        assertTrue(GogGame.parse("{\"id\":1094900565}").isEmpty());
        assertTrue(GogGame.parse("{\"id\":1094900565,\"downloads\":{\"installers\":[]},\"expanded_dlcs\":[]}").isEmpty());
    }

    @Test
    public void theVersionIsTheGames() {
        assertEquals("1.7.5041", GogGame.version(GogGame.parse(page())));
        assertNull(GogGame.version(new ArrayList<>()));
    }

    @Test
    public void everyoneWaitsUntilGogsNewestIsTheTestedOne() {
        String here = "1.7.5028", tested = "1.7.5041";
        assertTrue(GogGame.offer("1.7.5041", here, tested, false));
        assertTrue(GogGame.offer("1.7.5041", here, tested, true));
        assertFalse("GOG is behind the tested one", GogGame.offer("1.7.5035", here, tested, false));
        assertFalse(GogGame.offer("1.7.5035", here, tested, true));
        assertFalse("not tested yet", GogGame.offer("1.7.5050", here, tested, false));
        assertTrue("beta players get it first", GogGame.offer("1.7.5050", here, tested, true));
        assertFalse(GogGame.offer("1.7.5050", here, null, false));
        assertTrue(GogGame.offer("1.7.5050", here, null, true));
    }

    @Test
    public void nothingToOffer() {
        assertFalse("it is here", GogGame.offer("1.7.5041", "1.7.5041", "1.7.5041", true));
        assertFalse("never back", GogGame.offer("1.7.5028", "1.7.5041", "1.7.5028", true));
        assertFalse("not the next game", GogGame.offer("1.8.6000", "1.7.5041", "1.8.6000", true));
        assertFalse("never read", GogGame.offer(null, "1.7.5041", "1.7.5041", true));
        assertFalse(GogGame.offer("1.7.5041", null, "1.7.5041", true));
    }

    @Test
    public void steamsNumbers() {
        assertEquals(1149640, GogGame.steamApp(ROYALTY));
        assertEquals(3022790, GogGame.steamApp(ODYSSEY));
        assertEquals(0, GogGame.steamApp(GogGame.RIMWORLD));
        assertEquals(0, GogGame.steamApp(8));
    }

    @Test
    public void roomForOneInstallerAtATime() throws IOException {
        File dir = tmp.newFolder();
        List<GogGame.Part> game = GogGame.parse(page()).subList(0, 1);
        long size = game.get(0).size;
        // The unpacked game, its installer beside it, and a little to spare.
        assertEquals(size * 17 / 10 + size + 150_000_000L, GogGame.room(game, dir));
        Files.write(new File(dir, game.get(0).fileName() + ".part").toPath(), new byte[1000]);
        assertEquals("what is here already needs no room again", size * 17 / 10 + size - 1000 + 150_000_000L, GogGame.room(game, dir));
        assertEquals(0, GogGame.room(new ArrayList<>(), dir));
        // All six together: far less than every installer beside the whole game.
        assertTrue(GogGame.room(GogGame.parse(page()), dir) < 1_100_000_000L);
    }
}
