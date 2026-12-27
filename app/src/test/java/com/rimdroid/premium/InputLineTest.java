package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;

public class InputLineTest {
    private final List<String> game = Collections.synchronizedList(new ArrayList<>());
    private final CountDownLatch cleaned = new CountDownLatch(1);

    private Runnable tell(String what) { return () -> game.add(what); }

    /** .NET cleans up: whoever calls in waits. */
    private Runnable held(String what) {
        return () -> {
            try { cleaned.await(); } catch (InterruptedException ignored) { }
            game.add(what);
        };
    }

    @Test public void everythingArrivesInOrder() {
        InputLine line = new InputLine(tell("begin"));
        List<String> want = new ArrayList<>();
        want.add("begin");
        for (int i = 0; i < 500; i++) {
            if (i % 5 == 0) line.send(tell("" + i)); else line.send(tell("m" + i));
            want.add(i % 5 == 0 ? "" + i : "m" + i);
        }
        assertTrue(line.settle(5000));
        assertEquals(want, game);
    }

    @Test public void aCleanUpNeverHoldsTheCaller() {
        InputLine line = new InputLine(() -> { });
        long t0 = System.nanoTime();
        line.send(held("down"));
        for (int i = 0; i < 3000; i++) line.move(tell("m" + i));
        line.send(tell("up"));
        line.send(tell("down 2"));
        line.send(tell("up 2"));
        assertFalse(line.settle(50));
        assertTrue("held the caller", (System.nanoTime() - t0) / 1_000_000L < 1500);
        cleaned.countDown();
        assertTrue(line.settle(5000));
        // Every tap, the newest places of the finger, and nothing out of order.
        assertEquals("down", game.get(0));
        assertEquals(List.of("m2999", "up", "down 2", "up 2"), game.subList(game.size() - 4, game.size()));
        assertTrue("" + game.size(), game.size() <= InputLine.MANY + 5);
        int last = -1;
        for (String s : game) if (s.startsWith("m")) {
            int n = Integer.parseInt(s.substring(1));
            assertTrue(n > last);
            last = n;
        }
    }

    @Test public void tapsAreNeverLeftOut() {
        InputLine line = new InputLine(() -> { });
        line.send(held("first"));
        for (int i = 0; i < 200; i++) line.send(tell("tap"));
        cleaned.countDown();
        assertTrue(line.settle(5000));
        assertEquals(201, game.size());
    }

    @Test public void aClosingGameGetsNothingMore() {
        InputLine line = new InputLine(() -> { });
        line.send(held("first"));
        for (int i = 0; i < 5; i++) line.send(tell("late"));
        assertFalse(line.settle(50));
        line.drop();
        cleaned.countDown();
        assertTrue(line.settle(5000));
        assertEquals(List.of("first"), game);
    }

    /** A tap made while .NET is held: the game has to see the press before the lift, or it is no click. */
    @Test public void aTapThatWaitedIsStillAClick() throws InterruptedException {
        List<Long> when = Collections.synchronizedList(new ArrayList<>());
        InputLine line = new InputLine(() -> { });
        line.send(held("first"));
        for (int tap = 0; tap < 2; tap++) {
            line.button(() -> { game.add("down"); when.add(System.nanoTime()); });
            Thread.sleep(45);
            line.button(() -> { game.add("up"); when.add(System.nanoTime()); });
            Thread.sleep(10);
        }
        cleaned.countDown();
        assertTrue(line.settle(5000));
        assertEquals(List.of("first", "down", "up", "down", "up"), game);
        assertTrue("lift after " + (when.get(1) - when.get(0)), when.get(1) - when.get(0) >= InputLine.APART_NS);
        assertTrue("next press after " + (when.get(2) - when.get(1)), when.get(2) - when.get(1) >= 10_000_000L);
        assertTrue("next lift after " + (when.get(3) - when.get(2)), when.get(3) - when.get(2) >= InputLine.APART_NS);
        assertTrue("together " + (when.get(3) - when.get(0)), when.get(3) - when.get(0) < 1_000_000_000L);
    }

    @Test public void nothingWaitsInNormalPlay() throws InterruptedException {
        InputLine line = new InputLine(() -> { });
        long[] late = {0};
        for (int i = 0; i < 30; i++) {
            long t = System.nanoTime();
            Runnable look = () -> late[0] = Math.max(late[0], System.nanoTime() - t);
            if (i % 3 == 1) line.move(look); else line.button(look);
            Thread.sleep(8);
        }
        assertTrue(line.settle(5000));
        assertTrue("late by " + late[0], late[0] < InputLine.APART_NS);
    }

    @Test public void aClosingGameDoesntGetTheLiftThatStillWaits() throws InterruptedException {
        InputLine line = new InputLine(() -> { });
        line.send(held("first"));
        line.button(tell("down"));
        Thread.sleep(45);
        line.button(tell("up"));
        cleaned.countDown();
        while (game.size() < 2) Thread.sleep(1);
        line.drop();
        assertTrue(line.settle(1000));
        Thread.sleep(60);
        assertEquals(List.of("first", "down"), game);
    }

    @Test public void aMarkDoesntWaitForWhatCameLater() {
        InputLine line = new InputLine(() -> { });
        line.send(() -> { });
        long mark = line.mark();
        java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
        line.send(() -> { try { gate.await(); } catch (InterruptedException ignored) { } });
        assertTrue(line.reached(mark, 5000));
        assertFalse(line.settle(50));
        gate.countDown();
        assertTrue(line.settle(5000));
    }
}
