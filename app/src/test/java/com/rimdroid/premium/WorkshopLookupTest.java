package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class WorkshopLookupTest {
    private static WorkshopApi.Item item(long id, String title, long subs) {
        WorkshopApi.Item it = new WorkshopApi.Item();
        it.id = id;
        it.title = title;
        it.lifetimeSubscriptions = subs;
        return it;
    }

    @Test public void picksTheExactTitleMostSubscribed() {
        List<WorkshopApi.Item> items = new ArrayList<>();
        items.add(item(1, "Map Preview (Continued)", 900));
        items.add(item(2, "Map Preview", 50));
        items.add(item(3, "map preview", 400));
        assertEquals(3, WorkshopLookup.pick(items, "Map Preview"));
    }

    @Test public void bracketsAndMarksDontMatter() {
        List<WorkshopApi.Item> items = new ArrayList<>();
        items.add(item(7, "[SBZ] Neat Storage", 10));
        assertEquals(7, WorkshopLookup.pick(items, "[sbz] Neat Storage"));
    }

    @Test public void noExactTitleNoPick() {
        List<WorkshopApi.Item> items = new ArrayList<>();
        items.add(item(1, "Nice Plants Menu Continued", 10));
        WorkshopApi.Item coll = item(2, "Nice Plants Menu", 99);
        coll.collection = true;
        items.add(coll);
        assertEquals(0, WorkshopLookup.pick(items, "Nice Plants Menu"));
        assertEquals(0, WorkshopLookup.pick(items, ""));
    }
}
