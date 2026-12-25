package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** "About 2 minutes left" on the start picture: from the last start of the same kind, never up, gone when it runs over. */
public class StartTimesTest {
    private static final String LIST = "405 1.7.5041 RimWorld 0.4.13 77", OTHER = "405 1.7.5041 RimWorld 0.4.13 78";
    private static final long[] STEPS = { 0, 10_000, 40_000, 190_000 };
    private static final long END = 200_000;

    private static StartTimes menu(String text, String of, int mods) { return new StartTimes(text, of, mods, false); }

    /** What is kept after a first start and a repeated one with 60 mods. */
    private static String kept() {
        String one = menu(null, LIST, 60).finished(STEPS, END);
        return menu(one, LIST, 60).finished(new long[] { 0, 8_000, 30_000, 118_000 }, 120_000);
    }

    @Test public void theVeryFirstStartOnlySaysThatItTakesAWhile() {
        StartTimes t = menu(null, LIST, 60);
        assertTrue(t.first);
        assertTrue(t.speaks(false));
        assertFalse(t.speaks(true));   // a strong phone is there in half a minute
        assertEquals(StartTimes.VERY_FIRST, t.line(0, 0));
        assertEquals(StartTimes.VERY_FIRST, t.line(2, 100_000));
        assertEquals(StartTimes.NOTHING, t.line(3, 0));
    }

    @Test public void aRepeatedStartGoesByTheLastOneLikeIt() {
        StartTimes t = menu(kept(), LIST, 60);
        assertFalse(t.first);
        assertTrue(t.speaks(false));
        assertEquals(120_000, t.lastMs());
        assertEquals(2, t.line(0, 0));
        assertEquals(2, t.line(1, 5_000));     // 107 s
        assertEquals(1, t.line(2, 30_000));    // 60 s
        assertEquals(StartTimes.NOTHING, t.line(2, 80_000));   // 10 s: soon
        assertEquals(StartTimes.NOTHING, t.line(3, 0));
    }

    @Test public void theSecondStartGoesByTheFirstUntilThereIsAnother() {
        StartTimes t = menu(menu(null, LIST, 60).finished(STEPS, END), LIST, 60);
        assertFalse(t.first);
        assertEquals(140_000, t.lastMs());
        assertEquals(2, t.line(0, 0));
    }

    @Test public void aStartAfterAChangeGoesByTheLastOneAfterAChange() {
        StartTimes t = menu(kept(), OTHER, 62);
        assertTrue(t.first);
        assertEquals(END, t.lastMs());
        assertEquals(3, t.line(0, 0));
    }

    @Test public void aMuchLongerListIsAnotherMatter() {
        StartTimes t = menu(kept(), OTHER, 120);
        assertEquals(0, t.lastMs());
        assertTrue(t.speaks(false));
        assertEquals(StartTimes.FIRST, t.line(1, 0));
        assertEquals(0, menu(kept(), OTHER, 3).lastMs());
    }

    @Test public void theNumberNeverGoesUp() {
        StartTimes t = menu(kept(), LIST, 60);
        // The files took no time at all last time round, so the mods' step comes early.
        assertEquals(1, t.line(2, 40_000));
        assertEquals(1, t.line(1, 0));
        // And every new step puts it right: here it is ahead of last time.
        t = menu(kept(), LIST, 60);
        assertEquals(2, t.line(0, 1_000));
        assertEquals(2, t.line(2, 0));
        int before = 9;
        for (long ms = 0; ms < 70_000; ms += 1_000) {
            int now = t.line(2, ms);
            assertTrue("at " + ms, now <= before);
            before = now;
        }
    }

    @Test public void aStepThatRunsOverSaysNothing() {
        StartTimes t = menu(kept(), LIST, 60);
        assertEquals(2, t.line(1, 30_000));                    // 22 s last time
        assertEquals(StartTimes.NOTHING, t.line(1, 35_000));   // more than a tenth of the start over
        assertEquals(1, t.line(2, 10_000 + 25_000));           // the next step knows again
    }

    @Test public void aFastPhoneNeverSeesATime() {
        String quick = menu(null, LIST, 20).finished(new long[] { 0, 3_500, 9_000, 27_000 }, 28_000);
        assertFalse(menu(quick, LIST, 20).speaks(false));
        // Also after a change to the list: nothing takes long here.
        assertFalse(new StartTimes(quick, OTHER, 90, false).speaks(false));
        String afterUpdate = menu(null, LIST, 20).finished(new long[] { 0, 3_500, 9_000, 38_000 }, 39_000);
        assertFalse(menu(afterUpdate, OTHER, 20).speaks(true));
        assertTrue(menu(afterUpdate, OTHER, 20).speaks(false));
    }

    @Test public void aSaveHasItsOwnTimesAndALongLastStep() {
        String text = new StartTimes(kept(), LIST, 60, true).finished(new long[] { 0, 8_000, 30_000, 110_000 }, 190_000);
        StartTimes save = new StartTimes(text, LIST, 60, true);
        assertEquals(190_000, save.lastMs());
        assertEquals(3, save.line(0, 0));
        assertEquals(1, save.line(3, 0));   // 80 s
        assertEquals(1, save.line(3, 50_000));
        assertEquals(StartTimes.NOTHING, save.line(3, 70_000));
        assertEquals(120_000, menu(text, LIST, 60).lastMs());   // the menu's stay
        // None yet, and the menu's time doesn't say how long the colony takes.
        assertFalse(new StartTimes(kept(), LIST, 60, true).speaks(false));
    }

    @Test public void aStartThePictureDidNotSeeToTheEndCountsToo() {
        // 214 s: the picture left after 180, still at the mods.
        String text = menu(null, LIST, 90).finished(new long[] { 0, 20_000, 60_000, 0 }, 214_000);
        StartTimes t = menu(text, OTHER, 90);
        assertEquals(214_000, t.lastMs());
        assertEquals(4, t.line(0, 0));
        assertEquals(1, t.line(2, 90_000));
        assertTrue(StartCover.timeoutMs(214_000) > 300_000);
        assertEquals(180_000, StartCover.timeoutMs(0));
        assertEquals(180_000, StartCover.timeoutMs(60_000));
        assertEquals(600_000, StartCover.timeoutMs(900_000));
    }

    @Test public void anUnreadableFileIsNoStart() {
        for (String s : new String[] { "", "x", LIST, LIST + "\nmenu-again 60 1 2", LIST + "\nmenu-again 60 a b c d" }) {
            StartTimes t = menu(s, LIST, 60);
            assertEquals(0, t.lastMs());
            t.line(1, 5_000);
        }
    }
}
