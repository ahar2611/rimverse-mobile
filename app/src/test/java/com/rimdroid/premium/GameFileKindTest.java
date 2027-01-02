package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.rimdroid.Versions;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Made-up files, as players pick them. */
public class GameFileKindTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    private static String about(String id) { return "<?xml version=\"1.0\"?>\n<ModMetaData>\n  <packageId>" + id + "</packageId>\n</ModMetaData>"; }

    /** name, text, name, text... */
    private static byte[] zip(String... files) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(b)) {
            for (int i = 0; i < files.length; i += 2) {
                z.putNextEntry(new ZipEntry(files[i]));
                z.write(bytes(files[i + 1]));
                z.closeEntry();
            }
        }
        return b.toByteArray();
    }

    private static byte[] installer(String... files) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(bytes("#!/bin/sh\n# This script was generated using Makeself 2.2.0\n"));
        b.write(new byte[6000]);
        b.write(zip(files));
        return b.toByteArray();
    }

    private File file(byte[] content) throws IOException {
        File f = tmp.newFile();
        Files.write(f.toPath(), content);
        return f;
    }

    private void is(GameFileKind kind, byte[] content) throws IOException { assertEquals(kind, GameFileKind.look(file(content))); }

    @Test public void theGame() throws IOException {
        is(GameFileKind.GAME, zip("RimWorld/RimWorld.runtimeconfig.json", "{}", "RimWorld/Data/Core/About/About.xml", about("Ludeon.RimWorld"),
                "RimWorld/Data/Royalty/About/About.xml", about("Ludeon.RimWorld.Royalty"), "RimWorld/Mods/Some/About/About.xml", about("a.b")));
        is(GameFileKind.GAME, zip("RimWorldLinux", "x"));
        is(GameFileKind.GAME, installer("data/noarch/game/RimWorld.runtimeconfig.json", "{}"));
        is(GameFileKind.GAME, zip("a/rimworld_1_7.sh", new String(installer("data/noarch/game/RimWorld.runtimeconfig.json", "{}"), StandardCharsets.ISO_8859_1)));
        // 1.7's folder from a Windows PC has the same program in it, whatever else lies beside it.
        is(GameFileKind.GAME, zip("RimWorld/RimWorldWin64.exe", "MZ", "RimWorld/RimWorld.runtimeconfig.json", "{}"));
        // Packed by an older Windows PowerShell.
        is(GameFileKind.GAME, zip("RimWorld\\RimWorld.runtimeconfig.json", "{}"));
    }

    @Test public void otherSystems() throws IOException {
        is(GameFileKind.WINDOWS, bytes("MZ\u0090 This program cannot be run in DOS mode"));
        is(GameFileKind.WINDOWS, bytes("idska32\u001a and more"));
        is(GameFileKind.WINDOWS, zip("setup_rimworld_1.7.5041_(64bit).exe", "MZ"));
        is(GameFileKind.WINDOWS, zip("gog/setup_rimworld_1.7.5041-1.bin", "idska32"));
        is(GameFileKind.WINDOWS, zip("RimWorld/RimWorldWin64.exe", "MZ", "RimWorld/Data/Core/About/About.xml", about("Ludeon.RimWorld")));
        is(GameFileKind.WINDOWS, zip("RimWorldWin64_Data/level0", "x"));
        is(GameFileKind.MAC, bytes("xar! package"));
        is(GameFileKind.MAC, zip("RimWorldMac.app/Contents/MacOS/RimWorld", "x", "RimWorldMac.app/Data/Core/About/About.xml", about("Ludeon.RimWorld")));
        is(GameFileKind.MAC, zip("rimworld_1_7.pkg", "xar!"));
        byte[] dmg = new byte[4096];
        Arrays.fill(dmg, (byte) 7);
        System.arraycopy(bytes("koly"), 0, dmg, dmg.length - 512, 4);
        is(GameFileKind.MAC, dmg);
    }

    @Test public void partsAndMods() throws IOException {
        is(GameFileKind.EXPANSION, zip("Royalty/About/About.xml", about("Ludeon.RimWorld.Royalty"), "Royalty/Defs/a.xml", "x"));
        is(GameFileKind.EXPANSION, zip("Data/Biotech/About/About.xml", about("ludeon.rimworld.biotech"), "Data/Ideology/About/About.xml", about("Ludeon.RimWorld.Ideology")));
        is(GameFileKind.EXPANSION, installer("data/noarch/game/Data/Odyssey/About/About.xml", about("Ludeon.RimWorld.Odyssey")));
        is(GameFileKind.MOD, zip("2009463077/About/About.xml", about("brrainz.harmony"), "2009463077/Tools/x.exe", "MZ"));
        is(GameFileKind.MOD, zip("About/About.xml", "<ModMetaData><name>an old one</name></ModMetaData>"));
        is(GameFileKind.PARTS, zip("Data/Core/About/About.xml", about("Ludeon.RimWorld"), "Data/Royalty/About/About.xml", about("Ludeon.RimWorld.Royalty")));
        is(GameFileKind.OTHER, installer("data/noarch/game/witcher", "x"));
    }

    @Test public void notAZipOfTheGame() throws IOException {
        is(GameFileKind.PACKED, bytes("Rar!\u001a\u0007"));
        is(GameFileKind.PACKED, new byte[] {0x37, 0x7A, (byte) 0xBC, (byte) 0xAF, 0x27, 0x1C});
        is(GameFileKind.PACKED, new byte[] {0x1F, (byte) 0x8B, 8, 0});
        byte[] tar = new byte[1024];
        System.arraycopy(bytes("RimWorld/"), 0, tar, 0, 9);
        System.arraycopy(bytes("ustar"), 0, tar, 257, 5);
        is(GameFileKind.PACKED, tar);
        is(GameFileKind.INSIDE, zip("rimworld-1.7-linux.zip", "PK", "read me.txt", "hi"));
        is(GameFileKind.PAGE, bytes("\n<!DOCTYPE html><html><head><title>Download</title>"));
        is(GameFileKind.SAVE, bytes("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<savegame>\n<meta>"));
        is(GameFileKind.SAVE, zip("Saves/A colony.rws", "x"));
        is(GameFileKind.APP, zip("AndroidManifest.xml", "x", "classes.dex", "x"));
        is(GameFileKind.OTHER, zip("holiday/1.jpg", "x"));
        is(GameFileKind.OTHER, bytes("just a text"));
    }

    @Test public void broken() throws IOException {
        is(GameFileKind.DAMAGED, new byte[0]);
        is(GameFileKind.DAMAGED, new byte[5000]);
        byte[] whole = zip("RimWorld/RimWorld.runtimeconfig.json", "{}", "RimWorld/big", "x".repeat(4000));
        is(GameFileKind.DAMAGED, Arrays.copyOf(whole, whole.length / 2));
    }

    /** Unpacked from a damaged zip and packed again: files of the game are there, but empty. */
    @Test public void packedAgainFromADamagedZip() throws IOException {
        String[] game = {"RimWorld/RimWorld.runtimeconfig.json", "{}", "RimWorld/RimWorld.dll", "MZ", "RimWorld/Assembly-CSharp.dll", "MZ",
                "RimWorld/Data/Core/About/About.xml", about("Ludeon.RimWorld"), "RimWorld/Data/Royalty/About/About.xml", about("Ludeon.RimWorld.Royalty"),
                "RimWorld/Data/Core/Languages/nothing.txt", "", "RimWorld/Mods/Some/About/About.xml", ""};
        is(GameFileKind.GAME, zip(game));
        for (int i = 3; i < 10; i += 2) {
            String[] bad = game.clone();
            bad[i] = "";
            is(GameFileKind.DAMAGED, zip(bad));
        }
        is(GameFileKind.DAMAGED, zip("RimWorld.dll", "", "RimWorld.runtimeconfig.json", "{}"));   // also before the file that says it's the game
    }

    @Test public void withAPassword() throws IOException {
        byte[] z = zip("RimWorld/RimWorld.runtimeconfig.json", "{}");
        // The mark for "encrypted" in the file's own header and in the list at the end.
        z[6] |= 1;
        for (int i = 0; i < z.length - 4; i++) if (z[i] == 'P' && z[i + 1] == 'K' && z[i + 2] == 1 && z[i + 3] == 2) z[i + 8] |= 1;
        is(GameFileKind.PASSWORD, z);
    }

    @Test public void theFirstBytesAreEnoughForSome() throws IOException {
        byte[] rar = Arrays.copyOf(bytes("Rar!\u001a\u0007"), 65536);
        assertEquals(GameFileKind.PACKED, GameFileKind.early(rar, 65536));
        assertEquals(GameFileKind.PAGE, GameFileKind.early(bytes("<html>"), 6));
        byte[] game = zip("RimWorld/RimWorld.runtimeconfig.json", "{}");
        assertNull(GameFileKind.early(game, game.length));
        assertNull(GameFileKind.early(bytes("MZ and a zip behind it"), 22));
        // What an earlier, longer piece left behind in the buffer doesn't count.
        assertNull(GameFileKind.early(bytes("PKar!"), 1));
    }

    @Test public void everyWordComesBack() {
        for (GameFileKind k : GameFileKind.values()) assertEquals(k, GameFileKind.of(k.word));
        assertEquals(GameFileKind.OTHER, GameFileKind.of("something new"));
    }

    @Test public void anOldGameOfAnySystem() throws IOException {
        assertEquals("1.6.4633", Versions.inZip(file(zip("RimWorldWin64.exe", "MZ", "Data/Core/About/About.xml", "x", "Version.txt", "1.6.4633 rev1261"))));
        assertEquals("1.6.4633", Versions.inZip(file(zip("RimWorldMac.app/Data/Core/About/About.xml", "x", "RimWorldMac.app/Version.txt", "1.6.4633 rev1261"))));
        assertEquals("1.7.5041", Versions.inZip(file(zip("g\\Data\\Core\\About\\About.xml", "x", "g\\RimWorld.runtimeconfig.json", "{}", "g\\Version.txt", "1.7.5041 rev1065"))));
        // The program's own folder counts, not a second copy of the content somewhere else.
        assertEquals("1.7.5041", Versions.inZip(file(zip("old/Data/Core/About/About.xml", "x", "old/Version.txt", "1.5.1 rev1",
                "RimWorld/RimWorld.runtimeconfig.json", "{}", "RimWorld/Version.txt", "1.7.5041 rev1065"))));
        assertNull(Versions.inZip(file(zip("a", "b"))));
    }

    @Test public void theWordForTheReport() {
        assertEquals("windows", GameFileError.word("Wrong file: windows", "bad_file"));
        assertEquals("old", GameFileError.word("Old game: 1.6.4633", "bad_file"));
        assertEquals("parts", GameFileError.word("Instance 'RimWorld' is INCOMPLETE — this copy", "bad_file"));
        assertEquals("damaged", GameFileError.word("Instance 'RimWorld' is INCOMPLETE — this copy of the game is missing: RimWorld.dll (incomplete or corrupted).", "bad_file"));
        assertEquals("damaged", GameFileError.word("RimWorld/RimWorld.dll: wrong CRC, this zip is damaged", "bad_file"));
        assertEquals("expansion", GameFileError.word("RimWorldLinux not found after extraction, only an expansion — nothing was installed.", "bad_file"));
        assertEquals("damaged", GameFileError.word("Truncated ZIP file", "bad_file"));
        assertEquals("other", GameFileError.word("/storage/emulated/0/My name/game.zip: something", "bad_file"));
        assertEquals("other", GameFileError.word(null, "bad_file"));
        assertNull(GameFileError.word("No room: 5", "no_room"));
    }
}
