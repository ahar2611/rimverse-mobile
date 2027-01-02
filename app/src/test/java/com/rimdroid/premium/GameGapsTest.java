package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.zip.CRC32;

public class GameGapsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File game;

    @Before public void folder() throws IOException { game = tmp.newFolder("game"); }

    private static byte[] noise(int length) {
        byte[] b = new byte[length];
        new Random(length).nextBytes(b);
        for (int i = 0; i < length; i++) if (b[i] == 0) b[i] = 1;
        return b;
    }

    private static byte[] empty(byte[] b, int from, int to) { Arrays.fill(b, from, to, (byte) 0); return b; }

    /** As a program of the game: one part, up to the end of the file. */
    private static byte[] program(byte[] b) {
        ByteBuffer n = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        n.put(0, (byte) 'M').put(1, (byte) 'Z').putInt(0x3c, 0x80).putShort(0x86, (short) 1).putShort(0x94, (short) 0);
        n.putInt(0x98 + 16, b.length - 512).putInt(0x98 + 20, 512);
        return b;
    }

    private void put(String name, byte[] b) throws IOException {
        File f = new File(game, name);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), b);
    }

    private List<String> look() throws IOException {
        List<String> l = GameGaps.look(game, () -> false);
        Collections.sort(l);
        return l;
    }

    @Test public void aWholeCopyHasNone() throws IOException {
        put("RimWorld.dll", program(empty(noise(900_000), 100_000, 800_000)));
        put("Data/Core/Languages/English.tar", empty(noise(200_000), 189_000, 200_000));
        put("Data/Core/About/About.xml", noise(500));
        put("Data/Core/nothing.txt", new byte[0]);
        put("dotnet.log", new byte[300]);   // cut off with the phone's power: not the game's, and a reinstall keeps it
        put("vk_pipe.log", new byte[2 << 20]);
        put("rd_pipeline_cache.bin", new byte[32]);
        assertEquals(List.of(), look());
    }

    @Test public void emptyFilesAndLongGapsAreFound() throws IOException {
        put("RimWorld.dll", new byte[300_000]);
        put("libslang.so", empty(noise(5_000_000), 1 << 20, 2 << 20));
        put("Data/Core/About/About.xml", new byte[489]);
        put("Data/Odyssey/Sounds/a.ogg", empty(noise(400_000), 70_001, 140_002));
        put("Data/Odyssey/Sounds/end.ogg", empty(noise(400_000), 320_000, 400_000));
        put("Data/Odyssey/Sounds/b.ogg", noise(400_000));
        assertEquals(List.of("Data/Core/About/About.xml", "Data/Odyssey/Sounds/a.ogg", "Data/Odyssey/Sounds/end.ogg",
                "RimWorld.dll", "libslang.so"), look());
    }

    /** From a zip that was damaged: its files are empty or end too early. */
    @Test public void emptyAndCutOffFilesAreFound() throws IOException {
        byte[] whole = program(noise(300_000)), zip = zip(new int[1][], noise(300_000));
        put("RimWorld.dll", whole);
        put("Assembly-CSharp.dll", whole);
        put("Assets.zip", zip);
        put("Data/Core/About/About.xml", noise(500));
        for (int i = 1; i < GameGaps.EMPTY; i++) put("Data/Core/Defs/" + i + ".xml", new byte[0]);   // someone's own doing
        assertEquals(List.of(), look());

        put("RimWorld.dll", new byte[0]);
        put("Assembly-CSharp.dll", Arrays.copyOf(whole, 200_000));
        put("Assets.zip", Arrays.copyOf(zip, 250_000));
        assertEquals(List.of("Assembly-CSharp.dll", "Assets.zip", "RimWorld.dll"), look());
        put("Assembly-CSharp.dll.rdorig", whole);   // the next start takes it from there
        assertEquals(List.of("Assets.zip", "RimWorld.dll"), look());

        put("Data/Core/Defs/5.xml", new byte[0]);
        assertEquals(2 + GameGaps.EMPTY, look().size());
    }

    @Test public void oneEmptyAboutFileIsEnough() throws IOException {
        put("Data/Royalty/About/About.xml", new byte[0]);
        assertEquals(List.of("Data/Royalty/About/About.xml"), look());
    }

    /** As the game's own: unpacked and packed files, each followed by empty room. {start and end of each content}. */
    private byte[] zip(int[][] at, byte[]... contents) throws IOException { return zip(0, at, contents); }

    private byte[] zip(int extra, int[][] at, byte[]... contents) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(), list = new ByteArrayOutputStream();
        for (int i = 0; i < contents.length; i++) {
            byte[] name = ("f" + i).getBytes(StandardCharsets.US_ASCII);
            CRC32 crc = new CRC32();
            crc.update(contents[i]);
            short method = (short) (i % 2 == 0 ? 0 : 93);
            ByteBuffer head = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN);
            head.putInt(0, 0x04034b50).putShort(8, method).putShort(26, (short) name.length).putShort(28, (short) extra);
            ByteBuffer row = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN);
            row.putInt(0, 0x02014b50).putShort(10, method).putInt(16, method == 0 ? (int) crc.getValue() : 7)
                    .putInt(20, contents[i].length).putShort(28, (short) name.length).putInt(42, out.size());
            list.write(row.array());
            list.write(name);
            out.write(head.array());
            out.write(name);
            out.write(noise(extra));
            at[i] = new int[]{out.size(), out.size() + contents[i].length};
            out.write(contents[i]);
            out.write(new byte[200_000]);
        }
        ByteBuffer end = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
        end.putInt(0, 0x06054b50).putInt(12, list.size()).putInt(16, out.size());
        out.write(list.toByteArray());
        out.write(end.array());
        return out.toByteArray();
    }

    @Test public void roomBetweenTheFilesOfTheZipIsNoGap() throws IOException {
        int[][] at = new int[4][];
        // The first has a long empty stretch of its own and ends in zeros: its checksum says that it is whole.
        byte[] whole = zip(at, empty(empty(noise(500_000), 90_000, 300_000), 499_000, 500_000), noise(300_000), noise(40_000), noise(700_000));
        put("Assets.zip", whole);
        assertEquals(List.of(), look());

        int[][] gaps = {
                {at[0][0] + 320_000, at[0][0] + 420_000},   // in an unpacked file
                {at[1][0] + 100_000, at[1][0] + 200_000},   // in a packed one
                {at[3][1] - 5_000, at[3][1]},               // the end of one, the room after it goes on
                {at[2][0] - 32, at[2][0] - 2},              // only a file's own header
                {at[3][1] + 200_000, whole.length},         // the zip's list
                {at[3][1] + 200_000, at[3][1] + 200_100},   // the beginning of it
        };
        for (int[] g : gaps) {
            put("Assets.zip", empty(whole.clone(), g[0], g[1]));
            assertEquals(Arrays.toString(g), List.of("Assets.zip"), look());
        }
    }

    @Test public void roomBeforeTheContentAndTwoEmptyStretchesInOneFile() throws IOException {
        int[][] at = new int[3][];
        byte[] own = empty(empty(noise(900_000), 90_000, 300_000), 500_000, 700_000);
        byte[] whole = zip(20, at, own, noise(300_000), own);
        put("Assets.zip", whole);
        assertEquals(List.of(), look());
        put("Assets.zip", empty(whole.clone(), at[2][0] + 320_000, at[2][0] + 420_000));
        assertEquals(List.of("Assets.zip"), look());
    }

    @Test public void aZipWhoseListCantBeReadSaysNothing() throws IOException {
        int[][] at = new int[1][];
        byte[] zip = zip(at, noise(300_000));
        byte[] big = zip.clone();
        Arrays.fill(big, big.length - 10, big.length - 2, (byte) 0xFF);   // over 4 GB: the numbers stand elsewhere
        put("Assets.zip", big);
        assertEquals(List.of(), look());
        put("Assets.zip", Arrays.copyOf(zip, zip.length + 500));   // something else behind it
        assertEquals(List.of(), look());
    }

    @Test public void itStopsWhenTheGameStarts() throws IOException {
        put("Data/Core/a.ogg", noise(400_000));
        assertThrows(IOException.class, () -> GameGaps.look(game, () -> true));
    }
}
