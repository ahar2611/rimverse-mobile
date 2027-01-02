package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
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

    @Test public void opensOnlyWhenAsked() {
        assertTrue(TestRun.opens("RIMVERSE_TEST_OPEN=1"));
        assertTrue(TestRun.opens("DOTNET_TieredPGO=0 RIMVERSE_TEST_OPEN=1 RIMVERSE_X=2"));
        assertFalse(TestRun.opens(null));
        assertFalse(TestRun.opens(""));
        assertFalse(TestRun.opens("RIMVERSE_TEST_OPEN=10"));
        assertTrue(TestRun.far("RIMVERSE_X=2 RIMVERSE_TEST_FAR=1"));
        assertEquals(60, TestRun.slides("RIMVERSE_TEST_SLIDES=60 RIMVERSE_X=2"));
        assertEquals(0, TestRun.slides("RIMVERSE_TEST_SLIDES=x"));
        assertEquals(0, TestRun.slides(null));
        assertFalse(TestRun.far("RIMVERSE_TEST_OPEN=1"));
    }

    @Test public void aWindowThatWaitsInTheMenu() {
        assertFalse(TestRun.stands(-1, 700));   // still loading: only the limit ends it
        assertFalse(TestRun.stands(90, 269));
        assertTrue(TestRun.stands(90, 270));
    }

    @Test public void onlyTheMenu() {
        assertTrue(TestRun.menu("RIMVERSE_X=2 RIMVERSE_TEST_MENU=1"));
        assertFalse(TestRun.menu("RIMVERSE_TEST_OPEN=1"));
        assertFalse(TestRun.menuSeen(-1, 700, 60));
        assertFalse(TestRun.menuSeen(50, 119, 60));
        assertTrue(TestRun.menuSeen(50, 120, 60));
    }

    @Test public void wordsOfAStart() {
        assertEquals("85", TestRun.word("RIMVERSE_X=2 RIMVERSE_TEST_SIZE=85  RIMVERSE_TEST_PRESET=smooth", "RIMVERSE_TEST_SIZE"));
        assertEquals("smooth", TestRun.word(" RIMVERSE_TEST_SIZE=85 RIMVERSE_TEST_PRESET=smooth ", "RIMVERSE_TEST_PRESET"));
        assertEquals("100", TestRun.word("RIMVERSE_TEST_SIZE=85 RIMVERSE_TEST_SIZE=100", "RIMVERSE_TEST_SIZE"));   // the last one wins, as in the environment
        assertNull(TestRun.word("RIMVERSE_TEST_SIZES=85", "RIMVERSE_TEST_SIZE"));
        assertNull(TestRun.word(null, "RIMVERSE_TEST_SIZE"));
    }
}
