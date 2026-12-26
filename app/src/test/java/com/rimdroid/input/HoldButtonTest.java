package com.rimdroid.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HoldButtonTest {
    private static final float F = 1f / 60f;

    private static HoldButton held() {
        HoldButton b = new HoldButton();
        int opened = 0;
        for (int i = 0; i < 30; i++) if (b.frame(true, false, F) == HoldButton.Did.OPEN) opened++;
        assertEquals(1, opened);
        return b;
    }

    @Test public void shortPressIsATap() {
        HoldButton b = new HoldButton();
        for (int i = 0; i < 6; i++) assertEquals(HoldButton.Did.NOTHING, b.frame(true, false, F));
        assertEquals(HoldButton.Did.TAP, b.frame(false, false, F));
        assertEquals(HoldButton.Did.NOTHING, b.frame(false, false, F));
    }

    @Test public void lettingGoTakes() {
        HoldButton b = held();
        assertTrue(b.open());
        assertEquals(HoldButton.Did.TAKE, b.frame(false, false, F));
        assertFalse(b.open());
        assertTrue(b.waitsForSticks(1f, 0f, 0f, 0f));
        assertFalse(b.waitsForSticks(0.1f, 0f, 0f, 0f));
        assertFalse(b.waitsForSticks(1f, 0f, 0f, 0f));
    }

    @Test public void backClosesAndNothingElse() {
        HoldButton b = held();
        assertEquals(HoldButton.Did.CLOSE, b.frame(true, true, F));
        assertTrue(b.swallowsBack(true));
        for (int i = 0; i < 60; i++) assertEquals(HoldButton.Did.NOTHING, b.frame(true, true, F));
        assertEquals(HoldButton.Did.NOTHING, b.frame(false, true, F));
        assertTrue(b.swallowsBack(true));
        b.frame(false, false, F);
        assertFalse(b.swallowsBack(true));
    }

    @Test public void droppedControllerClosesOnce() {
        HoldButton b = held();
        assertTrue(b.drop());
        assertFalse(b.drop());
        assertEquals(HoldButton.Did.NOTHING, b.frame(false, false, F));
    }

    @Test public void eighthsGoClockwiseFromTheTop() {
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            assertEquals(i, HoldButton.eighth((float) Math.sin(a), (float) -Math.cos(a), HoldButton.MIDDLE));
        }
        assertEquals(HoldButton.MIDDLE, HoldButton.eighth(0.3f, 0.3f, HoldButton.MIDDLE));
        assertEquals(3, HoldButton.eighth(0.3f, 0.3f, 3));
        assertEquals(HoldButton.MIDDLE, HoldButton.eighth(0.1f, 0.1f, 3));
    }

    @Test public void aBorderDoesNotFlicker() {
        double a = 0.55 * Math.PI / 4;
        float x = (float) Math.sin(a), y = (float) -Math.cos(a);
        assertEquals(0, HoldButton.eighth(x, y, 0));
        assertEquals(1, HoldButton.eighth(x, y, 1));
        assertEquals(1, HoldButton.eighth(x, y, HoldButton.MIDDLE));
        // Over the top, from the last to the first.
        assertEquals(7, HoldButton.eighth((float) Math.sin(-a), y, 7));
        assertEquals(0, HoldButton.eighth((float) Math.sin(-a), y, 0));
    }
}
