package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

import android.app.ApplicationExitInfo;

import org.junit.Test;

import java.util.List;

public class OpeningsTest {
    @Test public void theFileCountsOnlyForThisVersion() {
        assertEquals(5000, Openings.since("5000|408", 408, 9000));
        assertEquals(0, Openings.since("5000|407", 408, 9000));
        assertEquals("the clock was set back", 0, Openings.since("9500|408", 408, 9000));
        for (String s : new String[]{"", "|", "x|408", "5000", "5000|", "5000|408|1"}) assertEquals(s, 0, Openings.since(s, 408, 9000));
    }

    @Test public void onlyCrashesAreFailedOpenings() {
        assertEquals(0, Openings.failed(List.of()));
        assertEquals(2, Openings.failed(List.of(new int[]{13, ApplicationExitInfo.REASON_CRASH_NATIVE},
                new int[]{12, ApplicationExitInfo.REASON_USER_REQUESTED}, new int[]{11, ApplicationExitInfo.REASON_CRASH})));
        assertEquals(0, Openings.failed(List.of(new int[]{13, ApplicationExitInfo.REASON_LOW_MEMORY},
                new int[]{12, ApplicationExitInfo.REASON_OTHER}, new int[]{11, ApplicationExitInfo.REASON_PACKAGE_UPDATED})));
    }

    @Test public void oneCrashNotedTwiceIsOne() {
        assertEquals(1, Openings.failed(List.of(new int[]{5874, ApplicationExitInfo.REASON_CRASH}, new int[]{5874, ApplicationExitInfo.REASON_CRASH})));
    }
}
