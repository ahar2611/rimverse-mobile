package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Workshop ids for mods a save or the mod list names but whose Workshop id nobody wrote down: a
 * save made with local copies of mods records 0 for each. Looks in mod-notes.json, then in ids found
 * before, then searches the Workshop for the mod's name (title only) and takes the item whose title
 * is the same, the most subscribed one if there are several. Found ids are kept; a name with no match
 * is not searched again for a day.
 */
final class WorkshopLookup {
    private static final String TAG = "WorkshopLookup";
    private static final String PREFS = "rd_ws_lookup";
    private static final long MISS_AGAIN_MS = 24L * 60 * 60 * 1000;

    private WorkshopLookup() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** mod-notes ids plus every id found before, packageId (lower case) to Workshop id. No network. */
    static Map<String, String> known(Context c, Map<String, String> notes) {
        Map<String, String> out = new HashMap<>();
        for (Map.Entry<String, ?> e : prefs(c).getAll().entrySet())
            if (e.getKey().startsWith("ws_") && e.getValue() instanceof Long)
                out.put(e.getKey().substring(3), String.valueOf(e.getValue()));
        if (notes != null) out.putAll(notes);
        return out;
    }

    /** One id from {@link #known}, or 0. */
    static long known(Map<String, String> known, String packageId) {
        String ws = known.get(SaveMods.norm(packageId));
        if (ws == null) return 0;
        try { return Long.parseLong(ws.trim()); } catch (NumberFormatException e) { return 0; }
    }

    /** Whether a search for this mod would run (not found before, no recent miss). */
    static boolean worthSearching(Context c, String packageId) {
        SharedPreferences p = prefs(c);
        String id = SaveMods.norm(packageId);
        if (p.contains("ws_" + id)) return false;
        return System.currentTimeMillis() - p.getLong("miss_" + id, 0) > MISS_AGAIN_MS;
    }

    /**
     * Searches the Workshop for each name (packageId to name) and returns the ids it found. Blocking
     * and on the network: off the UI thread. A failed connection returns what it had so far.
     */
    static Map<String, Long> search(Context c, Map<String, String> nameByPackage) {
        Map<String, Long> found = new LinkedHashMap<>();
        SharedPreferences.Editor ed = prefs(c).edit();
        try {
            for (Map.Entry<String, String> e : nameByPackage.entrySet()) {
                String id = SaveMods.norm(e.getKey());
                String name = e.getValue();
                if (name == null || name.trim().isEmpty() || !worthSearching(c, id)) continue;
                WorkshopApi.Query q = new WorkshopApi.Query();
                q.sort = WorkshopApi.SORT_RELEVANCE;
                q.days = 0;
                q.text = name.trim();
                q.textTarget = 1;   // titles only
                WorkshopApi.Page page = WorkshopApi.get().query(q, "*", 20);
                long ws = pick(page.items, name);
                if (ws > 0) { found.put(id, ws); ed.putLong("ws_" + id, ws); }
                else ed.putLong("miss_" + id, System.currentTimeMillis());
            }
        } catch (Exception ex) {
            Log.w(TAG, "Workshop search stopped: " + ex);
        }
        ed.apply();
        return found;
    }

    /** The item titled exactly {@code name} (case, spaces and marks aside); the most subscribed of several. */
    static long pick(List<WorkshopApi.Item> items, String name) {
        String want = normTitle(name);
        if (want.isEmpty()) return 0;
        WorkshopApi.Item best = null;
        for (WorkshopApi.Item it : items) {
            if (it.collection || it.banned || !normTitle(it.title).equals(want)) continue;
            if (best == null || subs(it) > subs(best)) best = it;
        }
        return best == null ? 0 : best.id;
    }

    private static long subs(WorkshopApi.Item it) {
        return Math.max(it.lifetimeSubscriptions, it.subscriptions);
    }

    static String normTitle(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (char ch : s.toLowerCase(Locale.ROOT).toCharArray()) if (Character.isLetterOrDigit(ch)) b.append(ch);
        return b.toString();
    }
}
