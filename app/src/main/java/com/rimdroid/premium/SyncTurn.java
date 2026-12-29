package com.rimdroid.premium;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Whose turn it is with the saves. One sync at a time: two at once would take each other's downloads. And a sync
 * that began before a game starts is over with that start: the saves must not change under a colony that is being
 * played, and the game's own sync comes after it.
 */
final class SyncTurn {
    private final ReentrantLock one = new ReentrantLock(true);
    private final AtomicInteger games = new AtomicInteger();

    /** A game starts now: every turn taken before is over. The answer is the turn of this game's own pull. */
    int gameStarts() { return games.incrementAndGet(); }

    /** The turn of a sync that is asked for now. */
    int now() { return games.get(); }

    boolean over(int turn) { return games.get() != turn; }

    /** Waits until no other sync runs any more. False when that took longer, or the turn is over: then keep off. */
    boolean enter(int turn, long maxMs) throws InterruptedException {
        if (!one.tryLock(maxMs, TimeUnit.MILLISECONDS)) return false;
        if (!over(turn)) return true;
        one.unlock();
        return false;
    }

    void leave() { one.unlock(); }

    /** A sync runs right now. */
    boolean taken() { return one.isLocked(); }
}
