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

    private static final String BEFORE = "--------- beginning of main\n"
            + "         999000.100  1700  1801 E DOTNET  : Fatal error.\n         999000.100  1700  1801 E DOTNET  : System.OldException\n         999000.101  1700  1801 F DOTNET  : Aborting process.\n";
    private static final String CRASH = BEFORE
            + "        1000020.717 19996 23308 E DOTNET  : Fatal error.\n"
            + "        1000020.717 19996 23308 E DOTNET  : System.AccessViolationException: Attempted to read or write protected memory.\n"
            + "        1000020.717 19996 23308 E DOTNET  :    at RimWorld.Planet.WorldGenStep_Rivers.GetCoastalWaterTiles(RimWorld.Planet.PlanetLayer)\n"
            + "        1000020.718 19996 23308 E DOTNET  :    at RimWorld.Planet.WorldGenStep_Rivers.GenerateRivers(RimWorld.Planet.PlanetLayer)\n"
            + "        1000020.722 19996 23308 F DOTNET  : Aborting process.\n";

    @Test public void whyNetEndedTheLastGame() {
        String words = CrashNote.lastWords(CRASH, log);   // 20 s after the log's last line
        assertEquals("Fatal error.\nSystem.AccessViolationException: Attempted to read or write protected memory.\n"
                + "   at RimWorld.Planet.WorldGenStep_Rivers.GetCoastalWaterTiles(RimWorld.Planet.PlanetLayer)\n"
                + "   at RimWorld.Planet.WorldGenStep_Rivers.GenerateRivers(RimWorld.Planet.PlanetLayer)", words);
        assertEquals("System.AccessViolationException: Attempted to read or write protected memory."
                + " at RimWorld.Planet.WorldGenStep_Rivers.GetCoastalWaterTiles(RimWorld.Planet.PlanetLayer)", CrashNote.brief(words));
    }

    @Test public void aLaterGameDidNotEndThatWay() {
        assertEquals("", CrashNote.lastWords(BEFORE, log));
        log.setLastModified(1_000_060_000L);   // started again at once
        assertEquals("", CrashNote.lastWords(CRASH, log));
    }

    @Test public void netSaidNothing() {
        assertEquals("", CrashNote.lastWords("--------- beginning of main\n", log));
        assertEquals("", CrashNote.lastWords("", log));
        assertEquals("", CrashNote.brief(""));
    }

    @Test public void endlessWordsKeepTheirTop() {
        StringBuilder s = new StringBuilder("1000020.717 1 2 E DOTNET  : Stack overflow.\n");
        for (int i = 0; i < 50_000; i++) s.append("1000020.717 1 2 E DOTNET  :    at Some.Mod.Again()\n");
        String words = CrashNote.lastWords(s.toString(), log);
        assertTrue(words.startsWith("Stack overflow.\n") && words.length() < 33 * 1024);
    }
}
