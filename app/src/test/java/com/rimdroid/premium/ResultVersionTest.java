package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.google.gson.JsonObject;

import org.junit.Test;

/** A result names the app version its game ran in, also when it waited on the phone through an update. */
public class ResultVersionTest {
    private static final String NOW = "0.4.0-beta.6 (406)";

    private static JsonObject game(long start, String app) {
        JsonObject o = new JsonObject();
        o.addProperty("session", start);
        if (app != null) o.addProperty("appVersion", app);
        return o;
    }

    @Test public void aWaitingResultKeepsItsOwnVersion() {
        assertEquals("0.4.0-beta.5 (405)", DeviceResults.ranIn(game(1000, "0.4.0-beta.5 (405)"), 5000, NOW));
    }

    @Test public void anOldRecordFromBeforeTheUpdateNamesNone() {
        assertNull(DeviceResults.ranIn(game(1000, null), 5000, NOW));
    }

    @Test public void otherwiseThisVersion() {
        assertEquals(NOW, DeviceResults.ranIn(game(6000, null), 5000, NOW));
        assertEquals(NOW, DeviceResults.ranIn(game(1000, null), 0, NOW));      // the phone doesn't say when
        assertEquals(NOW, DeviceResults.ranIn(new JsonObject(), 5000, NOW));   // no game yet, "What gets shared"
    }
}
