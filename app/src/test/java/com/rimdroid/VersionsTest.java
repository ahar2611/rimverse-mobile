package com.rimdroid;

import static org.junit.Assert.*;

import org.junit.Test;

public class VersionsTest {
    @Test
    public void onlyVersionsBefore17AreTooOld() {
        assertTrue(Versions.tooOld("1.6.4633"));
        assertTrue(Versions.tooOld("1.5.4409"));
        assertTrue(Versions.tooOld("1.4"));
        assertFalse(Versions.tooOld("1.7"));
        assertFalse(Versions.tooOld("1.7.5028"));
        assertFalse(Versions.tooOld("1.8.1"));
        assertFalse(Versions.tooOld(null));
        assertFalse(Versions.tooOld(""));
        assertFalse(Versions.tooOld("unknown"));
        assertTrue(Versions.compare("1.7.5030", "1.7.5028") > 0);
        assertEquals(0, Versions.compare("1.7", "1.7.0"));
    }
}
