package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

import android.app.ApplicationExitInfo;

import org.junit.Test;

public class OpeningsTest {
    @Test public void theFileCountsOnlyForThisVersion() {
        assertEquals(5000, Openings.since("5000|408", 408, 9000));
        assertEquals(0, Openings.since("5000|407", 408, 9000));
        assertEquals("the clock was set back", 0, Openings.since("9500|408", 408, 9000));
        for (String s : new String[]{"", "|", "x|408", "5000", "5000|", "5000|408|1"}) assertEquals(s, 0, Openings.since(s, 408, 9000));
    }

    @Test public void onlyCrashesAreFailedOpenings() {
        assertEquals(0, Openings.failed(new int[0]));
        assertEquals(2, Openings.failed(new int[]{ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_USER_REQUESTED,
                ApplicationExitInfo.REASON_CRASH}));
        assertEquals(0, Openings.failed(new int[]{ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_OTHER,
                ApplicationExitInfo.REASON_PACKAGE_UPDATED}));
    }
}
