package com.rimdroid.premium;

import android.util.Log;

import in.dragonbra.javasteam.steam.authentication.AuthPollResult;
import in.dragonbra.javasteam.steam.authentication.AuthSessionDetails;
import in.dragonbra.javasteam.steam.authentication.QrAuthSession;
import in.dragonbra.javasteam.steam.authentication.SteamAuthentication;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;

/**
 * Sign-in by QR code: the player scans the code with the Steam app on another device and approves.
 * Steam renews the code every half minute or so; each new one is handed to the listener to redraw.
 * Asks for a long-lived session, which the caller stores (SteamAccount).
 *
 * Runs on its own thread from {@link #start()} until signed in, failed, or {@link #cancel()}.
 */
public final class SteamQrSignIn implements Runnable {
    private static final String TAG = "RimDroid/SteamQR";

    public interface Listener {
        /** A code to show (the first one, then each renewal). Background thread. */
        void onCode(String challengeUrl);
        /** Approved on the other device. Background thread. */
        void onSignedIn(String accountName, String refreshToken);
        /** Not cancelled, but the sign-in ended without an account (no network, code expired...). */
        void onFailed(Throwable error);
    }

    private final Listener listener;
    private volatile boolean running;
    private volatile boolean cancelled;
    private volatile boolean finished;
    private volatile SteamClient client;
    private Thread thread;

    public SteamQrSignIn(Listener listener) {
        this.listener = listener;
    }

    public void start() {
        thread = new Thread(this, "rd-steam-qr");
        thread.start();
    }

    public void cancel() {
        cancelled = true;
        running = false;
        com.rimdroid.SteamClients.hangUp(client);
    }

    @Override
    public void run() {
        try {
            client = com.rimdroid.SteamClients.create();
            CallbackManager manager = new CallbackManager(client);
            manager.subscribe(ConnectedCallback.class, cb -> onConnected());
            manager.subscribe(DisconnectedCallback.class, cb -> {
                running = false;
                if (!finished && !cancelled) fail(new IllegalStateException("Disconnected from Steam"));
            });
            running = true;
            if (cancelled) return;   // while the client was made
            client.connect();
            while (running) manager.runWaitCallbacks(1000L);
        } catch (Throwable t) {
            if (!cancelled) fail(t);
        } finally {
            try { if (client != null) client.disconnect(); } catch (Throwable ignored) { }
        }
    }

    private void onConnected() {
        // The poll blocks: off the callback thread, so the callback loop keeps pumping responses.
        new Thread(() -> {
            try {
                AuthSessionDetails details = new AuthSessionDetails();
                details.persistentSession = true;
                details.deviceFriendlyName = "Rimverse Mobile";   // what the Steam app shows when asked to approve
                QrAuthSession session = new SteamAuthentication(client).beginAuthSessionViaQR(details).get();
                session.setChallengeUrlChanged(s -> {
                    if (s != null && !cancelled) listener.onCode(s.getChallengeUrl());
                });
                if (!cancelled) listener.onCode(session.getChallengeUrl());
                AuthPollResult r = session.pollingWaitForResult().get();
                if (cancelled) return;
                finished = true;
                listener.onSignedIn(r.getAccountName(), r.getRefreshToken());
            } catch (Throwable t) {
                if (!cancelled) fail(t);
            } finally {
                running = false;
            }
        }, "rd-steam-qr-poll").start();
    }

    private void fail(Throwable t) {
        if (finished) return;
        finished = true;
        Log.w(TAG, "QR sign-in ended", t);
        listener.onFailed(t);
    }
}
