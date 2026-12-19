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
 * Undo deletes the new copy and moves the old one back. One batch at a time: the next update batch,
 * or {@link #KEEP_MS} after this one, lets the old copies go.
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

    /** A new batch: the previous batch's old copies go. */
    public static void begin(File instance, long now) {
        deleteRecursive(dir(instance));
        Properties p = new Properties();
        p.setProperty("time", String.valueOf(now));
        p.setProperty("n", "0");
        write(instance, p);
    }

    /**
     * Moves an installed mod folder aside before its update. Returns where it went, or null if it
     * couldn't move (then the update must not go ahead).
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
        int n = count(p);
        p.setProperty("old." + n, oldFolder);
        p.setProperty("new." + n, String.join("/", newFolders));
        p.setProperty("name." + n, name == null || name.isEmpty() ? oldFolder : name);
        p.setProperty("n", String.valueOf(n + 1));
        write(instance, p);
    }

    /** Whether there is a batch to undo, still inside {@link #KEEP_MS}. */
    public static boolean available(File instance, long now) {
        Properties p = read(instance);
        return p != null && count(p) > 0 && now - time(p) < KEEP_MS;
    }

    /** The updated mods' names in the batch that can be undone. */
    public static List<String> names(File instance) {
        List<String> out = new ArrayList<>();
        Properties p = read(instance);
        if (p == null) return out;
        for (int i = 0; i < count(p); i++) out.add(p.getProperty("name." + i, p.getProperty("old." + i, "")));
        return out;
    }

    /** The folder names the batch's mods had before it (they come back under these on Undo). */
    public static List<String> oldFolders(File instance) {
        List<String> out = new ArrayList<>();
        Properties p = read(instance);
        if (p == null) return out;
        for (int i = 0; i < count(p); i++) out.add(p.getProperty("old." + i, ""));
        return out;
    }

    /**
     * Puts the earlier versions back. A mod whose old copy can't go back stays listed (and its old
     * copy kept), so nothing is ever lost; true when every mod went back.
     */
    public static boolean undo(File instance) {
        Properties p = read(instance);
        if (p == null) return false;
        File mods = new File(instance, "Mods");
        Properties left = new Properties();
        left.setProperty("time", p.getProperty("time", "0"));
        int k = 0;
        for (int i = 0; i < count(p); i++) {
            String oldName = p.getProperty("old." + i, "");
            File aside = new File(oldDir(instance), oldName);
            boolean ok = !oldName.isEmpty() && aside.isDirectory();
            if (ok) {
                for (String nw : p.getProperty("new." + i, "").split("/"))
                    if (!nw.isEmpty() && !nw.equals(oldName)) deleteRecursive(new File(mods, nw));
                File back = new File(mods, oldName);
                // The new copy, under the old name: it goes only once the old one is sure to fit back.
                File swap = new File(dir(instance), oldName + ".new");
                deleteRecursive(swap);
                if (back.exists() && !back.renameTo(swap)) ok = false;
                else if (!aside.renameTo(back)) {
                    if (swap.exists()) //noinspection ResultOfMethodCallIgnored
                        swap.renameTo(back);
                    ok = false;
                } else deleteRecursive(swap);
            }
            if (!ok) {
                left.setProperty("old." + k, oldName);
                left.setProperty("new." + k, p.getProperty("new." + i, ""));
                left.setProperty("name." + k, p.getProperty("name." + i, oldName));
                k++;
            }
        }
        if (k == 0) { deleteRecursive(dir(instance)); return true; }
        left.setProperty("n", String.valueOf(k));
        write(instance, left);
        return false;
    }

    /** Keep the new versions: the old copies go now (frees their room). */
    public static void clear(File instance) { deleteRecursive(dir(instance)); }

    /** Past {@link #KEEP_MS}, or nothing in it: the old copies go. */
    public static void expire(File instance, long now) {
        File d = dir(instance);
        if (!d.exists()) return;
        Properties p = read(instance);
        if (p == null || count(p) == 0 || now - time(p) >= KEEP_MS) deleteRecursive(d);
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
        } catch (IOException ignored) { }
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
