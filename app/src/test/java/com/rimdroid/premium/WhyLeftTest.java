package com.rimdroid.premium;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Who gets "What made you stop?" (D17): only a very short first game, once. */
public class WhyLeftTest {
    @Test
    public void aShortFirstGameIsAsked() {
        assertTrue(DeviceResults.whyLeftDue(true, false, 0, false, false));
        assertTrue(DeviceResults.whyLeftDue(true, false, 2, false, false));
    }

    @Test
    public void threeMinutesAndMoreAreNot() {
        assertFalse(DeviceResults.whyLeftDue(true, false, 3, false, false));
        assertFalse(DeviceResults.whyLeftDue(true, false, 40, false, false));
    }

    @Test
    public void notAfterALongGameACrashOrAnEarlierAsk() {
        assertFalse(DeviceResults.whyLeftDue(true, false, 2, true, false));
        assertFalse(DeviceResults.whyLeftDue(true, true, 2, false, false));
        assertFalse(DeviceResults.whyLeftDue(true, false, 2, false, true));
    }

    @Test
    public void aGameAlreadySeenIsNot() {
        assertFalse(DeviceResults.whyLeftDue(false, false, 2, false, false));
    }
}
