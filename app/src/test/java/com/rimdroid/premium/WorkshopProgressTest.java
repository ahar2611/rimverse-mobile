package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;

/** One bar over a batch of mods that download side by side. */
public class WorkshopProgressTest {
    private static final long MB = 1024 * 1024;

    private static WorkshopProgress batch(long... sizes) {
        Map<Long, String> names = new LinkedHashMap<>();
        Map<Long, Long> bytes = new HashMap<>();
        for (int i = 0; i < sizes.length; i++) {
            names.put(i + 1L, "Mod " + (i + 1));
            if (sizes[i] > 0) bytes.put(i + 1L, sizes[i]);
        }
        WorkshopProgress p = new WorkshopProgress();
        p.sizes(bytes);
        p.items(names);
        return p;
    }

    @Test public void theBarGoesBySizeAndTheNumberByMod() {
        WorkshopProgress p = batch(98 * MB, MB, MB);
        assertEquals(0, p.index());
        assertEquals(0, p.percent());
        p.start(1);
        p.start(2);
        p.start(3);
        assertEquals(1, p.index());
        p.end(2, true);
        p.end(3, true);
        assertEquals("two of three are there", 3, p.index());
        assertTrue("but nearly nothing of the bytes: " + p.percent(), p.percent() < 5);
        p.percent(1, 50);
        assertTrue("" + p.percent(), p.percent() > 45 && p.percent() < 55);
        p.end(1, true);
        assertEquals(100, p.percent());
        assertEquals("never 4 of 3", 3, p.index());
    }

    @Test public void theNamesAreOfTheModsOnTheirWay() {
        WorkshopProgress p = batch(MB, MB, MB);
        assertNull(p.current());
        p.start(1);
        p.start(2);
        assertEquals("Mod 1, Mod 2", p.current());
        p.end(1, true);
        p.start(3);
        assertEquals("Mod 2, Mod 3", p.current());
        assertEquals("waits or is over", -1, p.percentOf(1));
        p.percent(3, 40);
        assertEquals(40, p.percentOf(3));
    }

    @Test public void aSecondTryDoesNotTurnTheBarBack() {
        WorkshopProgress p = batch(10 * MB, 10 * MB);
        p.start(1);
        p.percent(1, 90);
        int before = p.percent();
        p.end(1, false);
        assertEquals(before, p.percent());
        p.start(1);
        assertEquals(before, p.percent());
        assertEquals("its own number starts over", 0, p.percentOf(1));
    }

    @Test public void withoutSizesEveryModCountsTheSame() {
        WorkshopProgress p = batch(0, 0, 0, 0);
        p.start(1);
        p.end(1, true);
        assertEquals(25, p.percent());
    }

    @Test public void aCollectionBecomesItsMods() {
        WorkshopProgress p = batch(0);
        p.items(new LinkedHashMap<>(java.util.Collections.singletonMap(9L, "Nine")));
        assertEquals(1, p.count());
        p.start(9);
        assertEquals("Nine", p.current());
    }
}
