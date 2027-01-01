package com.rimdroid;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Waits until the library is through with a download. Its own promise can't be relied on: after a failure it stays
 * open for good (DepotDownloader 1.8.0), and for a piece that it lost (one it couldn't unpack) it waits for ever.
 */
final class DownloadWait {
    static final long STUCK_MS = 120_000, OFFLINE_MS = 600_000;

    /** Nothing came of the download any more. */
    static final class Stuck extends IOException {
        Stuck(long ms) { super("nothing came for " + ms / 1000 + " s"); }
    }

    private final LongSupplier clock;
    private volatile long last;
    private volatile long after = STUCK_MS;

    DownloadWait(LongSupplier clock) { this.clock = clock; }

    /** The library did something. */
    void sign() { last = clock.getAsLong(); }

    /** And a piece of the game came of it. */
    void piece() { sign(); after = STUCK_MS; }

    /**
     * @param over     it failed or was stopped: don't wait for the promise
     * @param offline  the phone has no network just now
     * @param patient  a phone without a network is waited for as long as it takes, otherwise ten minutes
     * @throws Stuck   no sign of life for two minutes; the next time for twice as long, until a piece comes
     */
    void until(CompletableFuture<?> end, BooleanSupplier over, BooleanSupplier offline, boolean patient, long stepMs)
            throws Exception {
        sign();
        while (!over.getAsBoolean()) {
            try {
                end.get(stepMs, TimeUnit.MILLISECONDS);
                return;
            } catch (TimeoutException e) {
                long still = clock.getAsLong() - last;
                if (still < after) continue;
                if (offline.getAsBoolean() && (patient || still < OFFLINE_MS)) continue;
                after *= 2;   // a silent network isn't cured by asking more often
                throw new Stuck(still);
            }
        }
    }
}
