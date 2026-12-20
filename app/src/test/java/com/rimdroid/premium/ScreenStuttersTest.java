package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.Test;

import java.lang.reflect.Method;

/** X9 stutters by screen: each stutter counts against the screen that was up when its slow frame began. */
public class ScreenStuttersTest {
    private static final long S = 1_000_000_000L;

    private static JsonArray top(DeviceResults.Session s) throws Exception {
        Method m = DeviceResults.Session.class.getDeclaredMethod("topScreens");
        m.setAccessible(true);
        return (JsonArray) m.invoke(s);
    }

    private static JsonObject row(JsonArray a, String screen) {
        for (int i = 0; i < a.size(); i++) {
            JsonObject o = a.get(i).getAsJsonObject();
            if (o.get("screen").getAsString().equals(screen)) return o;
        }
        return null;
    }

    @Test public void stutterGoesToTheScreenWhereItBegan() throws Exception {
        DeviceResults.Session s = new DeviceResults.Session();
        long[] starts = new long[64];
        // First read: the menu is named; nothing is counted yet (no earlier tick).
        s.screens(10 * S, new long[] { 9 * S }, new String[] { "map" }, 0, starts, true);
        // Next second: the world map opens at 10.5 s; a stutter began at 10.2 s (still on the map),
        // another at 10.8 s (on the world map).
        starts[0] = 10 * S + S / 5;
        starts[1] = 10 * S + 4 * S / 5;
        s.screens(11 * S, new long[] { 10 * S + S / 2 }, new String[] { "world" }, 2, starts, true);
        // 60 more seconds on the world map with one stutter.
        starts[2] = 30 * S;
        s.screens(71 * S, new long[0], new String[0], 3, starts, true);
        JsonArray a = top(s);
        assertEquals("world", a.get(0).getAsJsonObject().get("screen").getAsString());
        assertEquals(2, row(a, "world").get("stutters").getAsLong());
        assertEquals(1, row(a, "map").get("stutters").getAsLong());
        assertEquals(1.0, row(a, "world").get("min").getAsDouble(), 0.05);
    }

    @Test public void notCountedSecondsAndOldModsLeaveNothing() throws Exception {
        DeviceResults.Session s = new DeviceResults.Session();
        long[] starts = new long[64];
        s.screens(10 * S, new long[0], new String[0], 0, starts, true);
        starts[0] = 10 * S + S / 2;
        s.screens(11 * S, new long[0], new String[0], 1, starts, true);   // no tag ever named
        assertNull(top(s));
        s.screens(12 * S, new long[] { 11 * S }, new String[] { "trade" }, 1, starts, false);
        starts[1] = 12 * S + S / 2;
        s.pause();
        s.screens(13 * S, new long[0], new String[0], 2, starts, true);   // first after a pause: not counted
        assertNull(top(s));
    }

    @Test public void screenNamesAndMostLine() {
        assertEquals("World map", DeviceResults.screenName("world"));
        assertEquals("Dialog_Trade window", DeviceResults.screenName("window:Dialog_Trade"));
        assertEquals("Mod window (a.b)", DeviceResults.screenName("mod:a.b"));
        JsonObject s = new JsonObject();
        JsonArray a = new JsonArray();
        JsonObject r = new JsonObject();
        r.addProperty("screen", "world");
        r.addProperty("stutters", 12);
        r.addProperty("min", 1.0);
        a.add(r);
        s.add("stuttersByScreen", a);
        assertEquals("World map (12/min)", DeviceResults.mostStutters(s));
    }

    @Test public void mostLineSkipsLoadingAndShortStops() {
        // check-1220x9 on emulator 5554: loading tied the map on count in 0.1 min.
        JsonObject s = new JsonObject();
        JsonArray a = new JsonArray();
        String[][] rows = { { "map", "6", "3.5" }, { "loading", "6", "0.1" }, { "world", "2", "1.6" },
                { "window:Dialog_Trade", "3", "0.2" } };
        for (String[] r : rows) {
            JsonObject o = new JsonObject();
            o.addProperty("screen", r[0]);
            o.addProperty("stutters", Long.parseLong(r[1]));
            o.addProperty("min", Double.parseDouble(r[2]));
            a.add(o);
        }
        s.add("stuttersByScreen", a);
        assertEquals("Colony map (1.7/min)", DeviceResults.mostStutters(s));
    }
}
