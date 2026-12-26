package com.rimdroid.mods;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

/**
 * The versions a mod update replaced, kept for a while so the player can go back (Dec 19: update
 * check, Update all and auto-update). Before an update the installed folder moves aside into
 * {@code <instance>/.rd_mod_undo/old/} (a rename: no copy, next to Mods so the game never loads it);
 * Undo deletes the new copy and moves the old one back, for every kept update or one mod alone.
 * Each update stays undoable for {@link #KEEP_MS}; updating the same mod again keeps the newer copy.
 *
 * Plain files only (no Android), so the unit tests run it as it is.
 */
public final class ModUpdateUndo {
    public static final String DIR = ".rd_mod_undo";
    private static final String INDEX = "undo.properties";
    /** How long the earlier versions stay. */
    public static final long KEEP_MS = 3L * 24 * 60 * 60 * 1000;

    private ModUpdateUndo() {}

    public static File dir(File instance) { return new File(instance, DIR); }

    private static File oldDir(File instance) { return new File(dir(instance), "old"); }

    /** One updated mod: its old folder name (the copy aside), the new folder(s) in Mods, its name, when. */
    private static final class Entry {
        String old, news, name;
        long time;
    }

    /**
     * A new update batch. Earlier updates stay undoable for their own {@link #KEEP_MS} (a mod updated
     * alone from its menu must not take another mod's Undo away); only expired ones go.
     */
    public static void begin(File instance, long now) {
        expire(instance, now);
        Properties p = read(instance);
        if (p == null) p = new Properties();
        p.setProperty("time", String.valueOf(now));
        p.setProperty("n", String.valueOf(count(p)));
        write(instance, p);
    }

    /**
     * Moves an installed mod folder aside before its update. Returns where it went, or null if it
     * couldn't move (then the update must not go ahead). An older copy of the same mod kept from an
     * earlier update makes room: Undo then goes back one update.
     */
    public static File moveAside(File instance, File modFolder) {
        File old = oldDir(instance);
        if (!old.isDirectory() && !old.mkdirs()) return null;
        File to = new File(old, modFolder.getName());
        deleteRecursive(to);
        return modFolder.renameTo(to) ? to : null;
    }

    /** A failed update: the moved-aside copy goes back where it was. */
    public static boolean putBack(File aside, File modFolder) {
        if (aside == null || !aside.isDirectory()) return false;
        if (modFolder.exists()) deleteRecursive(modFolder);   // a half copy, never the old one (that is aside)
        return aside.renameTo(modFolder);
    }

    /** One updated mod: its old folder (now aside), the folder(s) the update put in Mods, its name. */
    public static void record(File instance, String oldFolder, List<String> newFolders, String name) {
        Properties p = read(instance);
        if (p == null) return;
        List<Entry> list = entries(p);
        list.removeIf(e -> e.old.equals(oldFolder));   // updated again: this update's copy replaces it
        Entry e = new Entry();
        e.old = oldFolder;
        e.news = String.join("/", newFolders);
        e.name = name == null || name.isEmpty() ? oldFolder : name;
        e.time = time(p);
        list.add(e);
        write(instance, p, list);
    }

    /** Whether any update can still be undone (inside its {@link #KEEP_MS}). */
    public static boolean available(File instance, long now) {
        Properties p = read(instance);
        if (p == null) return false;
        for (Entry e : entries(p)) if (now - e.time < KEEP_MS) return true;
        return false;
    }

    /** The updated mods' names that can be undone. */
    public static List<String> names(File instance) {
        List<String> out = new ArrayList<>();
        Properties p = read(instance);
        if (p != null) for (Entry e : entries(p)) out.add(e.name);
        return out;
    }

    /** The folder names those mods had before their update (they come back under these on Undo). */
    public static List<String> oldFolders(File instance) {
        List<String> out = new ArrayList<>();
        Properties p = read(instance);
        if (p != null) for (Entry e : entries(p)) out.add(e.old);
        return out;
    }

    /**
     * The folder an undoable update put in Mods for this mod folder (its old name or a new one), or
     * null: what the mod's own menu offers "Undo update" for.
     */
    public static String oldFolderFor(File instance, String folderInMods) {
        Properties p = read(instance);
        if (p == null || folderInMods == null) return null;
        for (Entry e : entries(p)) {
            if (e.old.equals(folderInMods)) return e.old;
            for (String nw : e.news.split("/")) if (nw.equals(folderInMods)) return e.old;
        }
        return null;
    }

    /**
     * Puts the earlier versions back. A mod whose old copy can't go back stays listed (and its old
     * copy kept), so nothing is ever lost; true when every mod went back.
     */
    public static boolean undo(File instance) { return undo(instance, null); }

    /** Undo for one mod only (by its old folder name, {@link #oldFolderFor}); the others stay. */
    public static boolean undo(File instance, String onlyOldFolder) {
        Properties p = read(instance);
        if (p == null) return false;
        File mods = new File(instance, "Mods");
        List<Entry> left = new ArrayList<>();
        boolean all = true, any = false;
        for (Entry e : entries(p)) {
            if (onlyOldFolder != null && !onlyOldFolder.equals(e.old)) { left.add(e); continue; }
            any = true;
            File aside = new File(oldDir(instance), e.old);
            boolean ok = !e.old.isEmpty() && aside.isDirectory();
            if (ok) {
                for (String nw : e.news.split("/"))
                    if (!nw.isEmpty() && !nw.equals(e.old)) deleteRecursive(new File(mods, nw));
                File back = new File(mods, e.old);
                // The new copy, under the old name: it goes only once the old one is sure to fit back.
                File swap = new File(dir(instance), e.old + ".new");
                deleteRecursive(swap);
                if (back.exists() && !back.renameTo(swap)) ok = false;
                else if (!aside.renameTo(back)) {
                    if (swap.exists()) //noinspection ResultOfMethodCallIgnored
                        swap.renameTo(back);
                    ok = false;
                } else deleteRecursive(swap);
            }
            if (!ok) { left.add(e); all = false; }
        }
        if (left.isEmpty()) { deleteRecursive(dir(instance)); return any && all; }
        write(instance, p, left);
        return any && all;
    }

    /** Keep the new versions: the old copies go now (frees their room). */
    public static void clear(File instance) { deleteRecursive(dir(instance)); }

    /** Updates past {@link #KEEP_MS} let their old copies go; nothing left, the folder goes. */
    public static void expire(File instance, long now) {
        File d = dir(instance);
        if (!d.exists()) return;
        Properties p = read(instance);
        if (p == null) { deleteRecursive(d); return; }
        List<Entry> keep = new ArrayList<>();
        for (Entry e : entries(p)) {
            if (now - e.time < KEEP_MS) keep.add(e);
            else if (!e.old.isEmpty()) deleteRecursive(new File(oldDir(instance), e.old));
        }
        if (keep.isEmpty()) deleteRecursive(d);
        else write(instance, p, keep);
    }

    private static List<Entry> entries(Properties p) {
        List<Entry> out = new ArrayList<>();
        long batch = time(p);
        for (int i = 0; i < count(p); i++) {
            Entry e = new Entry();
            e.old = p.getProperty("old." + i, "");
            e.news = p.getProperty("new." + i, "");
            e.name = p.getProperty("name." + i, e.old);
            try { e.time = Long.parseLong(p.getProperty("time." + i, String.valueOf(batch))); }
            catch (NumberFormatException x) { e.time = batch; }
            out.add(e);
        }
        return out;
    }

    private static void write(File instance, Properties p, List<Entry> list) {
        Properties out = new Properties();
        out.setProperty("time", p.getProperty("time", "0"));
        for (int i = 0; i < list.size(); i++) {
            Entry e = list.get(i);
            out.setProperty("old." + i, e.old);
            out.setProperty("new." + i, e.news);
            out.setProperty("name." + i, e.name);
            out.setProperty("time." + i, String.valueOf(e.time));
        }
        out.setProperty("n", String.valueOf(list.size()));
        write(instance, out);
    }

    private static int count(Properties p) {
        try { return Integer.parseInt(p.getProperty("n", "0")); } catch (NumberFormatException e) { return 0; }
    }

    private static long time(Properties p) {
        try { return Long.parseLong(p.getProperty("time", "0")); } catch (NumberFormatException e) { return 0; }
    }

    private static Properties read(File instance) {
        File f = new File(dir(instance), INDEX);
        if (!f.isFile()) return null;
        Properties p = new Properties();
        try (FileInputStream in = new FileInputStream(f)) { p.load(in); } catch (IOException e) { return null; }
        return p;
    }

    private static void write(File instance, Properties p) {
        File d = dir(instance);
        if (!d.isDirectory() && !d.mkdirs()) return;
        try (FileOutputStream out = new FileOutputStream(new File(d, INDEX))) {
            p.store(out, "Rimverse: mods an update replaced (old copies in old/)");
        } catch (IOException e) { android.util.Log.w("RimDroid", "writing the list of replaced mods: " + e.getClass().getSimpleName()); }
    }

    static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.isDirectory() && !isLink(f) ? f.listFiles() : null;
        if (kids != null) for (File k : kids) deleteRecursive(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static boolean isLink(File f) {
        try { return java.nio.file.Files.isSymbolicLink(f.toPath()); } catch (Exception e) { return false; }
    }

    /** For tests: every name in the old-copies folder. */
    static List<String> asideNames(File instance) {
        String[] n = oldDir(instance).list();
        return n == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(n));
    }
}
