package com.rimdroid.premium;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** When the question about save sync comes up. */
public class SaveSyncAskTest {
    @Test public void rightAfterASignIn() {
        assertTrue(SaveSyncAsk.due(true, false, true, false));
    }

    @Test public void onlyOnce() {
        assertFalse(SaveSyncAsk.due(true, true, true, false));
    }

    @Test public void notToThoseWhoWereSignedInAlready() {
        assertFalse(SaveSyncAsk.due(false, false, true, false));
    }

    @Test public void notWhenItIsOnOrTheyAreSignedOutAgain() {
        assertFalse(SaveSyncAsk.due(true, false, true, true));
        assertFalse(SaveSyncAsk.due(true, false, false, false));
    }
}
