package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public class MobileUiUpdateTest {
    private static final Set<String> NONE = Collections.emptySet();

    @Test
    public void tagVersion() {
        assertEquals("0.4.7", MobileUiUpdate.tagVersion("mod-0.4.7@1a2b3c4d5e6f"));
        assertEquals("0.4.7", MobileUiUpdate.tagVersion("mod-0.4.7"));
        assertEquals("0.4.10", MobileUiUpdate.tagVersion(" mod-0.4.10@abc\n"));
        assertNull(MobileUiUpdate.tagVersion("main@1a2b3c4d5e6f"));   // test builds follow a branch
        assertNull(MobileUiUpdate.tagVersion("mod-0.4.7-beta@abc"));
        assertNull(MobileUiUpdate.tagVersion(null));
    }

    @Test
    public void wantedOnlyWhenNewerThanTheApk() {
        assertTrue(MobileUiUpdate.wanted("0.4.8", 0, "mod-0.4.7@abc", 405, NONE));
        assertTrue(MobileUiUpdate.wanted("0.4.10", 0, "mod-0.4.9@abc", 405, NONE));
        assertFalse(MobileUiUpdate.wanted("0.4.7", 0, "mod-0.4.7@abc", 405, NONE));   // the APK caught up
        assertFalse(MobileUiUpdate.wanted("0.4.6", 0, "mod-0.4.7@abc", 405, NONE));
        assertFalse(MobileUiUpdate.wanted(null, 0, "mod-0.4.7@abc", 405, NONE));      // pulled
    }

    @Test
    public void wantedRespectsLauncherVersionBranchBuildsAndBadCopies() {
        assertFalse(MobileUiUpdate.wanted("0.4.8", 406, "mod-0.4.7@abc", 405, NONE));
        assertTrue(MobileUiUpdate.wanted("0.4.8", 405, "mod-0.4.7@abc", 405, NONE));
        assertFalse(MobileUiUpdate.wanted("0.4.8", 0, "main@abc", 405, NONE));
        assertFalse(MobileUiUpdate.wanted("0.4.8", 0, null, 405, NONE));
        assertFalse(MobileUiUpdate.wanted("0.4.8; rm", 0, "mod-0.4.7@abc", 405, NONE));
        Set<String> bad = new HashSet<>(Collections.singleton("0.4.8"));
        assertFalse(MobileUiUpdate.wanted("0.4.8", 0, "mod-0.4.7@abc", 405, bad));
        assertTrue(MobileUiUpdate.wanted("0.4.9", 0, "mod-0.4.7@abc", 405, bad));
    }

    @Test
    public void useDownload() {
        assertTrue(MobileUiUpdate.useDownload("0.4.8", "mod-0.4.7@abc", NONE));
        assertFalse(MobileUiUpdate.useDownload("0.4.8", "mod-0.4.8@abc", NONE));   // a new APK carries it
        assertFalse(MobileUiUpdate.useDownload("0.4.8", "main@abc", NONE));
        assertFalse(MobileUiUpdate.useDownload(null, "mod-0.4.7@abc", NONE));
        assertFalse(MobileUiUpdate.useDownload("0.4.8", "mod-0.4.7@abc", Collections.singleton("0.4.8")));
    }
}
