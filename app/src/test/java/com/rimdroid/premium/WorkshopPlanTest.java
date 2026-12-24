package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Test;

public class WorkshopPlanTest {

    private static Map<Long, String> map(Object... idsAndTitles) {
        Map<Long, String> m = new LinkedHashMap<>();
        for (int i = 0; i < idsAndTitles.length; i += 2) m.put(((Number) idsAndTitles[i]).longValue(), (String) idsAndTitles[i + 1]);
        return m;
    }

    @Test public void aCollectionBecomesItsMods() {
        Map<Long, String> titles = map(900, "My collection");
        WorkshopPlan.unfold(titles, map(11, "Harmony", 12, "HugsLib"));
        assertEquals(map(11, "Harmony", 12, "HugsLib"), titles);
    }

    @Test public void aModKeepsTheTitleItWasAskedForWith() {
        Map<Long, String> titles = map(11, "Harmony", 900, "My collection");
        WorkshopPlan.unfold(titles, map(11, null, 12, "HugsLib"));
        assertEquals(map(11, "Harmony", 12, "HugsLib"), titles);
        assertEquals(Arrays.asList(11L, 12L), new ArrayList<>(titles.keySet()));
    }

    @Test public void noTitleFromSteamLeavesTheNumber() {
        Map<Long, String> titles = map(900, "My collection");
        WorkshopPlan.unfold(titles, map(12, null, 13, ""));
        assertEquals(map(12, "12", 13, "13"), titles);
    }
}
