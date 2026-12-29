package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;

import com.rimdroid.mods.CommunityRules;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModSorter;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * A mod list as a link (L13): {@code https://rimverse.app/m#1.<data>} (links shared before Dec 16 use rimverse-mobile.vercel.app), or with
 * {@code ?d=1.<data>} (what the web page's "Open in Rimverse Mobile" button sends). The data is
 * base64url, no padding, of raw DEFLATE of UTF-8 lines in load order: a Workshop id, or "~" and the
 * name of a mod that isn't on the Workshop. Ids and names only: no account, no device.
 * The web page at /m reads the same format (Website thread).
 */
final class ModListLink {
    static final String SITE = "https://rimverse.app/m";
    private static final String VERSION = "1.";
    /** The code inside a link or on its own: "1." and base64url. */
    private static final Pattern CODE = Pattern.compile("(?:^|[#?&=\\s])(1\\.[A-Za-z0-9_-]{2,})");
    /** Never shared: the launcher puts these on by itself. */
    private static final Set<String> OURS = new HashSet<>(java.util.Arrays.asList(
            "brrainz.harmony", ModsPage.MOBILE_UI, ModList.BUILTIN));
    private static final int MAX_MODS = 1000;
    private static final int MAX_TEXT = 256 * 1024;

    /** One line of a list: a Workshop id, or (0 and) the name of a mod that isn't on the Workshop. */
    static final class Entry {
        final long workshopId;
        final String name;
        Entry(long workshopId, String name) { this.workshopId = workshopId; this.name = name == null ? "" : name; }
        boolean workshop() { return workshopId > 0; }
        @Override public boolean equals(Object o) {
            return o instanceof Entry && ((Entry) o).workshopId == workshopId && (workshopId > 0 || ((Entry) o).name.equals(name));
        }
        @Override public int hashCode() { return workshopId > 0 ? Long.hashCode(workshopId) : name.hashCode(); }
        @Override public String toString() { return workshopId > 0 ? String.valueOf(workshopId) : "~" + name; }
    }

    private ModListLink() {}

    // ---- The format ----

    static String link(List<Entry> list) {
        return SITE + "#" + code(list);
    }

    static String code(List<Entry> list) {
        StringBuilder b = new StringBuilder();
        for (Entry e : list) {
            if (b.length() > 0) b.append('\n');
            b.append(e.workshop() ? String.valueOf(e.workshopId) : "~" + clean(e.name));
        }
        byte[] in = b.toString().getBytes(StandardCharsets.UTF_8);
        Deflater d = new Deflater(9, true);
        d.setInput(in);
        d.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        while (!d.finished()) out.write(buf, 0, d.deflate(buf));
        d.end();
        return VERSION + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray());
    }

    /** The list in a link, in a bare code, or in any text holding one (a Discord message). Null if none reads. */
    static List<Entry> parse(String text) {
        if (text == null) return null;
        Matcher m = CODE.matcher(text.trim());
        if (!m.find()) return null;
        try {
            byte[] raw = Base64.getUrlDecoder().decode(m.group(1).substring(VERSION.length()));
            Inflater inf = new Inflater(true);
            // Raw DEFLATE: the inflater wants one byte past the end.
            byte[] padded = java.util.Arrays.copyOf(raw, raw.length + 1);
            inf.setInput(padded);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                out.write(buf, 0, n);
                if (out.size() > MAX_TEXT) return null;
            }
            // A link cut short (a chat that clipped it): no half list.
            boolean whole = inf.finished();
            inf.end();
            if (!whole) return null;
            List<Entry> list = new ArrayList<>();
            Set<Entry> seen = new LinkedHashSet<>();
            for (String line : new String(out.toByteArray(), StandardCharsets.UTF_8).split("\n")) {
                String l = line.trim();
                Entry e = null;
                if (l.matches("\\d{1,20}")) {
                    try { long id = Long.parseLong(l); if (id > 0) e = new Entry(id, ""); } catch (NumberFormatException ignored) { }
                } else if (l.startsWith("~") && l.length() > 1) {
                    e = new Entry(0, clean(l.substring(1)));
                }
                if (e != null && seen.add(e)) list.add(e);
                if (list.size() >= MAX_MODS) break;
            }
            return list.isEmpty() ? null : list;
        } catch (Exception e) {
            return null;   // not a mod list (no Log here: unit tests run this)
        }
    }

    private static String clean(String name) {
        return name.replace('\n', ' ').replace('\r', ' ').trim();
    }

    // ---- Sharing ----

    /** The Workshop id of an installed mod, 0 when it isn't from the Workshop. */
    static long workshopId(ModList.Mod m) {
        long id = com.rimdroid.mods.ModUpdates.workshopId(m.folder);
        if (id > 0) return id;
        String s = PhoneVotes.workshopId(m.folder);
        try { return s == null ? 0 : Long.parseLong(s); } catch (NumberFormatException e) { return 0; }
    }

    /** The mods that are on, in load order: Workshop ids, else names. Core, DLCs and our own mods left out. */
    static List<Entry> fromLoaded(List<String> loaded, Map<String, ModList.Mod> byId) {
        List<Entry> out = new ArrayList<>();
        if (loaded == null) return out;
        for (String id : loaded) {
            ModList.Mod m = byId.get(id);
            if (m == null || m.official || OURS.contains(id.toLowerCase(Locale.ROOT))) continue;
            long ws = workshopId(m);
            Entry e = ws > 0 ? new Entry(ws, m.name) : new Entry(0, m.name.isEmpty() ? m.packageId : m.name);
            if (!out.contains(e)) out.add(e);
        }
        return out;
    }

    // ---- Opening ----

    /** A link opened from outside waits here until the Mods page can show it. */
    static void stash(Context c, String link) {
        prefs(c).edit().putString("incoming", link).apply();
    }

    static boolean waits(Context c) { return prefs(c).contains("incoming"); }

    static String takeIncoming(Context c) {
        SharedPreferences p = prefs(c);
        String s = p.getString("incoming", null);
        if (s != null) p.edit().remove("incoming").apply();
        return s;
    }

    /** "Get these mods": the list to put in load order once its downloads are in (see {@link #settle}). */
    static void plan(Context c, List<Entry> list) {
        prefs(c).edit().putString("plan", code(list)).putLong("plan_at", System.currentTimeMillis()).apply();
    }

    static boolean hasPlan(Context c) { return prefs(c).contains("plan"); }

    /** The installed mod for a line: by Workshop id, else by name (case ignored). */
    static ModList.Mod find(Entry e, List<ModList.Mod> installed) {
        for (ModList.Mod m : installed) {
            if (m.official) continue;
            if (e.workshop() ? workshopId(m) == e.workshopId : m.name.equalsIgnoreCase(e.name)) return m;
        }
        return null;
    }

    /**
     * Puts the planned list's mods that are here on, in the list's order, after Core, the DLCs and
     * Harmony; the player's other mods stay on after them; then the usual sort fixes what must load
     * first. Mods that clash with the touch UI stay off. The plan is done once no download for it
     * is left. Returns whether the list was written. Never while the game runs.
     */
    static boolean settle(Context app, File dir) {
        String code = prefs(app).getString("plan", null);
        if (code == null) return false;
        List<Entry> list = parse(code);
        // A plan from long ago, or one that no longer reads, is dropped.
        if (list == null || System.currentTimeMillis() - prefs(app).getLong("plan_at", 0) > 7L * 24 * 3600 * 1000) {
            clearPlan(app);
            return false;
        }
        if (com.rimdroid.InstanceShortcuts.isGameRunning(app)) return false;
        ModList.ensureConfig(dir);
        List<String> current = ModList.activeOrder(dir);
        if (current == null) return false;
        List<ModList.Mod> installed = ModList.installed(dir);
        Map<String, ModList.Mod> byId = ModList.byId(installed);
        ModNotes.Notes notes = ModNotes.load(app);
        List<String> shared = new ArrayList<>();
        boolean waiting = false;
        for (Entry e : list) {
            ModList.Mod m = find(e, installed);
            if (m == null) {
                if (e.workshop() && WorkshopDownload.get().busyWith(e.workshopId)) waiting = true;
                continue;
            }
            ModNotes.Note n = notes == null ? null : notes.find(String.valueOf(workshopId(m)), m.packageId);
            if (n != null && n.conflict()) continue;
            String id = m.packageId.toLowerCase(Locale.ROOT);
            if (!shared.contains(id)) shared.add(id);
            for (ModList.Dependency d : m.dependencies) {
                String dep = d.among(byId.keySet());
                if (dep != null && !byId.get(dep).official && d.among(shared) == null && d.among(current) == null) shared.add(dep);
            }
        }
        List<String> order = order(current, shared, byId);
        boolean ok = ModList.writeOrder(dir, ModSorter.sort(order, byId, CommunityRules.load(app)).order);
        if (ok && !waiting) clearPlan(app);
        return ok;
    }

    /** Core, DLCs and Harmony as they are; then the shared mods in their order; then the rest as it was. */
    static List<String> order(List<String> current, List<String> shared, Map<String, ModList.Mod> byId) {
        List<String> head = new ArrayList<>(), tail = new ArrayList<>();
        for (String id : current) {
            ModList.Mod m = byId.get(id);
            boolean top = id.equals("brrainz.harmony") || id.startsWith("ludeon.rimworld") || (m != null && m.official);
            if (shared.contains(id)) continue;
            (top ? head : tail).add(id);
        }
        List<String> out = new ArrayList<>(head);
        out.addAll(shared);
        out.addAll(tail);
        return out;
    }

    static void clearPlan(Context c) {
        prefs(c).edit().remove("plan").remove("plan_at").apply();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("rd_mod_list_link", Context.MODE_PRIVATE);
    }
}
