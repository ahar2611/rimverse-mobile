package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;

import org.junit.Test;

import java.util.Arrays;

/** What makes a colony heavy goes into the game's own result, and only there. */
public class ColonyLoadTest {
    private static JsonObject record(DeviceResults.Session s, String input, int... colony) {
        JsonObject o = new JsonObject();
        s.colony(o, colony, input);
        return o;
    }

    @Test public void allOfIt() {
        DeviceResults.Session s = new DeviceResults.Session();
        s.battery(314, true);
        s.battery(386, true);
        s.battery(352, true);
        assertEquals("{\"colonists\":9,\"mapSize\":250,\"colonyDay\":41,\"animals\":12,\"items\":830,\"saveKb\":6120,"
                + "\"stepUs\":4300,\"batteryMaxC\":39,\"input\":\"touch\"}", record(s, "touch", 9, 250, 41, 12, 830, 6120, 4300).toString());
    }

    @Test public void anOlderModLeavesThemOut() {
        assertEquals("{\"colonists\":3,\"mapSize\":200}",
                record(new DeviceResults.Session(), null, 3, 200, -1, -1, -1, -1, -1).toString());
        assertEquals("{}", record(new DeviceResults.Session(), null, -1, -1, -1, -1, -1, -1, -1).toString());
    }

    @Test public void noAnimalsIsAnAnswerNoDayIsNone() {
        assertEquals("{\"animals\":0,\"items\":0}", record(new DeviceResults.Session(), null, 0, 0, 0, 0, 0, 0, 0).toString());
    }

    @Test public void theBatteryCountsOnlyInAColony() {
        DeviceResults.Session s = new DeviceResults.Session();
        s.battery(450, false);
        s.battery(0, true);      // the phone doesn't say
        s.battery(-400, true);
        s.battery(3100, true);   // one that counts in other units
        assertFalse(record(s, null).has("batteryMaxC"));
        s.battery(296, true);
        assertEquals(30, record(s, null).get("batteryMaxC").getAsInt());
    }

    /** Reports are posted where everybody can read them. */
    @Test public void neverInAReport() {
        for (String k : DeviceResults.COLONY) assertFalse(k, Arrays.asList(DeviceResults.IN_REPORTS).contains(k));
        DeviceResults.Session s = new DeviceResults.Session();
        s.battery(300, true);
        JsonObject o = record(s, "mouse", 1, 1, 1, 1, 1, 1, 1);
        for (String k : DeviceResults.COLONY) assertTrue(k, o.has(k));   // the names of the record and of what is sent agree
        assertEquals(DeviceResults.COLONY.length + 2, o.size());
    }
}
