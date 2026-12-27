package com.rimdroid;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;

import java.util.function.IntSupplier;

/**
 * Keeps the phone from slowing or closing the game while it writes the save made on leaving. An app the
 * player left gets the slow cores and is the first to go when memory is short: on a 4 GB phone the same
 * save took 2 to 3.5 s in front and 9 s after leaving, and once the game was closed two seconds after
 * it was left (player reports, Dec 26).
 *
 * <p>While a receiver works on a foreground broadcast Android treats its app as one in front, for up to
 * ten seconds. The game sends one to itself as it is left and finishes it as soon as the save is
 * written. No service and no notification.
 */
final class LeaveSave {
    private static final String TAG = "RimDroid/LeaveSave";
    /** Android gives a receiver ten seconds. */
    static final long LONGEST_MS = 8_500;
    private static final long LOOK_MS = 50;

    private final Context context;
    private final String action;
    private final IntSupplier pending;   // 0 = no save going on or asked for
    private HandlerThread thread;
    private boolean registered;
    private volatile long sentAt;

    LeaveSave(Context context, IntSupplier pending) {
        this.context = context.getApplicationContext();
        this.action = context.getPackageName() + ".LEAVE_SAVE";
        this.pending = pending;
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            // On its own thread, which this holds until the save is done: returning ends the broadcast.
            // Counted from the sending: Android's ten seconds may have begun long before this thread got to run.
            long t0 = sentAt;
            while (pending.getAsInt() != 0 && SystemClock.elapsedRealtime() - t0 < LONGEST_MS) SystemClock.sleep(LOOK_MS);
            Log.i(TAG, "kept in front for " + (SystemClock.elapsedRealtime() - t0) + " ms"
                    + (pending.getAsInt() != 0 ? ", the save still goes on" : ""));
        }
    };

    /** While the game is still in front, so that the receiver stands ready. */
    void prepare() {
        if (registered) return;
        try {
            thread = new HandlerThread("leave-save");
            thread.start();
            context.registerReceiver(receiver, new IntentFilter(action), null, new Handler(thread.getLooper()),
                    Context.RECEIVER_NOT_EXPORTED);
            registered = true;
        } catch (RuntimeException e) { Log.w(TAG, "no receiver", e); }
    }

    /** As the player leaves, once the save is asked for. */
    void hold() {
        if (!registered) return;
        // Ordered: Android only waits for a receiver registered in code, and counts its app as busy, when others could come after it.
        sentAt = SystemClock.elapsedRealtime();
        try { context.sendOrderedBroadcast(new Intent(action).setPackage(context.getPackageName()).addFlags(Intent.FLAG_RECEIVER_FOREGROUND), null); }
        catch (RuntimeException e) { Log.w(TAG, "not held", e); }
    }

    void close() {
        if (!registered) return;
        registered = false;
        try { context.unregisterReceiver(receiver); } catch (RuntimeException ignored) {}
        thread.quitSafely();
    }
}
