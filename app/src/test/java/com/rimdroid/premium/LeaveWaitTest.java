package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;

public class LeaveWaitTest {
    private final InputLine line = new InputLine(() -> { });

    /** A call into an engine whose thread is busy: it is told at once and answers when the save is done. */
    private static Runnable busy(List<String> told, String name, CountDownLatch saved) {
        return () -> {
            told.add(name);
            try { saved.await(); } catch (InterruptedException ignored) { }
        };
    }

    @Test public void aLongSaveNeverHoldsTheMainThreadForFiveSeconds() {
        LeaveWait w = new LeaveWait(line);
        List<String> told = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch saved = new CountDownLatch(1);
        long t0 = System.nanoTime();
        assertFalse(w.call("pause", 2000, busy(told, "pause", saved)));
        assertFalse(w.call("surface", 2000, busy(told, "surface", saved)));
        assertFalse(w.call("stop", 2000, busy(told, "stop", saved)));
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        assertTrue("held for " + ms + " ms", ms >= 2400 && ms < 3500);
        assertEquals(java.util.Arrays.asList("pause", "surface", "stop"), told);
        saved.countDown();
        w.settle();
    }

    @Test public void anAnswerEndsTheWait() {
        LeaveWait w = new LeaveWait(line);
        long t0 = System.nanoTime();
        assertTrue(w.call("pause", 2000, () -> { }));
        assertTrue((System.nanoTime() - t0) / 1_000_000L < 1000);
    }

    @Test public void theWaitsShareOneAllowance() {
        long[] now = {0};
        LeaveWait w = new LeaveWait(line, () -> now[0]);
        assertEquals(2000, w.share(2000));
        long t0 = w.now();
        now[0] += 1800;   // the save took that long to begin
        w.spent(t0);
        assertEquals(LeaveWait.ALLOWANCE_MS - 1800, w.share(2000));
        now[0] += 5000;
        w.spent(t0);
        assertEquals("a call always gets its step", LeaveWait.STEP_MS, w.share(2000));
        w.back();
        assertEquals(2000, w.share(2000));
    }

    @Test public void theReturnWaitsForNoCallForLong() {
        LeaveWait w = new LeaveWait(line);
        CountDownLatch saved = new CountDownLatch(1);
        List<String> told = Collections.synchronizedList(new ArrayList<>());
        w.call("pause", 100, busy(told, "pause", saved));
        long t0 = System.nanoTime();
        w.settle();
        assertTrue((System.nanoTime() - t0) / 1_000_000L < 1000);
        saved.countDown();
    }

    /** .NET while it cleans up: nobody gets in before the gate opens, and then in any order. */
    private static Runnable held(List<String> told, String name, CountDownLatch gate) {
        return () -> {
            try { gate.await(); } catch (InterruptedException ignored) { }
            told.add(name);
        };
    }

    @Test public void theReturnNeverHoldsTheMainThread() {
        LeaveWait w = new LeaveWait(line);
        List<String> told = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch gate = new CountDownLatch(1);
        long t0 = System.nanoTime();
        w.returning(held(told, "start", gate));
        w.returning(held(told, "surface", gate));
        w.returning(held(told, "resume", gate));
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        assertTrue("held for " + ms + " ms", ms < 1000);
        assertTrue(told.isEmpty());
        gate.countDown();
        assertTrue(line.settle(5000));
        assertEquals(java.util.Arrays.asList("start", "surface", "resume"), told);
    }

    @Test public void aPauseNeverComesAfterItsReturn() {
        for (int i = 0; i < 20; i++) {
            LeaveWait w = new LeaveWait(line);
            List<String> told = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch gate = new CountDownLatch(1);
            w.call("pause", 100, held(told, "pause", gate));
            w.returning(held(told, "resume", gate));
            w.call("pause", 100, held(told, "pause again", gate));
            w.returning(held(told, "resume again", gate));
            line.send(held(told, "touch", gate));
            assertTrue(told.isEmpty());
            gate.countDown();
            assertTrue(line.settle(5000));
            assertEquals(java.util.Arrays.asList("pause", "resume", "pause again", "resume again", "touch"), told);
        }
    }

    @Test public void theReturnIsThereAtOnceInNormalPlay() {
        LeaveWait w = new LeaveWait(line);
        List<String> told = Collections.synchronizedList(new ArrayList<>());
        assertTrue(w.call("pause", 2000, () -> told.add("pause")));
        w.returning(() -> told.add("resume"));
        assertEquals(java.util.Arrays.asList("pause", "resume"), told);
    }
}
