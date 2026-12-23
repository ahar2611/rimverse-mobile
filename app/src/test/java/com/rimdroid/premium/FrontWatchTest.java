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

    @Test public void theStartGoesOnWithoutTheFocus() {
        FrontWatch w = inFront();
        assertTrue(w.draws());
        w.focus(false);
        assertTrue("nothing to pause before a colony", w.draws());
        w.tick(5 * S, true, false, false, 10);
        assertTrue("the menu", w.draws());
        w.tick(6 * S, true, true, true, 11);
        assertTrue("a colony that still loads", w.draws());
    }

    @Test public void aColonyWaitsUnderTheShade() {
        FrontWatch w = inFront();
        w.tick(5 * S, true, true, false, 10);
        assertTrue(w.draws());
        w.focus(false);
        assertFalse(w.draws());
        w.focus(true);
        assertTrue(w.draws());
    }

    @Test public void aTouchBringsTheColonyBack() {
        FrontWatch w = inFront();
        w.tick(5 * S, true, true, false, 10);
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
        w.focus(false);
        w.tick(300 * S, false, false, false, 10);
        assertTrue(w.draws());
        w.tick(601 * S, false, false, false, 11);
        assertFalse(w.draws());
    }

    @Test public void aPictureThatStandsStillIsWrittenDown() {
        FrontWatch w = inFront();
        w.news();
        for (int i = 0; i <= 7; i++) w.tick((10 + i) * S, true, false, true, 100);
        assertNull("short stops are loading", w.json());
        assertFalse(w.news());
        for (int i = 8; i <= 30; i++) w.tick((10 + i) * S, true, false, true, 100);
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
            for (int i = 0; i <= 10 + k; i++) w.tick(++now * S, true, false, false, frames);
        }
        w.tick(++now * S, true, false, false, ++frames);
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
