package com.rimdroid.mods;

import android.util.Log;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

/**
 * An instance's mods as RimWorld sees them: every folder with About/About.xml under Data/ (Core and
 * the DLC) and Mods/, and the load order in Config/ModsConfig.xml — a mod is enabled when its
 * packageId is in {@code <activeMods>}, and the order there is the load order. Reads and edits only
 * that list; the game rewrites ModsConfig.xml when it exits, so nothing here may run while it does
 * (the screen checks that).
 */
public final class ModList {
    private static final String TAG = "RimDroid/Mods";
    public static final String CORE = "ludeon.rimworld";
    /** RimDroid's own built-in mod: the launcher manages it, the list hides it. */
    public static final String BUILTIN = "rimdroid.controllerui";

    /** A required mod as About.xml names it (modDependencies). */
    public static final class Dependency {
        public final String packageId, displayName, workshopId;   // workshopId "" when not given
        /** Other mods that do as well (alternativePackageIds), such as a maintained copy of an old one. */
        public final List<String> alternatives = new ArrayList<>();
        Dependency(String packageId, String displayName, String workshopId) {
            this.packageId = packageId;
            this.displayName = displayName;
            this.workshopId = workshopId;
        }

        /** As the game asks: the mod itself when it is among these, else one that stands in for it, else null. */
        public String among(java.util.Collection<String> ids) {
            if (ids.contains(packageId)) return packageId;
            for (String a : alternatives) if (ids.contains(a)) return a;
            return null;
        }
    }

    public static final class Mod {
        public final File folder;
        public final String packageId;   // lower case, as ModsConfig compares them
        public final String name, author, description;
        public final List<String> supportedVersions;
        public final boolean official;   // Core or a DLC (Data/)
        // Load-order rules for this game version (plain lists + the ...ByVersion ones), lower case.
        public final List<Dependency> dependencies = new ArrayList<>();
        public final List<String> loadBefore = new ArrayList<>(), loadAfter = new ArrayList<>();
        public final List<String> incompatibleWith = new ArrayList<>();

        Mod(File folder, String packageId, String name, String author, String description,
            List<String> supportedVersions, boolean official) {
            this.folder = folder;
            this.packageId = packageId;
            this.name = name;
            this.author = author;
            this.description = description;
            this.supportedVersions = supportedVersions;
            this.official = official;
        }

        /** Core cannot be switched off; the DLC can, as in the game's own menu. */
        public boolean canDisable() { return !CORE.equals(packageId); }

        /** Only downloaded mods can be deleted, never the game's own content. */
        public boolean canDelete() { return !official; }

        /** False when About.xml lists game versions and this one is not among them. */
        public boolean supports(String gameVersion) {
            if (supportedVersions.isEmpty() || gameVersion.isEmpty()) return true;
            return supportedVersions.contains(gameVersion);
        }
    }

    public static File configFile(File instanceDir) {
        return new File(instanceDir, "unity3d/Ludeon Studios/RimWorld by Ludeon Studios/Config/ModsConfig.xml");
    }

    /** Core and the DLC in the order the game lists them: {folder under Data/, packageId}. */
    static final String[][] OFFICIAL_CONTENT = {
        { "Core",     CORE },
        { "Royalty",  "ludeon.rimworld.royalty" },
        { "Ideology", "ludeon.rimworld.ideology" },
        { "Biotech",  "ludeon.rimworld.biotech" },
        { "Anomaly",  "ludeon.rimworld.anomaly" },
        { "Odyssey",  "ludeon.rimworld.odyssey" },
    };

    /** What the game switches on by itself on its first start: Core and every installed DLC. */
    public static List<String> firstOrder(File instanceDir) {
        List<String> official = new ArrayList<>();
        File data = new File(instanceDir, "Data");
        for (String[] entry : OFFICIAL_CONTENT)
            if (new File(data, entry[0] + "/About/About.xml").isFile()) official.add(entry[1]);
        // A valid instance always has Core; keep the config launchable even if its folder uses
        // unusual capitalization that File.isFile() did not match on a case-sensitive filesystem.
        if (!official.contains(CORE)) official.add(0, CORE);
        return official;
    }

    /**
     * ModsConfig.xml as the game writes it on its first start: Core and every installed DLC active,
     * the DLC known. Without one there is nothing to switch mods on in, so a new instance needed an
     * empty first launch before its mods could be enabled.
     */
    public static Document newConfig(File instanceDir) throws Exception {
        List<String> official = firstOrder(instanceDir);

        Document doc = factory().newDocumentBuilder().newDocument();
        Element root = doc.createElement("ModsConfigData");
        doc.appendChild(root);
        appendText(doc, root, "version", versionLine(instanceDir));
        Element active = doc.createElement("activeMods");
        root.appendChild(active);
        for (String id : official) appendText(doc, active, "li", id);
        Element known = doc.createElement("knownExpansions");
        root.appendChild(known);
        for (String id : official) if (!CORE.equals(id)) appendText(doc, known, "li", id);
        return doc;
    }

    /**
     * Lists every installed DLC under {@code <knownExpansions>} before a launch. The game switches on
     * any installed expansion it doesn't find there and moves Options > Menu background to the newest
     * one, but on the phone it never writes the list back (it is closed, not quit). So a DLC added
     * after the instance's ModsConfig.xml was made (the launcher's DLC installer, a GOG copy) was
     * "new" on every start: the player's menu background was reset and a DLC they had switched off
     * came back on. A DLC seen here for the first time is switched on once, as the game would
     * (after Core and the DLC before it); after that the player's choice stays.
     * Returns the DLC ids added, empty when nothing changed or there is no ModsConfig.xml yet.
     */
    public static List<String> rememberExpansions(File instanceDir) {
        List<String> added = new ArrayList<>();
        File config = configFile(instanceDir);
        if (!config.isFile()) return added;
        try {
            Document doc = factory().newDocumentBuilder().parse(config);
            Element active = activeElement(doc);
            if (active == null) return added;
            Element known = child(doc.getDocumentElement(), "knownExpansions");
            if (known == null) {
                known = doc.createElement("knownExpansions");
                doc.getDocumentElement().appendChild(known);
            }
            List<String> knownIds = new ArrayList<>();
            for (Element li : children(known, "li")) knownIds.add(li.getTextContent().trim().toLowerCase(Locale.ROOT));
            File data = new File(instanceDir, "Data");
            for (String[] entry : OFFICIAL_CONTENT) {
                String id = entry[1];
                if (CORE.equals(id) || knownIds.contains(id)) continue;
                if (!new File(data, entry[0] + "/About/About.xml").isFile()) continue;
                appendText(doc, known, "li", id);
                knownIds.add(id);
                added.add(id);
                switchOnAfterOfficial(doc, active, id);
            }
            if (!added.isEmpty()) write(doc, config);
        } catch (Exception e) {
            Log.w(TAG, "Cannot update knownExpansions: " + e);
            added.clear();
        }
        return added;
    }

    /** Puts a DLC in the load order right after the last Core/DLC entry, unless it is already there. */
    private static void switchOnAfterOfficial(Document doc, Element active, String id) {
        Element after = null;
        for (Element li : children(active, "li")) {
            String v = li.getTextContent().trim().toLowerCase(Locale.ROOT);
            if (v.equals(id)) return;
            for (String[] entry : OFFICIAL_CONTENT) if (entry[1].equals(v)) after = li;
        }
        Element li = doc.createElement("li");
        li.appendChild(doc.createTextNode(id));
        Node next = after == null ? active.getFirstChild() : after.getNextSibling();
        while (next != null && next.getNodeType() != Node.ELEMENT_NODE) next = next.getNextSibling();
        active.insertBefore(li, next);
    }

    /**
     * Whether an official expansion is really in the game: its Data/<folder>/About/About.xml exists, which
     * is what the game itself looks for. A bare folder (a download cut short) doesn't count.
     */
    public static boolean expansionInstalled(File dataDir, String folder) {
        return dataDir != null && new File(dataDir, folder + "/About/About.xml").isFile();
    }

    /** The packageId of an official expansion by its Data/ folder name ("Royalty"), null if unknown. */
    public static String expansionId(String folder) {
        for (String[] entry : OFFICIAL_CONTENT) if (entry[0].equalsIgnoreCase(folder)) return entry[1];
        return null;
    }

    /** Whether an expansion is on. With no ModsConfig.xml yet it is: the game starts with every installed one on. */
    public static boolean expansionOn(File instanceDir, String id) {
        List<String> order = activeOrder(instanceDir);
        return order == null || order.contains(id);
    }

    /**
     * Switches an installed expansion on or off (the Store page's switch). It is also listed under
     * knownExpansions, so the check before each launch ({@link #rememberExpansions}) never turns a
     * switched-off one back on. On puts it in its own place among Core and the expansions. The game
     * must not be running (it rewrites the file when it exits). False when nothing could be written.
     */
    public static boolean setExpansionActive(File instanceDir, String id, boolean on) {
        if (id == null || CORE.equals(id) || officialRank(id) < 0 || !ensureConfig(instanceDir)) return false;
        File config = configFile(instanceDir);
        try {
            Document doc = factory().newDocumentBuilder().parse(config);
            Element active = activeElement(doc);
            if (active == null) return false;
            Element known = child(doc.getDocumentElement(), "knownExpansions");
            if (known == null) {
                known = doc.createElement("knownExpansions");
                doc.getDocumentElement().appendChild(known);
            }
            boolean listed = false;
            for (Element li : children(known, "li")) if (li.getTextContent().trim().equalsIgnoreCase(id)) listed = true;
            if (!listed) appendText(doc, known, "li", id);
            if (on) {
                placeExpansion(doc, active, id);
            } else {
                for (Element li : children(active, "li"))
                    if (li.getTextContent().trim().equalsIgnoreCase(id)) active.removeChild(li);
            }
            write(doc, config);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "Cannot switch expansion " + id + ": " + e);
            return false;
        }
    }

    private static int officialRank(String id) {
        for (int i = 0; i < OFFICIAL_CONTENT.length; i++) if (OFFICIAL_CONTENT[i][1].equals(id)) return i;
        return -1;
    }

    /** Puts a DLC before the first Core/DLC entry that belongs after it, else after the last one; nothing if it is on. */
    private static void placeExpansion(Document doc, Element active, String id) {
        int rank = officialRank(id);
        Element last = null, before = null;
        for (Element li : children(active, "li")) {
            String v = li.getTextContent().trim().toLowerCase(Locale.ROOT);
            if (v.equals(id)) return;
            int r = officialRank(v);
            if (r < 0 || before != null) continue;
            if (r > rank) before = li;
            else last = li;
        }
        Element li = doc.createElement("li");
        li.appendChild(doc.createTextNode(id));
        Node next = before != null ? before : last == null ? active.getFirstChild() : last.getNextSibling();
        while (next != null && next.getNodeType() != Node.ELEMENT_NODE) next = next.getNextSibling();
        active.insertBefore(li, next);
    }

    /** Writes {@link #newConfig} when the instance has no ModsConfig.xml yet; false if it could not. */
    public static boolean ensureConfig(File instanceDir) {
        File config = configFile(instanceDir);
        if (config.isFile()) return true;
        try {
            File parent = config.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs())
                throw new java.io.IOException("cannot create " + parent);
            write(newConfig(instanceDir), config);
            Log.i(TAG, "Created ModsConfig.xml for " + instanceDir.getName());
            return true;
        } catch (Exception e) {
            Log.w(TAG, "Cannot create ModsConfig.xml: " + e);
            return false;
        }
    }

    /** The mod list as it was at the last good start, next to the game's own files. */
    static File goodCopy(File instanceDir) { return new File(instanceDir, ".rd_modsconfig_good.xml"); }

    /**
     * The game writes ModsConfig.xml in place, so a phone that ends it in that moment leaves half a file. The game then
     * starts with every mod off, and our own steps before a start can't read it either (Lanney, Dec 23: players find mods
     * switched off by themselves). Keeps a copy of every list that can be read, and puts it back when the file can't be.
     * A file that isn't there is left alone: a new game copy, or somebody who deleted it to start over.
     * Call before a start, never while the game runs. Returns true when the list was put back. Never throws.
     */
    public static boolean rescueConfig(File instanceDir) {
        try {
            Rescue r = rescue(instanceDir);
            if (r == Rescue.NOT_NEEDED) return false;
            Log.w(TAG, "ModsConfig.xml of " + instanceDir.getName() + " was broken: "
                    + (r == Rescue.PUT_BACK ? "the last good mod list is back" : "a new one made, there was no copy to put back"));
            return r == Rescue.PUT_BACK;
        } catch (Exception e) {
            Log.w(TAG, "Cannot check ModsConfig.xml: " + e);
            return false;
        }
    }

    enum Rescue { NOT_NEEDED, PUT_BACK, NEW_LIST }

    static Rescue rescue(File instanceDir) throws Exception {
        File config = configFile(instanceDir), good = goodCopy(instanceDir);
        if (!config.isFile()) return Rescue.NOT_NEEDED;
        if (readable(config)) {
            byte[] now = Files.readAllBytes(config.toPath());
            if (!good.isFile() || !java.util.Arrays.equals(now, Files.readAllBytes(good.toPath()))) put(now, good);
            return Rescue.NOT_NEEDED;
        }
        // Kept aside for a look, one at most.
        Files.copy(config.toPath(), new File(config.getPath() + ".broken").toPath(), StandardCopyOption.REPLACE_EXISTING);
        if (readable(good)) {
            put(Files.readAllBytes(good.toPath()), config);
            return Rescue.PUT_BACK;
        }
        // Nothing to put back: as on a first start, so the steps after this one can work with it.
        write(newConfig(instanceDir), config);
        return Rescue.NEW_LIST;
    }

    /** Names at least one mod that is on; the game always has its own there. */
    private static boolean readable(File config) {
        if (!config.isFile() || config.length() == 0) return false;
        try {
            Element active = activeElement(factory().newDocumentBuilder().parse(config));
            return active != null && !children(active, "li").isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private static void put(byte[] data, File output) throws java.io.IOException {
        File tmp = new File(output.getPath() + ".rdtmp");
        Files.write(tmp.toPath(), data);
        Files.move(tmp.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    /** Version.txt's first line ("1.7.4979 rev109"), "unknown" when unreadable. */
    private static String versionLine(File instanceDir) {
        try {
            String text = new String(Files.readAllBytes(new File(instanceDir, "Version.txt").toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
            int nl = text.indexOf('\n');
            String line = (nl < 0 ? text : text.substring(0, nl)).trim();
            return line.isEmpty() ? "unknown" : line;
        } catch (Exception e) {
            return "unknown";
        }
    }

    /** Every installed mod, official content first, then by name. */
    public static List<Mod> installed(File instanceDir) {
        List<Mod> mods = new ArrayList<>();
        String version = gameVersion(instanceDir);
        scan(new File(instanceDir, "Data"), true, version, mods);
        scan(new File(instanceDir, "Mods"), false, version, mods);
        Collections.sort(mods, (a, b) -> a.official != b.official ? (a.official ? -1 : 1)
                : a.name.compareToIgnoreCase(b.name));
        return mods;
    }

    /** The lower-case packageId in a mod folder's About.xml, "" when there is none. */
    public static String idOf(File folder) {
        File about = new File(folder, "About/About.xml");
        if (!about.isFile()) return "";
        try {
            return text(factory().newDocumentBuilder().parse(about).getDocumentElement(), "packageId").toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    private static void scan(File dir, boolean official, String version, List<Mod> out) {
        File[] folders = dir.listFiles();
        if (folders == null) return;
        for (File folder : folders) {
            File about = new File(folder, "About/About.xml");
            if (!folder.isDirectory() || !about.isFile()) continue;
            try {
                Element root = factory().newDocumentBuilder().parse(about).getDocumentElement();
                String id = text(root, "packageId");
                if (id.isEmpty()) continue;
                id = id.toLowerCase(Locale.ROOT);
                if (BUILTIN.equals(id)) continue;
                String name = text(root, "name");
                List<String> versions = new ArrayList<>();
                Element sv = child(root, "supportedVersions");
                if (sv != null) for (Element li : children(sv, "li")) versions.add(li.getTextContent().trim());
                Mod mod = new Mod(folder, id, name.isEmpty() ? folder.getName() : name, text(root, "author"),
                        text(root, "description"), versions, official);
                String v = "v" + version;
                // forceLoadBefore/After are the same edges; the game only treats them as stricter.
                for (String tag : new String[] { "loadBefore", "forceLoadBefore" }) mod.loadBefore.addAll(ids(root, tag, v));
                for (String tag : new String[] { "loadAfter", "forceLoadAfter" }) mod.loadAfter.addAll(ids(root, tag, v));
                mod.incompatibleWith.addAll(ids(root, "incompatibleWith", v));
                for (Element li : versioned(root, "modDependencies", v)) {
                    String dep = text(li, "packageId").toLowerCase(Locale.ROOT);
                    if (dep.isEmpty()) continue;
                    Dependency d = new Dependency(dep, text(li, "displayName"), workshopId(text(li, "steamWorkshopUrl")));
                    Element others = child(li, "alternativePackageIds");
                    if (others != null) for (Element a : children(others, "li")) d.alternatives.add(a.getTextContent().trim().toLowerCase(Locale.ROOT));
                    mod.dependencies.add(d);
                }
                out.add(mod);
            } catch (Exception e) {
                Log.w(TAG, "Unreadable " + about + ": " + e);
            }
        }
    }

    /** {@code <tag><li>..</li></tag>} and {@code <tagByVersion><v1.6><li>..</li></v1.6></tagByVersion>}. */
    private static List<Element> versioned(Element root, String tag, String version) {
        List<Element> out = new ArrayList<>();
        Element plain = child(root, tag);
        if (plain != null) out.addAll(children(plain, "li"));
        Element byVersion = child(root, tag + "ByVersion");
        Element forThis = byVersion == null ? null : child(byVersion, version);
        if (forThis != null) out.addAll(children(forThis, "li"));
        return out;
    }

    private static List<String> ids(Element root, String tag, String version) {
        List<String> out = new ArrayList<>();
        for (Element li : versioned(root, tag, version)) {
            String id = li.getTextContent().trim().toLowerCase(Locale.ROOT);
            if (!id.isEmpty()) out.add(id);
        }
        return out;
    }

    /** The number in ".../?id=123" or "steam://url/CommunityFilePage/123", "" otherwise. */
    private static String workshopId(String url) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:id=|CommunityFilePage/)(\\d+)").matcher(url);
        return m.find() ? m.group(1) : "";
    }

    /** The active packageIds in load order (lower case); null when there is no ModsConfig.xml yet
     *  (the game writes it on its first start). */
    public static List<String> activeOrder(File instanceDir) {
        File config = configFile(instanceDir);
        if (!config.isFile()) return null;
        try {
            Element active = activeElement(factory().newDocumentBuilder().parse(config));
            List<String> ids = new ArrayList<>();
            if (active != null)
                for (Element li : children(active, "li")) ids.add(li.getTextContent().trim().toLowerCase(Locale.ROOT));
            return ids;
        } catch (Exception e) {
            Log.w(TAG, "ModsConfig.xml unreadable: " + e);
            return null;
        }
    }

    /**
     * The mods that are really on: {@link #activeOrder} without the ids whose mod isn't installed.
     * ModsConfig.xml can keep naming mods that were deleted or never copied back (a restored Config,
     * a removed folder); the game skips those, so anything that shows or reports what is ON reads
     * this. Only code that rewrites the list keeps using activeOrder, so a mod put back later comes
     * back on, as in the game. Null when there is no ModsConfig.xml yet.
     */
    public static List<String> loadedOrder(File instanceDir) {
        return loadedOrder(activeOrder(instanceDir), byId(installed(instanceDir)));
    }

    /** {@link #loadedOrder(File)} from lists already read. */
    public static List<String> loadedOrder(List<String> active, Map<String, Mod> installedById) {
        if (active == null) return null;
        List<String> out = new ArrayList<>();
        for (String id : active) if (id != null && installedById.containsKey(id)) out.add(id);
        return out;
    }

    /**
     * The ids that ModsConfig.xml has on but whose mod isn't installed, in load order, once each.
     * The game skips them; the Mods page offers to download them or take them off the list.
     * (A save's "Change loaded mods" writes the save's whole list, installed or not.)
     */
    public static List<String> notInstalled(List<String> active, Map<String, Mod> installedById) {
        List<String> out = new ArrayList<>();
        if (active == null) return out;
        for (String id : active)
            if (id != null && !id.isEmpty() && !installedById.containsKey(id) && !out.contains(id)) out.add(id);
        return out;
    }

    /** Enables (appended at the end of the load order, as the game does) or disables a mod. */
    public static boolean setActive(File instanceDir, String packageId, boolean on) {
        File config = configFile(instanceDir);
        try {
            Document doc = factory().newDocumentBuilder().parse(config);
            Element active = activeElement(doc);
            if (active == null) return false;
            boolean present = false;
            for (Element li : children(active, "li")) {
                if (li.getTextContent().trim().equalsIgnoreCase(packageId)) {
                    if (on) present = true;
                    else active.removeChild(li);
                }
            }
            if (on && !present) {
                Element li = doc.createElement("li");
                li.appendChild(doc.createTextNode(packageId));
                active.appendChild(li);
            }
            write(doc, config);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "Cannot update ModsConfig.xml: " + e);
            return false;
        }
    }

    /** Replaces the whole load order (the packageIds as given, lower case). */
    public static boolean writeOrder(File instanceDir, List<String> order) {
        File config = configFile(instanceDir);
        try {
            Document doc = factory().newDocumentBuilder().parse(config);
            Element active = activeElement(doc);
            if (active == null) return false;
            for (Element li : children(active, "li")) active.removeChild(li);
            for (String id : order) {
                Element li = doc.createElement("li");
                li.appendChild(doc.createTextNode(id));
                active.appendChild(li);
            }
            write(doc, config);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "Cannot write the load order: " + e);
            return false;
        }
    }

    /** Removes the mod's folder and its entry in the load order. */
    public static boolean delete(File instanceDir, Mod mod) {
        if (!mod.canDelete()) return false;
        if (configFile(instanceDir).isFile()) setActive(instanceDir, mod.packageId, false);
        return deleteTree(mod.folder);
    }

    private static boolean deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
        return f.delete() || !f.exists();
    }

    /** "1.6" from the instance's Version.txt, "" when unreadable. */
    public static String gameVersion(File instanceDir) {
        try {
            String line = new String(Files.readAllBytes(new File(instanceDir, "Version.txt").toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
            String[] parts = line.split("[ .]");
            return parts.length >= 2 ? parts[0] + "." + parts[1] : "";
        } catch (Exception e) {
            return "";
        }
    }

    /** packageId → mod, for the rows of the active list. */
    public static Map<String, Mod> byId(List<Mod> mods) {
        Map<String, Mod> map = new HashMap<>();
        for (Mod m : mods) if (!map.containsKey(m.packageId)) map.put(m.packageId, m);
        return map;
    }

    // ---- XML ----

    private static DocumentBuilderFactory factory() {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setExpandEntityReferences(false);
        try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); } catch (Throwable ignored) {}
        return f;
    }

    private static Element activeElement(Document doc) {
        NodeList list = doc.getElementsByTagName("activeMods");
        return list.getLength() == 0 ? null : (Element) list.item(0);
    }

    private static Element child(Element parent, String name) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling())
            if (n.getNodeType() == Node.ELEMENT_NODE && n.getNodeName().equalsIgnoreCase(name)) return (Element) n;
        return null;
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling())
            if (n.getNodeType() == Node.ELEMENT_NODE && n.getNodeName().equals(name)) out.add((Element) n);
        return out;
    }

    private static String text(Element parent, String name) {
        Element e = child(parent, name);
        return e == null ? "" : e.getTextContent().trim();
    }

    private static void appendText(Document doc, Element parent, String name, String value) {
        Element e = doc.createElement(name);
        e.appendChild(doc.createTextNode(value));
        parent.appendChild(e);
    }

    private static void stripBlank(org.w3c.dom.Node n) {
        for (org.w3c.dom.Node c = n.getFirstChild(); c != null; ) {
            org.w3c.dom.Node next = c.getNextSibling();
            if (c.getNodeType() == org.w3c.dom.Node.TEXT_NODE && c.getNodeValue().trim().isEmpty()) n.removeChild(c);
            else if (c.getNodeType() == org.w3c.dom.Node.ELEMENT_NODE) stripBlank(c);
            c = next;
        }
    }

    private static void write(Document doc, File output) throws Exception {
        // The writer indents on its own; blank text left between entries (after a removal) would
        // otherwise come back as an extra blank line on every write.
        stripBlank(doc.getDocumentElement());
        Transformer t = TransformerFactory.newInstance().newTransformer();
        t.setOutputProperty(OutputKeys.ENCODING, "utf-8");
        t.setOutputProperty(OutputKeys.INDENT, "yes");
        t.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
        File tmp = new File(output.getPath() + ".rdtmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            t.transform(new DOMSource(doc), new StreamResult(out));
        }
        try {
            Files.move(tmp.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private ModList() {}
}
