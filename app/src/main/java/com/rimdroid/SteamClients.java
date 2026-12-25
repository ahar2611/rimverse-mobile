package com.rimdroid;

import android.util.Log;

import java.security.Security;

import in.dragonbra.javasteam.steam.steamclient.SteamClient;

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

    private SteamClients() { }

    /** A new, unconnected client. Call it from a background thread. */
    public static SteamClient create() {
        prepare();
        return new SteamClient();
    }

    /**
     * Put the full provider in the place of Android's. It goes to the END of the list, so it only ever
     * answers code that names "BC" and never replaces the system's own ciphers. Android's has to go
     * first: adding a second provider of the same name does nothing.
     */
    static synchronized void prepare() {
        if (ready) return;
        try {
            long from = System.nanoTime();
            Security.removeProvider("BC");
            Security.addProvider(new org.bouncycastle.jce.provider.BouncyCastleProvider());
            ready = true;
            Log.i(TAG, "Installed full BouncyCastle as provider BC in "
                    + (System.nanoTime() - from) / 1_000_000 + " ms");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to install full BouncyCastle provider", t);
        }
    }
}
