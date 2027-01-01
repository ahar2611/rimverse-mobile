package com.rimdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;

import in.dragonbra.javasteam.enums.EDepotFileFlag;
import in.dragonbra.javasteam.types.ChunkData;
import in.dragonbra.javasteam.types.DepotManifest;
import in.dragonbra.javasteam.types.FileData;
import in.dragonbra.javasteam.util.Adler32;

public class SteamPartsTest {
    @Rule public final TemporaryFolder dir = new TemporaryFolder();
    private final Random random = new Random(7);

    private byte[] bytes(int n) { byte[] b = new byte[n]; random.nextBytes(b); return b; }

    private static FileData folder(String name) {
        return new FileData(name, new byte[20], new ArrayList<>(), EnumSet.of(EDepotFileFlag.Directory), 0, new byte[20], null);
    }

    /** The file as the list of a build has it, in pieces of 1000 bytes. */
    private static FileData entry(String name, byte[] b) {
        List<ChunkData> chunks = new ArrayList<>();
        for (int k = 0; k < b.length; k += 1000) {
            byte[] c = Arrays.copyOfRange(b, k, Math.min(b.length, k + 1000));
            chunks.add(new ChunkData(new byte[20], Adler32.calculate(c), k, c.length, c.length));
        }
        return new FileData(name, new byte[20], chunks, EnumSet.noneOf(EDepotFileFlag.class), b.length, new byte[20], null);
    }

    private void list(int depot, long manifest, FileData... files) {
        DepotManifest m = new DepotManifest();
        m.setDepotID(depot);
        m.setManifestGID(manifest);
        m.setFiles(new ArrayList<>(Arrays.asList(files)));
        File notes = new File(dir.getRoot(), ".DepotDownloader");
        notes.mkdirs();
        m.saveToFile(new File(notes, depot + "_" + manifest + ".manifest").getPath());
    }

    private File write(String name, byte[] b) throws Exception {
        File f = new File(dir.getRoot(), name);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), b);
        return f;
    }

    @Test public void countsThePiecesInAHole() throws Exception {
        byte[] pack = bytes(10_500);
        list(7, 70, folder("Data"), entry("Data\\Assets.zip", pack));
        File f = write("Data/Assets.zip", pack);
        assertEquals(0, SteamParts.missing(dir.getRoot(), List.of(7), List.of(70L)));
        // The library makes the file in its full size first: pieces that never came are zeros in the middle.
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) { r.seek(3000); r.write(new byte[2001]); }
        assertEquals(3, SteamParts.missing(dir.getRoot(), List.of(7), List.of(70L)));
        assertEquals(3, SteamParts.missing(dir.getRoot()));
    }

    @Test public void aFileThatIsNotThereOrTooShortIsMissing() throws Exception {
        list(7, 70, entry("a", bytes(2500)), entry("empty", new byte[0]));
        assertEquals(4, SteamParts.missing(dir.getRoot()));
        write("a", new byte[2499]);
        write("empty", new byte[0]);
        assertEquals(3, SteamParts.missing(dir.getRoot()));
    }

    @Test public void theLaterPartOwnsAFileThatTwoHave() throws Exception {
        byte[] old = bytes(900), now = bytes(1900);
        list(1, 10, entry("readme", old));
        list(2, 20, entry("readme", now));
        write("readme", now);
        assertEquals(0, SteamParts.missing(dir.getRoot(), List.of(1, 2), List.of(10L, 20L)));
        assertEquals(1, SteamParts.missing(dir.getRoot(), List.of(2, 1), List.of(20L, 10L)));
    }

    @Test public void aBuildNumberAboveTheSignIsFoundAndAnUnknownPartIsLeftOut() throws Exception {
        long big = Long.parseUnsignedLong("17000000000000000000");
        list(3, big, entry("x", bytes(10)));
        assertEquals(1, SteamParts.missing(dir.getRoot(), List.of(3, 4), List.of(big, 5L)));
    }

    @Test public void aPartWithoutAListIsNamed() throws Exception {
        byte[] dlc = bytes(1500);
        list(2, 20, entry("Data/Royalty/About/About.xml", dlc));
        write("Data/Royalty/About/About.xml", dlc);
        assertEquals(0, SteamParts.missing(dir.getRoot(), List.of(1, 2), List.of(10L, 20L)));
        assertEquals(List.of(1), SteamParts.unlisted(dir.getRoot(), List.of(1, 2), List.of(10L, 20L)));
        assertEquals(List.of(), SteamParts.unlisted(dir.getRoot(), List.of(2), List.of(20L)));
    }

    @Test public void aPartNobodyAsksForAnyMoreGoes() throws Exception {
        list(1, 10, entry("RimWorldLinux", bytes(10)), entry("Data/Core/a", bytes(10)));
        list(2, 20, folder("Data\\Royalty"), entry("Data\\Royalty\\a", bytes(1500)), entry("Data\\Royalty\\never", bytes(10)));
        File game = write("RimWorldLinux", bytes(10)), half = write("Data/Royalty/a", new byte[1500]);
        List<Integer> both = List.of(1, 2), one = List.of(1);
        assertFalse(SteamParts.hasOthers(dir.getRoot(), both, List.of(10L, 20L)));
        SteamParts.dropOthers(dir.getRoot(), both, List.of(10L, 20L));
        assertTrue(half.isFile());

        assertTrue(SteamParts.hasOthers(dir.getRoot(), one, List.of(10L)));
        assertTrue("another build of it", SteamParts.hasOthers(dir.getRoot(), both, List.of(10L, 21L)));
        write(".DepotDownloader/3_30.manifest", bytes(5));   // broke off while it was written
        SteamParts.dropOthers(dir.getRoot(), one, List.of(10L));
        assertFalse(half.exists());
        assertTrue(game.isFile());
        assertFalse(SteamParts.hasOthers(dir.getRoot(), one, List.of(10L)));
        assertTrue(new File(dir.getRoot(), ".DepotDownloader/1_10.manifest").isFile());
    }

    @Test public void aStoppedLookEnds() throws Exception {
        byte[] b = bytes(3000);
        list(7, 70, entry("a", b));
        write("a", b);
        Thread.currentThread().interrupt();
        assertThrows(java.io.InterruptedIOException.class, () -> SteamParts.missing(dir.getRoot()));
        assertFalse(Thread.currentThread().isInterrupted());
    }

    @Test public void forgetsWhatTheLibraryTakesForInstalledAndKeepsTheLists() throws Exception {
        list(7, 70, entry("a", bytes(10)));
        File notes = write(".DepotDownloader/depot.config", "{}".getBytes(StandardCharsets.UTF_8));
        SteamParts.lookAgain(dir.getRoot());
        assertFalse(notes.exists());
        assertTrue(new File(dir.getRoot(), ".DepotDownloader/7_70.manifest").isFile());
        SteamParts.lookAgain(dir.getRoot());   // and a first attempt has none
    }

    @Test public void theChecksumIsSteams() {
        for (int n : new int[]{0, 1, 5551, 5552, 5553, 1 << 20}) {
            byte[] b = bytes(n);
            assertEquals(Adler32.calculate(b), SteamParts.adler(b, n));
        }
        byte[] full = new byte[1 << 20];
        Arrays.fill(full, (byte) 0xff);
        assertEquals((int) 2375610128L, SteamParts.adler(full, full.length));   // zlib's own, started at 0
        assertEquals(Adler32.calculate(full), SteamParts.adler(full, full.length));
    }
}
