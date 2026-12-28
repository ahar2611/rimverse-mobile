package com.rimdroid;

import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Smart RimWorld mod importer. Takes any .zip and finds each mod root by its
 * {@code About/About.xml} marker, then extracts that root (stripping any wrapping
 * folders, e.g. a zip that double-wraps as {@code Wrapper/RealMod/About/About.xml})
 * into the instance's {@code Mods} folder. Supports multiple mods in one zip, and zips inside the
 * zip: players pack the mods they downloaded one by one, each its own .zip, into one archive and got
 * "No RimWorld mod found" (2026-10-18). Each inner zip is installed like a zip of its own (one level).
 */
public final class ModImporter {

    private static final String MARKER = "about/about.xml"; // matched case-insensitively

    public static final class Result {
        public final List<String> imported = new ArrayList<>();
        public final List<String> errors = new ArrayList<>();
        /** Older copies of an imported mod (same packageId, another folder) that were removed. */
        public int copiesRemoved;
        /** Imported folders that replaced a copy already installed (an update, not a new mod). */
        public final List<String> updated = new ArrayList<>();
        /** From a zip meant for Data ({@link #importExpansions}): the folders that are mods and went into Mods. */
        public final List<String> toMods = new ArrayList<>();
        public boolean ok() { return errors.isEmpty() && !imported.isEmpty(); }
    }

    private ModImporter() {}

    /**
     * @param zipFile      local .zip file
     * @param modsDir      destination Mods folder (created if missing)
     * @param fallbackName name to use if a mod sits at the zip root (no wrapping folder)
     */
    public static Result importZip(File zipFile, File modsDir, String fallbackName) {
        return importZip(zipFile, modsDir, fallbackName, null, true, false);
    }

    /**
     * @param oneCopy a player's own zip: a mod already in {@code modsDir} under another folder name
     *                (same packageId) is replaced in its folder, and any further copies of it go.
     *                Imports used to add "Mod (1)", "Mod-v2"… beside the old one, and the game then
     *                logged every duplicate packageId at each start (Discord, Dec 20).
     */
    public static Result importZip(File zipFile, File modsDir, String fallbackName, boolean oneCopy) {
        return importZip(zipFile, modsDir, fallbackName, null, true, oneCopy);
    }

    /**
     * A zip the player added as an expansion. Only what is Ludeon's goes into Data; anything else in it is a mod and goes
     * into Mods, like a mod's own zip (one with 64 mods landed in Data, and the game never started again: see
     * {@link com.rimdroid.mods.StrayMods}).
     */
    public static Result importExpansions(File zipFile, File gameDir, String fallbackName) {
        return importZip(zipFile, new File(gameDir, "Data"), fallbackName, new File(gameDir, "Mods"), true, false);
    }

    /** @param forMods where a mod goes that isn't Ludeon's own, or null: everything goes into {@code modsDir} */
    private static Result importZip(File zipFile, File modsDir, String fallbackName, File forMods, boolean openInnerZips, boolean oneCopy) {
        Result r = new Result();
        ZipFile zf = null;
        try {
            zf = new ZipFile(zipFile);

            // 1. Find every mod root: the prefix before an "About/About.xml" entry.
            List<String> roots = new ArrayList<>();
            Enumeration<? extends ZipEntry> e = zf.entries();
            while (e.hasMoreElements()) {
                String name = e.nextElement().getName().replace('\\', '/');
                String lower = name.toLowerCase();
                if (lower.endsWith(MARKER)) {
                    String prefix = name.substring(0, lower.length() - MARKER.length()); // keeps original case, ends with '/' or ""
                    if (!roots.contains(prefix)) roots.add(prefix);
                }
            }
            // Zips inside the zip that are not part of a mod found above: a mod may ship its own, like a
            // 1.7 mod's Assets.zip. A mod at the zip root ("" prefix) owns every zip in it; 0.3.0v2 took
            // that Assets.zip for a mod of its own and reported the install as failed (2026-10-19).
            List<String> innerZips = new ArrayList<>();
            if (openInnerZips) {
                Enumeration<? extends ZipEntry> ez = zf.entries();
                while (ez.hasMoreElements()) {
                    ZipEntry ze = ez.nextElement();
                    String name = ze.getName().replace('\\', '/');
                    if (ze.isDirectory() || !name.toLowerCase().endsWith(".zip")) continue;
                    boolean inMod = false;
                    for (String root : roots) if (name.startsWith(root)) inMod = true;
                    if (!inMod) innerZips.add(ze.getName());
                }
            }
            if (roots.isEmpty() && innerZips.isEmpty()) {
                r.errors.add("No RimWorld mod found (missing About/About.xml).");
                return r;
            }

            if (!modsDir.exists() && !modsDir.mkdirs()) {
                r.errors.add("Cannot create Mods folder: " + modsDir);
                return r;
            }

            // 2. Extract each mod root into Mods/<folderName>.
            for (String prefix : roots) {
                String destName = sanitize(lastSegment(prefix));
                if (destName.isEmpty()) destName = sanitize(fallbackName);
                if (destName.isEmpty()) destName = "mod";

                // Built next to Mods (never inside it, where the game would load a half copy) and
                // swapped in only once whole. The old copy goes only after the new one is in place:
                // a failed update (no room, a bad zip) used to leave the mod deleted while
                // ModsConfig.xml still had it on.
                File stage = new File(modsDir.getParentFile(), ".rd_import");
                File destDir = new File(stage, destName);
                deleteRecursive(destDir);
                if (!destDir.mkdirs()) { r.errors.add("Cannot create " + destName); continue; }
                String destCanon = destDir.getCanonicalPath();
                try {
                    Enumeration<? extends ZipEntry> e2 = zf.entries();
                    while (e2.hasMoreElements()) {
                        ZipEntry ze = e2.nextElement();
                        String name = ze.getName().replace('\\', '/');
                        if (!prefix.isEmpty() && !name.startsWith(prefix)) continue;
                        String rel = prefix.isEmpty() ? name : name.substring(prefix.length());
                        if (rel.isEmpty()) continue;

                        File out = new File(destDir, rel);
                        // zip-slip guard
                        String outCanon = out.getCanonicalPath();
                        if (!outCanon.equals(destCanon) && !outCanon.startsWith(destCanon + File.separator)) continue;

                        if (ze.isDirectory() || name.endsWith("/")) {
                            // A folder entry. Windows PowerShell writes them as "dir\", which
                            // ZipEntry.isDirectory() misses: written as a file, the folder's own files
                            // then failed with ENOTDIR (a mod shipping its .git folder, Dec 20).
                            out.mkdirs();
                        } else {
                            File parent = out.getParentFile();
                            if (parent != null) parent.mkdirs();
                            try (InputStream in = zf.getInputStream(ze)) {
                                copy(in, out);
                            }
                        }
                    }
                    // Which Workshop version this is, and when it came: the mods screen's update check.
                    com.rimdroid.mods.ModUpdates.writeMarker(destDir, zf.getComment());
                } catch (IOException ex) {
                    deleteRecursive(destDir);   // the installed copy, if any, is untouched
                    r.errors.add(destName + ": " + (ex.getMessage() != null ? ex.getMessage() : "I/O error"));
                    continue;
                }
                boolean mod = forMods != null && !com.rimdroid.mods.StrayMods.official(ownPackageId(destDir));
                if (mod && !forMods.isDirectory() && !forMods.mkdirs()) {
                    deleteRecursive(destDir);
                    r.errors.add("Cannot create Mods folder: " + forMods);
                    continue;
                }
                int before = r.imported.size();
                swapIn(stage, destDir, destName, mod ? forMods : modsDir, oneCopy || mod, r);
                if (mod) r.toMods.addAll(r.imported.subList(before, r.imported.size()));
                String[] left = stage.list();
                if (left != null && left.length == 0) //noinspection ResultOfMethodCallIgnored
                    stage.delete();
            }

            // 3. Each inner zip: copied out next to the outer one, installed, deleted.
            for (String entryName : innerZips) {
                String base = lastSegment(entryName.replace('\\', '/'));
                String name = base.toLowerCase().endsWith(".zip") ? base.substring(0, base.length() - 4) : base;
                File tmp = new File(zipFile.getParentFile(), "inner_" + sanitize(name) + ".zip");
                try {
                    try (InputStream in = zf.getInputStream(zf.getEntry(entryName))) { copy(in, tmp); }
                    Result inner = importZip(tmp, modsDir, name, forMods, false, oneCopy);
                    r.imported.addAll(inner.imported);
                    r.copiesRemoved += inner.copiesRemoved;
                    r.updated.addAll(inner.updated);
                    r.toMods.addAll(inner.toMods);
                    for (String err : inner.errors) r.errors.add(base + ": " + err);
                } finally {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
            }
        } catch (IOException ex) {
            r.errors.add(ex.getMessage() != null ? ex.getMessage() : "I/O error");
        } finally {
            if (zf != null) try { zf.close(); } catch (IOException ignored) {}
        }
        return r;
    }

    /**
     * A mod that already lies there as a folder, whole (the launcher's own download): it is moved into
     * {@code modsDir}, not copied, so it has to be on the same storage. Otherwise like a zip: the
     * installed copy goes only once the new one is in its place.
     *
     * @param fallbackName the name in Mods when {@code folder} itself is the mod
     * @param version      which Workshop version it is, for the mods screen's update check
     */
    public static Result importFolder(File folder, File modsDir, String fallbackName, String version) {
        Result r = new Result();
        List<File> roots = new ArrayList<>();
        findRoots(folder, roots);
        if (roots.isEmpty()) {
            r.errors.add("No RimWorld mod found (missing About/About.xml).");
            return r;
        }
        File stage = new File(modsDir.getParentFile(), ".rd_import");
        if ((!modsDir.isDirectory() && !modsDir.mkdirs()) || (!stage.isDirectory() && !stage.mkdirs())) {
            r.errors.add("Cannot create Mods folder: " + modsDir);
            return r;
        }
        for (File root : roots) {
            String name = sanitize(root.equals(folder) ? fallbackName : root.getName());
            if (name.isEmpty()) name = "mod";
            com.rimdroid.mods.ModUpdates.writeMarker(root, version);
            swapIn(stage, root, name, modsDir, false, r);
        }
        String[] left = stage.list();
        if (left != null && left.length == 0) //noinspection ResultOfMethodCallIgnored
            stage.delete();
        return r;
    }

    /** The mods in {@code dir}: itself or, when it is none, the nearest folders below that are. */
    private static void findRoots(File dir, List<File> out) {
        File about = child(child(dir, "About"), "About.xml");
        if (about != null && about.isFile()) {
            out.add(dir);
            return;
        }
        File[] kids = dir.listFiles(File::isDirectory);
        if (kids == null) return;
        java.util.Arrays.sort(kids);
        for (File k : kids) findRoots(k, out);
    }

    /** The whole new copy {@code destDir} into Mods as {@code destName}; the old one goes after that. */
    private static void swapIn(File stage, File destDir, String destName, File modsDir, boolean oneCopy, Result r) {
        File finalDir = new File(modsDir, destName);
        // The same mod under another folder name: it goes into that folder instead.
        List<File> copies = oneCopy ? sameMod(modsDir, ownPackageId(destDir)) : new ArrayList<>();
        if (!copies.isEmpty() && !copies.contains(finalDir)) finalDir = copies.get(0);
        File old = new File(stage, destName + ".old");
        deleteRecursive(old);
        boolean replacing = finalDir.exists();
        if (finalDir.exists() && !finalDir.renameTo(old)) {
            deleteRecursive(destDir);
            r.errors.add("Cannot replace " + destName);
            return;
        }
        if (!destDir.renameTo(finalDir)) {
            // Put the old copy back rather than leave the mod missing.
            if (old.exists() && !old.renameTo(finalDir)) Log.w("RimDroid/ModImporter", "old copy of " + destName + " kept in " + old);
            deleteRecursive(destDir);
            r.errors.add("Cannot move " + destName + " into Mods");
            return;
        }
        deleteRecursive(old);
        for (File extra : copies) {
            if (extra.equals(finalDir)) continue;
            deleteRecursive(extra);
            r.copiesRemoved++;
            Log.i("RimDroid/ModImporter", "older copy of " + finalDir.getName() + " removed: " + extra.getName());
        }
        r.imported.add(finalDir.getName());
        if (replacing) r.updated.add(finalDir.getName());
    }

    /** The folders under {@code modsDir} whose own packageId is {@code packageId}; empty for "". */
    public static List<File> sameMod(File modsDir, String packageId) {
        List<File> out = new ArrayList<>();
        if (packageId == null || packageId.isEmpty()) return out;
        File[] dirs = modsDir.listFiles(File::isDirectory);
        if (dirs == null) return out;
        java.util.Arrays.sort(dirs);
        for (File d : dirs) {
            if (d.getName().startsWith(".")) continue;
            if (packageId.equalsIgnoreCase(ownPackageId(d))) out.add(d);
        }
        return out;
    }

    /**
     * The mod's own packageId (a direct child of ModMetaData, never one named in its dependencies),
     * lower case; "" when there is none. About/About.xml is matched without regard to case.
     */
    public static String ownPackageId(File modDir) {
        File about = child(child(modDir, "About"), "About.xml");
        if (about == null || !about.isFile()) return "";
        try {
            org.w3c.dom.Element root = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder().parse(about).getDocumentElement();
            for (org.w3c.dom.Node n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n.getNodeType() == org.w3c.dom.Node.ELEMENT_NODE && "packageId".equalsIgnoreCase(n.getNodeName()))
                    return n.getTextContent().trim().toLowerCase(java.util.Locale.ROOT);
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static File child(File dir, String name) {
        if (dir == null) return null;
        File exact = new File(dir, name);
        if (exact.exists()) return exact;
        File[] kids = dir.listFiles();
        if (kids != null) for (File k : kids) if (k.getName().equalsIgnoreCase(name)) return k;
        return null;
    }

    private static String lastSegment(String prefix) {
        // prefix ends with '/' (folder) or is ""
        String p = prefix;
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        int slash = p.lastIndexOf('/');
        return slash >= 0 ? p.substring(slash + 1) : p;
    }

    private static String sanitize(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c) || c == ' ' || c == '_' || c == '-' || c == '.'
                    || c == '(' || c == ')') sb.append(c);
        }
        return sb.toString().trim();
    }

    private static void copy(InputStream in, File out) throws IOException {
        try (OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[65536];
            int n;
            // Stop only on EOF (-1). read() may legally return 0 without meaning EOF; the old ">0"
            // check truncated entries (a 132 KB Patches/Audio.xml landed as 0 bytes inside a large
            // pack), silently breaking patch mods.
            while ((n = in.read(buf)) != -1) os.write(buf, 0, n);
        }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRecursive(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
