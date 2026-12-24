package com.rimdroid.premium;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Which Harmony stays in the game folder. */
public class HarmonyUpdateTest {
    @Test public void aNewerHarmonyInTheGameFolderStays() {
        assertTrue(HarmonyUpdate.newerStamp("harmony@3.0.5.0", "3.0.4.0"));
        assertTrue(HarmonyUpdate.newerStamp("harmony@3.0.10.0", "3.0.9.0"));
        assertTrue(HarmonyUpdate.newerStamp("harmony@3.0.4.0", null));   // this build carries none
    }

    @Test public void anOlderOrEqualOneIsReplacedAsBefore() {
        assertFalse(HarmonyUpdate.newerStamp("harmony@3.0.4.0", "3.0.5.0"));
        assertFalse(HarmonyUpdate.newerStamp("harmony@3.0.4.0", "3.0.4.0"));
    }

    @Test public void anUnreadableStampNeverCounts() {
        assertFalse(HarmonyUpdate.newerStamp(null, "3.0.4.0"));
        assertFalse(HarmonyUpdate.newerStamp("", "3.0.4.0"));
        assertFalse(HarmonyUpdate.newerStamp("harmony@", "3.0.4.0"));
        assertFalse(HarmonyUpdate.newerStamp("mobileui@9.9", "3.0.4.0"));
    }
}
