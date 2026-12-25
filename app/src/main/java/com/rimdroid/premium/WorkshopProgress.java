package com.rimdroid.premium;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * How far a batch of Workshop mods is while several of them download side by side. The bar runs once
 * over the whole batch, by size: with three at a time "this mod's percent" would jump between them.
 * Plain Java, for the unit tests.
 */
final class WorkshopProgress {

    /** What asking for a mod costs on top of its bytes, so that forty tiny ones move the bar too. */
    private static final long EACH = 512 * 1024;
    /** A mod Steam tells no size of. */
    private static final long UNKNOWN = 4 * 1024 * 1024;

    private final Map<Long, String> names = new LinkedHashMap<>();
    private final Map<Long, Long> sizes = new HashMap<>();
    /** On their way now, the oldest first, with their percent. */
    private final Map<Long, Integer> running = new LinkedHashMap<>();
    private final Set<Long> there = new HashSet<>();
    private int shown;

    /** What is downloaded; told again once collections are unfolded into their mods. */
    synchronized void items(Map<Long, String> titles) {
        names.clear();
        names.putAll(titles);
        shown = 0;
    }

    synchronized void sizes(Map<Long, Long> bytes) { sizes.putAll(bytes); }

    synchronized void start(long id) { running.put(id, 0); }

    synchronized void percent(long id, int p) {
        if (running.containsKey(id)) running.put(id, Math.max(0, Math.min(100, p)));
    }

    synchronized void end(long id, boolean ok) {
        running.remove(id);
        if (ok) there.add(id);
    }

    synchronized int count() { return names.size(); }

    /** The number to show in "3 of 7": the mod after the ones that are there. */
    synchronized int index() { return running.isEmpty() && there.isEmpty() ? 0 : Math.min(names.size(), there.size() + 1); }

    /** Of the whole batch. Never goes back, also not when a mod that failed starts over. */
    synchronized int percent() {
        long all = 0, done = 0;
        for (Long id : names.keySet()) {
            Long bytes = sizes.get(id);
            long size = EACH + (bytes != null && bytes > 0 ? bytes : UNKNOWN);
            all += size;
            Integer p = running.get(id);
            if (there.contains(id)) done += size;
            else if (p != null) done += size / 100 * p;
        }
        if (all > 0) shown = Math.max(shown, (int) (done * 100 / all));
        return shown;
    }

    /** One mod's own percent, or -1 while it waits its turn or is over. */
    synchronized int percentOf(long id) {
        Integer p = running.get(id);
        return p != null ? p : -1;
    }

    /** The mods on their way, by name, the oldest first; null when there is none. */
    synchronized String current() {
        StringBuilder sb = new StringBuilder();
        for (Long id : running.keySet()) {
            String n = names.get(id);
            if (n == null || n.isEmpty()) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(n);
        }
        return sb.length() > 0 ? sb.toString() : null;
    }
}
