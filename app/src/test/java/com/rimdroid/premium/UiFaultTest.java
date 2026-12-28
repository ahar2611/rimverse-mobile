package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;

/** A screen of the game that could not be drawn (D22): from the game to its result, and nowhere else. */
public class UiFaultTest {
    @Rule public final TemporaryFolder dir = new TemporaryFolder();

    private File file() { return new File(dir.getRoot(), "ui-fault"); }

    private static JsonObject game(String json) { return JsonParser.parseString(json).getAsJsonObject(); }

    @Test public void takenOnce() {
        UiFault.set(file(), "newcolony");
        assertEquals("newcolony", UiFault.take(file()));
        assertNull(UiFault.take(file()));
    }

    @Test public void theFirstOneOfAGameStays() {
        UiFault.set(file(), "window:Dialog_Trade");
        UiFault.set(file(), "map");
        assertEquals("window:Dialog_Trade", UiFault.take(file()));
        UiFault.set(file(), "map");   // the next game
        assertEquals("map", UiFault.take(file()));
    }

    @Test public void nothingToTell() throws Exception {
        assertNull(UiFault.take(file()));
        UiFault.set(file(), null);
        UiFault.set(file(), "");
        assertFalse(file().exists());
        assertTrue(file().createNewFile());   // the phone ended the game just before the word was in
        assertNull(UiFault.take(file()));
        assertFalse(file().exists());
    }

    /** Like a crash it isn't dropped because another game was sent a few minutes ago. */
    @Test public void doesNotWait() {
        assertTrue(DeviceResults.urgent(game("{\"sessionMin\":0,\"uiFault\":\"newcolony\"}")));
        assertTrue(DeviceResults.urgent(game("{\"sessionMin\":12,\"crashed\":false,\"uiFault\":\"trade\"}")));
        assertTrue(DeviceResults.urgent(game("{\"sessionMin\":0,\"crashed\":true}")));
        assertFalse(DeviceResults.urgent(game("{\"sessionMin\":12,\"crashed\":false}")));
        assertFalse(DeviceResults.urgent(game("{\"sessionMin\":12}")));
    }

    /** Reports are posted where everybody can read them. */
    @Test public void neverInAReport() {
        assertEquals("uiFault", UiFault.FIELD);   // the name our server knows
        assertFalse(Arrays.asList(DeviceResults.IN_REPORTS).contains(UiFault.FIELD));
    }
}
