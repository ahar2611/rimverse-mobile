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
}
