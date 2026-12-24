package com.rimdroid.premium;

import java.util.LinkedHashMap;
import java.util.Map;

/** What a Workshop download gets, worked out before the first file. Plain Java, for the unit tests. */
final class WorkshopPlan {

    private WorkshopPlan() {}

    /**
     * A collection among the wanted ones is its mods from here on: they are what arrives or fails, not
     * the collection's own number (adding a collection used to end with "couldn't get" its name).
     *
     * @param titles what was asked for, id to title; becomes what is downloaded, in {@code items}' order
     * @param items  what the downloader made of it, id to Steam's title (null: not known)
     */
    static void unfold(Map<Long, String> titles, Map<Long, String> items) {
        Map<Long, String> asked = new LinkedHashMap<>(titles);
        titles.clear();
        for (Map.Entry<Long, String> e : items.entrySet()) {
            String t = asked.get(e.getKey());
            if (t == null) t = e.getValue();
            titles.put(e.getKey(), t == null || t.isEmpty() ? String.valueOf(e.getKey()) : t);
        }
    }
}
