package com.rimdroid.premium;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public class SaveBeforeModsTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();
    private File saves, backups;

    @Before public void folders() throws Exception {
        saves = tmp.newFolder("Saves");
        backups = new File(tmp.getRoot(), "RimDroid/Backups");
    }

    private static final long DAY = 86_400_000L, START = 1_766_000_000_000L;

    private File save(String name, String text, long at) throws Exception {
        File f = new File(saves, name + ".rws");
        Files.write(f.toPath(), text.getBytes("UTF-8"));
        assertTrue(f.setLastModified(at));
        return f;
    }

    private static Map<String, String> mods(String... idsAndVersions) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < idsAndVersions.length; i += 2) m.put(idsAndVersions[i], idsAndVersions[i + 1]);
        return m;
    }

    private static Set<String> set(String... s) { return new HashSet<>(Arrays.asList(s)); }

    @Test public void theMarkFollowsModsAndVersionsButNotTheirOrder() {
        String a = SaveBeforeMods.mark(mods("a.one", "11", "b.two", "22"));
        assertEquals(a, SaveBeforeMods.mark(mods("b.two", "22", "a.one", "11")));
        assertNotEquals("updated", a, SaveBeforeMods.mark(mods("a.one", "12", "b.two", "22")));
        assertNotEquals("switched off", a, SaveBeforeMods.mark(mods("a.one", "11")));
        assertNotEquals("no mods at all", a, SaveBeforeMods.mark(mods()));
    }

    @Test public void offAndOnAgainIsNoChange() {
        String before = SaveBeforeMods.mark(mods("a.one", "11"));
        assertFalse(SaveBeforeMods.changed(before, SaveBeforeMods.mark(mods("a.one", "11")), null, set("a.one")));
        assertTrue(SaveBeforeMods.changed(before, SaveBeforeMods.mark(mods()), null, set()));
    }

    @Test public void theFirstTimeTheSaveItselfTells() {
        java.util.List<String> inSave = Arrays.asList("brrainz.harmony", "ludeon.rimworld", "ludeon.rimworld.royalty",
                "a.one", BundledMobileUiMod.PACKAGE_ID);
        assertFalse(SaveBeforeMods.changed(null, "x", inSave, set("a.one")));
        assertTrue(SaveBeforeMods.changed(null, "x", inSave, set("a.one", "b.two")));
        assertTrue(SaveBeforeMods.changed(null, "x", inSave, set()));
        assertFalse("a save that can't be read", SaveBeforeMods.changed(null, "x", Collections.emptyList(), set("a.one")));
    }

    @Test public void theNewestSaveIsCopiedWholeAndKeepsItsDate() throws Exception {
        save("Old colony", "old", START);
        File s = save("Autosave-2", "the newest one", START + DAY);
        save("empty", "", START + 2 * DAY);
        assertEquals(s, SaveBeforeMods.newest(saves));
        assertFalse(SaveBeforeMods.have(backups, s));
        File c = SaveBeforeMods.copy(s, backups);
        assertArrayEquals(Files.readAllBytes(s.toPath()), Files.readAllBytes(c.toPath()));
        assertEquals(s.lastModified(), c.lastModified());
        assertTrue(c.getName(), c.getName().startsWith("Autosave-2 · mods · ") && c.getName().endsWith(".rws"));
        assertTrue("not twice", SaveBeforeMods.have(backups, s));
        assertEquals("nothing half done stays", 1, backups.list().length);
        File played = save("Autosave-2", "played on since", START + DAY + 3_600_000);
        assertFalse(SaveBeforeMods.have(backups, played));
    }

    @Test public void noSavesNoCopy() {
        assertNull(SaveBeforeMods.newest(saves));
        assertNull(SaveBeforeMods.newest(new File(saves, "not there")));
    }

    @Test public void onlyItsOwnOldCopiesGo() throws Exception {
        assertTrue(backups.mkdirs());
        String[] others = {"Colony · 2025-01-01 10.00.rws", "Colony · phone · 2025-01-01 10.00.rws", "Colony · Steam Cloud · 2025-01-01 10.00.rws"};
        for (String o : others) {
            Files.write(new File(backups, o).toPath(), new byte[]{1});
            assertTrue(new File(backups, o).setLastModified(1000));
        }
        for (int i = 0; i < SaveBeforeMods.KEEP + 3; i++) {
            SaveBeforeMods.copy(save("Colony", "day " + i, START + i * DAY), backups);
            SaveBeforeMods.prune(backups);
        }
        for (String o : others) assertTrue(o, new File(backups, o).isFile());
        assertEquals(others.length + SaveBeforeMods.KEEP, backups.list().length);
        assertTrue("the newest is there", SaveBeforeMods.have(backups, new File(saves, "Colony.rws")));
    }
}
