package com.rimdroid.game;

import static org.junit.Assert.*;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;

public class CheckedFilesTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    /** As CheckedFiles.DISK, which needs a phone. */
    private static final CheckedFiles.Stamp STAMP = f -> {
        try { return Files.getAttribute(f.toPath(), "unix:size") + "," + Files.getAttribute(f.toPath(), "unix:ino") + "," + Files.getAttribute(f.toPath(), "unix:ctime"); }
        catch (java.io.IOException e) { return null; }
    };

    private File list, dll;

    @Before public void files() throws Exception {
        list = new File(tmp.getRoot(), CheckedFiles.NAME);
        dll = file("Mods/A/Assemblies/A.dll", "one");
    }

    private File file(String path, String text) throws Exception {
        File f = new File(tmp.getRoot(), path);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), text.getBytes());
        return f;
    }

    private CheckedFiles open(String key) { return new CheckedFiles(list, key, STAMP); }

    private void check(String key) {
        CheckedFiles c = open(key);
        c.done(dll);
        c.save();
    }

    @Test public void knownOnlyAfterACheck() {
        assertFalse(open("k").known(dll));
        check("k");
        assertTrue(open("k").known(dll));
    }

    @Test public void anotherBuildOfTheAppChecksAgain() {
        check("k");
        assertFalse(open("k2").known(dll));
    }

    @Test public void noKeyTrustsAndWritesNothing() {
        check(null);
        assertFalse(list.exists());
        assertFalse(open(null).known(dll));
    }

    /** Same name, same length, same date: the way an unzipped update can look. */
    @Test public void aReplacedFileIsNeverKnown() throws Exception {
        FileTime date = Files.getLastModifiedTime(dll.toPath());
        check("k");
        Thread.sleep(20);
        Files.write(dll.toPath(), "two".getBytes());
        Files.setLastModifiedTime(dll.toPath(), date);
        assertFalse(open("k").known(dll));
    }

    @Test public void filesThatAreGoneAreForgotten() throws Exception {
        File other = file("Mods/B/Assemblies/B.dll", "b");
        CheckedFiles c = open("k");
        c.done(dll);
        c.done(other);
        c.save();
        assertTrue(other.delete());
        c = open("k");
        assertTrue(c.known(dll));
        assertFalse(c.known(other));
        c.save();
        assertFalse(new String(Files.readAllBytes(list.toPath())).contains("B.dll"));
    }

    @Test public void aBrokenListTrustsNothing() throws Exception {
        Files.write(list.toPath(), "k\nnonsense\n\t\n".getBytes());
        assertFalse(open("k").known(dll));
    }

    @Test public void everyDllIsFoundButNotInPictureFolders() throws Exception {
        file("Mods/A/1.7/Mods/CE/Assemblies/b.DLL", "x");
        file("Mods/A/Patches/Other/Assemblies/c.dll", "x");
        file("Mods/A/Textures/Things/d.dll", "x");
        file("Mods/A/About/About.xml", "x");
        file("Mods/A/dll/readme", "x");
        List<File> found = new ArrayList<>();
        DotnetEngine.assemblies(new File(tmp.getRoot(), "Mods"), found);
        List<String> names = new ArrayList<>();
        for (File f : found) names.add(f.getName());
        java.util.Collections.sort(names);
        assertEquals(java.util.Arrays.asList("A.dll", "b.DLL", "c.dll"), names);
    }
}
