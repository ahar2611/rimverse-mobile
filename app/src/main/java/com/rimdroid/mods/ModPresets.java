package com.rimdroid.mods;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;

/**
 * Mod presets: which mods are on and their exact load order, under a name ("Main colony", "Medieval run").
 * Folders ({@link ModFolders}) only sort what the page shows, and the two know nothing of each other: a preset
 * holds mods from any folder, and switching to it moves none of them. Kept per game copy in {@value #FILE}.
 *
 * <p>Two things a preset never decides: the mods the launcher looks after itself ({@link #KEPT}), and an
 * expansion that wasn't on the phone when it was saved. They stay as they are at the time.
 */
public final class ModPresets {

    public static final String FILE = ".rd_mod_presets.json";

    /** The launcher's own, switched on for every player: it puts them in, on and in their place. */
    private static final Set<String> OURS = new HashSet<>(Arrays.asList(
            "brrainz.harmony", "ahar2611.rimworldmobileui", ModList.BUILTIN));
    /** With the language mod, which the launcher installs for a language the game doesn't have (LanguagePack.MOD). */
    private static final Set<String> KEPT = new HashSet<>(OURS);
    static { KEPT.add("alkirhmdni.rimworld.indonesianlanguagepack"); }

    /** How the list as it is now differs from a preset. */
    public enum Change { NONE, ORDER, MODS }

    public static final class Preset {
        public String id;
        public String name;
        /** Everything that was on, in load order: the game itself, its expansions and mods no longer here too. */
        private List<String> order = new ArrayList<>();
        /** The expansions that were on the phone and switched off. */
        private List<String> off = new ArrayList<>();

        public List<String> order() { return order; }
    }

    /** What is remembered of a mod, for the day it is no longer on the phone. */
    private static final class Known {
        String name;
        long workshop;
    }

    private String current;
    private List<Preset> presets = new ArrayList<>();
    private Map<String, Known> mods = new LinkedHashMap<>();
    private int next = 1;

    public List<Preset> presets() { return presets; }

    public boolean isEmpty() { return presets.isEmpty(); }

    // ---- The file ----

    public static ModPresets load(File instanceDir) {
        File f = new File(instanceDir, FILE);
        if (!f.isFile()) return new ModPresets();
        try {
            ModPresets m = parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            return m == null ? new ModPresets() : m;
        } catch (Exception e) {
            return new ModPresets();
        }
    }

    static ModPresets parse(String json) {
        ModPresets m;
        try {
            m = new Gson().fromJson(json, ModPresets.class);
        } catch (RuntimeException e) {
            return null;
        }
        if (m == null) return null;
        if (m.presets == null) m.presets = new ArrayList<>();
        if (m.mods == null) m.mods = new LinkedHashMap<>();
        m.mods.values().removeIf(k -> k == null);
        m.presets.removeIf(p -> p == null || p.id == null || p.name == null || p.order == null || p.order.isEmpty());
        for (Preset p : m.presets) {
            p.order.removeIf(id -> id == null || id.isEmpty());
            if (p.off == null) p.off = new ArrayList<>();
        }
        return m;
    }

    String json() { return new GsonBuilder().setPrettyPrinting().create().toJson(this); }

    /** Written to a side file first, so a cut-off write never loses the presets. A file that can't be read is kept beside it. */
    public boolean save(File instanceDir) {
        File f = new File(instanceDir, FILE), tmp = new File(instanceDir, FILE + ".tmp");
        try {
            if (f.length() > 0 && parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)) == null)
                Files.move(f.toPath(), new File(instanceDir, FILE + ".unreadable").toPath(), StandardCopyOption.REPLACE_EXISTING);
            Files.write(tmp.toPath(), json().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (Exception e) {
            tmp.delete();
            return false;
        }
    }

    // ---- Which one is on ----

    public Preset find(String id) {
        for (Preset p : presets) if (p.id.equals(id)) return p;
        return null;
    }

    /** The one last switched to or saved; null when that one was deleted. */
    public Preset current() { return find(current); }

    /**
     * The one to name for the list as it is now: the current one, unless another is exactly this list and it isn't
     * (a save's own mods were switched on, say). Null when the current one was deleted and none is this list.
     */
    public Preset on(List<String> now) {
        Preset p = current();
        if (p != null && change(p, now) == Change.NONE) return p;
        for (Preset q : presets) if (change(q, now) == Change.NONE) return q;
        return p;
    }

    public static Change change(Preset p, List<String> now) {
        List<String> saved = decided(p, p.order), is = decided(p, now);
        if (saved.equals(is)) return Change.NONE;
        return new HashSet<>(saved).equals(new HashSet<>(is)) ? Change.ORDER : Change.MODS;
    }

    /** What of a load order this preset decides. */
    private static List<String> decided(Preset p, Collection<String> order) {
        Set<String> out = new LinkedHashSet<>();
        for (String id : order) if (!ModList.CORE.equals(id) && !left(p, id)) out.add(id);
        return new ArrayList<>(out);
    }

    /** It stays as it is, whatever this preset is. */
    private static boolean left(Preset p, String id) {
        return KEPT.contains(id) || expansion(id) && !p.order.contains(id) && !p.off.contains(id);
    }

    private static boolean expansion(String id) { return id.startsWith(ModList.CORE + "."); }

    /** The load order that switches to this preset, exactly as it was saved, with mods no longer here. */
    public static List<String> order(Preset p, List<String> now) {
        List<String> out = new ArrayList<>();
        for (String id : new LinkedHashSet<>(p.order)) if (!KEPT.contains(id) || now.contains(id)) out.add(id);
        // What the preset doesn't decide goes in where it stands now: after the mod that is before it.
        int at = 0;
        for (String id : now) {
            int i = out.indexOf(id);
            if (i >= 0) at = i + 1;
            else if (left(p, id)) out.add(at++, id);
        }
        return out;
    }

    /**
     * A switch flipped and flipped back is nothing new: when these are the current preset's mods, its own order
     * instead of a newly sorted one. Any other list as it is.
     */
    public List<String> again(List<String> order) {
        Preset p = current();
        return p != null && change(p, order) == Change.ORDER ? order(p, order) : order;
    }

    // ---- Changing them ----

    /** Saves the list as it is now as a new preset and makes it the current one. */
    public Preset add(String name, List<String> now, Map<String, ModList.Mod> installed, ToLongFunction<ModList.Mod> workshop) {
        Preset p = new Preset();
        while (find("p" + next) != null) next++;
        p.id = "p" + next++;
        p.name = free(name, null);
        presets.add(p);
        store(p, now, installed, workshop);
        return p;
    }

    /** Saves the list as it is now into this preset and makes it the current one. */
    public void store(Preset p, List<String> now, Map<String, ModList.Mod> installed, ToLongFunction<ModList.Mod> workshop) {
        p.order = new ArrayList<>(new LinkedHashSet<>(now));
        p.off = new ArrayList<>();
        for (String id : installed.keySet()) if (expansion(id) && !p.order.contains(id)) p.off.add(id);
        current = p.id;
        for (String id : p.order) {
            ModList.Mod m = installed.get(id);
            if (m == null || m.official || KEPT.contains(id)) continue;
            Known k = new Known();
            k.name = m.name;
            k.workshop = Math.max(0, workshop.applyAsLong(m));
            mods.put(id, k);
        }
        forget();
    }

    public void use(Preset p) { current = p == null ? null : p.id; }

    public void rename(Preset p, String name) { p.name = free(name, p); }

    public void remove(Preset p) {
        presets.remove(p);
        if (p.id.equals(current)) current = null;
        forget();
    }

    /** Two of the same name can't be told apart: the second one gets a number. */
    private String free(String name, Preset but) {
        String n = name.trim(), out = n;
        for (int i = 2; taken(out, but); i++) out = n + " " + i;
        return out;
    }

    private boolean taken(String name, Preset but) {
        for (Preset p : presets) if (p != but && p.name.equalsIgnoreCase(name)) return true;
        return false;
    }

    private void forget() {
        Set<String> used = new HashSet<>();
        for (Preset p : presets) used.addAll(p.order);
        mods.keySet().retainAll(used);
    }

    // ---- For the page ----

    /** How many of the player's mods a list has on (the page's own count: without the game's and the launcher's). */
    public static int count(Collection<String> order, Map<String, ModList.Mod> installed) {
        int n = 0;
        for (String id : order) {
            ModList.Mod m = installed.get(id);
            if (m != null && !m.official && !OURS.contains(id)) n++;
        }
        return n;
    }

    /** How many of its mods and expansions are not on the phone. */
    public static int missing(Preset p, Map<String, ModList.Mod> installed) {
        int n = 0;
        for (String id : p.order) if (!KEPT.contains(id) && !installed.containsKey(id)) n++;
        return n;
    }

    /** A mod's name as it was when a preset with it was saved; null when none knows it. */
    public String nameOf(String packageId) {
        Known k = mods.get(packageId);
        return k == null || k.name == null || k.name.isEmpty() ? null : k.name;
    }

    /** Its number on the Workshop, 0 when it isn't from there or not known. */
    public long workshopOf(String packageId) {
        Known k = mods.get(packageId);
        return k == null ? 0 : k.workshop;
    }
}
