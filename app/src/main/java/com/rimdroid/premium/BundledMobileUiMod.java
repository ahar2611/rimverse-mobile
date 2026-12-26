package com.rimdroid.premium;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

/**
 * Keeps the Mobile UI mod that ships inside the APK installed in every RimWorld 1.7 instance,
 * together with Harmony, which it needs.
 *
 * The files come from assets/builtinmods/RimWorldMobileUI, or from a newer copy that
 * {@link MobileUiUpdate} downloaded from the Mobile UI channel. The assets are what the CI build fills from the
 * private mod repository (never committed to this public fork), and assets/builtinmods/Harmony,
 * which the CI build takes from Harmony's own pinned release (MIT). A build without them simply
 * has no bundled mod, and nothing here does anything. The mod is switched on once, the first time
 * it is installed into an instance; after that the player's own choice in the mod list stands.
 *
 * Harmony: the game always gets exactly one, ours, at the newest version we have (the APK's,
 * Harmony's latest release that {@link HarmonyUpdate} fetched, or a newer one the player has);
 * any other Harmony folder is removed, so the game never sees the same package id twice.
 */
public final class BundledMobileUiMod {
    private static final String TAG = "RimDroid/MobileUI";
    private static final String ASSET_ROOT = "builtinmods/RimWorldMobileUI";
    private static final String MOD_DIR = "RimWorldMobileUI";
    public static final String PACKAGE_ID = "ahar2611.rimworldmobileui";
    private static final String HARMONY_ID = "brrainz.harmony";
    private static final String HARMONY_ASSET = "builtinmods/Harmony";
    private static final String HARMONY_DIR = "Harmony";
    /** In the APK: aapt drops asset files whose names start with a dot, so this one has none. */
    private static final String ASSET_STAMP = "rimdroid-bundle.txt";
    /** In the installed mod folder: marks the copy as the launcher's own. */
    private static final String STAMP = ".rimdroid-bundle";
    /** What {@link #STAMP} says while a version is being copied in: no version, so the next start copies again. */
    private static final String COPYING = "copying";
    /** The folders a bundle owns; cleared before an update so files the mod dropped go too. */
    private static final String[] BUNDLE_FOLDERS = {
            "About", "Assemblies", "Defs", "Languages", "Textures", "Sounds", "Patches", "Fonts" };

    private BundledMobileUiMod() { }

    /** The bundle's version (the mod commit the CI took), or null when this APK carries no mod. */
    public static String bundledVersion(Context context) {
        return assetText(context, ASSET_ROOT + "/" + ASSET_STAMP);
    }

    /** True when this mod folder is a copy the launcher put there and keeps up to date. */
    public static boolean isBundledCopy(File modDir) {
        return modDir != null && new File(modDir, STAMP).isFile();
    }

    private static String assetText(Context context, String path) {
        try (InputStream in = context.getAssets().open(path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return null;
        }
    }

    /** Idempotent: call before every launch. Only for RimWorld 1.7 instances. Never throws. */
    public static synchronized void sync(Context context, File instanceDir) {
        try {
            if (context == null || instanceDir == null || !instanceDir.isDirectory()) return;
            if (!new File(instanceDir, "RimWorld.runtimeconfig.json").isFile()) return;
            // First of all, and whatever stops this step further down: nothing may leave the player's mods off.
            com.rimdroid.mods.ModList.rescueConfig(instanceDir);
            noResetOnCrash(instanceDir);
            boolean harmonyNew = syncHarmony(context, instanceDir);
            // The APK's own copy, or a newer one MobileUiUpdate downloaded from the channel.
            String[] pick = MobileUiUpdate.pick(context, bundledVersion(context));
            if (pick == null) return;
            String version = pick[0];
            File source = pick[1] == null ? null : new File(pick[1]);
            File modDir = new File(instanceDir, "Mods/" + MOD_DIR);
            File stamp = new File(modDir, STAMP);
            boolean firstInstall = !stamp.isFile();
            boolean ownCopy = false;
            if (firstInstall && modDir.isDirectory()) {
                String id = ownPackageId(new File(modDir, "About/About.xml"));
                if (id == null) {
                    // No readable About.xml: not a mod the game can load (a half-copied or half-restored
                    // folder). Left there, the game started without the Mobile UI and the launcher never
                    // switched it on, so everything looked vanilla. Replaced by the bundled copy.
                    Log.w(TAG, "Mobile UI folder without a readable About.xml in " + instanceDir.getName() + ": replaced");
                    deleteTree(modDir);
                } else if (!PACKAGE_ID.equalsIgnoreCase(id)) {
                    Log.i(TAG, "Another mod (" + id + ") in the Mobile UI folder of " + instanceDir.getName() + ": left as is");
                    return;
                } else {
                    // A copy the launcher did not put there (a developer build pushed over ADB, or one
                    // the player installed): theirs, never overwritten, but still switched on below.
                    Log.i(TAG, "Mobile UI folder without bundle stamp in " + instanceDir.getName() + ": left as is");
                    ownCopy = true;
                }
            }
            String installed = firstInstall ? null : readText(stamp);
            if (!ownCopy && !version.equals(installed)) {
                try {
                    replace(modDir, version, () -> {
                        if (source == null) copyAssetTree(context.getAssets(), ASSET_ROOT, ASSET_ROOT, modDir);
                        else synchronized (MobileUiUpdate.LOCK) { copyFileTree(source, modDir); }
                    });
                } catch (Exception e) {
                    if (source != null) MobileUiUpdate.notCopied(context);
                    throw e;
                }
                Log.i(TAG, "Mobile UI " + version + " installed into " + instanceDir.getName());
            }
            // Also when Harmony only just arrived: the mod was left off for want of it.
            // Always on for players (Lanney's rule): switched back on before every start, unless
            // Developer mode is on, where it may be switched off for testing.
            if ((firstInstall && !ownCopy) || harmonyNew || !devMode()) activate(instanceDir);
            // Only mods that fight the touch UI (Controller Support): covered ones just get a badge.
            if (!devMode()) {
                java.util.List<String> off = ModNotes.switchOffConflicts(context, instanceDir);
                if (!off.isEmpty()) context.getSharedPreferences("rd_mod_notes", Context.MODE_PRIVATE).edit()
                        .putString(ModNotes.PREF_SWITCHED_OFF, String.join(", ", off)).apply();
            }
        } catch (Throwable t) {
            // The mod must never make an otherwise valid instance unlaunchable.
            Log.w(TAG, "Mobile UI sync skipped", t);
        }
    }

    interface Copy { void run() throws Exception; }

    /**
     * Puts another version into the launcher's own mod folder. The stamp says {@link #COPYING} from before the first
     * file goes until the last one is there, so a copy that broke off is never taken for a whole one: with the old
     * stamp left beside missing files, going back to that old version copied nothing, and the mod stayed away. A
     * folder without any stamp is the player's own and never comes here.
     */
    static void replace(File modDir, String version, Copy copy) throws Exception {
        if (!modDir.isDirectory() && !modDir.mkdirs()) throw new java.io.IOException("Cannot create " + modDir);
        File stamp = new File(modDir, STAMP);
        writeStamp(stamp, COPYING);
        for (String d : BUNDLE_FOLDERS) deleteTree(new File(modDir, d));
        copy.run();
        writeStamp(stamp, version);
    }

    private static void writeStamp(File stamp, String text) throws java.io.IOException {
        try (FileOutputStream o = new FileOutputStream(stamp)) { o.write(text.getBytes(StandardCharsets.UTF_8)); }
    }

    /** The Harmony version inside the APK ("3.0.4.0"), or null when this APK carries none. */
    static String bundledHarmonyVersion(Context context) {
        String v = assetText(context, HARMONY_ASSET + "/" + ASSET_STAMP);
        return v == null ? null : v.replaceFirst("^harmony@", "");
    }

    /**
     * Keeps exactly one Harmony in the game: ours, in Mods/Harmony, at the newest version we have
     * (Lanney, Dec 13: "ours always up to date, ignore that the player subscribed to Harmony").
     * The newest of the APK's copy, the one {@link HarmonyUpdate} downloaded and any other Harmony
     * folder the player has is put in as ours; the other folders go, so the game never sees the
     * same package id twice. Returns true when Harmony was not there before. Never throws.
     */
    private static boolean syncHarmony(Context context, File instanceDir) {
        try {
            String apkVersion = bundledHarmonyVersion(context);
            File mods = new File(instanceDir, "Mods");
            File ours = new File(mods, HARMONY_DIR);
            boolean stamped = isBundledCopy(ours);
            if (!stamped && ours.exists() && !HARMONY_ID.equalsIgnoreCase(ownPackageId(new File(ours, "About/About.xml")))) {
                Log.w(TAG, "Mods/Harmony is some other mod: Harmony left as is");
                return false;
            }
            synchronized (HarmonyUpdate.LOCK) {
                // The newest source: the APK's copy, the download, or a Harmony the player has.
                String bestVersion = apkVersion;
                File bestFolder = null;   // null: the APK's assets
                String dl = HarmonyUpdate.version(context);
                if (dl != null && HarmonyUpdate.compare(dl, bestVersion) > 0) {
                    bestVersion = dl;
                    bestFolder = HarmonyUpdate.folder(context);
                }
                java.util.List<File> others = new java.util.ArrayList<>();
                File[] dirs = mods.listFiles(File::isDirectory);
                if (dirs != null) for (File m : dirs) {
                    if (m.equals(ours) || !HARMONY_ID.equalsIgnoreCase(ownPackageId(new File(m, "About/About.xml")))) continue;
                    others.add(m);
                    String v = modVersion(new File(m, "About/About.xml"));
                    if (v != null && HarmonyUpdate.compare(v, bestVersion) > 0) { bestVersion = v; bestFolder = m; }
                }
                if (!stamped && ours.exists()) {
                    // A Harmony copied in by hand as Mods/Harmony: it counts as one of theirs.
                    String v = modVersion(new File(ours, "About/About.xml"));
                    if (v != null && HarmonyUpdate.compare(v, bestVersion) > 0) { bestVersion = v; bestFolder = ours; }
                }
                String mine = stamped ? readText(new File(ours, STAMP)) : null;
                if (HarmonyUpdate.newerStamp(mine, bestVersion)) {
                    // Ours is newer than anything there is to put in (a game folder that came from another phone or
                    // from the real app): never back to an older one.
                    bestVersion = mine.substring(HarmonyUpdate.STAMP_START.length());
                }
                if (bestVersion == null) {
                    // This APK has no Harmony and we downloaded none: leave whatever is there.
                    return false;
                }
                String stamp = HarmonyUpdate.STAMP_START + bestVersion;
                boolean had = ours.exists();
                if (!stamp.equals(mine)) {
                    // Built next to Mods (never inside it, where the game would load a half copy),
                    // then moved in whole, with the stamp already in it.
                    File tmp = new File(instanceDir, ".rd_bundle_new");
                    File old = new File(instanceDir, ".rd_bundle_old");
                    deleteTree(tmp);
                    deleteTree(old);
                    if (bestFolder == null) copyAssetTree(context.getAssets(), HARMONY_ASSET, HARMONY_ASSET, tmp);
                    else copyFileTree(bestFolder, tmp);
                    new File(tmp, STAMP).delete();
                    try (FileOutputStream o = new FileOutputStream(new File(tmp, STAMP))) {
                        o.write(stamp.getBytes(StandardCharsets.UTF_8));
                    }
                    if (!mods.isDirectory() && !mods.mkdirs()) throw new java.io.IOException("Cannot create " + mods);
                    if (ours.exists() && !ours.renameTo(old)) throw new java.io.IOException("Cannot move " + ours);
                    if (!tmp.renameTo(ours)) throw new java.io.IOException("Cannot move Harmony into " + mods);
                    deleteTree(old);
                    Log.i(TAG, "Harmony " + bestVersion + (had ? " updated in " : " installed into ") + instanceDir.getName());
                }
                for (File m : others) {
                    deleteTree(m);
                    Log.i(TAG, "Extra Harmony (" + m.getName() + ") removed from " + instanceDir.getName() + ": ours is kept");
                }
                return !had;
            }
        } catch (Throwable t) {
            Log.w(TAG, "Harmony sync skipped", t);
            return false;
        }
    }

    /** The version of the Mobile UI in this game ("0.4.10"), or null when it has none. */
    static String installedVersion(File instanceDir) {
        return modVersion(new File(instanceDir, "Mods/" + MOD_DIR + "/About/About.xml"));
    }

    /** About.xml's own modVersion ("3.0.4.0"), or null. */
    private static String modVersion(File about) {
        if (!about.isFile()) return null;
        try {
            Element root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(about).getDocumentElement();
            for (Node n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n.getNodeType() == Node.ELEMENT_NODE && "modVersion".equalsIgnoreCase(n.getNodeName())) {
                    String v = n.getTextContent().trim();
                    return v.isEmpty() ? null : v;
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static void copyFileTree(File src, File out) throws java.io.IOException {
        if (src.isDirectory()) {
            if (!out.isDirectory() && !out.mkdirs()) throw new java.io.IOException("Cannot create " + out);
            File[] kids = src.listFiles();
            if (kids != null) for (File k : kids) copyFileTree(k, new File(out, k.getName()));
            return;
        }
        java.nio.file.Files.copy(src.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    /** The first mod folder under {@code mods} (other than {@code except}) with this package id. */
    private static File findMod(File mods, String packageId, File except) {
        File[] dirs = mods.listFiles(File::isDirectory);
        if (dirs == null) return null;
        for (File m : dirs) {
            if (m.equals(except)) continue;
            if (packageId.equalsIgnoreCase(ownPackageId(new File(m, "About/About.xml")))) return m;
        }
        return null;
    }

    /**
     * The mod's own packageId: ModMetaData's direct child only. A mod that needs Harmony names
     * brrainz.harmony too, in its modDependencies; matching anywhere in the file took the Mobile UI
     * for "the player's own Harmony" and deleted the bundled one on the second start.
     */
    private static String ownPackageId(File about) {
        if (!about.isFile()) return null;
        try {
            Element root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(about).getDocumentElement();
            for (Node n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n.getNodeType() == Node.ELEMENT_NODE && "packageId".equalsIgnoreCase(n.getNodeName()))
                    return n.getTextContent().trim();
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static void activate(File instanceDir) throws Exception {
        if (com.rimdroid.game.SafeStart.isRunning(instanceDir)) return;
        File config = new File(instanceDir,
                "unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");
        Document doc;
        if (config.isFile()) {
            doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(config);
        } else {
            File parent = config.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return;
            doc = com.rimdroid.mods.ModList.newConfig(instanceDir);
        }
        NodeList lists = doc.getElementsByTagName("activeMods");
        if (lists.getLength() == 0) return;
        Element active = (Element) lists.item(0);
        if (has(active, PACKAGE_ID) && has(active, HARMONY_ID)) return;
        // Needs Harmony: switch it on only next to an installed Harmony, so the game never starts
        // with a mod whose dependency is missing.
        if (!has(active, HARMONY_ID) && !harmonyInstalled(instanceDir)) {
            Log.i(TAG, "Mobile UI installed but left off: Harmony is not installed yet");
            return;
        }
        if (!has(active, HARMONY_ID)) {
            // Harmony loads first, ahead of everything that patches with it.
            Element li = doc.createElement("li");
            li.setTextContent(HARMONY_ID);
            active.insertBefore(li, active.getFirstChild());
        }
        if (!has(active, PACKAGE_ID)) append(doc, active, PACKAGE_ID);
        File tmp = new File(config.getPath() + ".rdtmp");
        Transformer t = TransformerFactory.newInstance().newTransformer();
        t.setOutputProperty(OutputKeys.INDENT, "yes");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            t.transform(new DOMSource(doc), new StreamResult(out));
        }
        if (!tmp.renameTo(config)) throw new java.io.IOException("Cannot replace " + config);
        Log.i(TAG, "Mobile UI switched on in " + instanceDir.getName());
    }

    /**
     * RimWorld's "Auto-reset mods config on crash" switches every mod off at the start after a crash,
     * inside the game and after the launcher has switched ours on, so the game starts without the
     * Mobile UI (and the start cover waits for a mod that never comes). On the phone the launcher
     * keeps the mod list and Safe start covers a broken mod, so the game's reset only does harm:
     * switched off before every start. Also in Developer mode since Dec 23: players who turned it on
     * for one of its switches found their mods off.
     */
    private static void noResetOnCrash(File instanceDir) {
        File prefs = new File(instanceDir, "unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/Prefs.xml");
        if (!prefs.isFile()) return;
        try {
            String xml = readText(prefs);
            String on = "<resetModsConfigOnCrash>True</resetModsConfigOnCrash>";
            if (!xml.contains(on)) return;
            File tmp = new File(prefs.getPath() + ".rdtmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) {
                o.write(xml.replace(on, "<resetModsConfigOnCrash>False</resetModsConfigOnCrash>").getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(prefs)) { tmp.delete(); return; }
            Log.i(TAG, "game's mods reset on crash switched off in " + instanceDir.getName());
        } catch (Throwable t) {
            Log.w(TAG, "cannot change Prefs.xml", t);
        }
    }

    private static boolean devMode() {
        try {
            return SettingsPage.devMode();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Mods players can't switch off outside Developer mode: Rimverse Mobile and the Harmony it needs. */
    static boolean lockedOn(String packageId) {
        return (PACKAGE_ID.equalsIgnoreCase(packageId) || HARMONY_ID.equalsIgnoreCase(packageId)) && !devMode();
    }

    private static boolean harmonyInstalled(File instanceDir) {
        return findMod(new File(instanceDir, "Mods"), HARMONY_ID, null) != null;
    }

    private static boolean has(Element list, String id) {
        NodeList items = list.getChildNodes();
        for (int i = 0; i < items.getLength(); i++) {
            Node n = items.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE && id.equalsIgnoreCase(n.getTextContent().trim())) return true;
        }
        return false;
    }

    private static void append(Document doc, Element list, String id) {
        Element li = doc.createElement("li");
        li.setTextContent(id);
        list.appendChild(li);
    }

    private static String readText(File f) {
        try {
            return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void copyAssetTree(AssetManager assets, String root, String path, File out) throws Exception {
        String[] children = assets.list(path);
        if (children != null && children.length > 0) {
            if (!out.isDirectory() && !out.mkdirs()) throw new java.io.IOException("Cannot create " + out);
            for (String c : children) {
                if (path.equals(root) && c.equals(ASSET_STAMP)) continue;   // the caller writes STAMP last
                copyAssetTree(assets, root, path + "/" + c, new File(out, c));
            }
            return;
        }
        File parent = out.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new java.io.IOException("Cannot create " + parent);
        File tmp = new File(out.getPath() + ".rdtmp");
        try (InputStream in = assets.open(path); FileOutputStream o = new FileOutputStream(tmp)) {
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) o.write(buf, 0, n);
        }
        if (!tmp.renameTo(out)) throw new java.io.IOException("Cannot replace " + out);
    }
}
