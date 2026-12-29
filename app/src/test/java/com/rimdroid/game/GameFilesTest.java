package com.rimdroid.game;

import static org.junit.Assert.*;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;

/** The game's own files are changed whole or not at all, and a start that couldn't finish is tried again (DotnetEngine.patchGame). */
public class GameFilesTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static final CheckedFiles.Stamp STAMP = f -> f.isFile() ? f.length() + "," + f.lastModified() : null;

    private File game, dll, orig;
    private byte[] x64;

    /** A small .NET DLL marked for the other processor, as RimWorld.dll comes. */
    @Before public void files() throws Exception {
        game = tmp.getRoot();
        dll = new File(game, "Some.dll");
        orig = new File(game, "Some.dll.rdorig");
        x64 = Only32BitTest.dll(0x8664, 0x20b, 1);
        x64 = Arrays.copyOf(x64, 0x1200);   // all of its one section
        Files.write(dll.toPath(), x64);
    }

    private CheckedFiles list() { return new CheckedFiles(new File(game, CheckedFiles.NAME), "1", STAMP); }

    /** One start of the game. Was everything written down as done before it? */
    private boolean start(boolean works) {
        boolean known = list().known(dll);
        CheckedFiles checked = list();
        assertEquals(works, DotnetEngine.patchGame(game, checked, false));
        checked.save();
        return known;
    }

    private boolean changed() throws Exception { return !Arrays.equals(x64, Files.readAllBytes(dll.toPath())); }

    private void nothingLeftBehind() {
        for (String n : game.list()) assertFalse(n, n.endsWith(".rdtmp"));
    }

    @Test public void aStartIsWrittenDown() throws Exception {
        assertFalse(start(true));
        assertTrue(changed());
        assertArrayEquals(x64, Files.readAllBytes(orig.toPath()));
        assertTrue(start(true));
        nothingLeftBehind();
    }

    /** No room for the copy of the original: here a folder stands where it is written first. */
    @Test public void aStartWithoutRoomIsTriedAgain() throws Exception {
        File inTheWay = new File(game, "Some.dll.rdorig.rdtmp/x");
        assertTrue(inTheWay.mkdirs());
        assertFalse(start(false));
        assertFalse(changed());
        assertFalse(orig.exists());
        assertFalse(start(false));
        assertTrue(inTheWay.delete() && inTheWay.getParentFile().delete());
        assertFalse(start(true));
        assertTrue(changed());
        assertTrue(start(true));
    }

    @Test public void halfAFileComesFromItsOriginal() throws Exception {
        start(true);
        byte[] good = Files.readAllBytes(dll.toPath());
        Files.write(dll.toPath(), Arrays.copyOf(good, 700));
        assertFalse(start(true));
        assertArrayEquals(good, Files.readAllBytes(dll.toPath()));
        nothingLeftBehind();
    }

    @Test public void halfAnOriginalIsMadeAgain() throws Exception {
        Files.write(orig.toPath(), Arrays.copyOf(x64, 700));
        start(true);
        assertArrayEquals(x64, Files.readAllBytes(orig.toPath()));
        assertTrue(changed());
    }

    @Test public void halfAFileWithoutAnOriginalIsLeftAlone() throws Exception {
        byte[] half = Arrays.copyOf(x64, 700);
        Files.write(dll.toPath(), half);
        assertTrue(DotnetPatcher.mend(game));
        assertArrayEquals(half, Files.readAllBytes(dll.toPath()));
    }

    @Test public void whatIsWhole() throws Exception {
        assertTrue(DotnetPatcher.whole(dll));
        Files.write(dll.toPath(), Arrays.copyOf(x64, x64.length - 1));
        assertFalse(DotnetPatcher.whole(dll));
        Files.write(dll.toPath(), new byte[2000]);
        assertFalse(DotnetPatcher.whole(dll));
        assertFalse(DotnetPatcher.whole(new File(game, "Nothing.dll")));
    }
}
