package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.ActivityManager.RunningAppProcessInfo;
import android.app.ApplicationExitInfo;

import com.google.gson.JsonObject;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** What the launcher writes down before it closes, and what the next start makes of it. */
public class LauncherCrashTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static Throwable at(Throwable t, String... frames) {
        StackTraceElement[] all = new StackTraceElement[frames.length];
        for (int i = 0; i < frames.length; i++) {
            int dot = frames[i].lastIndexOf('.');
            all[i] = new StackTraceElement(frames[i].substring(0, dot), frames[i].substring(dot + 1), "X.java", i + 1);
        }
        t.setStackTrace(all);
        return t;
    }

    @Test public void theCauseAndOurOwnCodeAreNamed() {
        Throwable cause = at(new NullPointerException("x"), "java.util.Objects.requireNonNull",
                "com.rimdroid.premium.ModsPage$State.lambda$refresh$3", "android.os.Handler.handleCallback");
        Throwable t = new RuntimeException("while doing it", cause);
        LauncherCrash c = LauncherCrash.read(LauncherCrash.write(1234L, "mods", "rd-mods", t));
        assertEquals("ModsPage.refresh", c.where);
        assertEquals("Launcher: NullPointerException in ModsPage.refresh (mods)", c.summary);
        assertEquals(1234L, c.at);
        JsonObject o = c.json();
        assertEquals("LAUNCHER_CRASH", o.get("reason").getAsString());
        assertEquals("1970-01-01T00:00:01Z", o.get("at").getAsString());
        JsonObject report = new JsonObject();
        assertFalse(LauncherCrash.isIn(report));
        report.add("crash", o);
        assertTrue(LauncherCrash.isIn(report));
        JsonObject game = new JsonObject();
        game.addProperty("reason", "CRASH_NATIVE");
        report.add("crash", game);
        assertFalse(LauncherCrash.isIn(report));
    }

    @Test public void withoutOurOwnCodeTheFirstLineCounts() {
        assertEquals("View.draw", LauncherCrash.where(at(new IllegalStateException(), "android.view.View.draw", "android.os.Looper.loop")));
        assertEquals("", LauncherCrash.where(at(new OutOfMemoryError())));
    }

    @Test public void keptWhileTheProcessGoes() throws Exception {
        File dir = tmp.newFolder();
        LauncherCrash.page = "settings";
        LauncherCrash.keep(dir, "main", new IllegalStateException("a | b\nc"));
        String s = new String(Files.readAllBytes(dir.listFiles()[0].toPath()), StandardCharsets.UTF_8);
        LauncherCrash c = LauncherCrash.read(s);
        assertEquals("LauncherCrashTest.keptWhileTheProcessGoes", c.where);
        assertTrue(s.contains("\nthread main\n"));
        assertTrue(s.contains("a | b\nc"));
        LauncherCrash.keep(new File(dir, "missing"), "main", new Error());   // says nothing, throws nothing
        LauncherCrash.page = "";
    }

    @Test public void anEndlessStackStaysSmallAndKeepsBothEnds() {
        String[] frames = new String[4000];
        for (int i = 0; i < frames.length; i++) frames[i] = "com.rimdroid.premium.PdUi.need" + i;
        String s = LauncherCrash.write(1, "", "main", at(new StackOverflowError(), frames));
        assertTrue(s.length() < 70_000);
        assertTrue(s.contains("PdUi.need0(") && s.contains("PdUi.need3999("));
        assertEquals(80, LauncherCrash.summary("An exception with a very long name of its own", "AClassWithALongName.aMethodWithAnEvenLongerName", "mods").length());
    }

    @Test public void onlyRealCrashesCount() {
        int front = RunningAppProcessInfo.IMPORTANCE_FOREGROUND, back = RunningAppProcessInfo.IMPORTANCE_CACHED;
        assertEquals("LAUNCHER_CRASH", LauncherCrash.reason(ApplicationExitInfo.REASON_CRASH, back));
        assertEquals("LAUNCHER_CRASH_NATIVE", LauncherCrash.reason(ApplicationExitInfo.REASON_CRASH_NATIVE, front));
        assertEquals("LAUNCHER_ANR", LauncherCrash.reason(ApplicationExitInfo.REASON_ANR, front));
        assertNull(LauncherCrash.reason(ApplicationExitInfo.REASON_ANR, back));
        assertNull(LauncherCrash.reason(ApplicationExitInfo.REASON_LOW_MEMORY, front));
        assertNull(LauncherCrash.reason(ApplicationExitInfo.REASON_USER_REQUESTED, front));
        assertNull(LauncherCrash.reason(ApplicationExitInfo.REASON_EXIT_SELF, front));
    }

    @Test public void aBrokenFileIsNothing() {
        assertNull(LauncherCrash.read(""));
        assertNull(LauncherCrash.read("no line about it\nstack"));
        assertNull(LauncherCrash.read("when|mods|X.y|Error\nstack"));
    }

    @Test public void aPageThatFailedIsOfferedAtOnceWithoutAFile() {
        LauncherCrash.page = "mods";
        LauncherCrash c = LauncherCrash.of(new IllegalStateException("x"));
        assertTrue(c.caught);
        assertTrue(c.open(null));
        assertEquals("LAUNCHER_CRASH", c.reason);
        assertTrue(c.summary, c.summary.startsWith("Launcher: IllegalStateException in LauncherCrashTest."));
        assertTrue(c.summary, c.summary.contains("(mods)") || c.summary.length() == 80);
    }
}
