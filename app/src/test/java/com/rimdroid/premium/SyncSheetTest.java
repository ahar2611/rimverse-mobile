package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

import com.rimdroid.premium.SyncSheet.Line;

import org.junit.Test;

/** What the row of one cloud says in "Sync saves". */
public class SyncSheetTest {
    @Test public void theTimeOfTheLastSync() {
        assertEquals(Line.SYNCED, SyncSheet.line(true, true, false, false, 5));
        // Switched off, it still says when the saves were the same the last time.
        assertEquals(Line.SYNCED, SyncSheet.line(true, false, false, false, 5));
        assertEquals(Line.NOTHING, SyncSheet.line(true, true, false, false, 0));
    }

    @Test public void onlyACloudThatIsOnTakesPart() {
        assertEquals(Line.RUNS, SyncSheet.line(true, true, true, false, 5));
        assertEquals(Line.SYNCED, SyncSheet.line(true, false, true, false, 5));
        assertEquals(Line.FAILED, SyncSheet.line(true, true, false, true, 5));
        assertEquals(Line.SYNCED, SyncSheet.line(true, false, false, true, 5));
    }

    @Test public void anEndedSignInComesFirst() {
        assertEquals(Line.SIGN_IN, SyncSheet.line(false, true, true, true, 5));
    }
}
