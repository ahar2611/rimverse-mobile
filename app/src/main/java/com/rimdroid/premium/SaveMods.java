package com.rimdroid.premium;

import com.rimdroid.mods.ModList;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Save library (L4 + L5): how a save's mods differ from the ones switched on now, and the fix.
 * The fix only changes which mods are on and their order, never deletes a mod.
 */
final class SaveMods {
    private SaveMods() {}

    private static final String KEY_ON = "pd_save_library";

    /** Mod warnings on the Colonies cards. On by default. */
    static boolean switchedOn() {
        // A Developer-mode switch: outside Developer mode it is always on.
        return !SettingsPage.devMode() || com.rimdroid.LauncherPreferences.requireSingleton().getSharedPrefs().getBoolean(KEY_ON, true);
    }

    static void setSwitchedOn(boolean on) {
        com.rimdroid.LauncherPreferences.requireSingleton().getSharedPrefs().edit().putBoolean(KEY_ON, on).apply();
    }

    /** Mods the launcher keeps on whatever a save says: Harmony, Mobile UI and the controller mod. */
    private static final Set<String> KEEP = new HashSet<>();
    static {
        KEEP.add("brrainz.harmony");
        KEEP.add(BundledMobileUiMod.PACKAGE_ID);
        KEEP.add(ModList.BUILTIN);
    }

    /** One of ours or Harmony: stays on, and says nothing about a save. */
    static boolean keptOn(String packageId) { return KEEP.contains(packageId); }

    /** RimWorld itself or one of its expansions. */
    static boolean official(String packageId) { return packageId.startsWith("ludeon.rimworld"); }

    static final class Entry {
        final String packageId, name;
        final long workshopId;      // 0 = not on the Workshop (or not known)
        final boolean installed;    // on the phone (switched off), so the fix turns it on
        Entry(String packageId, String name, long workshopId, boolean installed) {
            this.packageId = packageId; this.name = name; this.workshopId = workshopId; this.installed = installed;
        }
    }

    static final class Check {
        /** In the save, not on now: installed (the fix turns them on) or not on the phone. */
        final List<Entry> missing = new ArrayList<>();
        /** On now, not in the save: the fix turns them off. */
        final List<Entry> extra = new ArrayList<>();
        /** Mods that are on in both but in another place in the load order. */
        int moved;
        /** The load order the fix writes. */
        final List<String> fixed = new ArrayList<>();

        boolean differs() { return !missing.isEmpty() || !extra.isEmpty() || moved > 0; }

        /** Missing mods that are not on the phone at all. */
        int notInstalled() {
            int n = 0;
            for (Entry e : missing) if (!e.installed) n++;
            return n;
        }

        /** Those mods themselves. */
        List<Entry> absent() {
            List<Entry> out = new ArrayList<>();
            for (Entry e : missing) if (!e.installed) out.add(e);
            return out;
        }
    }

    /** "brrainz.harmony_steam" and "brrainz.harmony" are the same mod to a save. */
    static String norm(String id) {
        String s = id.toLowerCase(Locale.ROOT).trim();
        return s.endsWith("_steam") ? s.substring(0, s.length() - 6) : s;
    }

    private static final java.util.regex.Pattern LI = java.util.regex.Pattern.compile("<li>(.*?)</li>", java.util.regex.Pattern.DOTALL);

    /** The &lt;li&gt; items of one list in a save's &lt;meta&gt; (modIds, modNames, modSteamIds). */
    static List<String> metaList(String meta, String tag, boolean lower) {
        List<String> out = new ArrayList<>();
        int a = meta.indexOf("<" + tag + ">");
        int b = a < 0 ? -1 : meta.indexOf("</" + tag + ">", a);
        if (a < 0 || b < 0) return out;
        java.util.regex.Matcher m = LI.matcher(meta.substring(a, b));
        while (m.find()) {
            String v = HomeModel.unescape(m.group(1).trim());
            out.add(lower ? v.toLowerCase(Locale.ROOT) : v);
        }
        return out;
    }

    /** What is on the phone now, read once for every card. */
    static final class Now {
        final List<String> active;
        final Map<String, ModList.Mod> installed = new LinkedHashMap<>();
        Now(File gameDir) {
            List<ModList.Mod> all = ModList.installed(gameDir);
            // Only mods really on: a ModsConfig entry for a deleted mod is neither "on now" nor "extra".
            // A copy that never started has no list yet: the game would switch on itself and every expansion.
            active = ModList.configFile(gameDir).isFile()
                    ? ModList.loadedOrder(ModList.activeOrder(gameDir), ModList.byId(all)) : ModList.firstOrder(gameDir);
            for (ModList.Mod m : all) installed.put(norm(m.packageId), m);
        }
    }

    /** Null when the save names no mods or the game's list can't be read. Reads files: off the UI thread. */
    static Check check(File gameDir, SaveFiles.Save save) {
        return check(new Now(gameDir), save);
    }

    static Check check(Now now, SaveFiles.Save save) {
        if (save.modIds == null || save.modIds.isEmpty()) return null;
        List<String> active = now.active;
        if (active == null) return null;
        Map<String, ModList.Mod> installed = now.installed;
        Map<String, String> activeIds = new LinkedHashMap<>();   // normalised -> as written
        for (String a : active) activeIds.put(norm(a), a);

        Check c = new Check();
        List<String> saveIds = new ArrayList<>();
        for (int i = 0; i < save.modIds.size(); i++) {
            String id = norm(save.modIds.get(i));
            if (saveIds.contains(id)) continue;
            saveIds.add(id);
            ModList.Mod mod = installed.get(id);
            // Ours, on a phone that hasn't started the game yet: Play puts it in and switches it on (BundledMobileUiMod).
            if (mod == null && KEEP.contains(id)) continue;
            // Missing: not on now, or still listed as on but no longer on the phone.
            if (!activeIds.containsKey(id) || mod == null) {
                String name = mod != null ? mod.name : i < save.modNames.size() ? save.modNames.get(i) : id;
                long ws = 0;
                if (i < save.modSteamIds.size()) {
                    try { ws = Long.parseLong(save.modSteamIds.get(i).trim()); } catch (NumberFormatException ignored) { }
                }
                c.missing.add(new Entry(id, name, ws, mod != null));
            }
            if (mod != null) c.fixed.add(mod.packageId);
        }
        Set<String> inSave = new HashSet<>(saveIds);
        for (Map.Entry<String, String> a : activeIds.entrySet()) {
            if (inSave.contains(a.getKey()) || KEEP.contains(a.getKey())) continue;
            ModList.Mod mod = installed.get(a.getKey());
            c.extra.add(new Entry(a.getKey(), mod != null ? mod.name : a.getValue(), 0, mod != null));
        }

        // Order: the mods on in both, compared place by place.
        List<String> nowCommon = new ArrayList<>(), saveCommon = new ArrayList<>();
        for (String a : activeIds.keySet()) if (inSave.contains(a)) nowCommon.add(a);
        for (String s : saveIds) if (activeIds.containsKey(s)) saveCommon.add(s);
        for (int i = 0; i < Math.min(nowCommon.size(), saveCommon.size()); i++)
            if (!nowCommon.get(i).equals(saveCommon.get(i))) c.moved++;

        // The mods the launcher keeps on stay on: Harmony right after Core, the others at the end.
        for (String k : KEEP) {
            if (!activeIds.containsKey(k) || inSave.contains(k)) continue;
            String id = activeIds.get(k);
            if (k.equals("brrainz.harmony")) c.fixed.add(Math.min(1, c.fixed.size()), id);
            else c.fixed.add(id);
        }
        return c;
    }

    /** Whether this save's mods are on now, none besides them, and nothing is missing but {@code without}. */
    static boolean settled(File gameDir, SaveFiles.Save save, Set<String> without) {
        return save != null && settled(check(gameDir, save), without);
    }

    static boolean settled(Check c, Set<String> without) {
        if (c == null || !c.extra.isEmpty()) return false;
        for (Entry e : c.missing) if (e.installed || !without.contains(e.packageId)) return false;
        return true;
    }

    /** Writes the save's mod list. False when the game's list could not be written. */
    static boolean fix(File gameDir, Check c) {
        return !c.fixed.isEmpty() && ModList.ensureConfig(gameDir) && ModList.writeOrder(gameDir, c.fixed);
    }
}
