package com.rimdroid.premium;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AppVersionsTest {
    @Test public void betasSortBeforeTheirRelease() {
        assertTrue(AppVersions.newer("v0.4.0-beta.2", "0.4.0-beta.1"));
        assertTrue(AppVersions.newer("v0.4.0-beta.10", "0.4.0-beta.9"));
        assertTrue(AppVersions.newer("v0.4.0", "0.4.0-beta.9"));
        assertFalse(AppVersions.newer("v0.4.0-beta.3", "0.4.0"));
        assertFalse(AppVersions.newer("v0.4.0-beta.1", "0.4.0-beta.1"));
        assertTrue(AppVersions.newer("v0.4.1-beta.1", "0.4.0"));
    }

    @Test public void betaSwitchFollowsTheInstalledBuild() {
        assertTrue(AppVersions.isPre("0.4.0-beta.1"));
        assertFalse(AppVersions.isPre("0.4.0"));
        assertFalse(AppVersions.isPre("0.4.0-mobile"));
    }
}
