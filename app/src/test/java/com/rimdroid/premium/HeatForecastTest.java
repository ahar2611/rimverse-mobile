package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HeatForecastTest {
    private final HeatForecast heat = new HeatForecast();
    private long now = 1000;

    private boolean read(float headroom, float moderate) { return heat.update(headroom, moderate, now += 10_000); }

    @Test public void aWarmPhoneKeepsItsFrames() {
        for (int i = 0; i < 100; i++) assertFalse(read(0.8f, Float.NaN));   // the S25 Ultra after loading
    }

    @Test public void thePhonesOwnLineCounts() {
        assertEquals(0.87f, HeatForecast.line(0.9f), 0.001f);
        assertEquals(0.92f, HeatForecast.line(Float.NaN), 0.001f);
        assertEquals(0.92f, HeatForecast.line(0f), 0.001f);
        read(0.88f, 0.9f);
        assertTrue(read(0.88f, 0.9f));
    }

    @Test public void oneHighReadingIsNotEnough() {
        assertFalse(read(1.1f, 0.9f));
        assertFalse(read(0.8f, 0.9f));
        assertFalse(read(1.1f, 0.9f));
        assertTrue(read(0.95f, 0.9f));
    }

    @Test public void comesBackAfterAMinuteCooler() {
        read(0.95f, 0.9f);
        assertTrue(read(0.95f, 0.9f));
        assertTrue(read(0.82f, 0.9f));                                      // a little cooler: stays
        for (int i = 0; i < 6; i++) assertTrue(read(0.79f, 0.9f));          // 0 to 50 s
        assertFalse(read(0.79f, 0.9f));                                     // 60 s
    }

    @Test public void warmInBetweenStartsTheMinuteAgain() {
        read(0.95f, 0.9f);
        read(0.95f, 0.9f);
        for (int i = 0; i < 5; i++) assertTrue(read(0.7f, 0.9f));
        assertTrue(read(0.85f, 0.9f));
        for (int i = 0; i < 6; i++) assertTrue(read(0.7f, 0.9f));
        assertFalse(read(0.7f, 0.9f));
    }

    @Test public void onlyFramesAboveSixtyGoWhileWarm() {
        assertEquals(60, HeatForecast.frames(0, true));     // Smooth: no cap of its own
        assertEquals(60, HeatForecast.frames(90, true));
        assertEquals(60, HeatForecast.frames(60, true));
        assertEquals(30, HeatForecast.frames(30, true));    // Battery stays Battery
        assertEquals(0, HeatForecast.frames(0, false));
        assertEquals(90, HeatForecast.frames(90, false));
    }

    @Test public void noReadingChangesNothing() {
        read(0.95f, 0.9f);
        assertFalse(read(Float.NaN, 0.9f));
        assertTrue(read(0.95f, 0.9f));
        assertTrue(read(Float.NaN, 0.9f));
        assertFalse(heat.reset());
        assertFalse(read(0.95f, 0.9f));
    }
}
