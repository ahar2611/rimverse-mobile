package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Which mods get the "only for RimWorld 1.5" warning, and the list of the ones to use instead. */
public class ModVersionsTest {
    private static final List<String> OLD = Arrays.asList("1.3", "1.4", "1.5");

    @Test public void aModThatStopsBeforeTheGameIsForAnotherVersion() {
        assertTrue(ModVersions.other(OLD, "1.7", false));
        assertFalse(ModVersions.other(Arrays.asList("1.6", "1.7"), "1.7", false));
        assertFalse(ModVersions.other(Arrays.asList("1.6", " 1.7.5041 "), "1.7", false));
        assertTrue("made for a newer game", ModVersions.other(Collections.singletonList("1.8"), "1.7", false));
        assertTrue("1.17 is not 1.7", ModVersions.other(Collections.singletonList("1.17"), "1.7", false));
    }

    @Test public void nothingIsSaidWithoutKnowing() {
        assertFalse("no Version.txt", ModVersions.other(OLD, "", false));
        assertFalse("no versions in About.xml", ModVersions.other(Collections.emptyList(), "1.7", false));
        assertFalse("Steam's other labels", ModVersions.other(Arrays.asList("Mod", "Scenario"), "1.7", false));
    }

    @Test public void aModKnownToWorkIsLeftAlone() {
        assertFalse(ModVersions.other(OLD, "1.7", true));
        ModNotes.Notes notes = new ModNotes.Notes();
        notes.tested.add("735106432");
        assertTrue(ModVersions.works("735106432", notes, null));
        assertFalse(ModVersions.works("2654846754", notes, null));
        assertFalse("no Workshop id", ModVersions.works(null, notes, null));
    }

    @Test public void theNewestVersionIsNamed() {
        assertEquals("1.5", ModVersions.newestOf(Arrays.asList("1.5", "1.4", "1.3")));
        assertEquals("1.10", ModVersions.newestOf(Arrays.asList("1.9", "1.10", "Mod")));
        assertNull(ModVersions.newestOf(Collections.singletonList("Mod")));
    }

    @Test public void theListOnlyCountsForItsOwnGameVersion() throws Exception {
        ModVersions.Newest n = ModVersions.parse(new StringReader("# a note\ngame\t1.7\n5\t6\tNew one\nbroken line\n7\tx\tNo id\n"));
        assertEquals(6, n.find(5, "1.7").id);
        assertEquals("New one", n.find(5, "1.7").name);
        assertNull(n.find(5, "1.8"));
        assertNull(n.find(7, "1.7"));
        assertNull(n.find(0, "1.7"));
        assertNull(new ModVersions.Newest().find(5, ""));
    }

    @Test public void theBundledListReads() throws Exception {
        ModVersions.Newest n;
        try (Reader in = Files.newBufferedReader(new File("src/main/assets/mods/newer-versions.txt").toPath(), StandardCharsets.UTF_8)) {
            n = ModVersions.parse(in);
        }
        assertEquals("1.7", n.game);
        assertTrue(n.byOld.size() > 1000);
        ModVersions.Newer ancients = n.find(2654846754L, "1.7");
        assertNotNull(ancients);
        assertEquals(3618306875L, ancients.id);
        for (Map.Entry<Long, ModVersions.Newer> e : n.byOld.entrySet()) {
            assertFalse(e.getKey() + " has no name", e.getValue().name.isEmpty());
            assertNull(e.getKey() + " leads to a mod that is itself out of date", n.byOld.get(e.getValue().id));
        }
    }
}
