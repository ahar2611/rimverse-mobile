package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LoadTimesTest {
    private static final long S = 1_000_000_000L;

    /** The start's own loading screen, then the menu at 29 s. */
    private static LoadTimes atMenu() {
        LoadTimes t = new LoadTimes(0);
        t.screen(10 * S, "loading");
        assertFalse(t.tick(false, false, 11 * S));
        t.screen(29 * S, "menu");
        assertTrue(t.tick(true, false, 29 * S));
        assertEquals(29, t.menuSec());
        assertEquals(0, t.colonySec());
        return t;
    }

    @Test public void colonyCountsUntilTheLoadingScreenIsGone() {
        LoadTimes t = atMenu();
        t.screen(54 * S, "loading");
        assertFalse(t.tick(true, false, 55 * S));
        assertFalse(t.tick(true, true, 58 * S));   // in a colony already, the screen still up
        t.screen(64 * S, "map");
        assertTrue(t.tick(true, true, 65 * S));
        assertEquals(10, t.colonySec());
        assertFalse(t.tick(true, true, 66 * S));   // said once
    }

    @Test public void aNewColonyCountsItsLastLoadOnly() {
        LoadTimes t = atMenu();
        t.screen(40 * S, "newcolony");
        t.screen(50 * S, "loading");   // the world
        t.screen(60 * S, "newcolony");
        t.screen(100 * S, "loading");   // the map
        t.screen(108 * S, "window:Dialog_NodeTree");
        assertTrue(t.tick(true, true, 108 * S));
        assertEquals(8, t.colonySec());
    }

    @Test public void aBlinkBetweenTwoStepsIsOneLoad() {
        LoadTimes t = atMenu();
        t.screen(54 * S, "loading");
        t.screen(60 * S, "menu");
        t.screen(60 * S + S / 4, "loading");
        assertFalse(t.tick(true, true, 61 * S));
        t.screen(65 * S, "map");
        assertTrue(t.tick(true, true, 65 * S));
        assertEquals(11, t.colonySec());
    }

    @Test public void continueGoesStraightIntoTheColony() {
        LoadTimes t = new LoadTimes(0);
        t.screen(5 * S, "loading");
        t.screen(41 * S, "map");
        assertTrue(t.tick(true, true, 41 * S));
        assertEquals(-1, t.menuSec());
        assertEquals(41, t.colonySec());
    }

    @Test public void leavingTheGameOrAnOlderModMakesItUnknown() {
        LoadTimes t = atMenu();
        t.screen(54 * S, "loading");
        t.paused();
        t.screen(300 * S, "map");
        assertTrue(t.tick(true, true, 300 * S));
        assertEquals(-1, t.colonySec());

        LoadTimes old = new LoadTimes(0);
        assertTrue(old.tick(true, false, 20 * S));
        assertTrue(old.tick(true, true, 40 * S));
        assertEquals(20, old.menuSec());
        assertEquals(-1, old.colonySec());
    }

    @Test public void knowsWhenTheLoadingScreenIsUp() {
        LoadTimes l = new LoadTimes(0);
        assertFalse(l.loading());
        l.screen(5_000_000_000L, "loading");
        assertTrue(l.loading());
        l.screen(9_000_000_000L, "map");
        assertFalse(l.loading());
    }
}
