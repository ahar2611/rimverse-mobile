package com.rimdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** A mod update replaces the installed copy only once the new one is whole (Dec 14 ghost mods). */
public class ModImporterTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static void zip(File out, String... pathsThenTexts) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out))) {
            for (int i = 0; i < pathsThenTexts.length; i += 2) {
                z.putNextEntry(new ZipEntry(pathsThenTexts[i]));
                z.write(pathsThenTexts[i + 1].getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
    }

    private static String read(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test public void updateReplacesTheOldCopy() throws IOException {
        File mods = tmp.newFolder("inst", "Mods");
        File v1 = tmp.newFile("v1.zip"), v2 = tmp.newFile("v2.zip");
        zip(v1, "NicePlants/About/About.xml", "<ModMetaData>v1</ModMetaData>", "NicePlants/Old.txt", "old");
        zip(v2, "NicePlants/About/About.xml", "<ModMetaData>v2</ModMetaData>");
        assertTrue(ModImporter.importZip(v1, mods, "x").errors.isEmpty());
        ModImporter.Result r = ModImporter.importZip(v2, mods, "x");
        assertTrue(r.errors.toString(), r.errors.isEmpty());
        assertEquals("<ModMetaData>v2</ModMetaData>", read(new File(mods, "NicePlants/About/About.xml")));
        assertFalse("files of the old version go", new File(mods, "NicePlants/Old.txt").exists());
        assertFalse("no staging left behind", new File(mods.getParentFile(), ".rd_import").exists());
    }

    @Test public void aFailedUpdateKeepsTheInstalledMod() throws IOException {
        File mods = tmp.newFolder("inst", "Mods");
        File v1 = tmp.newFile("v1.zip"), bad = tmp.newFile("bad.zip");
        zip(v1, "NicePlants/About/About.xml", "<ModMetaData>v1</ModMetaData>");
        // "Textures" is a file and then a folder: writing Textures/a.png fails halfway through.
        zip(bad, "NicePlants/About/About.xml", "<ModMetaData>v2</ModMetaData>",
                "NicePlants/Textures", "x", "NicePlants/Textures/a.png", "png");
        assertTrue(ModImporter.importZip(v1, mods, "x").errors.isEmpty());
        ModImporter.Result r = ModImporter.importZip(bad, mods, "x");
        assertFalse("the failure is reported", r.errors.isEmpty());
        assertEquals("<ModMetaData>v1</ModMetaData>", read(new File(mods, "NicePlants/About/About.xml")));
        File[] inMods = mods.listFiles();
        assertEquals("nothing half-copied inside Mods", 1, inMods == null ? 0 : inMods.length);
    }

    /** Windows PowerShell writes folder entries as "dir\\": they are folders, not empty files (Dec 20). */
    @Test public void backslashFolderEntriesAreFolders() throws IOException {
        File mods = tmp.newFolder("inst", "Mods");
        File z = tmp.newFile("ps.zip");
        zip(z, "Filth\\About\\", "", "Filth\\About\\About.xml", "<ModMetaData/>",
                "Filth\\.git\\logs\\refs\\remotes\\", "",
                "Filth\\.git\\logs\\refs\\remotes\\origin\\HEAD", "ref");
        ModImporter.Result r = ModImporter.importZip(z, mods, "x");
        assertTrue(r.errors.toString(), r.errors.isEmpty());
        assertTrue(new File(mods, "Filth/.git/logs/refs/remotes").isDirectory());
        assertEquals("ref", read(new File(mods, "Filth/.git/logs/refs/remotes/origin/HEAD")));
        assertTrue("a new mod is not an update", r.updated.isEmpty());
        assertEquals("[Filth]", ModImporter.importZip(z, mods, "x").updated.toString());
    }
}
