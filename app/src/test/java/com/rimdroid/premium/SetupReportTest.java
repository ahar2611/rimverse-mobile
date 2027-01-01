package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import com.google.gson.JsonObject;

import org.junit.Test;

public class SetupReportTest {
    private static String is(JsonObject o) {
        return o == null ? null : o.get("source").getAsString() + " " + o.get("step").getAsString() + " "
                + o.get("state").getAsString() + " " + o.get("sec").getAsInt() + (o.has("error") ? " " + o.get("error").getAsString() : "");
    }

    @Test public void aSetupThatWorks() {
        SetupReport.Run r = new SetupReport.Run(1000);
        assertEquals("steam welcome enter 0", is(r.enter(1000, "steam", "welcome")));
        assertNull("the page drawn again", r.enter(2000, "steam", "welcome"));
        assertEquals("steam signin enter 5", is(r.enter(6000, "steam", "signin")));
        assertNull("the form, then Steam answering", r.enter(7000, "steam", "signin"));
        assertEquals("steam approve enter 8", is(r.enter(9000, "steam", "approve")));
        assertNull("the connection dropped", r.enter(9500, "steam", "signin"));
        assertEquals("steam approve enter 9", is(r.enter(10_000, "steam", "approve")));
        assertEquals("steam download enter 19", is(r.enter(20_000, "steam", "download")));
        assertEquals("steam install enter 599", is(r.enter(600_000, "steam", "install")));
        JsonObject d = r.done(700_000);
        assertEquals("steam finish done 699", is(d));
        assertEquals(1000, d.get("setup").getAsLong());
    }

    @Test public void aFailureOnceThenTheRetry() {
        SetupReport.Run r = new SetupReport.Run(0);
        assertNull("nothing opened yet", r.failed(0, "network"));
        r.enter(0, "steam", "signin");
        assertEquals("steam signin failed 1 signin_refused", is(r.failed(1000, "signin_refused")));
        assertNull(r.failed(2000, "signin_refused"));
        assertEquals("steam signin enter 3", is(r.enter(3000, "steam", "signin")));
        assertEquals("another way", "gog gog_signin enter 4", is(r.enter(4000, "gog", "gog_signin")));
    }

    @Test public void neverMoreThanTheBotTakes() {
        SetupReport.Run r = new SetupReport.Run(0);
        int n = 0;
        for (int i = 0; i < 100; i++) {
            if (r.enter(i, "steam", "approve") != null) n++;
            if (r.failed(i, "network") != null) n++;
        }
        assertEquals(SetupReport.Run.MAX, n);
        assertNotNull("the end always goes", r.done(200));
    }

    @Test public void fixedWordsOnly() {
        assertEquals("cancelled", SetupReport.error("Download cancelled.", false, false));
        assertEquals("a failure of the library, not the player", "other", SetupReport.error(
                "download FAILED after 3 attempt(s): JobCancellationException: StandaloneCoroutine was cancelled", false, false));
        assertEquals("no_game", SetupReport.error("download FAILED after 2 attempt(s): "
                + "ContentDownloaderException: App 294100 (RimWorld) is not available from this account.", false, false));
        assertEquals("no_room", SetupReport.error("No room: 12345", false, false));
        assertEquals("no_room", SetupReport.error("write failed: ENOSPC (No space left on device)", true, false));
        assertEquals("signin_refused", SetupReport.error("auth error: [InvalidPassword] X", false, false));
        assertEquals("signin_refused", SetupReport.error("auth error: [Timeout] X", false, false));
        assertEquals("signin_refused", SetupReport.error("logOn failed: Expired", false, true));
        assertEquals("network", SetupReport.error("Could not connect to Steam (no reply to the sign-in)", false, false));
        assertEquals("network", SetupReport.error("java.net.UnknownHostException: Unable to resolve host \"gog.com\"", false, false));
        assertEquals("network", SetupReport.error("connection lost; gave up after 5 attempt(s).", false, false));
        assertEquals("no_game", SetupReport.error("download FAILED after 5 attempts: X: App 294100 (RimWorld) is not available from this account.", false, false));
        assertEquals("bad_file", SetupReport.error("Not a RimWorld archive: /storage/me/secret.zip", true, false));
        assertEquals("other", SetupReport.error(null, false, false));
        assertEquals("other", SetupReport.error("crash: java.lang.NullPointerException", false, false));
    }

    /** One switch for everything that is shared: the steps wait for the text that names them, and go with it. */
    @Test public void waitsUntilThePlayerWasTold() {
        assertEquals(SetupReport.WAIT, SetupReport.fate(true, true, false));    // a beta, before its welcome
        assertEquals(SetupReport.WAIT, SetupReport.fate(true, true, true));     // the welcome is still open
        assertEquals(SetupReport.WAIT, SetupReport.fate(true, false, false));   // said yes to an older text
        assertEquals(SetupReport.GO, SetupReport.fate(true, false, true));
    }

    @Test public void switchedOffDropsWhatWaited() {
        for (boolean due : new boolean[] { true, false }) for (boolean told : new boolean[] { true, false })
            assertEquals(SetupReport.DROP, SetupReport.fate(false, due, told));
    }

    @Test public void aPickedFileNamesItsKind() {
        SetupReport.Run r = new SetupReport.Run(0);
        r.enter(0, SetupReport.COPY, "copy");
        assertEquals("mod", r.failed(1000, "bad_file", "mod").get("file").getAsString());
        r.enter(2000, SetupReport.COPY, "copy");
        assertFalse(r.failed(3000, "no_room", null).has("file"));
    }
}
