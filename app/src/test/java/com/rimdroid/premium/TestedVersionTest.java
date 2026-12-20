package com.rimdroid.premium;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Our "Works on phone" check holds for the Workshop version we tested, not the updates after it. */
public class TestedVersionTest {
    @Test
    public void aNewerWorkshopVersionIsUpdatedSinceTested() {
        ModNotes.Notes notes = new ModNotes.Notes();
        notes.tested.add("1");
        notes.tested.add("2");
        notes.testedAt.put("1", 1_000_000L);
        // The tested version itself, or an unknown version: our check still counts.
        assertTrue(notes.testedNow("1", 1_000_000L));
        assertTrue(notes.testedNow("1", 0L));
        // A minute of slack, then a newer update no longer counts as tested.
        assertTrue(notes.testedNow("1", 1_000_050L));
        assertTrue(notes.updatedSince("1", 1_000_100L));
        assertFalse(notes.testedNow("1", 1_000_100L));
        // No recorded version: tested as before.
        assertTrue(notes.testedNow("2", 2_000_000L));
        // Never tested: never "updated since tested".
        assertFalse(notes.updatedSince("3", 2_000_000L));
        assertFalse(notes.testedNow("3", 0L));
    }
}
