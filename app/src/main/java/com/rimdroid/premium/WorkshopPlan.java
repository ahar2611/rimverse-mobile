package com.rimdroid.premium;

import com.rimdroid.mods.ModUpdates;

import java.io.File;
import java.util.HashMap;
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

    /**
     * The exact Workshop version of each mod in {@code modsDir}, by Workshop id. Only what our own
     * download put there has one. A mod that is there twice in different versions, or once without a
     * known version, is left out: it gets downloaded.
     */
    static Map<Long, Long> versions(File modsDir) {
        Map<Long, Long> out = new HashMap<>();
        File[] dirs = modsDir.listFiles(File::isDirectory);
        if (dirs == null) return out;
        for (File d : dirs) {
            if (d.getName().startsWith(".")) continue;
            long id = ModUpdates.workshopId(d);
            if (id == 0) continue;
            long version = ModUpdates.installedVersion(d);
            Long other = out.get(id);
            out.put(id, other != null && other != version ? 0L : version);
        }
        out.values().removeIf(v -> v == 0);
        return out;
    }
}
