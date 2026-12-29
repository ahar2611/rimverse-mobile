package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;

public class SyncTurnTest {
    private final SyncTurn turn = new SyncTurn();
    private final List<String> log = Collections.synchronizedList(new ArrayList<>());

    /** A sync that works in small steps until it is through or its turn is over, as CloudSync does. */
    private Thread sync(String name, int mine, int steps, CountDownLatch in) {
        Thread t = new Thread(() -> {
            try {
                if (!turn.enter(mine, 5_000)) { log.add(name + " kept off"); return; }
                try {
                    if (in != null) in.countDown();
                    for (int i = 0; i < steps && !turn.over(mine); i++) Thread.sleep(5);
                    log.add(name + (turn.over(mine) ? " stopped" : " done"));
                } finally { turn.leave(); }
            } catch (InterruptedException ignored) { }
        });
        t.start();
        return t;
    }

    @Test public void aGameThatStartsEndsTheSyncAndThenHasItsOwn() throws Exception {
        CountDownLatch in = new CountDownLatch(1);
        Thread after = sync("after the game", turn.now(), 100_000, in);
        in.await();
        Thread before = sync("before the next", turn.gameStarts(), 1, null);
        after.join(5_000);
        before.join(5_000);
        assertEquals(Arrays.asList("after the game stopped", "before the next done"), log);
    }

    @Test public void twoSyncsNeverRunTogether() throws Exception {
        CountDownLatch in = new CountDownLatch(1);
        Thread first = sync("pull", turn.gameStarts(), 20, in);
        in.await();
        Thread second = sync("sync", turn.now(), 1, null);   // the game was closed again at once
        first.join(5_000);
        second.join(5_000);
        assertEquals(Arrays.asList("pull done", "sync done"), log);
    }

    @Test public void aSyncThatStillWaitsWhenAGameStartsKeepsOff() throws Exception {
        int old = turn.now(), game = turn.gameStarts();
        assertFalse(turn.enter(old, 1_000));
        Thread pull = sync("pull", game, 1, null);   // and it holds nobody up
        pull.join(5_000);
        assertEquals(Collections.singletonList("pull done"), log);
    }

    @Test public void theWaitHasAnEnd() throws Exception {
        CountDownLatch in = new CountDownLatch(1);
        Thread first = sync("first", turn.now(), 60, in);
        in.await();
        long at = System.nanoTime();
        assertFalse(turn.enter(turn.now(), 30));
        assertTrue(System.nanoTime() - at < 250_000_000L);
        first.join(5_000);
        assertTrue(turn.enter(turn.now(), 0));
        turn.leave();
    }

    @Test public void whileOneRunsItIsTaken() throws Exception {
        assertFalse(turn.taken());
        CountDownLatch in = new CountDownLatch(1);
        Thread one = sync("one", turn.now(), 100_000, in);
        in.await();
        assertTrue(turn.taken());
        turn.gameStarts();
        one.join(5_000);
        assertFalse(turn.taken());
    }
}
