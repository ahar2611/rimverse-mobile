package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.StringReader;
import org.junit.Test;

/** The line that says what the game's memory is made of. */
public class MemoryMapTest {
    private static String piece(String head, int pss, int swap) {
        return head + "\nSize:            9999999 kB\nRss:             8888888 kB\nPss:            " + pss + " kB\nPss_Dirty:          7 kB\nAnonHugePages:         0 kB\n"
                + "Swap:             777777 kB\nSwapPss:         " + swap + " kB\nLocked:                0 kB\nVmFlags: rd wr mr mw me ac\n";
    }

    @Test public void addsUpByOwnerBiggestFirst() throws Exception {
        String s = piece("7000000000-7000100000 rw-p 00000000 00:00 0 ", 300 * 1024, 100 * 1024)
                + piece("b400007000200000-b400007000300000 rw-p 00000000 00:00 0                          [anon:scudo:primary]", 50 * 1024, 20 * 1024)
                + piece("7000400000-7000500000 rw-p 00000000 00:00 0                          [anon:scudo:secondary]", 30 * 1024, 0)
                + piece("7000500000-7000600000 rwxp 00000000 00:00 0 ", 25 * 1024, 0)
                + piece("7000600000-7000700000 r--p 00000000 fd:01 1234                       /data/app/x y/lib/arm64/libcoreclr.so", 5 * 1024, 0)
                + piece("7000700000-7000800000 r--p 00000000 fd:01 1234                       /data/small.txt", 100, 0);
        assertEquals("memory map: unnamed 300+100, C memory 80+20, unnamed code 25+0, libraries 5+0, all 410+120 MB (in memory + in swap), compiled code 0 to 2 MB from .NET",
                MemoryMap.line(new BufferedReader(new StringReader(s))));
    }

    @Test public void saysWhatLiesInBigPages() throws Exception {
        String s = piece("7000000000-7000100000 rw-p 00000000 00:00 0 ", 300 * 1024, 0).replace("AnonHugePages:         0 kB", "AnonHugePages:    204800 kB")
                + piece("7000500000-7000600000 rwxp 00000000 00:00 0 ", 25 * 1024, 0).replace("AnonHugePages:         0 kB", "AnonHugePages:     16384 kB");
        assertEquals("memory map: unnamed 300+0, unnamed code 25+0, all 325+0 MB (in memory + in swap), 216 MB of it in big pages",
                MemoryMap.line(new BufferedReader(new StringReader(s))));
    }

    @Test public void saysHowFarCompiledCodeLiesFromNet() throws Exception {
        String net = piece("7010000000-7010580000 r-xp 00000000 fd:01 1234                       /data/app/x y/lib/arm64/libcoreclr.so", 5 * 1024, 0)
                + piece("7010584000-7010640000 rw-p 005a0000 fd:01 1234                       /data/app/x y/lib/arm64/libcoreclr.so", 1024, 0);
        String near = piece("700c000000-700c400000 rwxp 00000000 00:00 0 ", 5 * 1024, 0) + piece("700fe00000-7010000000 rwxp 00000000 00:00 0 ", 2 * 1024, 0);
        String empty = piece("6000000000-6000100000 rwxp 00000000 00:00 0 ", 0, 0);
        assertEquals("memory map: unnamed code 7+0, libraries 6+0, all 13+0 MB (in memory + in swap), compiled code 0 to 70 MB from .NET",
                MemoryMap.line(new BufferedReader(new StringReader(empty + near + net))));
        String far = piece("7050000000-7050200000 rwxp 00000000 00:00 0 ", 2 * 1024, 0);
        assertEquals("memory map: libraries 6+0, unnamed code 2+0, all 8+0 MB (in memory + in swap), compiled code 1017 to 1026 MB from .NET",
                MemoryMap.line(new BufferedReader(new StringReader(net + far))));
    }

    @Test public void knowsAndroidsNames() {
        assertEquals("Java", MemoryMap.owner("[anon:dalvik-main space (region space)]", "rw-p"));
        assertEquals("stacks", MemoryMap.owner("[anon:stack_and_tls:4711]", "rw-p"));
        assertEquals("graphics", MemoryMap.owner("/dev/kgsl-3d0", "rw-s"));
        assertEquals("graphics", MemoryMap.owner("/dmabuf:", "rw-s"));
        assertEquals("graphics", MemoryMap.owner("anon_inode:dmabuf", "rw-s"));
        assertEquals("graphics", MemoryMap.owner("/dev/mali0", "rw-s"));
        assertEquals("C# files", MemoryMap.owner("/data/user/0/x/game/Assembly-CSharp.dll", "r--p"));
        assertEquals("libraries' own", MemoryMap.owner("[anon:.bss]", "rw-p"));
        assertEquals("linker_alloc", MemoryMap.owner("[anon:linker_alloc]", "rw-p"));
        assertEquals("memfd doublemapper", MemoryMap.owner("/memfd:doublemapper (deleted)", "rw-s"));
        assertEquals("other devices", MemoryMap.owner("/dev/__properties__/u:object_r:x:s0", "r--p"));
    }

    @Test public void readsThisProcessWhereThereIsOne() {
        String s = MemoryMap.read();
        if (new File("/proc/self/smaps").canRead()) assertTrue(s, s.startsWith("memory map: ") && s.contains(" all "));
        else assertNull(s);
    }
}
