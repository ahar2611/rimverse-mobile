package com.rimdroid;

import static com.rimdroid.SteamCloudSpike.allSent;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** When this phone's saves count as being in Steam Cloud: only then is a sync done, and its time moves on. */
public class SteamSentTest {
    @Test public void everythingWentUpOrNothingHadTo() {
        assertTrue(allSent(3, 3, 0, false, false));
        assertTrue(allSent(0, 0, 0, false, false));
    }

    @Test public void aCompleteUploadThatSentNothingIsNoSync() {
        assertFalse("Send complete: 0 uploaded, 3 failed.", allSent(3, 0, 0, false, false));
        assertFalse(allSent(3, 2, 0, false, false));
    }

    @Test public void whatStaysHereIsNoSync() {
        assertFalse("its version in the cloud didn't come down", allSent(0, 0, 1, false, false));
        assertFalse("Steam refused the batch", allSent(3, 3, 0, true, false));
        assertFalse("a game started", allSent(3, 3, 0, false, true));
    }
}
