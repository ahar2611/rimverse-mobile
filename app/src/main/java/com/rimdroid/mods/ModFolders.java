package com.rimdroid.mods;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The player's own folders on the Mods page (L14): names, colours, open or shut, and which mod
 * sits in which. Only for the page: the game's load order never reads this (it is still sorted
 * by {@link ModSorter}). Kept per game copy in {@value #FILE}, keyed by packageId (lower case),
 * so a mod that is removed and added again lands back in its folder.
 */
public final class ModFolders {

    public static final String FILE = ".rd_mod_folders.json";
    /** How many folder colours the page has (ModsPage.FOLDER_COLORS). */
    public static final int COLORS = 6;

    public static final class Folder {
        public String id;
        public String name;
        public int color;
        public boolean open = true;
    }

    private List<Folder> folders = new ArrayList<>();
    /** packageId (lower case) to folder id. */
    private Map<String, String> mods = new LinkedHashMap<>();
    private int next = 1;

    public List<Folder> folders() { return folders; }

    public boolean isEmpty() { return folders.isEmpty(); }

    public static ModFolders load(File instanceDir) {
        File f = new File(instanceDir, FILE);
        if (!f.isFile()) return new ModFolders();
        try {
            ModFolders m = parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            return m == null ? new ModFolders() : m;
        } catch (Exception e) {
            return new ModFolders();
        }
    }

    static ModFolders parse(String json) {
        ModFolders read;
        try {
            read = new Gson().fromJson(json, ModFolders.class);
        } catch (RuntimeException e) {
            return null;
        }
        final ModFolders m = read;
        if (m == null) return null;
        if (m.folders == null) m.folders = new ArrayList<>();
        if (m.mods == null) m.mods = new LinkedHashMap<>();
        m.folders.removeIf(f -> f == null || f.id == null || f.name == null);
        for (Folder f : m.folders) f.color = Math.floorMod(f.color, COLORS);
        // A mod whose folder is gone is simply not in one.
        m.mods.values().removeIf(id -> m.find(id) == null);
        return m;
    }

    String json() {
        return new GsonBuilder().setPrettyPrinting().create().toJson(this);
    }

    /** Written to a side file first, so a cut-off write never loses the folders. */
    public boolean save(File instanceDir) {
        File f = new File(instanceDir, FILE), tmp = new File(instanceDir, FILE + ".tmp");
        try {
            Files.write(tmp.toPath(), json().getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(f)) {
                Files.copy(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                tmp.delete();
            }
            return true;
        } catch (Exception e) {
            tmp.delete();
            return false;
        }
    }

    public Folder find(String id) {
        if (id == null) return null;
        for (Folder f : folders) if (f.id.equals(id)) return f;
        return null;
    }

    /** The folder a mod sits in, or null (Not in a folder). */
    public Folder folderOf(String packageId) {
        return packageId == null ? null : find(mods.get(key(packageId)));
    }

    /** A new folder at the end, in the next colour. */
    public Folder add(String name) {
        Folder f = new Folder();
        while (find("f" + next) != null) next++;
        f.id = "f" + next++;
        f.name = name.trim();
        f.color = folders.size() % COLORS;
        folders.add(f);
        return f;
    }

    /** Removes a folder; its mods go to Not in a folder. */
    public void remove(String id) {
        folders.removeIf(f -> f.id.equals(id));
        mods.values().removeIf(id::equals);
    }

    /** Puts mods in a folder (null: Not in a folder). */
    public void move(Collection<String> packageIds, String folderId) {
        boolean real = find(folderId) != null;
        for (String p : packageIds) {
            if (p == null) continue;
            if (real) mods.put(key(p), folderId);
            else mods.remove(key(p));
        }
    }

    private static String key(String packageId) { return packageId.toLowerCase(Locale.ROOT); }
}
