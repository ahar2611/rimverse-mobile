package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.rimdroid.mods.CommunityRules;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModSorter;
import com.rimdroid.mods.ModUpdates;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Switches a mod that is no longer updated to its maintained version (mod-notes.json "replacement"),
 * and back with Undo. Nothing switches on its own: the player taps Switch on the Mods page.
 * The old mod is moved out of Mods into ModsSwitchedOff (the game never looks there), not deleted,
 * because a maintained version often keeps the old packageId and two copies of one id clash.
 * The new one comes from the Workshop like any other mod and takes the old one's place.
 */
final class ModSwitch {
    private static final String TAG = "RimDroid/ModSwitch";
    private static final String PREF_LAST = "rd_mod_switch_last";
    static final String HOLD_DIR = "ModsSwitchedOff";
    /** How long Undo stays on the Mods page after a switch. */
    static final long UNDO_MS = 10L * 60 * 1000;

    /** A mod the player can switch: on, no longer updated, and its maintained version not here yet. */
    static final class Offer {
        final ModList.Mod mod;
        final ModNotes.Note note;
        Offer(ModList.Mod mod, ModNotes.Note note) { this.mod = mod; this.note = note; }
    }

    private ModSwitch() {}

    /** The offers among {@code mods}, in the order given. */
    static List<Offer> offers(List<ModList.Mod> mods, List<String> active, ModNotes.Notes notes) {
        List<Offer> out = new ArrayList<>();
        if (notes == null || active == null) return out;
        List<Long> have = new ArrayList<>();
        for (ModList.Mod m : mods) have.add(ModUpdates.workshopId(m.folder));
        for (ModList.Mod m : mods) {
            if (!active.contains(m.packageId)) continue;
            long ws = ModUpdates.workshopId(m.folder);
            ModNotes.Note n = notes.find(ws > 0 ? String.valueOf(ws) : null, m.packageId);
            if (n == null || !n.hasReplacement()) continue;
            if (have.contains(n.replacementId) || WorkshopDownload.get().busyWith(n.replacementId)) continue;
            out.add(new Offer(m, n));
        }
        return out;
    }

    /**
     * Switches each offer: the old folder is held aside, the new mod takes its place (now, if it is
     * already installed, else once its download is in). Returns the Workshop downloads to start, or
     * null when nothing could be switched. Runs off the main thread.
     */
    static Map<Long, String> apply(Context app, File dir, List<Offer> picked) {
        List<String> order = ModList.activeOrder(dir);
        if (order == null) return null;
        List<ModList.Mod> all = ModList.installed(dir);
        File hold = new File(dir, HOLD_DIR);
        if (!hold.isDirectory() && !hold.mkdirs()) return null;
        Map<Long, String> downloads = new LinkedHashMap<>();
        JSONArray undo = new JSONArray();
        for (Offer o : picked) {
            ModList.Mod installedNew = null;
            for (ModList.Mod m : all) if (ModUpdates.workshopId(m.folder) == o.note.replacementId) installedNew = m;
            File to = free(new File(hold, o.mod.folder.getName()));
            if (!o.mod.folder.renameTo(to)) {
                Log.w(TAG, "Could not set aside " + o.mod.folder);
                continue;
            }
            int at = order.indexOf(o.mod.packageId);
            boolean sameId = installedNew != null && installedNew.packageId.equals(o.mod.packageId);
            try {
                JSONObject u = new JSONObject()
                        .put("held", to.getName())
                        .put("name", o.mod.name)
                        .put("id", o.mod.packageId)
                        .put("wasOn", at >= 0)
                        .put("newWs", o.note.replacementId)
                        .put("newName", o.note.replacementName.isEmpty() ? o.mod.name : o.note.replacementName)
                        .put("newWasHere", installedNew != null)
                        .put("newWasOn", installedNew != null && order.contains(installedNew.packageId));
                undo.put(u);
            } catch (Exception e) { Log.w(TAG, "noting a switched mod for Undo: " + e.getClass().getSimpleName()); }
            if (installedNew != null) {
                if (!sameId) {
                    order.remove(installedNew.packageId);
                    at = order.indexOf(o.mod.packageId);
                    if (at >= 0) order.set(at, installedNew.packageId); else order.add(installedNew.packageId);
                }
            } else {
                // The download switches the new mod on once it is in, and the order sorts itself.
                downloads.put(o.note.replacementId, o.note.replacementName.isEmpty() ? o.mod.name : o.note.replacementName);
                order.remove(o.mod.packageId);
            }
        }
        if (undo.length() == 0) return null;
        List<ModList.Mod> now = ModList.installed(dir);
        ModSorter.Result r = ModSorter.sort(order, ModList.byId(now), CommunityRules.load(app));
        if (!ModList.writeOrder(dir, r.order)) {
            undo(app, dir, undo);
            return null;
        }
        prefs(app).edit().putString(PREF_LAST, undo.toString()).putLong(PREF_LAST + "_at", System.currentTimeMillis()).apply();
        Log.i(TAG, "Switched " + undo.length() + " mod(s); downloading " + downloads.keySet());
        return downloads;
    }

    /** Whether the last switch can still be undone ({@link #UNDO_MS}). */
    static boolean canUndo(Context c) {
        SharedPreferences p = prefs(c);
        return p.contains(PREF_LAST) && System.currentTimeMillis() - p.getLong(PREF_LAST + "_at", 0) < UNDO_MS;
    }

    /** The old mods' names in the last switch, while it can be undone. */
    static List<String> lastNames(Context c) {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString(PREF_LAST, "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getJSONObject(i).optString("name"));
        } catch (Exception ignored) { }
        return out;
    }

    /** A maintained version from the last switch that is still downloading or waiting its turn. */
    static final class Pending {
        final long workshopId;
        final String name;
        Pending(long workshopId, String name) { this.workshopId = workshopId; this.name = name; }
    }

    /** The last switch's maintained versions still on their way, so the list can show them meanwhile. */
    static List<Pending> downloading(Context c) {
        List<Pending> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString(PREF_LAST, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject u = a.getJSONObject(i);
                long ws = u.optLong("newWs");
                if (ws > 0 && WorkshopDownload.get().busyWith(ws)) out.add(new Pending(ws, u.optString("newName", u.optString("name"))));
            }
        } catch (Exception ignored) { }
        return out;
    }

    /**
     * A switch whose download never arrived (no network, the item gone) puts the old mod back, so
     * the player never ends up with neither. Returns the names put back. Runs off the main thread.
     */
    static List<String> settle(Context app, File dir) {
        List<String> back = new ArrayList<>();
        SharedPreferences p = prefs(app);
        String json = p.getString(PREF_LAST, null);
        if (json == null) return back;
        try {
            JSONArray all = new JSONArray(json), keep = new JSONArray(), failed = new JSONArray();
            long age = System.currentTimeMillis() - p.getLong(PREF_LAST + "_at", 0);
            for (int i = 0; i < all.length(); i++) {
                JSONObject u = all.getJSONObject(i);
                long ws = u.optLong("newWs");
                boolean here = false;
                for (ModList.Mod m : ModList.installed(dir)) if (ModUpdates.workshopId(m.folder) == ws) here = true;
                if (!here && !u.optBoolean("newWasHere") && !WorkshopDownload.get().busyWith(ws) && age > 30_000) {
                    failed.put(u);
                    back.add(u.optString("name"));
                } else if (!here || age < UNDO_MS) keep.put(u);
            }
            if (failed.length() > 0) undo(app, dir, failed);
            if (keep.length() == 0) p.edit().remove(PREF_LAST).remove(PREF_LAST + "_at").apply();
            else if (keep.length() != all.length()) p.edit().putString(PREF_LAST, keep.toString()).apply();
        } catch (Exception e) {
            Log.w(TAG, "Settle failed", e);
        }
        return back;
    }

    /** Puts the last switch back: the old mods return to where they were, the new ones go. */
    static boolean undoLast(Context app, File dir) {
        String json = prefs(app).getString(PREF_LAST, null);
        prefs(app).edit().remove(PREF_LAST).remove(PREF_LAST + "_at").apply();
        if (json == null) return false;
        try { return undo(app, dir, new JSONArray(json)); }
        catch (Exception e) { Log.w(TAG, "Undo failed", e); return false; }
    }

    private static boolean undo(Context app, File dir, JSONArray undo) {
        boolean ok = true;
        File hold = new File(dir, HOLD_DIR);
        File mods = new File(dir, "Mods");
        for (int i = 0; i < undo.length(); i++) {
            JSONObject u = undo.optJSONObject(i);
            if (u == null) continue;
            long newWs = u.optLong("newWs");
            String id = u.optString("id");
            if (!u.optBoolean("newWasHere")) {
                if (WorkshopDownload.get().busyWith(newWs)) WorkshopDownload.get().cancel();
                for (ModList.Mod m : ModList.installed(dir))
                    if (ModUpdates.workshopId(m.folder) == newWs) ModList.delete(dir, m);
            } else if (!u.optBoolean("newWasOn")) {
                for (ModList.Mod m : ModList.installed(dir))
                    if (ModUpdates.workshopId(m.folder) == newWs && !m.packageId.equals(id)) ModList.setActive(dir, m.packageId, false);
            }
            File held = new File(hold, u.optString("held"));
            File back = new File(mods, held.getName());
            if (held.isDirectory() && !back.exists() && !held.renameTo(back)) ok = false;
            List<String> order = ModList.activeOrder(dir);
            // A mod switched instead of being turned on (ModVersions) goes back to being off.
            if (order != null && !order.contains(id) && u.optBoolean("wasOn", true)) {
                order.add(id);
                ModSorter.Result r = ModSorter.sort(order, ModList.byId(ModList.installed(dir)), CommunityRules.load(app));
                ok &= ModList.writeOrder(dir, r.order);
            }
        }
        String[] left = hold.list();
        if (left != null && left.length == 0) //noinspection ResultOfMethodCallIgnored
            hold.delete();
        return ok;
    }

    /**
     * What the maintained versions need that isn't here yet, asked from Steam: Workshop id to title.
     * Empty without a network; the Mods page then names what is missing. Runs off the main thread.
     */
    static Map<Long, String> needs(File dir, List<Offer> picked) {
        Map<Long, String> out = new LinkedHashMap<>();
        java.util.Set<Long> here = new java.util.HashSet<>();
        java.util.Set<String> names = new java.util.HashSet<>();
        for (ModList.Mod m : ModList.installed(dir)) {
            here.add(ModUpdates.workshopId(m.folder));
            names.add(m.name.trim().toLowerCase(java.util.Locale.ROOT));
        }
        here.add(WorkshopBrowser.HARMONY_WORKSHOP_ID);
        List<Long> ids = new ArrayList<>();
        for (Offer o : picked) if (!here.contains(o.note.replacementId)) ids.add(o.note.replacementId);
        if (ids.isEmpty()) return out;
        try {
            List<Long> children = new ArrayList<>();
            for (WorkshopApi.Item it : WorkshopApi.get().details(ids))
                for (Long c : it.children) if (!here.contains(c) && !ids.contains(c) && !children.contains(c)) children.add(c);
            if (children.isEmpty()) return out;
            for (WorkshopApi.Item it : WorkshopApi.get().details(children))
                if (it.title != null && !names.contains(it.title.trim().toLowerCase(java.util.Locale.ROOT))) out.put(it.id, it.title);
        } catch (Exception e) {
            Log.i(TAG, "Needs not known: " + e);
        }
        return out;
    }

    private static File free(File f) {
        File out = f;
        for (int n = 2; out.exists(); n++) out = new File(f.getParentFile(), f.getName() + "-" + n);
        return out;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("premium", Context.MODE_PRIVATE);
    }

}
