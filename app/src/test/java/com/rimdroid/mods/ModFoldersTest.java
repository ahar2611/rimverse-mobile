package com.rimdroid.mods;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

public class ModFoldersTest {

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void addMoveSaveLoad() throws Exception {
        File dir = tmp.newFolder();
        ModFolders m = ModFolders.load(dir);
        assertTrue(m.isEmpty());
        ModFolders.Folder qol = m.add("  Quality of life ");
        ModFolders.Folder combat = m.add("Combat");
        assertEquals("Quality of life", qol.name);
        assertEquals(0, qol.color);
        assertEquals(1, combat.color);
        m.move(Arrays.asList("Brrainz.CommonSense", "mehni.pickupandhaul"), qol.id);
        m.move(Collections.singletonList("jaxe.rimhud"), combat.id);
        combat.open = false;
        assertTrue(m.save(dir));

        ModFolders back = ModFolders.load(dir);
        assertEquals(2, back.folders().size());
        assertEquals(qol.id, back.folderOf("brrainz.commonsense").id);
        assertEquals(qol.id, back.folderOf("MEHNI.PickUpAndHaul").id);
        assertEquals(combat.id, back.folderOf("jaxe.rimhud").id);
        assertEquals(false, back.find(combat.id).open);
        assertNull(back.folderOf("someone.else"));
    }

    @Test public void moveToNoneAndRemoveFolder() {
        ModFolders m = new ModFolders();
        ModFolders.Folder a = m.add("A");
        m.move(Arrays.asList("x", "y"), a.id);
        m.move(Collections.singletonList("x"), null);
        assertNull(m.folderOf("x"));
        assertEquals(a.id, m.folderOf("y").id);
        m.remove(a.id);
        assertTrue(m.isEmpty());
        assertNull(m.folderOf("y"));
        // A new folder never reuses a removed one's id while it's still in memory.
        ModFolders.Folder b = m.add("B");
        assertNotNull(b.id);
        assertTrue(!b.id.equals(a.id));
    }

    @Test public void brokenFileMeansNoFolders() throws Exception {
        File dir = tmp.newFolder();
        Files.write(new File(dir, ModFolders.FILE).toPath(), "{not json".getBytes(StandardCharsets.UTF_8));
        assertTrue(ModFolders.load(dir).isEmpty());
    }

    @Test public void strayEntriesAreDropped() {
        ModFolders m = ModFolders.parse("{\"folders\":[{\"id\":\"f1\",\"name\":\"A\",\"color\":9,\"open\":true},{\"name\":\"no id\"}],"
                + "\"mods\":{\"x\":\"f1\",\"y\":\"gone\"}}");
        assertNotNull(m);
        assertEquals(1, m.folders().size());
        assertEquals(9 % ModFolders.COLORS, m.folders().get(0).color);
        assertEquals("f1", m.folderOf("x").id);
        assertNull(m.folderOf("y"));
    }
}
