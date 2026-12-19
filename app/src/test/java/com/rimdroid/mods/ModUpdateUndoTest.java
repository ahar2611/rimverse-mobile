package com.rimdroid.mods;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** A mod update keeps the earlier version aside, and Undo puts exactly it back (Dec 19). */
public class ModUpdateUndoTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static File mod(File mods, String folder, String version) throws IOException {
        File about = new File(mods, folder + "/About");
        assertTrue(about.mkdirs() || about.isDirectory());
        Files.write(new File(about, "About.xml").toPath(), version.getBytes(StandardCharsets.UTF_8));
        return new File(mods, folder);
    }

    private static String version(File modFolder) throws IOException {
        return new String(Files.readAllBytes(new File(modFolder, "About/About.xml").toPath()), StandardCharsets.UTF_8);
    }

    @Test public void undoPutsTheEarlierVersionBack() throws IOException {
        File inst = tmp.newFolder("inst");
        File mods = new File(inst, "Mods");
        File old = mod(mods, "2009463077", "v1");
        ModUpdateUndo.begin(inst, 1000);
        File aside = ModUpdateUndo.moveAside(inst, old);
        assertTrue(aside != null && aside.isDirectory());
        assertFalse("the game never sees two copies", old.exists());
        mod(mods, "2009463077", "v2");   // the update lands under the same name
        ModUpdateUndo.record(inst, "2009463077", Collections.singletonList("2009463077"), "Camera+");

        assertTrue(ModUpdateUndo.available(inst, 2000));
        assertEquals(Collections.singletonList("Camera+"), ModUpdateUndo.names(inst));
        assertTrue(ModUpdateUndo.undo(inst));
        assertEquals("v1", version(old));
        assertFalse("nothing left to undo", ModUpdateUndo.dir(inst).exists());
    }

    @Test public void undoRemovesANewCopyUnderAnotherName() throws IOException {
        File inst = tmp.newFolder("inst");
        File mods = new File(inst, "Mods");
        File old = mod(mods, "NicePlants", "v1");
        ModUpdateUndo.begin(inst, 1000);
        assertTrue(ModUpdateUndo.moveAside(inst, old) != null);
        File fresh = mod(mods, "NicePlants_v2", "v2");
        ModUpdateUndo.record(inst, "NicePlants", Collections.singletonList("NicePlants_v2"), "Nice Plants");

        assertTrue(ModUpdateUndo.undo(inst));
        assertEquals("v1", version(old));
        assertFalse("no duplicate packageId left behind", fresh.exists());
    }

    @Test public void failedUpdatePutsTheOldCopyBack() throws IOException {
        File inst = tmp.newFolder("inst");
        File mods = new File(inst, "Mods");
        File old = mod(mods, "Hospitality", "v1");
        ModUpdateUndo.begin(inst, 1000);
        File aside = ModUpdateUndo.moveAside(inst, old);
        assertTrue(ModUpdateUndo.putBack(aside, old));
        assertEquals("v1", version(old));
        assertFalse("a failed update offers no Undo", ModUpdateUndo.available(inst, 2000));
    }

    @Test public void oldCopiesGoAfterThreeDays() throws IOException {
        File inst = tmp.newFolder("inst");
        File mods = new File(inst, "Mods");
        File a = mod(mods, "A", "v1");
        ModUpdateUndo.begin(inst, 0);
        ModUpdateUndo.moveAside(inst, a);
        mod(mods, "A", "v2");
        ModUpdateUndo.record(inst, "A", Collections.singletonList("A"), "A");
        assertTrue(ModUpdateUndo.available(inst, ModUpdateUndo.KEEP_MS - 1));
        assertFalse(ModUpdateUndo.available(inst, ModUpdateUndo.KEEP_MS));

        // Updated again before then: Undo goes back one update (to v2), and the 3 days start again.
        ModUpdateUndo.begin(inst, 10);
        ModUpdateUndo.moveAside(inst, new File(mods, "A"));
        mod(mods, "A", "v3");
        ModUpdateUndo.record(inst, "A", Collections.singletonList("A"), "A");
        assertEquals(Collections.singletonList("A"), ModUpdateUndo.names(inst));
        assertTrue(ModUpdateUndo.available(inst, ModUpdateUndo.KEEP_MS + 5));
        ModUpdateUndo.expire(inst, 10 + ModUpdateUndo.KEEP_MS);
        assertFalse(ModUpdateUndo.dir(inst).exists());
        assertEquals("v3", version(new File(mods, "A")));
    }

    @Test public void oneModUpdatedAloneKeepsTheOthersUndo() throws IOException {
        File inst = tmp.newFolder("inst");
        File mods = new File(inst, "Mods");
        File a = mod(mods, "A", "v1");
        File b = mod(mods, "B", "v1");
        ModUpdateUndo.begin(inst, 0);
        ModUpdateUndo.moveAside(inst, a);
        mod(mods, "A", "v2");
        ModUpdateUndo.record(inst, "A", Collections.singletonList("A"), "Mod A");
        // A day later, B alone from its menu: A's Undo stays.
        long day = 24L * 60 * 60 * 1000;
        ModUpdateUndo.begin(inst, day);
        ModUpdateUndo.moveAside(inst, b);
        mod(mods, "B", "v2");
        ModUpdateUndo.record(inst, "B", Collections.singletonList("B"), "Mod B");
        assertEquals(Arrays.asList("Mod A", "Mod B"), ModUpdateUndo.names(inst));
        assertEquals("A", ModUpdateUndo.oldFolderFor(inst, "A"));

        // Undo for B alone; A stays updated and undoable.
        assertTrue(ModUpdateUndo.undo(inst, "B"));
        assertEquals("v1", version(new File(mods, "B")));
        assertEquals("v2", version(new File(mods, "A")));
        assertEquals(Collections.singletonList("Mod A"), ModUpdateUndo.names(inst));
        assertNull(ModUpdateUndo.oldFolderFor(inst, "B"));

        // A's own 3 days run from its own update, not B's.
        ModUpdateUndo.expire(inst, ModUpdateUndo.KEEP_MS);
        assertFalse(ModUpdateUndo.dir(inst).exists());
        assertEquals("v2", version(new File(mods, "A")));
    }

    @Test public void nothingToUndoWithoutABatch() throws IOException {
        File inst = tmp.newFolder("inst");
        assertFalse(ModUpdateUndo.available(inst, 0));
        assertFalse(ModUpdateUndo.undo(inst));
        assertTrue(ModUpdateUndo.names(inst).isEmpty());
        assertNull(ModUpdateUndo.putBack(null, new File(inst, "x")) ? "" : null);
    }
}
