package com.rimdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DownloadTriesTest {
    // The library's own words (DepotDownloader 1.8.0).
    private static final String NOT_OURS = "ContentDownloaderException: App 294100 (RimWorld) is not available from this account.";
    private static final String TIMEOUT = "AsyncJobFailedException: null";

    @Test public void threeAttemptsThatBringNothing() {
        DownloadTries t = new DownloadTries();
        assertEquals(5_000, t.failed(TIMEOUT, false));
        assertEquals(15_000, t.failed(TIMEOUT, false));
        assertEquals(-1, t.failed(TIMEOUT, false));
    }

    @Test public void whatBringsSomethingGoesOnButNotForever() {
        DownloadTries t = new DownloadTries();
        assertEquals(5_000, t.failed(TIMEOUT, false));
        assertEquals(15_000, t.failed(TIMEOUT, false));
        for (int i = 3; i < DownloadTries.MOST; i++) assertEquals(5_000, t.failed(TIMEOUT, true));
        assertEquals(-1, t.failed(TIMEOUT, true));
    }

    @Test public void steamsNoIsAskedForTwice() {
        DownloadTries t = new DownloadTries();
        assertEquals(5_000, t.failed(NOT_OURS, false));
        assertEquals(-1, t.failed(NOT_OURS, false));

        DownloadTries late = new DownloadTries();
        late.failed(NOT_OURS, false);
        assertEquals("something else the second time", 15_000, late.failed(TIMEOUT, false));
    }

    @Test public void aFullPhoneIsNotTriedAgain() {
        assertEquals(-1, new DownloadTries().failed("IOException: write failed: ENOSPC (No space left on device)", true));
    }

    @Test public void onlySteamsNoMeansAnotherAccount() {
        assertTrue(DownloadTries.notOurs(SteamDownloadSpike.FAILED + " after 2 attempt(s): " + NOT_OURS));
        assertTrue("our own words for it", DownloadTries.notOurs("IOException: RimWorld is not available from this account"));
        assertFalse(DownloadTries.notOurs("IOException: Steam didn't hand out RimWorld's own part"));
        assertFalse(DownloadTries.notOurs(SteamDownloadSpike.FAILED + " after 3 attempt(s): " + TIMEOUT));
        assertFalse(DownloadTries.notOurs("Download cancelled."));
        assertFalse(DownloadTries.notOurs(null));
    }

    @Test public void aFailureWithoutAReason() {
        assertEquals(5_000, new DownloadTries().failed(null, false));
    }
}
