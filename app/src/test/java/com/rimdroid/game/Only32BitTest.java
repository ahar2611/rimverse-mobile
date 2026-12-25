package com.rimdroid.game;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Which mod DLLs lose their "32-bit only" mark (DotnetEngine.only32BitFlags). */
public class Only32BitTest {
    /** The headers of a small .NET DLL: CLI header at file offset 0x208, its flags at 0x218. */
    private static byte[] dll(int machine, int magic, int flags) {
        byte[] b = new byte[4096];
        b[0] = 'M'; b[1] = 'Z';
        put(b, 0x3c, 0x80);
        put(b, 0x80, 0x4550);
        put(b, 0x84, machine | 1 << 16);                    // one section
        int opt = 0x80 + 24;
        put(b, 0x80 + 20, 224);                             // size of the optional header
        put(b, opt, magic);
        put(b, opt + 96 + 14 * 8, 0x2008);                  // where the CLI header is, once loaded
        int s = opt + 224;
        put(b, s + 8, 0x1000); put(b, s + 12, 0x2000);      // the section, once loaded
        put(b, s + 16, 0x1000); put(b, s + 20, 0x200);      // and in the file
        put(b, 0x208 + 16, flags);
        return b;
    }

    private static void put(byte[] b, int o, int v) { for (int i = 0; i < 4; i++) b[o + i] = (byte) (v >> 8 * i); }

    @Test public void only32BitIsFound() { assertEquals(0x218, DotnetEngine.only32BitFlags(dll(0x14c, 0x10b, 3))); }

    @Test public void anyCpuIsLeftAlone() { assertEquals(-1, DotnetEngine.only32BitFlags(dll(0x14c, 0x10b, 1))); }

    @Test public void nativeCodeInsideIsLeftAlone() { assertEquals(-1, DotnetEngine.only32BitFlags(dll(0x14c, 0x10b, 2))); }

    @Test public void x64IsLeftAlone() { assertEquals(-1, DotnetEngine.only32BitFlags(dll(0x8664, 0x20b, 3))); }

    @Test public void notADllIsLeftAlone() { assertEquals(-1, DotnetEngine.only32BitFlags(new byte[600])); }
}
