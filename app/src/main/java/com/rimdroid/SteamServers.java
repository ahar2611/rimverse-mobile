package com.rimdroid;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import in.dragonbra.javasteam.networking.steam3.ProtocolTypes;
import in.dragonbra.javasteam.steam.discovery.IServerListProvider;
import in.dragonbra.javasteam.steam.discovery.ServerRecord;

/**
 * Steam's servers to connect to, one list for all connections of the app.
 *
 * <p>Left alone, JavaSteam asks for the list with every new connection object, and looks up the address of
 * every server on it, one after the other, before it connects to the first: about 40 entries with 16 names.
 * Opening the Workshop is one connection and each download another. On a slow network that took longer than a
 * player wanted to wait (report of Dec 27). The addresses aren't even used: the connection is made by name.
 * So the names are taken as they are, and the list is asked for once in a quarter of an hour.
 *
 * <p>Servers on port 443 come first. The others use ports that some networks block (schools, offices), and
 * JavaSteam then passes over the whole server, its port 443 too: a download gave up after five of those.
 *
 * <p>Without an answer the last list still serves. With none at all JavaSteam does what it did before.
 *
 * <p>Several servers stand in one place, "cmp1-sgp1" and "cmp2-sgp1" in Singapore. A place that kept a
 * connection waiting while another one answered goes behind the others.
 */
final class SteamServers implements IServerListProvider {
    private static final String TAG = "RimDroid";
    static final long FRESH_MS = 15 * 60_000;
    private static final String DIRECTORY = "https://api.steampowered.com/ISteamDirectory/GetCMListForConnect/v1/?cellid=0&format=json";

    interface Directory { String ask() throws IOException; }

    private final Directory directory;
    private final LongSupplier clock;   // ms, must not jump
    private List<ServerRecord> kept = new ArrayList<>();
    private long keptAt;

    SteamServers() { this(SteamServers::download, () -> System.nanoTime() / 1_000_000L); }
    SteamServers(Directory directory, LongSupplier clock) { this.directory = directory; this.clock = clock; }

    /** Always "just now", so that JavaSteam asks here first and never loads its own list beside ours. */
    @Override public Instant getLastServerListRefresh() { return Instant.now(); }

    @Override public synchronized List<ServerRecord> fetchServerList() {
        if (!kept.isEmpty() && clock.getAsLong() - keptAt < FRESH_MS) return new ArrayList<>(kept);
        try {
            List<ServerRecord> now = read(directory.ask());
            if (!now.isEmpty()) keep(now);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Steam's servers: " + e + (kept.isEmpty() ? "" : ", using the last list"));
        }
        return new ArrayList<>(kept);
    }

    /** JavaSteam's own list, when there was none here. */
    @Override public synchronized void updateServerList(List<ServerRecord> servers) {
        if (!servers.isEmpty()) keep(servers);
    }

    private void keep(List<ServerRecord> servers) {
        kept = new ArrayList<>(servers);
        keptAt = clock.getAsLong();
    }

    /** The place a server stands in: "sgp1" for cmp1-sgp1.steamserver.net. */
    static String place(ServerRecord server) {
        String name = server.getHost();
        int dot = name.indexOf('.'), dash = name.indexOf('-');
        if (dot < 0) dot = name.length();
        return dash >= 0 && dash < dot ? name.substring(dash + 1, dot) : name;
    }

    /** The next server to try after these: in another place if there is one. Null: there is none left, or no list. */
    ServerRecord after(List<ServerRecord> tried) {
        Set<String> places = new HashSet<>();
        for (ServerRecord t : tried) places.add(place(t));
        ServerRecord second = null;
        for (ServerRecord s : fetchServerList()) {
            if (!places.contains(place(s))) return s;
            if (second == null && !tried.contains(s)) second = s;
        }
        return second;
    }

    /** The servers of this one's place go to the end, but port 443 stays before all others. */
    synchronized void last(ServerRecord slow) {
        List<ServerRecord> now = new ArrayList<>();
        for (int group = 0; group < 4; group++) {
            for (ServerRecord s : kept) {
                if (((s.getPort() == 443 ? 0 : 2) + (place(s).equals(place(slow)) ? 1 : 0)) == group) now.add(s);
            }
        }
        kept = now;
    }

    private static final Pattern ENTRY = Pattern.compile("\\{[^{}]*\\}");
    private static final Pattern END_POINT = Pattern.compile("\"endpoint\"\\s*:\\s*\"([^\":/\\s]+):(\\d{1,5})\"");
    private static final Pattern WEB_SOCKET = Pattern.compile("\"type\"\\s*:\\s*\"websockets\"");

    /** The servers in Steam's order, the least busy first, but port 443 before all others. */
    static List<ServerRecord> read(String json) {
        Set<ServerRecord> servers = new LinkedHashSet<>(), others = new LinkedHashSet<>();
        Matcher entry = ENTRY.matcher(json);
        while (entry.find()) {
            Matcher at = END_POINT.matcher(entry.group());
            if (!at.find() || !WEB_SOCKET.matcher(entry.group()).find()) continue;
            int port = Integer.parseInt(at.group(2));
            if (port < 1 || port > 65535) continue;
            (port == 443 ? servers : others).add(new ServerRecord(InetSocketAddress.createUnresolved(at.group(1), port), ProtocolTypes.WEB_SOCKET));
        }
        servers.addAll(others);
        return new ArrayList<>(servers);
    }

    private static String download() throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(DIRECTORY).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(10_000);
        try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] some = new byte[8192];
            for (int n; (n = in.read(some)) > 0; ) out.write(some, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        } finally {
            c.disconnect();
        }
    }
}
