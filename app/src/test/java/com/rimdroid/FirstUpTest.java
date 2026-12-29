package com.rimdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Time passes only while it sleeps. */
public class FirstUpTest {
    private static final long NEVER = Long.MAX_VALUE;

    /** Each connection stands, or fails (below zero), so many milliseconds after it was started. */
    private static final class Fakes extends FirstUp<Integer> {
        final long[] takes;
        final List<Long> started = new ArrayList<>();
        final List<Integer> hungUp = new ArrayList<>(), beaten = new ArrayList<>();
        long now = 1_000_000;

        Fakes(long... takes) { super(3000, 20_000); this.takes = takes; }

        @Override protected Integer dial() {
            if (started.size() == takes.length) return null;
            started.add(now - 1_000_000);
            return started.size() - 1;
        }
        @Override protected State state(Integer c) {
            long after = now - 1_000_000 - started.get(c);
            if (takes[c] < 0) return after >= -takes[c] ? State.DOWN : State.WAITS;
            return after >= takes[c] ? State.UP : State.WAITS;
        }
        @Override protected void hangUp(Integer c) { hungUp.add(c); }
        @Override protected void beaten(Integer c) { beaten.add(c); }
        @Override protected long now() { return now; }
        @Override protected void sleep(long ms) throws InterruptedException {
            if (Thread.interrupted()) throw new InterruptedException();
            now += ms;
        }
        long spent() { return now - 1_000_000; }
        Integer get() throws InterruptedException { return get(() -> true); }
    }

    @Test
    public void usuallyOneIsEnough() throws Exception {
        Fakes f = new Fakes(900, 100);
        assertEquals(0, (int) f.get());
        assertEquals(1, f.started.size());
        assertTrue(f.hungUp.isEmpty());
        assertTrue(f.beaten.isEmpty());
    }

    /** Singapore: silent for 15 seconds. */
    @Test
    public void aSilentOneGetsCompany() throws Exception {
        Fakes f = new Fakes(15_800, 800, 1);
        assertEquals(1, (int) f.get());
        assertEquals("[0, 3000]", f.started.toString());
        assertEquals(3800, f.spent());
        assertEquals("[0]", f.hungUp.toString());
        assertEquals("[0]", f.beaten.toString());
    }

    /** On a slow network the first one still wins, it isn't given up for the second. */
    @Test
    public void aSlowOneGoesOn() throws Exception {
        Fakes f = new Fakes(5000, 5000, 5000);
        assertEquals(0, (int) f.get());
        assertEquals(5000, f.spent());
        assertEquals("[1]", f.hungUp.toString());
    }

    @Test
    public void afterAFailureTheNextComesAtOnce() throws Exception {
        Fakes f = new Fakes(-200, 700);
        assertEquals(1, (int) f.get());
        assertEquals("[0, 200]", f.started.toString());
        assertEquals("[0]", f.beaten.toString());
    }

    /** Without a network: the caller gets a failed one, with the library's word about it inside. */
    @Test
    public void allFail() throws Exception {
        Fakes f = new Fakes(-10, -10, -10, 5);
        assertEquals(FirstUp.MOST - 1, (int) f.get());
        assertEquals(FirstUp.MOST, f.started.size());
        assertEquals("[0, 1]", f.hungUp.toString());
        assertTrue("nobody was better", f.beaten.isEmpty());
        assertTrue(f.spent() < 200);
    }

    @Test
    public void allSilentGivesTheOldest() throws Exception {
        Fakes f = new Fakes(NEVER, NEVER, NEVER, NEVER);
        assertEquals(0, (int) f.get());
        assertEquals("[0, 3000, 6000]", f.started.toString());
        assertEquals(20_000, f.spent());
        assertEquals("[1, 2]", f.hungUp.toString());
    }

    @Test
    public void nobodyWantsItAnyMore() throws Exception {
        Fakes f = new Fakes(NEVER, NEVER);
        assertNull(f.get(() -> f.spent() < 4000));
        assertEquals("[0, 1]", f.hungUp.toString());
        Fakes none = new Fakes(1);
        assertNull(none.get(() -> false));
        assertTrue(none.started.isEmpty());
    }

    @Test
    public void interrupted() {
        Fakes f = new Fakes(NEVER);
        Thread.currentThread().interrupt();
        try {
            f.get();
            fail();
        } catch (InterruptedException e) {
            assertEquals("[0]", f.hungUp.toString());
        }
    }
}
