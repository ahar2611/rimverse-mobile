package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.Test;

public class FrontWatchTest {
    private static final long S = 1_000_000_000L;

    private static FrontWatch inFront() {
        FrontWatch w = new FrontWatch(0);
        w.resumed(true);
        w.surface(true);
        w.focus(true);
        return w;
    }

    /** In a colony that has been up for a while; frames go on from there. */
    private static FrontWatch inColony() {
        FrontWatch w = inFront();
        w.screen("map");
        for (int i = 0; i <= FrontWatch.UP_SEC; i++) w.tick(i * S, true, true, true, i);
        held(w, FrontWatch.UP_SEC + 1);
        return w;
    }

    /** The game has the focus for a while, from that second and frame on. */
    private static void held(FrontWatch w, int from) {
        for (int i = from; i < from + FrontWatch.HELD_SEC; i++) w.tick(i * S, true, true, true, i);
    }

    @Test public void theStartGoesOnWithoutTheFocus() {
        FrontWatch w = inFront();
        assertTrue(w.draws());
        w.focus(false);
        assertTrue("nothing to pause before a colony", w.draws());
        w.tick(5 * S, true, false, false, 10);
        assertTrue("the start", w.draws());
        w.tick(6 * S, true, true, false, 11);
        assertTrue("the menu", w.draws());
    }

    @Test public void aColonyThatStillLoadsGoesOn() {
        FrontWatch w = inFront();
        w.focus(false);
        w.screen("loading");
        for (int i = 0; i < 60; i++) w.tick(i * S, true, true, true, i);
        assertTrue("the loading screen is up", w.draws());
        w.screen("map");
        w.tick(60 * S, true, true, true, 60);
        w.screen("loading");   // the next step of the same load
        for (int i = 61; i < 70; i++) w.tick(i * S, true, true, true, i);
        assertTrue(w.draws());
        w.screen("map");
        for (int i = 70; i < 90; i++) w.tick(i * S, true, true, true, 69);
        assertTrue("no new picture yet", w.draws());
        for (int i = 90; i < 90 + FrontWatch.UP_SEC; i++) w.tick(i * S, true, true, true, i);
        assertTrue("up, but the focus went before that: the mod stops the time, the picture goes on", w.draws());
        w.focus(true);
        held(w, 100);
        w.focus(false);
        assertFalse("the shade in the colony", w.draws());
    }

    @Test public void anOlderModNamesNoScreens() {
        FrontWatch w = inFront();
        for (int i = 0; i < FrontWatch.UP_UNNAMED_SEC - 1; i++) w.tick(i * S, true, true, true, i);
        w.focus(false);
        assertTrue("may still be loading", w.draws());
        w.focus(true);
        held(w, 40);
        w.focus(false);
        assertFalse(w.draws());
    }

    @Test public void aColonyWaitsUnderTheShade() {
        FrontWatch w = inColony();
        assertTrue(w.draws());
        w.focus(false);
        assertFalse(w.draws());
        w.screen("loading");   // it saves: still the same colony
        w.tick(20 * S, true, true, true, 20);
        assertFalse(w.draws());
        w.focus(true);
        assertTrue(w.draws());
        w.focus(false);
        w.tick(21 * S, true, true, false, 21);
        assertTrue("back in the menu", w.draws());
    }

    @Test public void aTouchBringsTheColonyBack() {
        FrontWatch w = inColony();
        assertFalse("it has the focus", w.touch());
        w.focus(false);
        assertTrue(w.touch());
        assertTrue(w.draws());
        assertFalse("told once", w.touch());
        w.focus(false);   // the same answer again changes nothing
        assertTrue(w.draws());
        w.focus(true);
        w.focus(false);   // the shade, later
        assertFalse(w.draws());
    }

    @Test public void aFocusItNeverGotDoesNotStopAColony() {
        FrontWatch w = new FrontWatch(0);   // the phone's games panel came with the game and keeps the focus
        w.resumed(true);
        w.surface(true);
        w.screen("map");
        for (int i = 0; i <= FrontWatch.UP_SEC; i++) w.tick(i * S, true, true, true, i);
        assertTrue("up, and nothing was pulled over it", w.draws());
        w.focus(true);    // the panel closes
        held(w, 10);
        w.focus(false);   // the shade, later
        assertFalse(w.draws());
    }

    @Test public void backWithoutTheFocusAColonyGoesOn() {
        FrontWatch w = inColony();
        w.focus(false);   // the shade, and home from there
        assertFalse(w.draws());
        w.resumed(false);
        w.surface(false);
        assertFalse(w.draws());
        w.resumed(true);
        w.surface(true);
        assertTrue("what lies over it now was there first", w.draws());
        w.focus(true);
        assertTrue(w.draws());
        held(w, 30);
        w.focus(false);
        assertFalse(w.draws());
    }

    @Test public void aPanelRightAfterTheGameCameDoesNotStopIt() {
        FrontWatch w = inFront();   // the focus was there for a moment
        w.focus(false);
        w.screen("map");
        for (int i = 0; i <= FrontWatch.UP_SEC; i++) w.tick(i * S, true, true, true, i);
        assertTrue("at the start", w.draws());
        w = inColony();
        w.resumed(false);
        w.focus(false);
        w.resumed(true);
        w.focus(true);
        w.tick(20 * S, true, true, true, 20);
        w.focus(false);
        assertTrue("on coming back", w.draws());
    }

    @Test public void awayNothingDraws() {
        FrontWatch w = inFront();
        w.resumed(false);
        w.focus(false);
        assertFalse(w.draws());
        assertFalse(w.touch());
        w.surface(false);
        w.resumed(true);
        assertFalse("not before there is a surface again", w.draws());
        w.surface(true);
        assertTrue(w.draws());
        assertNull("leaving is not losing the focus", w.json());
    }

    @Test public void withoutTheModTheFocusCountsAfterTenMinutes() {
        FrontWatch w = inFront();
        w.tick(300 * S, false, false, false, 10);
        w.focus(false);
        assertTrue(w.draws());
        w.focus(true);
        for (int i = 0; i < FrontWatch.HELD_SEC; i++) w.tick((601 + i) * S, false, false, false, 11 + i);
        w.focus(false);
        assertFalse(w.draws());
    }

    @Test public void aPictureThatStandsStillIsWrittenDown() {
        FrontWatch w = inFront();
        w.news();
        w.screen("loading");
        for (int i = 0; i <= 7; i++) w.tick((10 + i) * S, true, true, false, 100);
        assertNull("short stops are loading", w.json());
        assertFalse(w.news());
        for (int i = 8; i <= 30; i++) w.tick((10 + i) * S, true, true, false, 100);
        assertTrue(w.news());
        JsonObject s = w.json().getAsJsonArray("stills").get(0).getAsJsonObject();
        assertEquals(30, s.get("sec").getAsInt());
        assertEquals(10, s.get("at").getAsInt());
        assertEquals("loading", s.get("place").getAsString());
        assertTrue(s.get("focus").getAsBoolean());
        assertTrue(s.get("surface").getAsBoolean());
        assertFalse("still going on", s.has("end"));
        w.resumed(false);
        s = w.json().getAsJsonArray("stills").get(0).getAsJsonObject();
        assertEquals("left", s.get("end").getAsString());
        assertTrue(w.news());
        assertFalse(w.news());
    }

    @Test public void onlyTheLastStillsAreKept() {
        FrontWatch w = inFront();
        long now = 0, frames = 0;
        for (int k = 0; k < 9; k++) {
            frames++;
            for (int i = 0; i <= 10 + k; i++) w.tick(++now * S, true, true, false, frames);
        }
        w.tick(++now * S, true, true, false, ++frames);
        JsonArray a = w.json().getAsJsonArray("stills");
        assertEquals(FrontWatch.KEPT, a.size());
        JsonObject last = a.get(a.size() - 1).getAsJsonObject();
        assertEquals(18, last.get("sec").getAsInt());
        assertEquals("went on", last.get("end").getAsString());
        assertEquals("menu", last.get("place").getAsString());
    }

    @Test public void theTrailCarriesIt() {
        GameTrail t = new GameTrail(1);
        t.front(null, false);
        assertFalse(t.json().has("before"));
        FrontWatch w = inFront();
        w.focus(false);
        t.front(w.json(), w.news());
        assertEquals(1, t.json().getAsJsonObject("before").getAsJsonObject("front").get("focusLost").getAsInt());
    }
}
