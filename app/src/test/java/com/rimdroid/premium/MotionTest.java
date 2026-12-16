package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The four springs settle when the motion spec says, and end exactly on their target. */
public class MotionTest {
    @Test public void springsSettleAsSpecified() {
        assertNear(630, Motion.SMOOTH.ms);
        assertNear(440, Motion.SNAPPY.ms);
        assertNear(700, Motion.BOUNCY.ms);
        assertNear(420, Motion.QUICK.ms);
    }

    @Test public void springsStartAtZeroAndEndOnTarget() {
        for (Motion.Spring s : new Motion.Spring[]{Motion.SMOOTH, Motion.SNAPPY, Motion.BOUNCY, Motion.QUICK}) {
            assertEquals(0f, s.getInterpolation(0f), 1e-6f);
            assertEquals(1f, s.getInterpolation(1f), 0f);
        }
    }

    @Test public void bouncyOvershootsALittleQuickNever() {
        float maxBouncy = 0, maxQuick = 0;
        for (int i = 0; i <= 1000; i++) {
            maxBouncy = Math.max(maxBouncy, Motion.BOUNCY.getInterpolation(i / 1000f));
            maxQuick = Math.max(maxQuick, Motion.QUICK.getInterpolation(i / 1000f));
        }
        assertTrue("Bouncy overshoot " + maxBouncy, maxBouncy > 1.04f && maxBouncy < 1.07f);
        assertTrue("Quick overshoot " + maxQuick, maxQuick <= 1f);
    }

    @Test public void heartbeatIsLubThenSofterDub() {
        assertEquals(1f, Motion.beat(140), 0.01f);
        assertEquals(0.7f, Motion.beat(380), 0.01f);
        assertTrue(Motion.beat(900) < 0.01f);
        assertEquals(Motion.beat(140), Motion.beat(140 + Motion.BEAT_MS), 1e-6f);
    }

    private static void assertNear(long want, long got) {
        assertTrue("settles in " + got + " ms, spec " + want, Math.abs(got - want) <= 15);
    }
}
