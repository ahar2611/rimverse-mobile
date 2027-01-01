package com.rimdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** The library's promise stays open after a failure and for a piece that it lost: here it never ends. */
public class DownloadWaitTest {
    private final CompletableFuture<Void> never = new CompletableFuture<>();
    private final BooleanSupplier no = () -> false, yes = () -> true;
    private long now;
    /** Each look at the clock is 10 s later. */
    private final DownloadWait w = new DownloadWait(() -> now += 10_000);

    @Test(timeout = 10_000) public void aFailureEndsIt() throws Exception {
        AtomicReference<Throwable> error = new AtomicReference<>();
        new Thread(() -> {
            try { Thread.sleep(50); } catch (InterruptedException ignored) { }
            error.set(new Exception("not available from this account"));
        }).start();
        new DownloadWait(() -> 0).until(never, () -> error.get() != null, no, true, 5);
    }

    @Test(timeout = 10_000) public void theEndEndsIt() throws Exception {
        w.until(CompletableFuture.completedFuture(null), no, no, true, 5);
    }

    private long stuckAfter(BooleanSupplier offline, boolean patient) {
        long from = now;
        DownloadWait.Stuck s = assertThrows(DownloadWait.Stuck.class, () -> w.until(never, no, offline, patient, 1));
        assertTrue(s.getMessage(), s.getMessage().startsWith("nothing came for "));
        return now - from;
    }

    @Test(timeout = 10_000) public void silenceEndsItAndTheNextTimeLater() {
        assertEquals(130_000, stuckAfter(no, true));
        assertEquals(250_000, stuckAfter(no, true));
        w.piece();
        assertEquals(130_000, stuckAfter(no, true));
    }

    @Test(timeout = 10_000) public void withoutANetworkItWaits() {
        assertEquals("a download without a second attempt", 610_000, stuckAfter(yes, false));
        stuckAfter(() -> now < 2_000_000, true);
        assertTrue("one that is tried again: until the network is back", now >= 2_000_000);
    }

    @Test(timeout = 10_000) public void aStoppedOneDoesNotStart() throws Exception {
        w.until(never, yes, no, true, 5);
    }
}
