package com.rimdroid.premium;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The phone test's own file says whether the phone closed the game while another app was open. */
public class TestRunTest {
    private static final String PLAYED = "sec,part,fps\n100,3x far,29.8\n" + TestRun.LEFT + "102,away,0.0\n";

    @Test public void closedWhileAway() {
        assertTrue(TestRun.closedWhileAway(PLAYED));
        assertFalse(TestRun.closedWhileAway(""));
        assertFalse(TestRun.closedWhileAway("sec,part,fps\n100,3x far,29.8\n# done\n"));
        assertFalse(TestRun.closedWhileAway(PLAYED + "# back after 41 s\n141,back,30.0\n"));
        assertFalse(TestRun.closedWhileAway(PLAYED + TestRun.GONE + "# done\n"));   // said once is enough
    }
}
