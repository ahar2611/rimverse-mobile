package com.rimdroid;

import android.util.Log;

import java.security.Provider;
import java.security.Security;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import in.dragonbra.javasteam.steam.discovery.ServerRecord;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration;

/**
 * The one place that makes a connection object of the Steam library (JavaSteam).
 *
 * <p>JavaSteam asks for its checksums and ciphers from a security provider called "BC". Android has
 * one of that name, but a cut-down one without SHA-1, so the full BouncyCastle has to take its place
 * first. Loading that takes up to two seconds on a slow phone. It used to happen at every start of
 * every process, also the game's, on the main thread; now it happens with the first Steam connection,
 * on the thread that asks for it. Nothing else in the app asks for "BC".
 */
public final class SteamClients {
    private static final String TAG = "RimDroid";
    private static boolean ready;
    private static final SteamServers SERVERS = new SteamServers();

    private SteamClients() { }

    /** A new, unconnected client. Call it from a background thread. {@link #connect} gives one that stands. */
    public static SteamClient create() {
        prepare();
        return new SteamClient(SteamConfiguration.create(b -> b.withServerListProvider(SERVERS)));
    }

    /** How long a server may keep us waiting before another one is asked too. Usually one stands within a second. */
    static final long PATIENCE_MS = 3000;
    /** After this the caller gets a connection that is still on its way, and its own patience counts. */
    private static final long TIMEOUT_MS = 20_000;

    private static final class Dialled {
        final SteamClient client;
        final ServerRecord server;   // null: JavaSteam's own choice
        Dialled(SteamClient client, ServerRecord server) { this.client = client; this.server = server; }
    }

    /**
     * A client that is connected. Its ConnectedCallback, or the DisconnectedCallback when there is no way to
     * Steam, still waits in it: subscribe to them and run the callbacks as after connect().
     *
     * <p>Some of Steam's servers take a connection and then say nothing for 15 seconds, or twice that, before
     * they go on. On Dec 29, 2026 that was one in six of 320 tries in Singapore and none of 480 in Hong Kong,
     * Tokyo and Los Angeles. So a silent server gets company: {@link FirstUp}.
     *
     * @param wanted asked again and again; false ends the wait
     * @return null when it isn't wanted any more
     */
    public static SteamClient connect(BooleanSupplier wanted) throws InterruptedException {
        long began = System.nanoTime();
        List<ServerRecord> tried = new ArrayList<>();
        Dialled up = new FirstUp<Dialled>(PATIENCE_MS, TIMEOUT_MS) {
            @Override protected Dialled dial() {
                if (tried.contains(null)) return null;
                ServerRecord server = SERVERS.after(tried);
                if (server == null && !tried.isEmpty()) return null;
                if (!tried.isEmpty()) Log.i(TAG, "Steam: no answer from " + tried.get(tried.size() - 1).getHost() + " yet, asking " + server.getHost() + " too");
                Dialled d = new Dialled(create(), server);
                tried.add(server);
                d.client.connect(server);
                return d;
            }
            @Override protected State state(Dialled d) {
                return d.client.isConnected() ? State.UP : d.client.isDisconnected() ? State.DOWN : State.WAITS;
            }
            @Override protected void hangUp(Dialled d) { SteamClients.hangUp(d.client); }
            @Override protected void beaten(Dialled d) { if (d.server != null) SERVERS.last(d.server); }
        }.get(wanted);
        if (up == null) return null;
        Log.i(TAG, "Steam: " + (up.server == null ? "" : up.server.getHost()) + (up.client.isConnected() ? " answered" : " did not answer")
                + " after " + (System.nanoTime() - began) / 1_000_000 + " ms");
        return up.client;
    }

    /**
     * Ends a connection without making the caller wait. JavaSteam's disconnect() needs a lock that connect()
     * holds while it looks up each of Steam's servers by name, many seconds on a slow network: a tap on Stop
     * at that moment froze the app (player report, Dec 27). A connect() still under way ends first, then this
     * hangs up on it.
     */
    public static void hangUp(SteamClient client) {
        if (client == null) return;
        Thread t = new Thread(() -> {
            try { client.disconnect(); } catch (Throwable e) { Log.w(TAG, "hanging up on Steam: " + e); }
        }, "steam-hang-up");
        t.setDaemon(true);
        t.start();
    }

    /** What JavaSteam tells Steam for a computer without a serial number. A phone never gave it one. */
    static final String NO_SERIAL = "JavaSteam-SerialNumber";

    /**
     * JavaSteam looks for a serial number with a PC's tools before every process's first sign-in: "dmidecode",
     * then "lshal". Android has an "lshal" too, another one. It never has the number, it takes its time, and
     * where it crashes Android writes that down as a crash of this app, in the list our reports are made from.
     * With the answer already in its place JavaSteam starts neither.
     */
    static void noSerial() throws ReflectiveOperationException {
        java.lang.reflect.Field known = in.dragonbra.javasteam.util.HardwareUtils.class.getDeclaredField("SERIAL_NUMBER");
        known.setAccessible(true);
        if (known.get(null) == null) known.set(null, NO_SERIAL);
    }

    /** The full provider in the place of Android's, once per process. */
    static synchronized void prepare() {
        if (ready) return;
        try { noSerial(); } catch (Throwable t) { Log.w(TAG, "Steam's library looks for a serial number itself: " + t); }
        try {
            long from = System.nanoTime();
            replace(new org.bouncycastle.jce.provider.BouncyCastleProvider());   // the slow part, nothing changed yet
            ready = true;
            Log.i(TAG, "Installed full BouncyCastle as provider BC in "
                    + (System.nanoTime() - from) / 1_000_000 + " ms");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to install full BouncyCastle provider", t);
        }
    }

    /**
     * Takes the installed provider of this name out and puts this one at the END of the list, so it only
     * ever answers what nobody else does and never replaces the system's own ciphers. The old one has to
     * go first: adding a second provider of the same name does nothing.
     *
     * <p>Other threads are at work meanwhile, and Android's HTTPS needs a key store ("BKS") that only this
     * provider has. A first HTTPS request in the moment without it fails, and Android then keeps that
     * failure for every later one of the process. So a stand-in with the old one's answers covers the change.
     */
    static void replace(Provider with) {
        Provider old = Security.getProvider(with.getName());
        StandIn standIn = old == null ? null : new StandIn(old);
        if (standIn != null) Security.addProvider(standIn);
        try {
            Security.removeProvider(with.getName());
            Security.addProvider(with);
        } finally {
            if (standIn != null) Security.removeProvider(standIn.getName());
        }
    }

    /** Everything another provider offers, under a name of its own. */
    private static final class StandIn extends Provider {
        StandIn(Provider of) {
            super(of.getName() + "-stand-in", 1.0, "While " + of.getName() + " is replaced");
            putAll(of);
        }
    }
}
