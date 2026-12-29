package com.rimdroid.game;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public class GameInstanceManagerTest {

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void onlyInstalledOnesAreListed() throws Exception {
        tmp.newFolder("RimWorld");
        tmp.newFolder("half");
        tmp.newFile("note.txt");
        GameInstanceManager m = new GameInstanceManager(tmp::getRoot, gi -> !gi.getName().equals("half"));
        assertEquals(1, m.getInstances().size());
        assertNotNull(m.getByName("RimWorld"));
        assertNull(m.getByName("half"));
    }

    @Test public void aListInHandStaysAsItWas() throws Exception {
        tmp.newFolder("RimWorld");
        GameInstanceManager m = new GameInstanceManager(tmp::getRoot, gi -> true);
        List<GameInstance> inHand = m.getInstances();
        tmp.newFolder("second");
        m.reload();
        assertEquals(1, inHand.size());
        assertEquals(2, m.getInstances().size());
    }

    /** Home looked for the games while another thread did too: a null came out of the list and the app closed. */
    @Test public void twoThreadsLookingAtOnceSeeWholeLists() throws Exception {
        for (int i = 0; i < 6; i++) tmp.newFolder("game" + i);
        GameInstanceManager m = new GameInstanceManager(tmp::getRoot, gi -> true);
        AtomicBoolean stop = new AtomicBoolean();
        AtomicReference<Throwable> wrong = new AtomicReference<>();
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            Thread th = new Thread(() -> {
                try {
                    while (!stop.get()) {
                        m.reload();
                        List<GameInstance> copy = new ArrayList<>(m.getInstances());
                        if (copy.size() != 6) throw new AssertionError("saw " + copy.size() + " of 6 games");
                        for (GameInstance gi : copy) gi.getName();
                    }
                } catch (Throwable e) {
                    wrong.compareAndSet(null, e);
                }
            });
            threads.add(th);
            th.start();
        }
        Thread.sleep(400);
        stop.set(true);
        for (Thread th : threads) th.join();
        assertTrue(String.valueOf(wrong.get()), wrong.get() == null);
    }
}
