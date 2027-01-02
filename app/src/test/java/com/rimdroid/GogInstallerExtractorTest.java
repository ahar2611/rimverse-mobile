package com.rimdroid;

import static org.junit.Assert.*;

import org.apache.commons.compress.archivers.zip.Zip64Mode;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class GogInstallerExtractorTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    private static final String GAME = "data/noarch/game/";
    private static final String[] PACK = {"anomaly", "biotech", "ideology", "odyssey", "royalty"};

    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    /** A GOG installer: a shell script with a zip behind it. Files: name, text, name, text... */
    static byte[] installer(String... files) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(bytes("#!/bin/sh\n# This script was generated using Makeself 2.2.0\n"));
        byte[] pad = new byte[8000];
        Arrays.fill(pad, (byte) '#');
        b.write(pad);
        try (ZipOutputStream z = new ZipOutputStream(b)) {
            for (int i = 0; i < files.length; i += 2) {
                z.putNextEntry(new ZipEntry(files[i]));
                z.write(bytes(files[i + 1]));
                z.closeEntry();
            }
        }
        return b.toByteArray();
    }

    static byte[] base() throws IOException {
        return installer("data/noarch/gameinfo", "RimWorld", GAME + "RimWorld.runtimeconfig.json", "{}",
                GAME + "Version.txt", "1.7.5041 rev1065", GAME + "Data/Core/About/About.xml", "core");
    }

    static byte[] expansion(String name) throws IOException {
        return installer("data/noarch/gameinfo", name, GAME + "Data/" + name + "/About/About.xml", name);
    }

    /** The files of a "whole pack" zip: the Mac installers beside the Linux ones, in one folder. */
    private static List<Object[]> pack() throws IOException {
        List<Object[]> all = new ArrayList<>();
        for (String x : PACK) all.add(new Object[]{"rimworld/dlc_rimworld__" + x + "_enUS_1_7_5041_rev1065_.pkg", bytes("xar! " + x)});
        all.add(new Object[]{"rimworld/rimworld_1_7_5041_rev1065_96066.sh", base()});
        for (String x : PACK) all.add(new Object[]{"rimworld/rimworld_" + x + "_1_7_5041_rev1065_96066.sh", expansion(x)});
        return all;
    }

    /** Written in one go, as servers do: every size follows its file, in the 64-bit form. */
    private File streamed(List<Object[]> files) throws IOException {
        File f = tmp.newFile();
        try (ZipArchiveOutputStream z = new ZipArchiveOutputStream(new FilterOutputStream(new FileOutputStream(f)))) {
            z.setUseZip64(Zip64Mode.Always);
            z.putArchiveEntry(new ZipArchiveEntry("rimworld/"));
            z.closeArchiveEntry();
            for (Object[] o : files) {
                z.putArchiveEntry(new ZipArchiveEntry((String) o[0]));
                z.write((byte[]) o[1]);
                z.closeArchiveEntry();
            }
        }
        return f;
    }

    private File plain(List<Object[]> files) throws IOException {
        File f = tmp.newFile();
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            for (Object[] o : files) {
                z.putNextEntry(new ZipEntry((String) o[0]));
                z.write((byte[]) o[1]);
                z.closeEntry();
            }
        }
        return f;
    }

    private File install(File source) throws IOException {
        assertTrue(GogInstallerExtractor.looksLikeGogBundle(source));
        File game = new File(tmp.newFolder(), "game"), cache = tmp.newFolder();
        GogInstallerExtractor.extract(source, game, cache, m -> { });
        assertEquals("nothing left in the cache", 0, cache.list().length);
        return game;
    }

    private static void assertWholeGame(File game) throws IOException {
        assertEquals("1.7.5041 rev1065", new String(Files.readAllBytes(new File(game, "Version.txt").toPath()), StandardCharsets.UTF_8));
        assertTrue(new File(game, "RimWorld.runtimeconfig.json").isFile());
        assertTrue(new File(game, "Data/Core/About/About.xml").isFile());
        for (String x : PACK) assertTrue(x, new File(game, "Data/" + x + "/About/About.xml").isFile());
    }

    @Test
    public void aPackInAZip() throws IOException { assertWholeGame(install(plain(pack()))); }

    @Test
    public void aPackInAZipWrittenInOneGo() throws IOException { assertWholeGame(install(streamed(pack()))); }

    @Test
    public void oneInstallerAsItIs() throws IOException {
        File sh = tmp.newFile("rimworld_1_7_5041_rev1065_96066.sh");
        Files.write(sh.toPath(), base());
        File game = install(sh);
        assertTrue(new File(game, "RimWorld.runtimeconfig.json").isFile());
        assertTrue(new File(game, "Data/Core/About/About.xml").isFile());
        assertTrue("the player's file stays", sh.isFile());
        assertEquals("1.7.5041", Versions.inZip(sh));
        // An expansion after it, into the same game.
        File dlc = tmp.newFile("rimworld_royalty_1_7_5041_rev1065_96066.sh");
        Files.write(dlc.toPath(), expansion("royalty"));
        GogInstallerExtractor.extract(dlc, game, tmp.newFolder(), m -> { });
        assertTrue(new File(game, "Data/royalty/About/About.xml").isFile());
        assertTrue(new File(game, "Data/Core/About/About.xml").isFile());
    }

    @Test
    public void theGameGoesInBeforeItsExpansions() throws IOException {
        List<Object[]> files = pack();
        java.util.Collections.reverse(files);
        List<String> said = new ArrayList<>();
        GogInstallerExtractor.extract(plain(files), new File(tmp.newFolder(), "game"), tmp.newFolder(), said::add);
        assertEquals(6, said.size());
        assertTrue(said.get(0), said.get(0).contains("_rimworld_1_7_5041_rev1065_96066.sh"));
    }

    @Test
    public void aModsOwnScriptIsNoInstaller() throws IOException {
        List<Object[]> mod = new ArrayList<>();
        mod.add(new Object[]{"SomeMod/About/About.xml", bytes("<x/>")});
        mod.add(new Object[]{"SomeMod/build.sh", bytes("#!/bin/sh\necho hi\n")});
        assertFalse(GogInstallerExtractor.looksLikeGogBundle(plain(mod)));
        assertFalse(GogInstallerExtractor.looksLikeGogBundle(streamed(mod)));
    }

    @Test
    public void aGameZipWrittenInOneGoIsUnpackedWhole() throws IOException {
        List<Object[]> game = new ArrayList<>();
        game.add(new Object[]{"RimWorld/RimWorld.runtimeconfig.json", bytes("{}")});
        game.add(new Object[]{"RimWorld/Version.txt", bytes("1.7.5041 rev1065")});
        game.add(new Object[]{"RimWorld/Data/Core/About/About.xml", bytes("core")});
        for (File zip : new File[]{streamed(game), plain(game)}) {
            File out = new File(tmp.newFolder(), "game");
            int[] last = new int[2];
            Zips.unpack(zip, out, (done, total) -> { last[0] = done; last[1] = total; });
            for (Object[] f : game) assertArrayEquals((byte[]) f[1], Files.readAllBytes(new File(out, (String) f[0]).toPath()));
            assertEquals(last[1], last[0]);
        }
    }

    @Test
    public void aZipCannotWriteOutsideTheGame() throws IOException {
        List<Object[]> bad = new ArrayList<>();
        bad.add(new Object[]{"../outside.txt", bytes("x")});
        File zip = plain(bad), top = tmp.newFolder();
        try {
            Zips.unpack(zip, new File(top, "game"), null);
            fail("must stop");
        } catch (IOException expected) { }
        assertFalse(new File(top, "outside.txt").exists());
    }

    /** The checksum of the last file in the list at the zip's end, changed: what comes out isn't what went in. */
    private static byte[] wrongSum(byte[] zip) {
        byte[] b = zip.clone();
        for (int i = b.length - 4; i >= 0; i--) if (b[i] == 'P' && b[i + 1] == 'K' && b[i + 2] == 1 && b[i + 3] == 2) { b[i + 16] ^= 1; return b; }
        throw new AssertionError("no list");
    }

    @Test
    public void aFileThatCameOutWrongStopsTheInstall() throws IOException {
        List<Object[]> game = new ArrayList<>();
        game.add(new Object[]{"RimWorld/RimWorld.runtimeconfig.json", bytes("{}")});
        game.add(new Object[]{"RimWorld/nothing.txt", new byte[0]});
        game.add(new Object[]{"RimWorld/RimWorld.dll", bytes("MZ and more")});
        File zip = plain(game), sh = tmp.newFile("rimworld_1_7.sh");
        Zips.unpack(zip, tmp.newFolder(), null);
        Files.write(zip.toPath(), wrongSum(Files.readAllBytes(zip.toPath())));
        IOException e = assertThrows(IOException.class, () -> Zips.unpack(zip, tmp.newFolder(), null));
        assertTrue(e.getMessage(), e.getMessage().contains("RimWorld.dll: wrong CRC"));
        Files.write(sh.toPath(), wrongSum(base()));
        e = assertThrows(IOException.class, () -> install(sh));
        assertTrue(e.getMessage(), e.getMessage().contains("wrong CRC"));
    }

    @Test
    public void aZipThatWasCutOffHasNoEnd() throws IOException {
        List<Object[]> game = new ArrayList<>();
        game.add(new Object[]{"a", new byte[100_000]});
        byte[] whole = Files.readAllBytes(plain(game).toPath());
        File f = tmp.newFile();
        Files.write(f.toPath(), whole);
        assertTrue(Zips.ends(f));
        Files.write(f.toPath(), Arrays.copyOf(whole, whole.length + 500));   // something behind it
        assertTrue(Zips.ends(f));
        for (int l : new int[]{whole.length - 1, whole.length / 2, 10, 0}) {
            Files.write(f.toPath(), Arrays.copyOf(whole, l));
            assertFalse(Zips.ends(f));
        }
        assertFalse(Zips.ends(new File(tmp.getRoot(), "not there")));
    }
}
