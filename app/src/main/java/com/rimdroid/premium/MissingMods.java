package com.rimdroid.premium;

import com.rimdroid.mods.ModList;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Mods that ModsConfig.xml has on but that aren't on the phone ("ghosts"). The game skips them, so
 * the Mods page shows them with Download (Workshop mods) and Remove (off the list). Their names and
 * Workshop ids come from the saves' headers, which is where such a list usually came from.
 */
final class MissingMods {
    private MissingMods() {}

    static final class Entry {
        final String packageId, name;
        final long workshopId;   // 0 = unknown, or not on the Workshop (a DLC)
        final boolean dlc;
        Entry(String packageId, String name, long workshopId, boolean dlc) {
            this.packageId = packageId; this.name = name; this.workshopId = workshopId; this.dlc = dlc;
        }
    }

    /** Reads files: off the UI thread. Empty when every mod that is on is installed. */
    static List<Entry> find(File savesDir, List<String> order, Map<String, ModList.Mod> installedById) {
        return find(savesDir, order, installedById, null);
    }

    /**
     * As above; {@code workshopByPackage} (from mod-notes.json) fills in Workshop ids that the saves
     * don't have: a save made with local copies of mods records 0 for every one of them. Workshop
     * mods with a known id come first, then the ones the player has to find, then DLCs.
     */
    static List<Entry> find(File savesDir, List<String> order, Map<String, ModList.Mod> installedById,
                            Map<String, String> workshopByPackage) {
        List<String> ids = ModList.notInstalled(order, installedById);
        List<Entry> out = new ArrayList<>();
        if (ids.isEmpty()) return out;
        Map<String, String[]> known = fromSaves(savesDir, new HashSet<>(ids));
        List<Entry> later = new ArrayList<>(), dlcs = new ArrayList<>();
        for (String id : ids) {
            Entry e = entry(id, known.get(SaveMods.norm(id)));
            if (e.workshopId == 0 && !e.dlc && workshopByPackage != null) {
                String ws = workshopByPackage.get(SaveMods.norm(id));
                if (ws == null) ws = workshopByPackage.get(id);
                long n = 0;
                if (ws != null) try { n = Long.parseLong(ws.trim()); } catch (NumberFormatException ignored) { }
                if (n > 0) e = new Entry(e.packageId, e.name, n, false);
            }
            (e.dlc ? dlcs : e.workshopId > 0 ? out : later).add(e);
        }
        out.addAll(later);
        out.addAll(dlcs);
        return out;
    }

    /** Mods the player can look for on the Workshop: not DLCs, Workshop id unknown. */
    static List<Entry> findable(List<Entry> missing) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : missing) if (!e.dlc && e.workshopId == 0) out.add(e);
        return out;
    }

    static Entry entry(String id, String[] known) {
        boolean dlc = id.startsWith("ludeon.rimworld");
        String name = known != null && !known[0].isEmpty() ? known[0] : id;
        long ws = 0;
        if (!dlc && known != null) {
            try { ws = Long.parseLong(known[1].trim()); } catch (NumberFormatException ignored) { }
        }
        return new Entry(id, name, Math.max(0, ws), dlc);
    }

    /** Workshop id to name, for the ones a download can get. */
    static Map<Long, String> downloadable(List<Entry> missing) {
        Map<Long, String> out = new LinkedHashMap<>();
        for (Entry e : missing) if (e.workshopId > 0) out.put(e.workshopId, e.name);
        return out;
    }

    /** The load order without the missing mods. */
    static List<String> without(List<String> order, List<Entry> missing) {
        Set<String> drop = new HashSet<>();
        for (Entry e : missing) drop.add(e.packageId);
        List<String> out = new ArrayList<>();
        for (String id : order) if (!drop.contains(id)) out.add(id);
        return out;
    }

    /** Normalised packageId to {name, Workshop id}, from the newest save that names each wanted id. */
    private static Map<String, String[]> fromSaves(File savesDir, Set<String> wanted) {
        Map<String, String[]> out = new HashMap<>();
        Set<String> want = new HashSet<>();
        for (String w : wanted) want.add(SaveMods.norm(w));
        File[] fs = savesDir == null ? null : savesDir.listFiles((d, n) -> n.endsWith(".rws"));
        if (fs == null) return out;
        Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (File f : fs) {
            if (out.size() >= want.size()) break;
            String meta = meta(f);
            if (meta == null) continue;
            List<String> ids = SaveMods.metaList(meta, "modIds", true);
            List<String> names = SaveMods.metaList(meta, "modNames", false);
            List<String> steam = SaveMods.metaList(meta, "modSteamIds", false);
            for (int i = 0; i < ids.size(); i++) {
                String id = SaveMods.norm(ids.get(i));
                if (!want.contains(id) || out.containsKey(id)) continue;
                out.put(id, new String[] {i < names.size() ? names.get(i) : "", i < steam.size() ? steam.get(i) : ""});
            }
        }
        return out;
    }

    /** The save's header (up to </meta>), or null. */
    private static String meta(File save) {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                new FileInputStream(save), java.nio.charset.StandardCharsets.UTF_8), 1 << 16)) {
            StringBuilder sb = new StringBuilder();
            for (String line; (line = r.readLine()) != null && sb.length() < 512 * 1024; ) {
                sb.append(line).append('\n');
                if (line.contains("</meta>") || line.contains("<game>")) return sb.toString();
            }
        } catch (Exception ignored) { }
        return null;
    }

}
