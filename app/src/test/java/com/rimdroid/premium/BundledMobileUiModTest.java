package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** A new version of the Mobile UI goes into the game folder, and what is left when that breaks off. */
public class BundledMobileUiModTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static void put(File f, String text) throws IOException {
        File parent = f.getParentFile();
        assertTrue(parent.isDirectory() || parent.mkdirs());
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String text(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static void copy(File mod, String version) throws IOException {
        put(new File(mod, "About/About.xml"), version);
        put(new File(mod, "Assemblies/RimWorldMobileUI.dll"), version);
    }

    @Test
    public void aCopyThatBrokeOffIsNeverTakenForAWholeOne() throws Exception {
        File mod = new File(folder.getRoot(), "Mods/RimWorldMobileUI");
        File stamp = new File(mod, ".rimdroid-bundle"), dll = new File(mod, "Assemblies/RimWorldMobileUI.dll");
        BundledMobileUiMod.replace(mod, "mod-0.4.14@a", () -> copy(mod, "0.4.14"));
        assertEquals("mod-0.4.14@a", text(stamp));

        try {
            BundledMobileUiMod.replace(mod, "mod-0.4.15@b", () -> {
                put(new File(mod, "About/About.xml"), "0.4.15");
                throw new IOException("No space left on device");
            });
            fail();
        } catch (IOException expected) {}
        assertFalse(dll.exists());
        // Neither version: whichever is wanted next, it is copied. And still ours, not the player's own.
        assertEquals("copying", text(stamp));
        assertTrue(BundledMobileUiMod.isBundledCopy(mod));

        BundledMobileUiMod.replace(mod, "mod-0.4.14@a", () -> copy(mod, "0.4.14"));
        assertEquals("mod-0.4.14@a", text(stamp));
        assertEquals("0.4.14", text(dll));
    }

    @Test
    public void aFirstCopyThatBrokeOffIsStillOurs() throws Exception {
        File mod = new File(folder.getRoot(), "Mods/RimWorldMobileUI");
        try {
            BundledMobileUiMod.replace(mod, "mod-0.4.14@a", () -> {
                put(new File(mod, "About/About.xml"), "0.4.14");
                throw new IOException("No space left on device");
            });
            fail();
        } catch (IOException expected) {}
        assertTrue(BundledMobileUiMod.isBundledCopy(mod));
    }

    @Test
    public void filesTheNewVersionDroppedGo() throws Exception {
        File mod = new File(folder.getRoot(), "Mods/RimWorldMobileUI");
        BundledMobileUiMod.replace(mod, "mod-0.4.14@a", () -> put(new File(mod, "Defs/Old.xml"), "old"));
        BundledMobileUiMod.replace(mod, "mod-0.4.15@b", () -> copy(mod, "0.4.15"));
        assertFalse(new File(mod, "Defs/Old.xml").exists());
    }

    @Test
    public void aStartWithoutTheNewCopyIsNoTry() throws Exception {
        File tries = new File(folder.getRoot(), "tries.txt");
        MobileUiUpdate.takeBack(tries);
        assertFalse(tries.exists());
        put(tries, "2");
        MobileUiUpdate.takeBack(tries);
        assertEquals("1", text(tries));
        put(tries, "0");
        MobileUiUpdate.takeBack(tries);
        assertEquals("0", text(tries));
    }
}
