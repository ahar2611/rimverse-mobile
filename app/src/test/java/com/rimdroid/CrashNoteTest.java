package com.rimdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class CrashNoteTest {
    @Rule public final TemporaryFolder dir = new TemporaryFolder();
    private File user, log;

    private static final String NOTE = "\uFEFFRimWorld by Ludeon Studios Crash Report\r\nVersion: 1.7.5028.893\r\n\r\n== Exception ==\r\nSystem.InvalidOperationException: too many\r\n   at Some.Mod.Tick()\r\n\r\n== System ==\r\nMachine Name: localhost\r\n";

    @Before public void game() throws Exception {
        user = dir.newFolder("user");
        log = write("Logs/Player.log", "the end", 1_000_000_000L);
    }

    private File write(String name, String text, long time) throws Exception {
        File f = new File(user, name);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
        f.setLastModified(time);
        return f;
    }

    @Test public void theErrorWithoutTheRest() throws Exception {
        write("Crashes/crash-20270101-055012.txt", NOTE, 1_000_003_000L);
        assertEquals("RimWorld by Ludeon Studios Crash Report\r\nVersion: 1.7.5028.893\r\n\r\n== Exception ==\r\nSystem.InvalidOperationException: too many\r\n   at Some.Mod.Tick()", CrashNote.error(user, log));
    }

    @Test public void theNewestCounts() throws Exception {
        write("Crashes/crash-20270101-055012.txt", NOTE, 1_000_003_000L);
        write("Crashes/crash-20261230-120000.txt", "old", 900_000_000L);
        write("Crashes/notes.txt", "something else", 1_000_009_000L);
        assertEquals("crash-20270101-055012.txt", CrashNote.newest(user).getName());
    }

    @Test public void anEarlierGamesErrorStaysOut() throws Exception {
        write("Crashes/crash-20261230-120000.txt", NOTE, 900_000_000L);
        assertEquals("", CrashNote.error(user, log));
    }

    @Test public void theGameJustBeforeKeepsItsError() throws Exception {
        write("Crashes/crash-20270101-055012.txt", NOTE, 999_940_000L);
        write("Logs/Player-prev.log", "ended with the error", 999_940_000L);
        assertEquals("", CrashNote.error(user, log));
        write("Logs/Player-prev.log", "an older game", 999_900_000L);
        assertTrue(CrashNote.error(user, log).contains("too many"));
    }

    @Test public void noneAtAll() {
        assertNull(CrashNote.newest(user));
        assertEquals("", CrashNote.error(user, log));
    }

    @Test public void aNoteOfAnotherShapeIsCut() throws Exception {
        write("Crashes/crash-1.txt", "x".repeat(100_000), 1_000_000_000L);
        assertEquals(32 * 1024, CrashNote.error(user, log).length());
    }
}
