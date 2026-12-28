package com.rimdroid;

import android.util.Log;

import java.security.Provider;
import java.security.Security;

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

    /** A new, unconnected client. Call it from a background thread. */
    public static SteamClient create() {
        prepare();
        return new SteamClient(SteamConfiguration.create(b -> b.withServerListProvider(SERVERS)));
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

    /** The full provider in the place of Android's, once per process. */
    static synchronized void prepare() {
        if (ready) return;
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
