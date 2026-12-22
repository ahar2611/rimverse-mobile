package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

public class GameTrailTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static final long S = 1_000_000_000L;

    @Test public void memoryKeepsEveryMinuteThenThins() {
        GameTrail t = new GameTrail(1);
        // minute i has i+1 MB, so a point's value tells which minute it is from
        for (int i = 0; i < GameTrail.POINTS; i++) t.memory(i + 1, 5000);
        JsonObject m = t.json().getAsJsonObject("memory");
        assertEquals(1, m.get("everyMin").getAsInt());
        assertEquals(GameTrail.POINTS, m.getAsJsonArray("rssMb").size());
        for (int i = GameTrail.POINTS; i < 1300; i++) {
            t.memory(i + 1, 5000);
            m = t.json().getAsJsonObject("memory");
            int every = m.get("everyMin").getAsInt();
            JsonArray rss = m.getAsJsonArray("rssMb");
            assertTrue(rss.size() <= GameTrail.POINTS);
            assertEquals(rss.size(), m.getAsJsonArray("availMb").size());
            for (int k = 0; k < rss.size(); k++) assertEquals("minute of point " + k, k * every + 1, rss.get(k).getAsInt());
        }
        assertEquals(8, m.get("everyMin").getAsInt());
    }

    @Test public void unknownMemoryIsLeftOut() {
        GameTrail t = new GameTrail(1);
        t.memory(0, 100);
        assertFalse(t.json().has("memory"));
    }

    @Test public void screensHoldTheirSecondsAndTheLastOnes() {
        GameTrail t = new GameTrail(1);
        t.screens(10 * S, new long[] { 10 * S }, new String[] { "map" });
        t.screens(70 * S, new long[] { 40 * S, 60 * S }, new String[] { "trade", "map" });
        t.screens(75 * S, new long[0], new String[0]);
        JsonArray a = t.json().getAsJsonObject("before").getAsJsonArray("screens");
        assertEquals(3, a.size());
        assertEquals("map", a.get(0).getAsJsonObject().get("tag").getAsString());
        assertEquals(30, a.get(0).getAsJsonObject().get("sec").getAsInt());
        assertEquals("trade", a.get(1).getAsJsonObject().get("tag").getAsString());
        assertEquals(20, a.get(1).getAsJsonObject().get("sec").getAsInt());
        assertEquals(15, a.get(2).getAsJsonObject().get("sec").getAsInt());
        // the same screen again is the same stay
        t.screens(80 * S, new long[] { 76 * S }, new String[] { "map" });
        assertEquals(3, t.json().getAsJsonObject("before").getAsJsonArray("screens").size());
        for (int i = 0; i < 20; i++) t.screens((81 + i) * S, new long[] { (81 + i) * S }, new String[] { "window:W" + i });
        a = t.json().getAsJsonObject("before").getAsJsonArray("screens");
        assertEquals(GameTrail.SCREENS, a.size());
        assertEquals("window:W19", a.get(a.size() - 1).getAsJsonObject().get("tag").getAsString());
    }

    @Test public void timeAwayIsNotScreenTime() {
        GameTrail t = new GameTrail(1);
        t.screens(10 * S, new long[] { 10 * S }, new String[] { "map" });
        t.screens(20 * S, new long[0], new String[0]);
        t.pause();
        t.screens(500 * S, new long[0], new String[0]);
        t.screens(505 * S, new long[0], new String[0]);
        assertEquals(15, t.json().getAsJsonObject("before").getAsJsonArray("screens").get(0).getAsJsonObject().get("sec").getAsInt());
    }

    @Test public void onlyWhatTheModSaid() {
        GameTrail t = new GameTrail(1);
        t.state(-2, -1, -1, -1);
        assertFalse(t.json().has("before"));
        t.state(-1, 0, -1, -1);   // no map yet, not saving
        JsonObject b = t.json().getAsJsonObject("before");
        assertFalse(b.has("speed"));
        assertFalse(b.get("saving").getAsBoolean());
        t.state(3, 1, 12, 250);
        b = t.json().getAsJsonObject("before");
        assertEquals(3, b.get("speed").getAsInt());
        assertTrue(b.get("saving").getAsBoolean());
        assertEquals(12, b.get("colonists").getAsInt());
        assertEquals(250, b.get("mapSize").getAsInt());
    }

    @Test public void onDiskAndBackOnlyForItsOwnGame() throws Exception {
        GameTrail t = new GameTrail(5000);
        t.memory(900, 2000);
        t.state(1, 0, 3, 200);
        File f = new File(tmp.getRoot(), "device-results/trail.json");
        assertNull(GameTrail.read(f));
        GameTrail.write(f, t.json().toString());
        JsonObject back = GameTrail.read(f);
        assertTrue(GameTrail.from(back, 5000));
        assertFalse("an older game's", GameTrail.from(back, 5001));
        assertFalse(GameTrail.from(null, 0));
        JsonObject calm = new JsonObject(), crash = new JsonObject();
        GameTrail.addTo(calm, back, false);
        GameTrail.addTo(crash, back, true);
        assertTrue(calm.has("memory"));
        assertFalse(calm.has("before"));
        assertTrue(crash.has("before"));
        assertFalse("not the bot's business", crash.has("start"));
    }
}
