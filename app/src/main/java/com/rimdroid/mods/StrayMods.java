package com.rimdroid.mods;

import android.util.Log;

import com.rimdroid.ModImporter;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Mods that lie in the game's own Data folder, beside Core and the expansions: a ZIP with 64 mods that was added as an
 * expansion put them all there. The game takes everything in Data for Ludeon's and switches it on by itself, the Mods
 * page doesn't show it, and the step that gets mods ready for the phone only looks into Mods: Harmony then couldn't
 * change anything, and the game never got past its loading screen (Dec 28). New ZIPs are sorted by ModImporter;
 * this brings home what lies there already.
 */
public final class StrayMods {
    private static final String TAG = "RimDroid/strays";
    /** Beside Data and Mods, where the game doesn't look: a copy that is not the same as the one in Mods. */
    static final String ASIDE = ".rd_from_data";
    /** On its way out: moved here in one step, then deleted, so that a cut never leaves half a mod in Data. */
    static final String GOING = ".rd_data_old";

    private StrayMods() {}

    /** Core and the expansions; they alone belong into Data. */
    public static boolean official(String packageId) {
        return packageId.equalsIgnoreCase("ludeon.rimworld") || packageId.toLowerCase(java.util.Locale.ROOT).startsWith("ludeon.rimworld.");
    }

    /**
     * Moves every mod out of Data into Mods; one that Mods has too goes, if nothing in it is missing there, and is set
     * aside otherwise. What was on stays on, sorted by the rules (the game had put them right behind the expansions).
     * Not while the game runs. Returns how many folders it took out of Data; never throws.
     */
    public static synchronized int bringHome(File game, Supplier<Map<String, CommunityRules.Rule>> rules) {
        int out = 0;
        try {
            File mods = new File(game, "Mods"), going = new File(game, GOING);
            deleteTree(going);
            File[] folders = new File(game, "Data").listFiles(File::isDirectory);
            if (folders == null) return 0;
            for (File f : folders) {
                if (f.getName().startsWith(".") || ownFolder(f.getName())) continue;
                String id = ModImporter.ownPackageId(f);
                if (id.isEmpty() || official(id)) continue;
                if (!mods.isDirectory() && !mods.mkdirs()) return out;
                List<File> same = ModImporter.sameMod(mods, id);
                boolean there = false;
                for (File m : same) there |= holds(m, f);
                if (there) {
                    if (!f.renameTo(going)) { Log.w(TAG, "cannot move " + f); continue; }
                    deleteTree(going);
                    Log.i(TAG, f.getName() + " was in Data and in Mods: the one in Data is gone");
                } else {
                    File to = same.isEmpty() ? free(mods, f.getName()) : free(new File(game, ASIDE), f.getName());
                    if (!to.getParentFile().isDirectory() && !to.getParentFile().mkdirs()) continue;
                    if (!f.renameTo(to)) { Log.w(TAG, "cannot move " + f); continue; }
                    Log.i(TAG, f.getName() + " moved from Data to " + to.getParentFile().getName() + "/" + to.getName());
                }
                out++;
            }
            if (out > 0) sort(game, rules.get());
        } catch (RuntimeException e) {
            Log.w(TAG, "mods in Data stay there", e);
        }
        return out;
    }

    private static boolean ownFolder(String name) {
        for (String[] entry : ModList.OFFICIAL_CONTENT) if (entry[0].equalsIgnoreCase(name)) return true;
        return false;
    }

    private static void sort(File game, Map<String, CommunityRules.Rule> rules) {
        List<String> on = ModList.activeOrder(game);   // raw list: written back, so an id without its mod stays too
        if (on == null) return;
        List<String> once = new ArrayList<>(new LinkedHashSet<>(on));
        List<String> sorted = ModSorter.sort(once, ModList.byId(ModList.installed(game)), rules).order;
        if (!sorted.equals(on)) ModList.writeOrder(game, sorted);
    }

    /**
     * Whether {@code mod} has everything that is in {@code copy}. A DLL may differ in size (made ready for the phone in
     * place); the launcher's own notes and originals don't count.
     */
    static boolean holds(File mod, File copy) {
        File[] files = copy.listFiles();
        if (files == null) return false;
        for (File f : files) {
            String n = f.getName();
            if (n.startsWith(".rd") || n.endsWith(".rdorig")) continue;
            File m = new File(mod, n);
            if (f.isDirectory() ? !m.isDirectory() || !holds(m, f)
                    : !m.isFile() || (m.length() != f.length() && !n.toLowerCase(java.util.Locale.ROOT).endsWith(".dll"))) return false;
        }
        return true;
    }

    private static File free(File dir, String name) {
        File f = new File(dir, name);
        for (int i = 2; f.exists(); i++) f = new File(dir, name + "-" + i);
        return f;
    }

    private static void deleteTree(File f) {
        File[] kids = java.nio.file.Files.isSymbolicLink(f.toPath()) ? null : f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
