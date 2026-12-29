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

    private File folder(String name, String... pathsThenTexts) throws IOException {
        File dir = new File(tmp.getRoot(), "inst/.rd_workshop/" + name);
        for (int i = 0; i < pathsThenTexts.length; i += 2) {
            File f = new File(dir, pathsThenTexts[i]);
            f.getParentFile().mkdirs();
            Files.write(f.toPath(), pathsThenTexts[i + 1].getBytes(StandardCharsets.UTF_8));
        }
        return dir;
    }

    /** The launcher's own downloads arrive as folders: moved into Mods, no zip in between. */
    @Test public void aFolderIsMovedIntoMods() throws IOException {
        File mods = tmp.newFolder("inst", "Mods");
        File one = folder("111111-1", "About/About.xml", "<ModMetaData>v1</ModMetaData>", "Old.txt", "old");
        ModImporter.Result r = ModImporter.importFolder(one, mods, "111111", "rimdroid workshop=111111 manifest=1");
        assertEquals(r.errors.toString(), java.util.Collections.singletonList("111111"), r.imported);
        assertTrue(r.updated.isEmpty());
        assertFalse("moved, not copied", one.exists());
        assertEquals(1, com.rimdroid.mods.ModUpdates.installedVersion(new File(mods, "111111")));

        File two = folder("111111-2", "About/About.xml", "<ModMetaData>v2</ModMetaData>");
        r = ModImporter.importFolder(two, mods, "111111", "rimdroid workshop=111111 manifest=2");
        assertEquals(java.util.Collections.singletonList("111111"), r.updated);
        assertEquals("<ModMetaData>v2</ModMetaData>", read(new File(mods, "111111/About/About.xml")));
        assertFalse("files of the old version go", new File(mods, "111111/Old.txt").exists());
        assertEquals(2, com.rimdroid.mods.ModUpdates.installedVersion(new File(mods, "111111")));
        assertFalse("no staging left behind", new File(mods.getParentFile(), ".rd_import").exists());
    }

    /** A mod may keep a second About.xml inside itself (an older version's): still one mod. */
    @Test public void aFolderWithAModInsideStaysOneMod() throws IOException {
        File mods = tmp.newFolder("inst", "Mods");
        File one = folder("222222-1", "About/About.xml", "<ModMetaData/>", "Old/About/About.xml", "<ModMetaData/>");
        ModImporter.importFolder(one, mods, "222222", null);
        assertEquals(1, mods.list().length);
        assertTrue(new File(mods, "222222/Old/About/About.xml").exists());
    }

    @Test public void aFolderAroundTheModIsLeftAway() throws IOException {
        File mods = tmp.newFolder("inst", "Mods");
        File one = folder("333333-1", "Nice Plants/about/ABOUT.XML", "<ModMetaData/>", "readme.txt", "x");
        assertEquals(java.util.Collections.singletonList("Nice Plants"), ModImporter.importFolder(one, mods, "333333", null).imported);
        File none = folder("444444-1", "readme.txt", "x");
        assertFalse(ModImporter.importFolder(none, mods, "444444", null).ok());
    }

    private static String about(String id) { return "<ModMetaData><packageId>" + id + "</packageId></ModMetaData>"; }

    /** A zip added as an expansion: only Ludeon's own goes into Data (64 mods landed there, Dec 28). */
    @Test public void aModAddedAsAnExpansionGoesIntoMods() throws IOException {
        File game = tmp.newFolder("inst"), inner = tmp.newFile("inner.zip"), pack = tmp.newFile("pack.zip");
        zip(inner, "Deep/About/About.xml", about("some.deep"));
        zip(pack, "All/Royalty/About/About.xml", about("Ludeon.RimWorld.Royalty"), "All/Core/About/About.xml", about("some.mod"));
        try (java.nio.file.FileSystem fs = java.nio.file.FileSystems.newFileSystem(java.net.URI.create("jar:" + pack.toURI()), new java.util.HashMap<>())) {
            Files.copy(inner.toPath(), fs.getPath("/Deep.zip"));
        }
        ModImporter.Result r = ModImporter.importExpansions(pack, game, "pack");
        assertTrue(r.errors.toString(), r.errors.isEmpty());
        assertEquals("[Royalty, Core, Deep]", r.imported.toString());
        assertEquals("[Core, Deep]", r.toMods.toString());
        assertTrue(new File(game, "Data/Royalty/About/About.xml").isFile());
        assertTrue(new File(game, "Mods/Deep/About/About.xml").isFile());
        assertFalse("a mod called Core never takes the game's place", new File(game, "Data/Core").exists());
        assertFalse(new File(game, ".rd_import").exists());
        // Again: the mod's one copy is replaced, under whatever name it lies there.
        assertTrue(new File(game, "Mods/Core").renameTo(new File(game, "Mods/My core")));
        r = ModImporter.importExpansions(pack, game, "pack");
        assertEquals("[Royalty, My core, Deep]", r.updated.toString());
        assertEquals("[My core, Deep]", r.toMods.toString());
    }
}
