package com.rimdroid.game;

import static org.junit.Assert.assertEquals;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

public class GameInstanceTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    /** As a program of the game: one part, up to the end of the file. */
    private static byte[] program() {
        ByteBuffer b = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN);
        b.put(0, (byte) 'M').put(1, (byte) 'Z').putInt(0x3c, 0x80).putShort(0x86, (short) 1).putInt(0x98 + 16, 4096 - 512).putInt(0x98 + 20, 512);
        return b.array();
    }

    private void put(String name, byte[] b) throws IOException {
        File f = new File(tmp.getRoot(), name);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), b);
    }

    private List<String> missing() { return GameInstance.missing17(tmp.getRoot()); }

    /** A player's copy came from a damaged zip: its files were there, but empty, and the game closed at every start. */
    @Test public void emptyAndCutOffFilesDontCount() throws IOException {
        assertEquals(List.of("RimWorld.dll", "Assembly-CSharp.dll", "Assets.zip", "Data/Core/About/About.xml"), missing());
        byte[] end = new byte[22];
        end[0] = 'P'; end[1] = 'K'; end[2] = 5; end[3] = 6;
        put("RimWorld.dll", program());
        put("Assembly-CSharp.dll", program());
        put("Assets.zip", end);
        put("Data/Core/About/About.xml", new byte[]{'<'});
        assertEquals(List.of(), missing());

        put("RimWorld.dll", new byte[0]);
        put("Assembly-CSharp.dll", Arrays.copyOf(program(), 2000));
        put("Assets.zip", new byte[500]);
        put("Data/Core/About/About.xml", new byte[0]);
        assertEquals(List.of("RimWorld.dll" + GameInstance.DAMAGED, "Assembly-CSharp.dll" + GameInstance.DAMAGED,
                "Assets.zip" + GameInstance.DAMAGED, "Data/Core/About/About.xml" + GameInstance.DAMAGED), missing());
        put("RimWorld.dll.rdorig", program());   // the next start takes it from there
        assertEquals(3, missing().size());
    }
}
