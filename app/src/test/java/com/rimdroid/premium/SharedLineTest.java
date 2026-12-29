package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public class SharedLineTest {
    /** A connection that stands, breaks and answers when the test says so. */
    private static final class Fake {
        volatile boolean connected, hungUp;
        SharedLine<Fake, String>.Line line;
    }

    private static final class Fakes extends SharedLine<Fake, String> {
        final List<Fake> made = Collections.synchronizedList(new ArrayList<>());
        Runnable whileCreating = () -> { };

        Fakes(long timeoutMs) { super(timeoutMs); }

        @Override protected Fake create(Line line) {
            whileCreating.run();
            Fake f = new Fake();
            made.add(f);
            return f;
        }
        @Override protected void dial(Line line) { line.client().line = line; }
        @Override protected boolean connected(Fake f) { return f.connected; }
        @Override protected void hangUp(Fake f) { f.hungUp = true; f.connected = false; }

        Fake dialled(int n) throws Exception {
            long until = System.currentTimeMillis() + 10_000;
            while (made.size() <= n || made.get(n).line == null) {
                assertTrue("no connection number " + n, System.currentTimeMillis() < until);
                Thread.sleep(2);
            }
            return made.get(n);
        }
        void stands(int n) throws Exception {
            Fake f = dialled(n);
            f.connected = true;
            f.line.ready("service " + n);
        }
    }

    private final Fakes steam = new Fakes(10_000);
    private final List<Thread> threads = Collections.synchronizedList(new ArrayList<>());
    private final ExecutorService callers = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r);
        t.setDaemon(true);
        threads.add(t);
        return t;
    });

    private Future<SharedLine<Fake, String>.Line> call() { return callers.submit(steam::get); }

    /** Two callers, both waiting for the first connection. */
    private List<Future<SharedLine<Fake, String>.Line>> twoWaiting() throws Exception {
        List<Future<SharedLine<Fake, String>.Line>> two = new ArrayList<>();
        two.add(call());
        steam.dialled(0);
        two.add(call());
        long until = System.currentTimeMillis() + 10_000;
        while (threads.size() < 2 || threads.get(0).getState() != Thread.State.TIMED_WAITING
                || threads.get(1).getState() != Thread.State.TIMED_WAITING) {
            assertTrue("nobody waits", System.currentTimeMillis() < until);
            Thread.sleep(2);
        }
        return two;
    }

    private static SharedLine<Fake, String>.Line answer(Future<SharedLine<Fake, String>.Line> f) throws Exception {
        return f.get(10, TimeUnit.SECONDS);
    }

    private static String refusal(Future<SharedLine<Fake, String>.Line> f) throws Exception {
        try { f.get(10, TimeUnit.SECONDS); }
        catch (ExecutionException e) {
            assertTrue(String.valueOf(e.getCause()), e.getCause() instanceof IOException);
            return e.getCause().getMessage();
        }
        fail("it answered");
        return null;
    }

    /** The second caller used to throw the first one's connection away while it was being made. */
    @Test
    public void whoComesMeanwhileWaitsForTheSameConnection() throws Exception {
        List<Future<SharedLine<Fake, String>.Line>> two = twoWaiting();
        Future<SharedLine<Fake, String>.Line> first = two.get(0), second = two.get(1);
        assertFalse(first.isDone());
        assertFalse(second.isDone());
        steam.stands(0);
        assertEquals("service 0", answer(first).service());
        assertSame(answer(first), answer(second));
        assertSame(answer(first), answer(call()));
        assertEquals(1, steam.made.size());
        assertFalse(steam.made.get(0).hungUp);
    }

    /** Two calls fail with the network; the slower one must not end what the faster one has made since. */
    @Test
    public void aFailedCallGivesUpOnlyItsOwnConnection() throws Exception {
        Future<SharedLine<Fake, String>.Line> one = call();
        steam.stands(0);
        SharedLine<Fake, String>.Line old = answer(one);
        steam.drop(old);
        assertTrue(steam.made.get(0).hungUp);
        Future<SharedLine<Fake, String>.Line> again = call();
        steam.stands(1);
        SharedLine<Fake, String>.Line now = answer(again);
        assertNotSame(old, now);
        steam.drop(old);
        assertFalse(steam.made.get(1).hungUp);
        assertSame(now, answer(call()));
        assertEquals(2, steam.made.size());
    }

    @Test
    public void everybodyWhoWaitsHearsThatItFailed() throws Exception {
        List<Future<SharedLine<Fake, String>.Line>> two = twoWaiting();
        Fake f = steam.made.get(0);
        f.line.failed("disconnected");
        f.line.failed("something later");
        assertEquals("Can't reach Steam: disconnected", refusal(two.get(0)));
        assertEquals("Can't reach Steam: disconnected", refusal(two.get(1)));
        assertEquals(1, steam.made.size());
        assertTrue(f.hungUp);
        assertFalse(f.line.open());
        Future<SharedLine<Fake, String>.Line> next = call();
        steam.stands(1);
        assertEquals("service 1", answer(next).service());
    }

    @Test
    public void aLostConnectionIsMadeAgain() throws Exception {
        Future<SharedLine<Fake, String>.Line> one = call();
        steam.stands(0);
        answer(one);
        steam.made.get(0).connected = false;   // the library knows before its word arrives here
        Future<SharedLine<Fake, String>.Line> two = call();
        steam.stands(1);
        assertEquals("service 1", answer(two).service());
        assertTrue(steam.made.get(0).hungUp);
        steam.made.get(1).line.failed("disconnected");
        Future<SharedLine<Fake, String>.Line> three = call();
        steam.stands(2);
        assertEquals("service 2", answer(three).service());
    }

    @Test
    public void itWaitsNoLongerThanItsTime() throws Exception {
        Fakes slow = new Fakes(80);
        try {
            slow.get();
            fail("it answered");
        } catch (IOException e) {
            assertEquals("Can't reach Steam: timed out", e.getMessage());
        }
        assertTrue(slow.made.get(0).hungUp);
        slow.made.get(0).line.ready("too late");
        assertEquals(1, slow.made.size());
    }

    /** Given up while the library was still being loaded: nothing may stay connected behind it. */
    @Test
    public void givenUpBeforeItWasDialled() throws Exception {
        steam.whileCreating = steam::drop;
        assertEquals("Can't reach Steam: disconnected", refusal(call()));
        assertTrue(steam.made.get(0).hungUp);
        assertEquals(null, steam.made.get(0).line);
    }

    @Test
    public void nothingToGiveUp() {
        steam.drop();
        steam.drop(null);
        assertEquals(0, steam.made.size());
    }
}
