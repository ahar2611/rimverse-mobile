package com.rimdroid.premium;

import java.util.ArrayList;
import java.util.List;

/**
 * How long the main thread may wait for the game while the player leaves. Android asks "isn't
 * responding" after five seconds, and leaving is several waits in a row: for the save to begin, for the
 * engine's pause, for its surface, for its stop, each up to two seconds. On a 4 GB phone whose memory
 * was full the save took nine seconds, so all of them ran out and every long game ended with that
 * question (player reports, Dec 26).
 *
 * <p>So all of them share one allowance per leaving. A call that isn't back in its share goes on beside
 * the main thread. It has reached the engine's queue by then, which it does as its first step, and the
 * calls are begun one after the other, so the engine still hears of them in their order. Used from the
 * main thread only.
 */
public final class LeaveWait {
    /** All waits of one leaving together. */
    static final long ALLOWANCE_MS = 2_500;
    /** What a call always gets, so that it has reached the engine's queue before the next one begins. */
    static final long STEP_MS = 100;

    /** The clock and the waiting, so that a test needs neither. */
    interface Time { long nowMs(); }

    private final Time time;
    private long left = ALLOWANCE_MS;
    private final List<Thread> open = new ArrayList<>();

    public LeaveWait() { this(() -> System.nanoTime() / 1_000_000L); }
    LeaveWait(Time time) { this.time = time; }

    /** The player is back: the next leaving has the whole allowance again. */
    public void back() { left = ALLOWANCE_MS; }

    /** What is left for a wait that wants {@code wanted} ms. */
    public int share(int wanted) { return (int) Math.max(STEP_MS, Math.min(wanted, left)); }

    /** A wait the caller did itself, begun at {@link #now}. */
    public void spent(long sinceMs) { left = Math.max(0, left - Math.max(0, time.nowMs() - sinceMs)); }

    public long now() { return time.nowMs(); }

    /** Runs a call into the engine and waits for it, at most its share. True = it is done. */
    public boolean call(String name, int wanted, Runnable call) {
        long t0 = time.nowMs();
        Thread t = new Thread(call, "leave-" + name);
        t.setDaemon(true);
        t.start();
        join(t, share(wanted));
        spent(t0);
        open.removeIf(o -> !o.isAlive());
        if (!t.isAlive()) return true;
        open.add(t);
        return false;
    }

    /**
     * Before the engine hears of the return: the calls still under way have had their step, but a phone
     * this slow may not have run them yet, and a pause that comes after the resume would stay.
     */
    public void settle() {
        for (Thread t : open) join(t, STEP_MS);
        open.removeIf(o -> !o.isAlive());
    }

    private static void join(Thread t, long ms) {
        try { t.join(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
