package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import com.google.gson.JsonObject;

import org.junit.Test;

/** Which seconds of a game say how fast the phone is. */
public class GameRateTest {
    private static final int OWN = DeviceResults.Session.OWN, EASED = DeviceResults.Session.EASED, PAUSED = DeviceResults.Session.PAUSED;

    private static void run(DeviceResults.Session s, int seconds, int fps, int ranAt) {
        for (int i = 0; i < seconds; i++) s.count(fps, fps, ranAt);
    }

    private static JsonObject rates(DeviceResults.Session s) {
        JsonObject o = new JsonObject();
        s.rates(o, PerfPreset.BALANCED);
        return o;
    }

    @Test public void pausesDontMakeThePhoneLookSlow() {
        DeviceResults.Session s = new DeviceResults.Session();
        run(s, 300, 58, OWN);
        run(s, 600, 30, PAUSED);
        JsonObject o = rates(s);
        assertEquals(58, o.get("fpsAvg").getAsDouble(), 0.01);
        assertEquals(58, o.get("fps1Low").getAsDouble(), 0.01);
        assertEquals("Balanced", o.get("preset").getAsString());
    }

    @Test public void easingOffDoesntEither() {
        DeviceResults.Session s = new DeviceResults.Session();
        run(s, 60, 57, OWN);
        run(s, 600, 30, EASED);
        assertEquals(57, rates(s).get("fpsAvg").getAsDouble(), 0.01);
    }

    @Test public void easedOffAllAlongIsAGameOnBattery() {
        DeviceResults.Session s = new DeviceResults.Session();
        run(s, 10, 57, OWN);
        run(s, 600, 29, EASED);
        JsonObject o = rates(s);
        assertEquals(29, o.get("fpsAvg").getAsDouble(), 0.01);
        assertEquals("Battery", o.get("preset").getAsString());
    }

    @Test public void pausedNearlyAllTheTimeSaysNothing() {
        DeviceResults.Session s = new DeviceResults.Session();
        run(s, 20, 57, OWN);
        run(s, 600, 30, PAUSED);
        JsonObject o = rates(s);
        assertFalse(o.has("fpsAvg"));
        assertFalse(o.has("fps1Low"));
        assertEquals("Balanced", o.get("preset").getAsString());
    }

    @Test public void whichSecondsCountAsSlower() {
        assertEquals(OWN, PerfPreset.ranAt(false, false, 60, 60));
        assertEquals(PAUSED, PerfPreset.ranAt(true, false, 30, 60));
        assertEquals(OWN, PerfPreset.ranAt(true, false, 60, 60));   // the screen has nothing slower
        assertEquals(EASED, PerfPreset.ranAt(false, true, 30, 60));
        assertEquals(EASED, PerfPreset.ranAt(false, true, 30, 0));  // Smooth has no cap
        assertEquals(OWN, PerfPreset.ranAt(false, true, 30, 30));   // Battery eased off is still Battery
    }
}
