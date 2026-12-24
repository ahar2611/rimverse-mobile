package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;

import org.junit.Test;

/** D18: what our own phones send says so, and a player's phone adds nothing. */
public class OurPhoneTest {
    @Test public void playersVersionsAreNoTestBuilds() {
        for (String v : new String[] { "0.4.0", "0.4.0-beta.5", "0.4.0-beta.12", "0.4.0-rc.1", "0.4.0-beta.4-mobile" })
            assertFalse(v, OurPhone.testBuild(v, false));
    }

    @Test public void ourBuildsAre() {
        for (String v : new String[] { "0.4.0-beta.4.test29", "0.4.0-test.1", "0.4.0-beta.4-check" })
            assertTrue(v, OurPhone.testBuild(v, false));
        assertTrue("debuggable", OurPhone.testBuild("0.4.0-beta.5", true));
    }

    @Test public void nothingIsAddedOnAPlayersPhone() {
        JsonObject o = new JsonObject();
        assertNull(OurPhone.why(false, false, false, false));
        OurPhone.mark(o, OurPhone.why(false, false, false, false));
        assertEquals("{}", o.toString());
        assertEquals("RimverseMobile/0.4.0-beta.5", OurPhone.agent("0.4.0-beta.5", null));
    }

    @Test public void theFirstReasonThatFitsGoes() {
        assertEquals("build", OurPhone.why(true, true, true, true));
        assertEquals("lab", OurPhone.why(true, true, false, true));
        assertEquals("emulator", OurPhone.why(false, true, false, true));
        assertEquals("own", OurPhone.why(false, false, false, true));
        JsonObject o = new JsonObject();
        OurPhone.mark(o, "own");
        assertEquals("{\"test\":\"own\"}", o.toString());
    }

    /** The site's own pattern (website middleware.ts): it must not count ours. */
    @Test public void theSiteDoesNotCountOurs() {
        String counted = "^RimverseMobile/(\\d+\\.\\d+\\.\\d+(?:-beta\\.\\d+)?)$";
        assertTrue(OurPhone.agent("0.4.0-beta.5", null).matches(counted));
        for (String why : new String[] { "lab", "emulator", "build", "own" })
            assertFalse(OurPhone.agent("0.4.0-beta.5", why).matches(counted));
    }

    /** The install number goes with every message; only {@link OurPhone#sign} may add it, so none forgets the mark. */
    @Test public void everyMessageIsSigned() throws Exception {
        java.nio.file.Path src = java.nio.file.Paths.get("src/main/java");
        try (java.util.stream.Stream<java.nio.file.Path> all = java.nio.file.Files.walk(src)) {
            for (java.nio.file.Path p : (Iterable<java.nio.file.Path>) all.filter(f -> f.toString().endsWith(".java"))::iterator)
                if (!p.endsWith("OurPhone.java"))
                    assertFalse(p.toString(), new String(java.nio.file.Files.readAllBytes(p), "UTF-8").contains("addProperty(\"installId\""));
        }
    }
}
