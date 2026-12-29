package com.rimdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import in.dragonbra.javasteam.networking.steam3.ProtocolTypes;
import in.dragonbra.javasteam.steam.discovery.ServerRecord;
import in.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration;
import in.dragonbra.javasteam.steam.discovery.SmartCMServerList;

public class SteamServersTest {
    private static final String TWO = "{\"response\":{\"serverlist\":["
            + "{\"legacy_endpoint\":\"old.example:2\",\"type\" : \"websockets\",\"endpoint\" : \"cmp1-sea1.steamserver.net:27018\"},"
            + "{\"endpoint\":\"cmp2-lax1.steamserver.net:443\",\"legacy_endpoint\":\"old.example:1\",\"type\":\"websockets\",\"dc\":\"lax1\",\"load\":11,\"wtd_load\":3.61},"
            + "{\"endpoint\":\"cmp1-sea1.steamserver.net:27018\",\"type\":\"websockets\"},"
            + "{\"endpoint\":\"162.254.195.44:27017\",\"type\":\"netfilter\"},"
            + "{\"endpoint\":\"no-port\",\"type\":\"websockets\"},{\"endpoint\":\"x.net:99999\",\"type\":\"websockets\"}"
            + "],\"success\":true,\"message\":\"\"}}";

    private final AtomicInteger asked = new AtomicInteger();
    private final AtomicLong now = new AtomicLong(5);
    private String answer = TWO;
    private final SteamServers servers = new SteamServers(() -> {
        asked.incrementAndGet();
        if (answer == null) throw new IOException("no network");
        return answer;
    }, now::get);

    @Test
    public void theNamesAreTakenAsTheyAre() {
        List<ServerRecord> got = SteamServers.read(TWO);
        assertEquals(2, got.size());
        assertEquals("port 443 first", "cmp2-lax1.steamserver.net", got.get(0).getHost());
        assertEquals(443, got.get(0).getPort());
        assertEquals("cmp1-sea1.steamserver.net", got.get(1).getHost());
        for (ServerRecord r : got) {
            assertTrue("no lookup", r.getEndpoint().isUnresolved());
            assertTrue(r.getProtocolTypes().contains(ProtocolTypes.WEB_SOCKET));
        }
        assertTrue(SteamServers.read("<html>busy</html>").isEmpty());
    }

    @Test
    public void oneListForAllConnections() {
        servers.fetchServerList();
        now.addAndGet(SteamServers.FRESH_MS - 1);
        assertEquals(2, servers.fetchServerList().size());
        assertEquals(1, asked.get());
        now.addAndGet(1);
        servers.fetchServerList();
        assertEquals(2, asked.get());
    }

    @Test
    public void theLastListServesWithoutAnAnswer() {
        servers.fetchServerList();
        now.addAndGet(SteamServers.FRESH_MS);
        answer = null;
        assertEquals(2, servers.fetchServerList().size());
        answer = "{}";
        assertEquals(2, servers.fetchServerList().size());
        assertEquals(3, asked.get());
    }

    /** What the library makes of it: it takes our first server and doesn't load a list of its own. */
    @Test
    public void theLibraryUsesIt() {
        for (int i = 0; i < 2; i++) {
            SmartCMServerList list = new SmartCMServerList(SteamConfiguration.create(
                    b -> b.withServerListProvider(servers).withWebAPIBaseAddress("http://127.0.0.1:9/")));
            ServerRecord first = list.getNextServerCandidate(java.util.EnumSet.of(ProtocolTypes.TCP, ProtocolTypes.WEB_SOCKET));
            assertEquals("cmp2-lax1.steamserver.net", first.getHost());
            assertTrue(first.getEndpoint().isUnresolved());
        }
        assertEquals(1, asked.get());
    }

    private static String list(String... endpoints) {
        StringBuilder b = new StringBuilder("{\"serverlist\":[");
        for (String e : endpoints) b.append("{\"endpoint\":\"").append(e).append("\",\"type\":\"websockets\"},");
        return b.append("]}").toString();
    }

    private String order() {
        StringBuilder b = new StringBuilder();
        for (ServerRecord r : servers.fetchServerList()) b.append(r.getHost().split("\\.")[0]).append(':').append(r.getPort()).append(' ');
        return b.toString().trim();
    }

    /** Both of Singapore's servers kept players waiting on the same evening: the second try goes elsewhere. */
    @Test
    public void theNextServerStandsInAnotherPlace() {
        answer = list("cmp1-sgp1.steamserver.net:443", "cmp2-sgp1.steamserver.net:443", "cmp1-hkg1.steamserver.net:443");
        List<ServerRecord> tried = new java.util.ArrayList<>();
        StringBuilder order = new StringBuilder();
        for (ServerRecord r; (r = servers.after(tried)) != null; tried.add(r)) order.append(r.getHost().split("\\.")[0]).append(' ');
        assertEquals("cmp1-sgp1 cmp1-hkg1 cmp2-sgp1 ", order.toString());
        assertEquals("162.254.195.44", SteamServers.place(ServerRecord.createWebSocketServer("162.254.195.44:443")));
    }

    @Test
    public void noListNoServer() {
        answer = null;
        assertEquals(null, servers.after(new java.util.ArrayList<>()));
    }

    @Test
    public void aSlowPlaceGoesToTheEnd() {
        answer = list("cmp1-sgp1.steamserver.net:27018", "cmp1-sgp1.steamserver.net:443", "cmp1-hkg1.steamserver.net:27019",
                "cmp2-sgp1.steamserver.net:443", "cmp1-hkg1.steamserver.net:443", "cmp1-tyo3.steamserver.net:443");
        ServerRecord first = servers.fetchServerList().get(0);
        assertEquals("cmp1-sgp1.steamserver.net", first.getHost());
        servers.last(first);
        assertEquals("port 443 still first", "cmp1-hkg1:443 cmp1-tyo3:443 cmp1-sgp1:443 cmp2-sgp1:443 cmp1-hkg1:27019 cmp1-sgp1:27018", order());
        now.addAndGet(SteamServers.FRESH_MS);
        assertEquals("a new list, a new chance", "cmp1-sgp1.steamserver.net", servers.fetchServerList().get(0).getHost());
    }
}
