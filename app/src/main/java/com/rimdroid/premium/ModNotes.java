package com.rimdroid.premium;

import android.content.Context;
import android.util.Log;

import com.rimdroid.BuildConfig;
import com.rimdroid.R;
import com.rimdroid.mods.ModList;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Mods that Rimverse already covers, or that clash with its touch UI (Lanney's rule, Dec 13): a
 * covered mod gets a badge and stays usable, one that may clash gets a warning, and only a real
 * conflict is switched off before a start.
 * The list is ours (downloads/mod-notes.json in this repo); a copy ships in the APK and a newer
 * one is fetched at most once a day.
 */
final class ModNotes {
    private static final String TAG = "RimDroid/ModNotes";
    private static final String URL_NOTES =
            "https://raw.githubusercontent.com/ahar2611/rimverse-mobile/master/downloads/mod-notes.json";
    private static final String ASSET = "mods/mod-notes.json";
    private static final long REFRESH_MS = 24L * 60 * 60 * 1000;
    static final String PREF_SWITCHED_OFF = "rd_mods_switched_off";

    static final String COVERED = "covered", PARTLY = "partly", WARN = "warn", CONFLICT = "conflict";
    /** No longer updated by its author; {@link Note#replacementId} names a maintained version, if any. */
    static final String ABANDONED = "abandoned";

    static final class Note {
        final String name, overlap, note;
        /** ABANDONED only: the maintained version's Workshop id (0 = none yet) and title. */
        long replacementId;
        String replacementName = "";
        Note(String name, String overlap, String note) { this.name = name; this.overlap = overlap; this.note = note; }
        boolean conflict() { return CONFLICT.equals(overlap); }
        boolean abandoned() { return ABANDONED.equals(overlap); }
        boolean hasReplacement() { return abandoned() && replacementId > 0; }
        /** A mod for another RimWorld version, with the one made for the player's (ModVersions). */
        static Note newer(String name, ModVersions.Newer to) {
            Note n = new Note(name, ABANDONED, "");
            n.replacementId = to.id;
            n.replacementName = to.name;
            return n;
        }
    }

    static final class Notes {
        final Map<String, Note> byWorkshop = new HashMap<>(), byPackage = new HashMap<>();
        /** packageId (lower case) to Workshop id, for mods the list names both ways. */
        final Map<String, String> workshopByPackage = new HashMap<>();
        /** L6: Workshop ids for the "Runs well on phones" shelf, in order. */
        final java.util.List<String> shelf = new java.util.ArrayList<>();
        /** The list had a "shelf" array (an older downloaded copy may not). */
        boolean hasShelf;
        /** Workshop ids of mods we checked ourselves and found working: each counts as a Works vote. */
        final java.util.Set<String> tested = new java.util.HashSet<>();
        boolean hasTested;

        boolean tested(String workshopId) { return workshopId != null && tested.contains(workshopId); }

        /** The Workshop version we checked (Steam's time_updated, seconds), per Workshop id ("tested_at"). */
        final Map<String, Long> testedAt = new HashMap<>();

        /**
         * Our check was of an older version: {@code versionSeconds} (Steam's time_updated of the version
         * at hand, 0 = unknown) is newer than the one we tested. False without a recorded version.
         */
        boolean updatedSince(String workshopId, long versionSeconds) {
            Long t = workshopId == null ? null : testedAt.get(workshopId);
            return tested(workshopId) && t != null && t > 0 && versionSeconds > t + 60;
        }

        /** Our check still counts: we tested this mod and it hasn't been updated since. */
        boolean testedNow(String workshopId, long versionSeconds) {
            return tested(workshopId) && !updatedSince(workshopId, versionSeconds);
        }

        /** The note for a mod: by its Workshop id, else by its packageId (a copy made by hand). */
        Note find(String workshopId, String packageId) {
            Note n = workshopId == null ? null : byWorkshop.get(workshopId);
            if (n == null && packageId != null) {
                n = byPackage.get(packageId.toLowerCase(Locale.ROOT));
                // A maintained version often keeps the old packageId: a Workshop mod is only "no longer
                // updated" by its own Workshop id.
                if (n != null && n.abandoned() && workshopId != null) n = null;
            }
            return n;
        }
    }

    private static volatile Notes cached;
    private static volatile boolean refreshing;

    private ModNotes() {}

    private static File cacheFile(Context c) { return new File(c.getFilesDir(), "mods/mod-notes.json"); }

    /** The newest list we have: the downloaded copy, else the one in the APK. Never null. */
    static Notes load(Context c) {
        Notes n = cached;
        if (n != null) return n;
        File f = cacheFile(c);
        if (f.isFile()) {
            try (InputStream in = new FileInputStream(f)) {
                n = parse(read(in));
            } catch (Exception e) {
                Log.w(TAG, "Downloaded mod notes unreadable, using the bundled copy: " + e);
            }
        }
        if (n == null || !n.hasShelf || !n.hasTested) {
            Notes bundled;
            try (InputStream in = c.getAssets().open(ASSET)) {
                bundled = parse(read(in));
            } catch (Exception e) {
                Log.w(TAG, "Bundled mod notes unreadable: " + e);
                bundled = new Notes();
            }
            // A downloaded list from before the shelf existed keeps the shelf that shipped in the APK.
            if (n == null) n = bundled;
            else {
                if (!n.hasShelf) n.shelf.addAll(bundled.shelf);
                if (!n.hasTested) { n.tested.addAll(bundled.tested); n.testedAt.putAll(bundled.testedAt); }
            }
        }
        cached = n;
        return n;
    }

    /** At most once a day, off the main thread: a newer list for the next look. */
    static void refreshInBackground(Context context) {
        Context app = context.getApplicationContext();
        File f = cacheFile(app);
        if (refreshing || (f.isFile() && System.currentTimeMillis() - f.lastModified() < REFRESH_MS)) return;
        refreshing = true;
        new Thread(() -> {
            try {
                HttpURLConnection h = (HttpURLConnection) new URL(URL_NOTES).openConnection();
                try {
                    h.setConnectTimeout(10_000);
                    h.setReadTimeout(15_000);
                    h.setRequestProperty("User-Agent", "RimverseMobile/" + BuildConfig.VERSION_NAME);
                    if (h.getResponseCode() != 200) return;
                    String body;
                    try (InputStream in = h.getInputStream()) { body = read(in); }
                    parse(body);   // only a list that reads is kept
                    File dir = f.getParentFile();
                    if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return;
                    File tmp = new File(f.getPath() + ".tmp");
                    try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
                    // The next load() reads it again, filling any part an older list lacks from the APK copy.
                    if (tmp.renameTo(f)) cached = null;
                } finally {
                    h.disconnect();
                }
            } catch (Exception e) {
                Log.i(TAG, "Mod notes not refreshed: " + e);
            } finally {
                refreshing = false;
            }
        }, "rd-mod-notes").start();
    }

    /** The short label for a row or a card; null when the mod has no note. */
    static String badge(Context c, Note n) {
        if (n == null) return null;
        switch (n.overlap) {
            case COVERED: return c.getString(R.string.pd_mn_covered);
            case PARTLY: return c.getString(R.string.pd_mn_partly);
            case WARN: return c.getString(R.string.pd_mn_warn);
            case CONFLICT: return c.getString(R.string.pd_mn_conflict);
            case ABANDONED: return c.getString(R.string.pd_mn_abandoned);
            default: return null;
        }
    }

    static int color(Note n) {
        if (n == null) return PdUi.MUTED;
        switch (n.overlap) {
            case CONFLICT: case WARN: case ABANDONED: return PdUi.WARN;
            case PARTLY: return PdUi.INFO;
            default: return PdUi.MUTED;
        }
    }

    /**
     * Switches off the active mods that clash with the touch UI. Called before every start outside
     * Developer mode; returns their names (empty when none was on). Never throws.
     */
    static List<String> switchOffConflicts(Context c, File instanceDir) {
        List<String> off = new ArrayList<>();
        try {
            List<String> order = ModList.activeOrder(instanceDir);
            if (order == null || order.isEmpty()) return off;
            Notes notes = load(c);
            boolean changed = false;
            for (ModList.Mod m : ModList.installed(instanceDir)) {
                String id = m.packageId.toLowerCase(Locale.ROOT);
                if (!order.contains(id)) continue;
                Note n = notes.find(PhoneVotes.workshopId(m.folder), id);
                if (n == null || !n.conflict()) continue;
                order.remove(id);
                off.add(m.name.isEmpty() ? n.name : m.name);
                changed = true;
            }
            if (changed && ModList.writeOrder(instanceDir, order)) {
                Log.i(TAG, "Switched off before the start: " + off);
            } else if (changed) {
                off.clear();
            }
        } catch (Throwable t) {
            Log.w(TAG, "Conflict check skipped", t);
            off.clear();
        }
        return off;
    }

    private static Notes parse(String json) throws Exception {
        JSONObject root = new JSONObject(json);
        JSONArray mods = root.getJSONArray("mods");
        Notes out = new Notes();
        JSONArray shelf = root.optJSONArray("shelf");
        out.hasShelf = shelf != null;
        if (shelf != null) for (int i = 0; i < shelf.length(); i++) out.shelf.add(shelf.getString(i));
        JSONArray tested = root.optJSONArray("tested");
        out.hasTested = tested != null;
        if (tested != null) for (int i = 0; i < tested.length(); i++) out.tested.add(tested.getString(i));
        JSONObject at = root.optJSONObject("tested_at");
        if (at != null) for (java.util.Iterator<String> k = at.keys(); k.hasNext(); ) {
            String id = k.next();
            out.testedAt.put(id, at.optLong(id, 0));
        }
        for (int i = 0; i < mods.length(); i++) {
            JSONObject o = mods.getJSONObject(i);
            Note n = new Note(o.optString("name"), o.optString("overlap"), o.optString("note"));
            JSONObject rep = o.optJSONObject("replacement");
            if (rep != null) {
                try { n.replacementId = Long.parseLong(rep.optString("workshopId", "0")); }
                catch (NumberFormatException ignored) { }
                n.replacementName = rep.optString("name");
            }
            String ws = o.optString("workshopId", "");
            if (!ws.isEmpty()) out.byWorkshop.put(ws, n);
            JSONArray ids = o.optJSONArray("packageIds");
            if (ids != null) for (int k = 0; k < ids.length(); k++)
            {
                out.byPackage.put(ids.getString(k).toLowerCase(Locale.ROOT), n);
                if (!ws.isEmpty()) out.workshopByPackage.put(ids.getString(k).toLowerCase(Locale.ROOT), ws);
            }
        }
        return out;
    }

    private static String read(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0 && bo.size() < 1024 * 1024) bo.write(buf, 0, n);
        return bo.toString("UTF-8");
    }
}
