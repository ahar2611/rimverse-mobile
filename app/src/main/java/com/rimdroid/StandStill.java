package com.rimdroid;

import java.util.function.LongSupplier;

/** Whether a download stands still because nobody answers: something went wrong, and nothing came since. */
final class StandStill {
    static final long AFTER_MS = 15_000;

    private final LongSupplier clock;
    private long last;
    private boolean trouble = true;   // until the first answer: there is no connection yet

    StandStill(LongSupplier clock) {
        this.clock = clock;
        last = clock.getAsLong();
    }

    /** It moves: a piece came, or Steam let us in. */
    synchronized void moves() { trouble = false; last = clock.getAsLong(); }

    /** Not there yet, but something answered. */
    synchronized void answered() { last = clock.getAsLong(); }

    /** The connection went, or a server didn't give what it was asked for. */
    synchronized void trouble() { trouble = true; }

    synchronized boolean now() { return trouble && clock.getAsLong() - last >= AFTER_MS; }
}
