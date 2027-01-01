package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;

import org.junit.Test;

public class PhoneTestResultTest {
    private static final String HEAD = "sec,part,fps,stutters,speed,memMb,swapMb,freeMb,heat,workUs\n";

    private static String part(String name, int from, int seconds, double fps, int heat) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < seconds; i++)
            b.append(from + i).append(',').append(name).append(',').append(fps).append(",1,1,").append(900 + i).append(",100,").append(500 - i)
                    .append(',').append(heat).append(",12000\n");
        return b.toString();
    }

    private static String played(int heat) {
        return HEAD + part("start", 1, 70, 20, 0) + part("settle", 71, 10, 30, 0) + part("1x", 81, 40, 30, heat)
                + part("3x", 121, 40, 25.04, heat) + part("3x far", 161, 40, 15, heat);
    }

    @Test public void aWholeRun() {
        JsonObject r = PhoneTestResult.read(played(1) + "# look: ok\n# look: ok\n# graphics: 0 0 2 0 -3\n# done\n", "quick", false, false);
        assertEquals("done", r.get("end").getAsString());
        assertEquals(71, r.get("loadSec").getAsInt());
        assertEquals(30, PhoneTestResult.fps(r, "1x"), 0);
        assertEquals(25, PhoneTestResult.fps(r, "3x"), 0);
        assertEquals(3, r.getAsJsonArray("parts").size());   // not the loading, not the settling
        assertEquals(40, r.getAsJsonArray("parts").get(0).getAsJsonObject().get("stutters").getAsInt());
        assertEquals(12000, r.getAsJsonArray("parts").get(0).getAsJsonObject().get("workUs").getAsInt());
        assertEquals(1069, r.get("memMaxMb").getAsInt());
        assertEquals(431, r.get("freeMinMb").getAsInt());
        assertEquals("ok", PhoneTestResult.picture(r));
        assertEquals(2, PhoneTestResult.refused(r));
        assertFalse(r.has("where"));
    }

    @Test public void aCrashSaysWhere() {
        JsonObject r = PhoneTestResult.read(HEAD + part("start", 1, 70, 20, 0) + part("1x", 71, 20, 30, 0) + "91,3x,2", "quick", true, false);
        assertEquals("crash", r.get("end").getAsString());
        assertEquals("1x", r.get("where").getAsString());
        assertEquals(-1, PhoneTestResult.fps(r, "3x"), 0);
        assertNull(PhoneTestResult.picture(r));
        assertEquals(-1, PhoneTestResult.refused(r));
    }

    @Test public void aCrashWhileLoading() {
        JsonObject r = PhoneTestResult.read(HEAD + part("start", 1, 30, 20, 0), "full", true, true);
        assertEquals("memory", r.get("end").getAsString());
        assertEquals("start", r.get("where").getAsString());
        assertFalse(r.has("loadSec"));
    }

    @Test public void theFileWasNeverWritten() {
        assertEquals("crash", PhoneTestResult.read("", "quick", true, false).get("end").getAsString());
        assertEquals("stopped", PhoneTestResult.read("", "quick", false, false).get("end").getAsString());
    }

    /** Our own way to close the game is a kill, which must not count as a crash. */
    @Test public void stoppedOrDoneIsNoCrash() {
        JsonObject r = PhoneTestResult.read(played(0) + "# stopped: heat\n", "quick", true, false);
        assertEquals("stopped", r.get("end").getAsString());
        assertEquals("heat", r.get("why").getAsString());
        assertEquals("done", PhoneTestResult.read(played(0) + "# done\n", "quick", true, true).get("end").getAsString());
        assertEquals("late", PhoneTestResult.read(HEAD + "# no colony\n", "quick", false, false).get("end").getAsString());
    }

    @Test public void onlyTheSameTestIsCompared() {
        JsonObject cool = PhoneTestResult.read(played(0) + "# done\n", "quick", false, false);
        JsonObject before = PhoneTestResult.forLater(cool, "0.4.0-beta.8 (408)", "0.4.26", "quick 1.7.5028 balanced");
        assertTrue(PhoneTestResult.comparable(before, cool, "quick 1.7.5028 balanced"));
        assertFalse(PhoneTestResult.comparable(before, cool, "full 1.7.5028 balanced"));
        assertFalse(PhoneTestResult.comparable(null, cool, "quick 1.7.5028 balanced"));
        JsonObject hot = PhoneTestResult.read(played(2) + "# done\n", "quick", false, false);
        assertFalse(PhoneTestResult.comparable(before, hot, "quick 1.7.5028 balanced"));
        JsonObject crashed = PhoneTestResult.read(played(0), "quick", true, false);
        assertFalse(PhoneTestResult.comparable(before, crashed, "quick 1.7.5028 balanced"));
    }

    private static int[] picture(java.util.function.IntUnaryOperator colour) {
        int[] p = new int[PictureCheck.WIDTH * PictureCheck.HEIGHT];
        for (int i = 0; i < p.length; i++) p[i] = colour.applyAsInt(i);
        return p;
    }

    @Test public void pictures() {
        PictureCheck c = new PictureCheck();
        int[] map = picture(i -> 0xFF000000 | i * 7919);
        assertEquals("ok", c.look(map, true));
        assertEquals("ok", c.look(picture(i -> 0xFF000000 | i * 7907), true));
        assertEquals("ok", c.look(map.clone(), true));
        assertEquals("still", c.look(map.clone(), true));
        assertEquals("ok", c.look(map.clone(), false));   // paused, or another page
        assertEquals("ok", c.look(map.clone(), true));    // so nothing to compare with
        assertEquals("flat", c.look(picture(i -> 0xFFFF00FF), true));
        // The map is black, our buttons at the edge are not.
        assertEquals("black", c.look(picture(i -> i % PictureCheck.WIDTH < 40 ? 0xFFFFFFFF : 0xFF000000), true));
    }
}
