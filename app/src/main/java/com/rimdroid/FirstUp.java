package com.rimdroid;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * The first of several connections that stands. One is tried; when it stays silent for a while, or fails,
 * the next is tried beside it, and whichever stands first is taken. The others are given up.
 *
 * <p>Nobody gives up a slow connection because of that: it goes on next to the new one.
 */
abstract class FirstUp<C> {
    enum State { WAITS, UP, DOWN }

    /** How many are tried at most. */
    static final int MOST = 3;
    private static final long LOOK_MS = 25;

    private final long patienceMs, timeoutMs;

    FirstUp(long patienceMs, long timeoutMs) {
        this.patienceMs = patienceMs;
        this.timeoutMs = timeoutMs;
    }

    /** Starts the next connection, or null when there is nowhere else to go. */
    protected abstract C dial();
    protected abstract State state(C c);
    protected abstract void hangUp(C c);
    /** This one was silent, or failed, and then another one stood. */
    protected abstract void beaten(C c);

    protected long now() { return System.nanoTime() / 1_000_000; }
    protected void sleep(long ms) throws InterruptedException { Thread.sleep(ms); }

    /**
     * Waits for it. When none can be made, it is the last one that failed; when none stands in time, the one
     * that has waited longest. Null once nobody wants it any more.
     */
    final C get(BooleanSupplier wanted) throws InterruptedException {
        List<C> tried = new ArrayList<>(), waiting = new ArrayList<>();
        C taken = null;
        try {
            long began = now(), last = began;
            boolean more = true;
            while (wanted.getAsBoolean()) {
                for (C c : new ArrayList<>(waiting)) {
                    State s = state(c);
                    if (s == State.WAITS) continue;
                    waiting.remove(c);
                    if (s == State.DOWN) continue;
                    taken = c;
                    for (C other : tried) if (other != c) beaten(other);
                    return c;
                }
                if (more && (waiting.isEmpty() || now() - last >= patienceMs)) {
                    C next = tried.size() < MOST ? dial() : null;
                    if (next != null) {
                        tried.add(next);
                        waiting.add(next);
                        last = now();
                        continue;
                    }
                    more = false;
                }
                if (waiting.isEmpty()) return taken = tried.isEmpty() ? null : tried.get(tried.size() - 1);
                if (now() - began >= timeoutMs) return taken = waiting.get(0);
                sleep(LOOK_MS);
            }
            return null;
        } finally {
            for (C c : tried) if (c != taken) hangUp(c);
        }
    }
}
