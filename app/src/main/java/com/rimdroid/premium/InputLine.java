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
 *
 * <p>But not all at once: a button that is pressed and let go within one picture of the game is no click
 * for it, so a tap is let go 40 ms after its press. What waited keeps that distance here.
 */
public final class InputLine {
    /** So many wait only while the game stands still. The finger's older places go then, taps and keys never. */
    static final int MANY = 64;
    /** What comes after a press or a lift keeps its distance to it, up to this much. */
    static final long APART_NS = 40_000_000L;

    private static final int PLAIN = 0, MOVE = 1, BUTTON = 2;

    private static final class Entry {
        final Runnable what;
        final int kind;
        final long at = System.nanoTime();
        final long number;
        Entry(Runnable what, int kind, long number) { this.what = what; this.kind = kind; this.number = number; }
    }

    private final ArrayDeque<Entry> waiting = new ArrayDeque<>();
    private final Runnable begin;
    private Thread thread;
    private Entry busy;         // on its way right now
    private long count;
    private Entry button;       // the last press or lift that reached the game
    private long buttonAt;      // and when it did

    /** {@code begin} runs first on the new thread (its priority). */
    public InputLine(Runnable begin) { this.begin = begin; }

    public void send(Runnable what) { add(what, PLAIN); }

    /** Where the finger is now: the next one makes it out of date. */
    public void move(Runnable what) { add(what, MOVE); }

    /** A press or a lift. */
    public void button(Runnable what) { add(what, BUTTON); }

    private synchronized void add(Runnable what, int kind) {
        if (kind == MOVE && waiting.size() >= MANY) dropOldestMove();
        waiting.add(new Entry(what, kind, ++count));
        if (thread == null) {
            thread = new Thread(this::run, "Rimverse touches");
            thread.setDaemon(true);
            thread.start();
        }
        notifyAll();
    }

    private void dropOldestMove() {
        for (Iterator<Entry> i = waiting.iterator(); i.hasNext(); )
            if (i.next().kind == MOVE) { i.remove(); return; }
    }

    /** Waits until all of it has reached the game, at most {@code ms}. True = it has. */
    public synchronized boolean settle(long ms) { return reached(count, ms); }

    /** The newest one in the line now, for {@link #reached}. */
    public synchronized long mark() { return count; }

    /** Waits until everything up to that mark has reached the game, whatever came in since. */
    public synchronized boolean reached(long mark, long ms) {
        long until = System.nanoTime() + ms * 1_000_000L;
        while (busy != null && busy.number <= mark || !waiting.isEmpty() && waiting.peek().number <= mark) {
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

    /** How long the next one still has to wait: none in normal play, where nothing waits in the line. */
    private long early(Entry next) {
        return button == null ? 0 : buttonAt + Math.min(next.at - button.at, APART_NS) - System.nanoTime();
    }

    private void run() {
        begin.run();
        while (true) {
            Entry next;
            synchronized (this) {
                busy = null;
                notifyAll();
                try {
                    while (true) {
                        next = waiting.peek();
                        if (next == null) { wait(); continue; }
                        long left = early(next);
                        if (left <= 0) break;
                        wait(left / 1_000_000L + 1);
                    }
                } catch (InterruptedException e) { return; }
                waiting.poll();
                busy = next;
            }
            next.what.run();
            if (next.kind == BUTTON) { button = next; buttonAt = System.nanoTime(); }
        }
    }
}
