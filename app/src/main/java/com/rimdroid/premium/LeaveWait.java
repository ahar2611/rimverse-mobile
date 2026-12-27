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
 *
 * <p>The return ({@link #returning}) is no wait at all: the engine takes it in .NET code, and while that
 * cleans up its memory whoever calls waits, nine seconds on that phone. So it goes the touches' way
 * ({@link InputLine}), in order with them and the focus. Each side waits for the other on its own
 * thread: a pause for the return before it, a return for the pause before it. Otherwise a pause could
 * come in after the resume, and the game would stand still in front of the player.
 */
public final class LeaveWait {
    /** All waits of one leaving together. */
    static final long ALLOWANCE_MS = 2_500;
    /** What a call always gets, so that it has reached the engine's queue before the next one begins. */
    static final long STEP_MS = 100;

    /** How long the two wait for each other, longer than any clean-up seen. */
    static final long ORDER_MS = 20_000;
    /** What the main thread gives the return: it is there at once in normal play. */
    static final long BACK_MS = 100;

    /** The clock and the waiting, so that a test needs neither. */
    interface Time { long nowMs(); }

    private final Time time;
    private long left = ALLOWANCE_MS;
    private final List<Thread> open = new ArrayList<>();
    private final InputLine line;

    public LeaveWait(InputLine line) { this(line, () -> System.nanoTime() / 1_000_000L); }
    LeaveWait(InputLine line, Time time) { this.line = line; this.time = time; }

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
        long returned = line.mark();
        Thread t = new Thread(() -> { line.reached(returned, ORDER_MS); call.run(); }, "leave-" + name);
        t.setDaemon(true);
        t.start();
        join(t, share(wanted));
        spent(t0);
        open.removeIf(o -> !o.isAlive());
        if (!t.isAlive()) return true;
        open.add(t);
        return false;
    }

    /** A part of the player's return (start, surface, resume), after every leaving call still under way. */
    public void returning(Runnable call) {
        open.removeIf(o -> !o.isAlive());
        List<Thread> before = new ArrayList<>(open);
        line.send(() -> { for (Thread t : before) join(t, ORDER_MS); call.run(); });
        line.settle(BACK_MS);
    }

    /** Before the game ends: the calls still under way have had their step, but may not have run yet. */
    public void settle() {
        for (Thread t : open) join(t, STEP_MS);
        open.removeIf(o -> !o.isAlive());
    }

    private static void join(Thread t, long ms) {
        try { t.join(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
