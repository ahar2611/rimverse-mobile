package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class HeatForecastTest {
    private static final float[] S25 = {120f, 60f}, ONE_PLUS = {60f, 90f, 120.00001f};
    private final HeatForecast heat = new HeatForecast();
    private long now = 1000;

    private int read(float headroom, float moderate) { return heat.update(headroom, moderate, 90, now += 10_000); }

    private int read(float headroom, int times) {
        int cap = -1;
        for (int i = 0; i < times; i++) cap = read(headroom, 0.9f);
        return cap;
    }

    @Test public void aWarmPhoneKeepsItsFrames() {
        for (int i = 0; i < 100; i++) assertEquals(0, read(0.8f, Float.NaN));   // the S25 Ultra after loading
    }

    @Test public void thePhonesOwnLineCounts() {
        assertEquals(0.87f, HeatForecast.line(0.9f), 0.001f);
        assertEquals(0.92f, HeatForecast.line(Float.NaN), 0.001f);
        assertEquals(0.92f, HeatForecast.line(0f), 0.001f);
        read(0.88f, 0.9f);
        assertEquals(90, read(0.88f, 0.9f));
    }

    @Test public void oneHighReadingIsNotEnough() {
        assertEquals(0, read(1.1f, 0.9f));
        assertEquals(0, read(0.8f, 0.9f));
        assertEquals(0, read(1.1f, 0.9f));
        assertEquals(90, read(0.88f, 0.9f));
    }

    @Test public void sixtyOnlyWhenNinetyWasNotEnough() {
        assertEquals(90, read(0.88f, 2));
        assertEquals(90, read(0.88f, 5));           // 50 s: the step hasn't shown yet
        assertEquals(60, read(0.88f, 1));
        assertEquals(60, read(1.2f, 100));          // never below
    }

    @Test public void ninetyStaysWhenItHelps() {
        assertEquals(90, read(0.88f, 2));
        assertEquals(90, read(0.86f, 100));
    }

    @Test public void soCloseToHotItIsSixtyAtOnce() {
        assertEquals(60, read(0.95f, 2));
        heat.reset();
        assertEquals(90, read(0.88f, 2));
        assertEquals(60, read(0.92f, 2));           // still inside the minute
    }

    @Test public void comesBackStepByStep() {
        assertEquals(60, read(0.95f, 2));
        assertEquals(60, read(0.82f, 1));           // a little cooler: stays
        assertEquals(60, read(0.79f, 6));           // 0 to 50 s
        assertEquals(90, read(0.79f, 1));           // 60 s
        assertEquals(90, read(0.79f, 6));
        assertEquals(0, read(0.79f, 1));
    }

    @Test public void warmInBetweenStartsTheMinuteAgain() {
        read(0.95f, 2);
        assertEquals(60, read(0.7f, 5));
        assertEquals(60, read(0.85f, 1));
        assertEquals(60, read(0.7f, 6));
        assertEquals(90, read(0.7f, 1));
    }

    @Test public void waitsLongerWhenUpWasTooSoon() {
        read(0.88f, 2);
        assertEquals(0, read(0.79f, 7));            // up after a minute
        assertEquals(90, read(0.88f, 2));           // and down again at once
        assertEquals(90, read(0.79f, 12));          // now two minutes
        assertEquals(0, read(0.79f, 1));
        read(0.8f, 40);                             // held for longer than five minutes: a minute again
        assertEquals(90, read(0.88f, 2));
        assertEquals(0, read(0.79f, 7));
    }

    @Test public void neverWaitsLongerThanTenMinutes() {
        for (int i = 0; i < 8; i++) {
            assertEquals(90, read(0.88f, 2));
            while (read(0.79f, 1) != 0) { }
        }
        read(0.88f, 2);
        assertEquals(90, read(0.79f, 60));
        assertEquals(0, read(0.79f, 1));
    }

    @Test public void aNinetyScreenGoesStraightToSixty() {
        heat.update(0.88f, 0.9f, 0, now += 10_000);
        assertEquals(60, heat.update(0.88f, 0.9f, 0, now += 10_000));
        for (int i = 0; i < 6; i++) assertEquals(60, heat.update(0.79f, 0.9f, 0, now += 10_000));
        assertEquals(0, heat.update(0.79f, 0.9f, 0, now += 10_000));
    }

    @Test public void theMiddleIsTheScreensOwnRate() {
        assertEquals(90, HeatForecast.middle(S25, 120));
        assertEquals(90, HeatForecast.middle(ONE_PLUS, 120));
        assertEquals(96, HeatForecast.middle(new float[] {120f, 96f, 80f, 60f}, 120));
        assertEquals(0, HeatForecast.middle(ONE_PLUS, 90));     // the screen's fastest, or the player's own cap
        assertEquals(0, HeatForecast.middle(S25, 60));
    }

    @Test public void onlyFramesAboveTheCapGo() {
        assertEquals(60, HeatForecast.frames(0, 60));     // Smooth: no cap of its own
        assertEquals(90, HeatForecast.frames(0, 90));
        assertEquals(60, HeatForecast.frames(90, 60));
        assertEquals(60, HeatForecast.frames(60, 90));
        assertEquals(30, HeatForecast.frames(30, 60));    // Battery stays Battery
        assertEquals(0, HeatForecast.frames(0, 0));
        assertEquals(90, HeatForecast.frames(90, 0));
    }

    @Test public void noReadingChangesNothing() {
        read(0.88f, 1);
        assertEquals(0, read(Float.NaN, 0.9f));
        assertEquals(90, read(0.88f, 1));
        assertEquals(90, read(Float.NaN, 0.9f));
        assertEquals(0, heat.reset());
        assertEquals(0, read(0.88f, 1));
    }
}
