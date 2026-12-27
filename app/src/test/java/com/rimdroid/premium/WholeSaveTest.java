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
import java.util.Arrays;

public class WholeSaveTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    private static final String SAVE = "\ufeff<?xml version=\"1.0\" encoding=\"utf-8\"?>\r\n<savegame>\r\n\t<meta>é</meta>\r\n"
            + String.join("", java.util.Collections.nCopies(200, "\t<li>something</li>\r\n")) + "</savegame>";

    private File file(byte[] b) throws Exception {
        File f = tmp.newFile();
        Files.write(f.toPath(), b);
        return f;
    }

    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    @Test public void aFinishedSaveIsWhole() throws Exception {
        assertTrue(WholeSave.is(file(bytes(SAVE))));
        assertTrue("without the mark at the start", WholeSave.is(file(bytes(SAVE.substring(1)))));
        assertTrue("an empty line at the end", WholeSave.is(file(bytes(SAVE + "\r\n"))));
        assertTrue("very short", WholeSave.is(file(bytes("<savegame></savegame>"))));
    }

    @Test public void cutOffAnywhereItIsNot() throws Exception {
        byte[] all = bytes(SAVE);
        for (int n = 0; n < all.length; n++) assertFalse("after " + n + " bytes", WholeSave.is(file(Arrays.copyOf(all, n))));
    }

    @Test public void zerosAreNoSave() throws Exception {
        assertFalse(WholeSave.is(file(new byte[5000])));
        assertFalse("the end never reached the disk", WholeSave.is(file(Arrays.copyOf(bytes(SAVE), 9000))));
    }

    @Test public void packedByAModItIsLeftAlone() throws Exception {
        assertTrue(WholeSave.is(file(new byte[]{0x1f, (byte) 0x8b, 8, 0, 1, 2, 3})));
    }

    @Test public void theCopyBeforeOtherModsTakesTheNewestWholeOne() throws Exception {
        File saves = tmp.newFolder("Saves"), whole = new File(saves, "A.rws"), half = new File(saves, "B.rws");
        Files.write(whole.toPath(), bytes(SAVE));
        Files.write(half.toPath(), Arrays.copyOf(bytes(SAVE), 900));
        assertTrue(whole.setLastModified(1_766_000_000_000L) && half.setLastModified(1_766_000_100_000L));
        assertEquals(whole, SaveBeforeMods.newest(saves));
        assertTrue("it stays where it is", half.isFile());
    }

    @Test public void closedWhileASaveWasReplacedItComesBack() throws Exception {
        File saves = tmp.newFolder("Saves");
        byte[] all = bytes(SAVE), old = bytes("<savegame>old</savegame>");
        put(saves, "Cut.rws.new", all); put(saves, "Cut.rws.old", old);
        put(saves, "Dead.rws.new", Arrays.copyOf(all, 900)); put(saves, "Dead.rws.old", old);
        put(saves, "Deleted.rws.old", old);
        put(saves, "Here.rws", old); put(saves, "Here.rws.new", all); put(saves, "Here.rws.old", all);
        put(saves, "Half.rws.new", all);
        WholeSave.putBack(saves);
        assertEquals("the newer one", all.length, new File(saves, "Cut.rws").length());
        assertEquals("the older one, the newer isn't whole", old.length, new File(saves, "Dead.rws").length());
        assertFalse(new File(saves, "Deleted.rws").exists());
        assertEquals("one that is there stays", old.length, new File(saves, "Here.rws").length());
        assertFalse("a first save that was never moved", new File(saves, "Half.rws").exists());
        WholeSave.putBack(new File(saves, "none"));
    }

    private static void put(File dir, String name, byte[] b) throws Exception { Files.write(new File(dir, name).toPath(), b); }
}
