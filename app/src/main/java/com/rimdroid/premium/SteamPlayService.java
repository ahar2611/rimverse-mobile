package com.rimdroid.premium;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Binder;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.rimdroid.SteamClients;
import com.rimdroid.SteamDownloadSpike;

import java.util.concurrent.CompletableFuture;

import in.dragonbra.javasteam.base.ClientMsgProtobuf;
import in.dragonbra.javasteam.enums.EMsg;
import in.dragonbra.javasteam.enums.EOSType;
import in.dragonbra.javasteam.enums.EPersonaState;
import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserver.CMsgClientGamesPlayed;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverFriends.CMsgClientChangeStatus;
import in.dragonbra.javasteam.steam.handlers.steamapps.SteamApps;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.AppOwnershipTicketCallback;
import in.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOffCallback;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.PlayingSessionStateCallback;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;

/**
 * Tells Steam that RimWorld is being played, for as long as the game's screen holds on to it ({@link SteamPlay}).
 * It runs in a process of its own (":steam"). What to do when is {@link PlayTime}'s business.
 *
 * <p>Meanwhile the player's friends see them online and in RimWorld, as from a PC. A sign-on alone counts the hours
 * but looks offline. Steam shows whoever is online on any device, so this can also show somebody who set their PC to
 * invisible: the switch in Settings says so.
 */
public final class SteamPlayService extends Service {
    private static final String TAG = "RimDroid/SteamPlay";
    private Talk talk;

    @Override public void onCreate() {
        super.onCreate();
        // The Steam library's own threads can end in an error when the network changes. That costs the connection,
        // not the process (and never shows the player "Rimverse keeps stopping").
        Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        if (before instanceof Quiet) return;
        Thread.setDefaultUncaughtExceptionHandler(new Quiet(before));
    }

    private static final class Quiet implements Thread.UncaughtExceptionHandler {
        private final Thread.UncaughtExceptionHandler before;

        Quiet(Thread.UncaughtExceptionHandler before) { this.before = before; }

        @Override public void uncaughtException(Thread t, Throwable e) {
            if (t == Looper.getMainLooper().getThread() && before != null) before.uncaughtException(t, e);
            else Log.w(TAG, "a thread of the Steam library ended: " + e);
        }
    }

    @Override public IBinder onBind(Intent intent) {
        if (talk == null) {
            talk = new Talk(getApplicationContext());
            talk.start();
        }
        return new Binder();
    }

    /** The game's screen let go: it is out of sight, closed or gone. */
    @Override public void onDestroy() {
        if (talk != null) talk.leave();
        talk = null;
        super.onDestroy();
    }

    /** One stretch of play: from the game in front to the game out of sight. Everything runs on this thread. */
    private static final class Talk extends Thread {
        private static final int APP_ID = SteamDownloadSpike.RIMWORLD_APP_ID;
        /** Not the downloads' 149 or the save sync's 151: signed on beside them, not instead of them. */
        private static final int LOGIN_ID = 152;
        private static final long TURN_MS = 1_000, GOODBYE_MS = 2_500;

        private final Context c;
        private final PlayTime plan = new PlayTime();
        private volatile boolean leaving;
        private SteamAccount account;
        private String session;
        private SteamClient client;
        private CallbackManager manager;
        private CompletableFuture<AppOwnershipTicketCallback> ownership;

        Talk(Context c) {
            super("rd-steam-play");
            this.c = c;
        }

        void leave() {
            leaving = true;
            interrupt();
        }

        @Override public void run() {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            session = SteamAccount.session(c);
            account = SteamAccount.peek(c);
            if (account == null) return;
            while (!leaving && !plan.over()) {
                try {
                    turn();
                } catch (InterruptedException e) {
                    break;   // leaving
                } catch (Throwable t) {
                    if (leaving) break;
                    Log.w(TAG, "will try again: " + t);
                    drop();
                    plan.lost(now());
                }
            }
            goodbye();
        }

        private void turn() throws InterruptedException {
            switch (plan.next(now(), client != null || online())) {
                case CONNECT:
                    connect();
                    break;
                case TELL:
                    show(true);
                    tell(true);
                    Log.i(TAG, "Steam counts from here, and friends see it");
                    break;
                case HANG_UP:
                    drop();
                    break;
                default:
            }
            if (client == null) {
                Thread.sleep(5 * TURN_MS);
                return;
            }
            manager.runWaitCallbacks(TURN_MS);
            if (ownership != null && ownership.isDone()) {
                AppOwnershipTicketCallback answer = ownership.join();   // an error = no answer: tried again later
                ownership = null;
                boolean owned = answer.getResult() == EResult.OK;
                if (!owned) Log.i(TAG, "RimWorld isn't on this Steam account (" + answer.getResult() + "): nothing to count");
                plan.owned(owned);
            }
        }

        private void connect() throws InterruptedException {
            drop();
            SteamClient me = client = SteamClients.connect(() -> !leaving);
            if (me == null) throw new InterruptedException();
            manager = new CallbackManager(me);
            // Everything but the current connection is old news.
            manager.subscribe(ConnectedCallback.class, cb -> { if (client == me) signOn(); });
            manager.subscribe(LoggedOnCallback.class, cb -> { if (client == me) signedOn(cb.getResult()); });
            manager.subscribe(PlayingSessionStateCallback.class, cb -> {
                if (client != me) return;
                if (cb.isPlayingBlocked()) {
                    Log.i(TAG, "another device plays: nothing is counted here");
                    if (plan.told()) show(false);   // what friends see is that device's business now
                }
                plan.playing(now(), cb.isPlayingBlocked());
            });
            manager.subscribe(LoggedOffCallback.class, cb -> { if (client == me) signedOff(cb.getResult()); });
            manager.subscribe(DisconnectedCallback.class, cb -> {
                if (client != me) return;
                drop();
                plan.lost(now());
            });
        }

        private void signOn() {
            LogOnDetails d = new LogOnDetails();
            d.setUsername(account.accountName);
            d.setAccessToken(account.refreshToken);
            d.setLoginID(LOGIN_ID);
            d.setMachineName("Rimverse Mobile");   // what a PC names when it asks who else is playing
            d.setShouldRememberPassword(true);     // else signing off would end the stored session for downloads too
            SteamUser user = client.getHandler(SteamUser.class);
            if (user != null) user.logOn(d);
        }

        private void signedOn(EResult r) {
            if (r == EResult.OK) {
                plan.signedOn(now());
                SteamApps apps = client.getHandler(SteamApps.class);
                if (apps != null) ownership = apps.getAppOwnershipTicket(APP_ID).toFuture();
                return;
            }
            Log.w(TAG, "Steam said " + r);
            drop();
            if (r == EResult.AccessDenied || r == EResult.InvalidPassword || r == EResult.Expired
                    || r == EResult.InvalidSignature || r == EResult.Revoked) {
                SteamPlay.refused(c, session);
                plan.end();
            } else if (r == EResult.RateLimitExceeded || r == EResult.AccountLoginDeniedThrottle) {
                plan.end();   // asking again would only make it longer
            } else {
                plan.lost(now());
            }
        }

        private void signedOff(EResult r) {
            Log.i(TAG, "signed off: " + r);
            drop();
            // A game was started somewhere else and took the place. The player chose that there, so it stays that way
            // until they come back to the game here.
            if (r == EResult.LoggedInElsewhere || r == EResult.LogonSessionReplaced || r == EResult.AlreadyLoggedInElsewhere) plan.end();
            else plan.lost(now());
        }

        /**
         * Friends see the player online, or this phone doesn't count for that. It isn't marked as the player's own
         * choice of a status (as the library's setPersonaState does), because they never picked one here.
         */
        private void show(boolean online) {
            ClientMsgProtobuf<CMsgClientChangeStatus.Builder> m =
                    new ClientMsgProtobuf<>(CMsgClientChangeStatus.class, EMsg.ClientChangeStatus);
            m.getBody().setPersonaState((online ? EPersonaState.Online : EPersonaState.Offline).code());
            client.send(m);
        }

        /** RimWorld is being played, or nothing is. */
        private void tell(boolean playing) {
            ClientMsgProtobuf<CMsgClientGamesPlayed.Builder> m =
                    new ClientMsgProtobuf<>(CMsgClientGamesPlayed.class, EMsg.ClientGamesPlayedWithDataBlob);
            if (playing) m.getBody().addGamesPlayedBuilder().setGameId(APP_ID);
            m.getBody().setClientOsType(EOSType.AndroidUnknown.code());
            client.send(m);
        }

        /** Says that nobody plays any more and signs off; Steam ends the count at the latest with the connection. */
        private void goodbye() {
            Thread.interrupted();   // the wait below is a new one
            SteamClient me = client;
            if (me == null) return;
            try {
                boolean told = plan.told();
                if (told) {
                    tell(false);
                    show(false);
                }
                SteamUser user = me.getHandler(SteamUser.class);
                if (user != null && me.isConnected()) user.logOff();
                long until = now() + GOODBYE_MS;
                while (client != null && now() < until) manager.runWaitCallbacks(250);
                if (told) Log.i(TAG, "Steam stops counting");
            } catch (Throwable t) {
                Log.w(TAG, "saying goodbye: " + t);
            }
            drop();
        }

        private void drop() {
            SteamClient old = client;
            client = null;
            ownership = null;
            if (old != null) try { old.disconnect(); } catch (Throwable t) { Log.w(TAG, "hanging up: " + t); }
        }

        private static long now() { return SystemClock.elapsedRealtime(); }

        private boolean online() {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            NetworkCapabilities nc = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        }
    }
}
