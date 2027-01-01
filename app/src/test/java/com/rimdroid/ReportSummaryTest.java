package com.rimdroid;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ReportSummaryTest {
    private static final String PKG = "com.rimverse.mobile";

    @Test
    public void onlyTheAppsOwnProcessesCount() {
        assertTrue(ReportSummary.isOurs(PKG, PKG));
        assertTrue(ReportSummary.isOurs(PKG, PKG + ":clr"));
        assertTrue(ReportSummary.isOurs(PKG, null));   // Android gave no name
        assertFalse(ReportSummary.isOurs(PKG, "lshal"));
        assertFalse(ReportSummary.isOurs(PKG, "/system/bin/lshal"));
        assertFalse(ReportSummary.isOurs(PKG, PKG + ".test"));
    }
}
