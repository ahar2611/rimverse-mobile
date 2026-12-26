package com.rimdroid;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Which pages are GOG's own and which lead to another company's sign-in (their addresses as of Dec 25, 2026). */
public class GogHostsTest {
    @Test public void gogsOwnPagesStayInTheApp() {
        assertTrue(GogHosts.own("login.gog.com"));
        assertTrue(GogHosts.own("auth.gog.com"));
        assertFalse(GogHosts.linked("login.gog.com", "/auth"));
        assertFalse(GogHosts.linked("login.gog.com", "/login/two_step"));
        assertFalse(GogHosts.linked("login.gog.com", "/password/request"));
    }

    @Test public void theOtherButtonsLeadOut() {
        for (String name : new String[]{"google", "steam", "discord", "xbox"})
            assertTrue(name, GogHosts.linked("external-accounts.gog.com", "/login/providers/" + name + "/init"));
        assertFalse(GogHosts.own("accounts.google.com"));
        assertFalse(GogHosts.own("gog.com.example.org"));
        assertFalse(GogHosts.own("notgog.com"));
    }

    @Test public void theirWindowIsThroughAtItsEnd() {
        assertTrue(GogHosts.linkedDone("external-accounts.gog.com", "/login/providers/google/back"));
        assertFalse(GogHosts.linkedDone("external-accounts.gog.com", "/login/providers/google/init"));
        assertFalse(GogHosts.linkedDone("accounts.google.com", "/login/providers/google/back"));
        assertFalse(GogHosts.linkedDone("login.gog.com", null));
    }
}
