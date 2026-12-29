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

    private final String name = "RimWorldMobileUI";

    private File mod() { return new File(folder.getRoot(), "Mods/" + name); }

    private void put(String version) throws Exception {
        BundledMobileUiMod.replace(folder.getRoot(), name, "mod-" + version, into -> copy(into, version));
    }

    private void breaksOff(String version) throws Exception {
        try {
            BundledMobileUiMod.replace(folder.getRoot(), name, "mod-" + version, into -> {
                put(new File(into, "About/About.xml"), version);
                throw new IOException("No space left on device");
            });
            fail();
        } catch (IOException expected) {
            assertEquals("No space left on device", expected.getMessage());
        }
    }

    @Test
    public void aCopyThatBreaksOffLeavesTheOldVersionWhole() throws Exception {
        put("0.4.14");
        breaksOff("0.4.15");
        assertEquals("mod-0.4.14", text(new File(mod(), ".rimdroid-bundle")));
        assertEquals("0.4.14", text(new File(mod(), "About/About.xml")));
        assertEquals("0.4.14", text(new File(mod(), "Assemblies/RimWorldMobileUI.dll")));
        assertFalse("the piece takes no room", new File(folder.getRoot(), ".rd_bundle_new").exists());

        put("0.4.15");
        assertEquals("mod-0.4.15", text(new File(mod(), ".rimdroid-bundle")));
        assertEquals("0.4.15", text(new File(mod(), "Assemblies/RimWorldMobileUI.dll")));
        assertFalse(new File(folder.getRoot(), ".rd_bundle_old").exists());
    }

    @Test
    public void aFirstCopyThatBreaksOffLeavesNothingInMods() throws Exception {
        breaksOff("0.4.14");
        assertFalse(mod().exists());
    }

    @Test
    public void filesTheNewVersionDroppedGo() throws Exception {
        put("0.4.14");
        put(new File(mod(), "Defs/Old.xml"), "old");
        put("0.4.15");
        assertFalse(new File(mod(), "Defs/Old.xml").exists());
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

    /** RV-0THNY5: the sound didn't start, nine times. The log's head has the version too, and the folder's name. */
    @Test
    public void aStartThatEndedBeforeTheGameIsNoTry() throws Exception {
        File tries = new File(folder.getRoot(), "tries.txt"), log = new File(folder.getRoot(), "Player.log");
        String head = "=== Waylith log ===\nVersion:   1.7.5028.893\nLog file:  /RimWorld by Ludeon Studios/Logs/Player.log\n";
        put(log, head + "2026-12-28 19:46:20.342  INFO [Verse] RimWorld 1.7.5028 rev893\n");
        assertTrue("none counted yet", MobileUiUpdate.gameRan(tries, log));
        put(tries, "1");
        tries.setLastModified(1_000_000L);
        log.setLastModified(1_005_000L);
        assertTrue(MobileUiUpdate.gameRan(tries, log));
        log.setLastModified(900_000L);
        assertFalse("the log of a game before", MobileUiUpdate.gameRan(tries, log));
        put(log, head + "2026-12-28 19:46:17.342 ERROR miniaudio failed to initialize (-2)\nLog closed.\n");
        log.setLastModified(1_005_000L);
        assertFalse(MobileUiUpdate.gameRan(tries, log));
        assertTrue(log.delete());
        assertTrue("no log at all says nothing", MobileUiUpdate.gameRan(tries, log));
    }
}
