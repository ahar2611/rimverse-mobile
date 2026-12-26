package com.rimdroid.premium;

import java.util.ArrayDeque;
import java.util.Iterator;

/**
 * Touches and keys on their way to the game, on a thread of their own.
 *
 * <p>The engine takes them in .NET code, and whoever calls into .NET while it cleans up its memory waits
 * until that is done. On a 4 GB phone with everything in compressed memory one clean-up took nine
 * seconds. The main thread waited in the first touch, and after five seconds Android called the game
 * frozen and closed it (three reports from one phone, Dec 26).
 *
 * <p>So the main thread only puts them down here, in order, and never waits. What came in during a
 * clean-up reaches the game right after it.
 */
public final class InputLine {
    /** So many wait only while the game stands still. The finger's older places go then, taps and keys never. */
    static final int MANY = 64;

    private static final class Entry {
        final Runnable what;
        final boolean move;
        Entry(Runnable what, boolean move) { this.what = what; this.move = move; }
    }

    private final ArrayDeque<Entry> waiting = new ArrayDeque<>();
    private final Runnable begin;
    private Thread thread;
    private boolean busy;

    /** {@code begin} runs first on the new thread (its priority). */
    public InputLine(Runnable begin) { this.begin = begin; }

    public void send(Runnable what) { add(what, false); }

    /** Where the finger is now: the next one makes it out of date. */
    public void move(Runnable what) { add(what, true); }

    private synchronized void add(Runnable what, boolean move) {
        if (move && waiting.size() >= MANY) dropOldestMove();
        waiting.add(new Entry(what, move));
        if (thread == null) {
            thread = new Thread(this::run, "Rimverse touches");
            thread.setDaemon(true);
            thread.start();
        }
        notifyAll();
    }

    private void dropOldestMove() {
        for (Iterator<Entry> i = waiting.iterator(); i.hasNext(); )
            if (i.next().move) { i.remove(); return; }
    }

    /** Waits until all of it has reached the game, at most {@code ms}. True = it has. */
    public synchronized boolean settle(long ms) {
        long until = System.nanoTime() + ms * 1_000_000L;
        while (busy || !waiting.isEmpty()) {
            long left = (until - System.nanoTime()) / 1_000_000L;
            if (left <= 0) return false;
            try { wait(left); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
        return true;
    }

    /** The game is closing: what still waits has nobody to go to. */
    public synchronized void drop() {
        waiting.clear();
        notifyAll();
    }

    private void run() {
        begin.run();
        while (true) {
            Entry next;
            synchronized (this) {
                busy = false;
                notifyAll();
                while (waiting.isEmpty()) {
                    try { wait(); } catch (InterruptedException e) { return; }
                }
                next = waiting.poll();
                busy = true;
            }
            next.what.run();
        }
    }
}
