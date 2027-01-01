package com.rimdroid.game;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Base64;
import java.util.zip.GZIPInputStream;

/** The engine's GPU texture encoder off and on again ({@link DotnetPatcher#gpuTextureEncoder}), in a stand-in for its file. */
public class GpuEncoderSwitchTest {
    private static final String[] NAMES = { "get_IsConfigured", "get_CanEncodeBc7Fast", "EncodeLocked" };
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    @Test public void offLeavesTwoBytesOfEachMethodAndNothingElse() throws IOException {
        File f = standIn();
        assertEquals(Boolean.TRUE, DotnetPatcher.gpuTextureEncoderOn(tmp.getRoot()));
        assertTrue(DotnetPatcher.gpuTextureEncoder(tmp.getRoot(), false));
        assertEquals(Boolean.FALSE, DotnetPatcher.gpuTextureEncoderOn(tmp.getRoot()));
        byte[] b = Files.readAllBytes(f.toPath());
        for (String n : NAMES) {
            int body = body(b, n);
            boolean tiny = (b[body] & 3) == 2;
            assertEquals(n, 2, tiny ? (b[body] & 0xff) >> 2 : b[body + 4] | b[body + 5] | b[body + 6] | b[body + 7]);
            if (!tiny) assertEquals(n + " has no try blocks left", 0, b[body] & 0x08);
            int code = tiny ? body + 1 : body + 12;
            assertEquals(n, n.equals("EncodeLocked") ? 0x14 : 0x16, b[code]);
            assertEquals(n, 0x2a, b[code + 1]);
        }
    }

    /** Both kinds of header are in the stand-in, or the test above proves half of it. */
    @Test public void theStandInHasBothKindsOfMethods() throws IOException {
        byte[] b = Files.readAllBytes(standIn().toPath());
        assertEquals(2, b[body(b, "get_IsConfigured")] & 3);
        assertEquals(3, b[body(b, "EncodeLocked")] & 3);
        assertEquals("a try block", 0x08, b[body(b, "EncodeLocked")] & 0x08);
    }

    @Test public void onAgainIsTheFileAsItCame() throws IOException {
        File f = standIn();
        byte[] before = Files.readAllBytes(f.toPath());
        assertTrue(DotnetPatcher.gpuTextureEncoder(tmp.getRoot(), false));
        assertFalse(java.util.Arrays.equals(before, Files.readAllBytes(f.toPath())));
        assertTrue(DotnetPatcher.gpuTextureEncoder(tmp.getRoot(), true));
        assertArrayEquals(before, Files.readAllBytes(f.toPath()));
    }

    /** Beta 7 and older wrote only the two bytes and left the rest of the method behind them. */
    @Test public void aFileFromAnOlderBetaIsPutRight() throws IOException {
        File f = standIn();
        byte[] before = Files.readAllBytes(f.toPath()), half = before.clone();
        for (String n : NAMES) {
            int body = body(half, n), code = (half[body] & 3) == 2 ? body + 1 : body + 12;
            half[code] = (byte) (n.equals("EncodeLocked") ? 0x14 : 0x16);
            half[code + 1] = 0x2a;
        }
        DotnetPatcher.keepOriginal(f);
        Files.write(f.toPath(), half);
        assertTrue(DotnetPatcher.gpuTextureEncoder(tmp.getRoot(), false));
        byte[] old = Files.readAllBytes(f.toPath());
        Files.write(f.toPath(), before);
        assertTrue(DotnetPatcher.gpuTextureEncoder(tmp.getRoot(), false));
        assertArrayEquals(Files.readAllBytes(f.toPath()), old);
        Files.write(f.toPath(), half);
        assertTrue(DotnetPatcher.gpuTextureEncoder(tmp.getRoot(), true));
        assertArrayEquals(before, Files.readAllBytes(f.toPath()));
    }

    private static int body(byte[] b, String name) {
        int at = new DotnetPatcher.Meta(b).methodBody("Waylith.Rendering", "TextureBlockEncoder", name);
        assertTrue(name, at > 0);
        return at;
    }

    private File standIn() throws IOException {
        File f = new File(tmp.getRoot(), "Waylith.dll");
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(STAND_IN)))) {
            Files.write(f.toPath(), in.readAllBytes());
        }
        return f;
    }

    // Our own library with a class of the engine's name in it, 3.5 KB:
    //   static readonly object key = new object();  static long asked;
    //   public static bool IsConfigured => asked >= 0;
    //   public static bool CanEncodeBc7Fast { get { long n = asked * 0x7D7D7D7D7D7DL; return n % 3 != 1 && IsConfigured; } }
    //   public static byte[] EncodeLocked(byte[] of) { lock (key) { asked++; return new byte[of.Length]; } }
    private static final String STAND_IN = "H4sIAAAAAAACA+1W3WscVRQ/d3Z3stkkNdGaNDSpE9NgDGG7bWO1YszXpjaSL7NpUwo2nZ292Uw6OxNmZmNWMI1QH/qgVBBf+qCI"
            + "IIjSPvgQFMV/ICKCIKWIIPTNj2eR1t+9M5vdJoGgD4LYk9xzz9c995xzz9y7E+evUYSIohj37hFtUACDtDesY+x77PN99FntZscG"
            + "G9/smF00PW3ZdfKuXtAM3bYdX8tyzS3ammlr6amMVnByPNnQkDgc+pgeJRpnEbq6r/+rst+f6HGtjqWIVAoG4EIXkLYVWKOklSBu"
            + "ososg1ICMkKDbwhT8V+ZtyYJ9fA7FSb8vrJLkhdhg+l3BNxGfwMQX7yKjYM/XcUnfb7qY87FwrzUStxVLi4mXc81KIxtMEw0fr8d"
            + "xINJl1uOEcQqYpa+6nfYDW8Pc7ArmE/LJTG6jU33Yw9G/wxOrIlDaV66G22+y3pelVzHaxKIzrcuvdyylFS74V3tae6B/cGUQn0k"
            + "92taA4ommuvUh1k3ypKQi1uWzq2LWXnLfBN5s/ofEzW9qtqNeiVux3tYo4g7Tlo3JWRdvRoo1oWnnuHMi8MszESUYqUvmUoeTx0/"
            + "elJIYmQBX4O6c43oT8xXBJ3xXdPOe7KVIkG5O89k6Eok6JvOF86MpTG/EwlarXPYcrJh7giTzT36AasVzB/sODUHdYyHx6GExydk"
            + "NVU0q9KzrTa4FUaukklHmEpXJe6nNvYQTYkC0ktScoHdQer72Q1IPqI7cg0LMaPXUaBf6GtqldxRusx6qYla6AhNi66jd+PtdAya"
            + "CyG3xAS3HnDwewLct5J7+0AD6w9j/IRqqYYxeKpBBK3ACXpSSk4SYy3AnB3CbkL7BHXSCiWpjkaBH6FJ4INUQDUVGWcHDQHbbEjy"
            + "EWDRh9H17Z31HUaiiu+EH9ohu1Emn5twckWLP0+jtoE7Z9wxLvEc6Z7Aee7Pj3kjjr1g5osuBJmS5/NCcqZo+2aBU5pni/m8nrX4"
            + "kI92yBZ9TjN8IaMvcL80A69eRT7iFJZNS/dNx57hlr4qqSp96FOYQZU1LdMvVbTDJSBnoRzA7KLL9Rz6j+b0EiwXkzPcznG3SrKl"
            + "yVlWuIxmcZcgD7SicSlI10XaPnDS8B2B5TTh2KaYw83Spp63Hc83DW9bAZJBUtzNcHfFNLgXVgRhoKpgp7JL3PBpdNX0ZTFHdDvY"
            + "d9h4+pTu+XSJl4Jj+Hjj1g+fbv48df3Yr1+0fDPwHkU1xuIRjVgMRFOTWhNpU9pjKimsrVGJonva4jcH5i83fZ94VlHbFDWBD01R"
            + "ibXH2mMgWSROSpyFV+Ah0dSzSvOcqy9POvboqsGXRf1RR+cVj8Eu+JZA1O28qxq38X1dFXqy/N7sAoNd1dz8iOOmLWtCN20qeIbj"
            + "ci7PRsC9LvhopP8MMBnsgeBqu08uvtTULvLy23EOj0u66v1KK+JWP0sZmgcepRlQY3hpJ8GPAZ8KXl36Mvrb3d1em4Gqd337s5yW"
            + "O58lnVz4MXGPc/i0aYEcqT8sV81Cq0PqQa+TDzsHXAA3ox8y4SMDuQuNTfldPK1Lm9TWXx9lRQ2oV95UZfs0hkeG9LN83z6arFm8"
            + "yvYshgvrik0Kt1hlED2Dl4rJGHxpayN2C/XScWNy6OdAlSAxoV/Emhxo0WvdMqZx2OTlihHssAxLEVUelv7WzyfhfyqUm6H/cnz2"
            + "nvv0yXymsd6BrIi8/R1Z7cxJrBmChQfLAqpowbe257oH8C+AFvw2uvjUg1L8H+EvxViNRwAOAAA=";
}
