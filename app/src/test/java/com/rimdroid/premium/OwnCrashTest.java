package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class OwnCrashTest {
    private static final String BEFORE = "2026-12-27 20:14:03.001 INFO Started\n"
            + "2026-12-27 20:14:03.100 ERROR [Mods] System.FormatException: no\n   at Some.Mod.Load()\n";
    private static final String SOUND = "System.InvalidOperationException: The sound did not start (-2)\n"
            + "   at Engine.Sound.Device.Open(String name)\n   at Engine.App.Run()\n";

    @Test public void theErrorBehindTheMark() {
        LoadFailure f = OwnCrash.in(BEFORE + "2026-12-27 20:14:03.512 FATAL [Crash] === CRASH ===\n"
                + "Crash report written to: /data/user/0/some.app/files/Rim World/crash-1.txt\n" + SOUND);
        assertEquals("InvalidOperationException in Engine.Sound.Device.Open", f.where());
        assertEquals("InvalidOperationException in Device.Open", f.inShort());
    }

    @Test public void withoutTheReportsLine() {
        assertEquals("InvalidOperationException in Engine.Sound.Device.Open", OwnCrash.in("=== CRASH ===\n" + SOUND).where());
        assertEquals("InvalidOperationException in Engine.Sound.Device.Open", OwnCrash.in("=== CRASH ===\r\n" + SOUND.replace("\n", "\r\n")).where());
    }

    /** What the log says before and after the crash is not the crash. */
    @Test public void onlyTheCrashItself() {
        LoadFailure f = OwnCrash.in(BEFORE + "2026-12-27 20:14:03.512 FATAL [Crash] === CRASH ===\nSystem.OutOfMemoryException: no\n"
                + "2026-12-27 20:14:03.600 ERROR [Mods] System.FormatException: no\n   at Some.Mod.Unload()\n");
        assertEquals("OutOfMemoryException", f.where());
    }

    @Test public void theLastOfTwo() {
        assertEquals("InvalidOperationException in Engine.Sound.Device.Open",
                OwnCrash.in("=== CRASH ===\nSystem.FormatException: no\n2026-12-27 20:14:03.512 FATAL [Crash] === CRASH ===\n" + SOUND).where());
    }

    @Test public void nothingToSay() {
        for (String s : new String[] { null, "", BEFORE, "=== CRASH ===", "=== CRASH ===\nCrash report written to: /x/crash.txt\n" })
            assertNull(OwnCrash.in(s));
    }
}
