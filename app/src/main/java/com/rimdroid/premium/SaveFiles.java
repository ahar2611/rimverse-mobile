package com.rimdroid.premium;

import com.rimdroid.R;
import com.rimdroid.game.GameInstance;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The game's saves for the Colonies page: what each one is (colony, in-game day), and the
 * launcher's own safety net of backups. A save is never removed outright: "Delete" moves it to
 * the backups, so a mistaken tap can be undone.
 */
final class SaveFiles {
    private SaveFiles() {}

    /** Backups kept per game copy; the oldest go first. */
    static final int KEEP_BACKUPS = 20;

    static final class Save {
        final File file;
        final String colony;      // the name the player gave it, or "Your colony"
        final int day;            // in-game day, 0 when unknown
        final long savedAt;
        String storyteller;       // "Cassandra", or null
        int colonists = -1;       // from the mod's note on the save, -1 when unknown
        /** The mod's picture of this save's map (RimDroid/SaveInfo/&lt;name&gt;.jpg), or null. */
        File picture;
        /** {@link #picture} decoded small for the card; set off the UI thread by {@link #list}. */
        android.graphics.Bitmap art;
        /** The mods the save was made with, in load order (lower-case packageIds), with names and Workshop ids. */
        List<String> modIds = new ArrayList<>(), modNames = new ArrayList<>(), modSteamIds = new ArrayList<>();
        Save(File file, String colony, int day) {
            this.file = file;
            this.colony = colony;
            this.day = day;
            this.savedAt = file.lastModified();
        }
        String fileLabel() {
            String n = file.getName();
            return n.endsWith(".rws") ? n.substring(0, n.length() - 4) : n;
        }
        /** The file carries the colony's own name (the game's default), so naming it twice says nothing. */
        boolean namedAfterColony() {
            return fileLabel().trim().equalsIgnoreCase(colony.trim());
        }
    }

    /** The save of that name (no .rws), or null. */
    static Save named(GameInstance gi, String name) {
        for (Save s : list(gi)) if (s.fileLabel().equals(name)) return s;
        return null;
    }

    static File savesDir(GameInstance gi) {
        return new File(gi.getUserDataDir(), "Saves");
    }

    static File backupsDir(GameInstance gi) {
        return new File(gi.getUserDataDir(), "RimDroid/Backups");
    }

    /** Every save, newest first. Reads each file's start once and remembers it. */
    static List<Save> list(GameInstance gi) {
        File[] fs = savesDir(gi).listFiles((d, n) -> n.endsWith(".rws"));
        List<Save> out = new ArrayList<>();
        if (fs == null) return out;
        pruneSaveInfo(gi, fs);
        Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (File f : fs) {
            Info i = info(f);
            Save s = new Save(f, i.colony != null ? i.colony : com.rimdroid.RimDroidApplication.APP.getString(R.string.pd_your_colony), i.day);
            s.storyteller = i.storyteller;
            s.modIds = i.modIds;
            s.modNames = i.modNames;
            s.modSteamIds = i.modSteamIds;
            s.colonists = colonists(gi, f);
            s.picture = picture(gi, f);
            s.art = s.picture == null ? null : cardArt(s.picture);
            out.add(s);
        }
        return out;
    }

    /**
     * The mod's picture and note of a save that is gone (deleted in the game's own save list):
     * they go too, so they don't pile up or turn up on a later save of the same name. Only ones
     * older than ten minutes, so a note written just before its save lands is never touched.
     */
    private static void pruneSaveInfo(GameInstance gi, File[] saves) {
        File[] info = new File(gi.getUserDataDir(), "RimDroid/SaveInfo").listFiles(
                (d, n) -> n.endsWith(".jpg") || n.endsWith(".properties"));
        if (info == null || info.length == 0) return;
        java.util.Set<String> names = new java.util.HashSet<>();
        for (File f : saves) names.add(label(f));
        long cutoff = System.currentTimeMillis() - 10 * 60_000L;
        for (File f : info) {
            String n = f.getName();
            String base = n.substring(0, n.lastIndexOf('.'));
            if (!names.contains(base) && f.lastModified() < cutoff) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    private static String label(File save) {
        String n = save.getName();
        return n.endsWith(".rws") ? n.substring(0, n.length() - 4) : n;
    }

    /** The Mobile UI mod's picture of a save (RimDroid/SaveInfo/&lt;name&gt;.jpg, written on each save); null without one. */
    static File picture(GameInstance gi, File save) {
        File f = new File(gi.getUserDataDir(), "RimDroid/SaveInfo/" + label(save) + ".jpg");
        return f.isFile() && f.length() > 0 ? f : null;
    }

    /** Card art decoded once per picture (path, time and size), so the page opens fast again. */
    private static final android.util.LruCache<String, android.graphics.Bitmap> ART = new android.util.LruCache<>(24);

    static void clearArt() { ART.evictAll(); }

    /** A save's picture, decoded at no more than ~480 px wide (a card is 232 dp at most). */
    static android.graphics.Bitmap cardArt(File f) {
        String key = f.getPath() + "|" + f.lastModified() + "|" + f.length();
        android.graphics.Bitmap hit = ART.get(key);
        if (hit != null) return hit;
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(f.getPath(), o);
            if (o.outWidth <= 0) return null;
            int sample = 1;
            while (o.outWidth / (sample * 2) >= 480) sample *= 2;
            o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = sample;
            android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getPath(), o);
            if (b != null) ART.put(key, b);
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    static final class Info {
        String colony;
        int day;
        String storyteller;
        List<String> modIds = new ArrayList<>(), modNames = new ArrayList<>(), modSteamIds = new ArrayList<>();
    }

    /**
     * Colonists in a save: the Mobile UI mod's note beside it (RimDroid/SaveInfo/&lt;name&gt;.properties,
     * "colonists"), or for the newest save the last session's. -1 when neither knows.
     */
    static int colonists(GameInstance gi, File save) {
        File user = gi.getUserDataDir();
        String label = save.getName().endsWith(".rws") ? save.getName().substring(0, save.getName().length() - 4) : save.getName();
        File note = new File(user, "RimDroid/SaveInfo/" + label + ".properties");
        int n = readInt(note, "colonists");
        if (n >= 0) return n;
        File session = new File(user, "RimDroid/last-session.properties");
        if (session.isFile() && session.lastModified() >= save.lastModified() - 120_000) {
            java.util.Properties p = load(session);
            if (p != null && label.equals(p.getProperty("save"))) return parseCount(p.getProperty("colonists"));
        }
        return -1;
    }

    private static int readInt(File f, String key) {
        if (!f.isFile()) return -1;
        java.util.Properties p = load(f);
        return p == null ? -1 : parseCount(p.getProperty(key));
    }

    /** "5", or "5 colonists": the number at the start. */
    private static int parseCount(String v) {
        if (v == null) return -1;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*(\\d+)").matcher(v);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private static java.util.Properties load(File f) {
        java.util.Properties p = new java.util.Properties();
        try (java.io.Reader r = new java.io.InputStreamReader(new FileInputStream(f), java.nio.charset.StandardCharsets.UTF_8)) {
            p.load(r);
            return p;
        } catch (Exception e) {
            return null;
        }
    }

    /** The &lt;li&gt; items of one list in the save's &lt;meta&gt;. */
    static List<String> metaList(String meta, String tag, boolean lower) {
        return SaveMods.metaList(meta, tag, lower);
    }

    private static final Map<String, Info> CACHE = new HashMap<>();

    /** Colony name (the player faction's name) and in-game day, from the start of the save. */
    static Info info(File save) {
        String key = save.getAbsolutePath() + "|" + save.lastModified() + "|" + save.length();
        synchronized (CACHE) {
            Info hit = CACHE.get(key);
            if (hit != null) return hit;
        }
        Info info = new Info();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                new FileInputStream(save), java.nio.charset.StandardCharsets.UTF_8), 1 << 16)) {
            boolean inFactions = false, playerFaction = false, inMeta = true, inTeller = false;
            StringBuilder meta = new StringBuilder();
            long read = 0;
            for (String line; (line = r.readLine()) != null && read < 64L * 1024 * 1024; ) {
                read += line.length() + 1;
                if (inMeta) {
                    // The header: game version and the mods the save was made with.
                    if (meta.length() < 512 * 1024) meta.append(line).append('\n');
                    if (line.contains("</meta>") || line.contains("<game>")) {
                        inMeta = false;
                        String m = meta.toString();
                        info.modIds = metaList(m, "modIds", true);
                        info.modNames = metaList(m, "modNames", false);
                        info.modSteamIds = metaList(m, "modSteamIds", false);
                    }
                }
                if (!inFactions) {
                    if (info.storyteller == null) {
                        if (line.contains("<storyteller>")) inTeller = true;
                        if (inTeller) {
                            int i = line.indexOf("<def>");
                            int j = i < 0 ? -1 : line.indexOf("</def>", i);
                            if (j > i) {
                                info.storyteller = storytellerName(line.substring(i + 5, j).trim());
                                inTeller = false;
                            }
                        }
                    }
                    if (info.day == 0) {
                        int i = line.indexOf("<ticksGame>");
                        if (i >= 0) {
                            int j = line.indexOf("</ticksGame>", i);
                            if (j > i) {
                                try {
                                    long ticks = Long.parseLong(line.substring(i + 11, j).trim());
                                    info.day = (int) (ticks / 60000L) + 1;
                                } catch (NumberFormatException ignored) { }
                            }
                        }
                    }
                    if (line.contains("<allFactions>")) inFactions = true;
                    continue;
                }
                if (line.contains("</allFactions>")) break;
                String t = line.trim();
                if (t.equals("<li>")) playerFaction = false;
                else if (t.startsWith("<def>Player")) playerFaction = true;
                else if (playerFaction && t.startsWith("<name>") && t.endsWith("</name>")) {
                    String n = HomeModel.unescape(t.substring(6, t.length() - 7)).trim();
                    info.colony = n.isEmpty() ? null : n;
                    break;
                }
            }
        } catch (Exception ignored) { /* a stand-in name is shown */ }
        synchronized (CACHE) { CACHE.put(key, info); }
        return info;
    }

    /** "Cassandra" from CassandraClassic, Cassandra or a mod's own storyteller def. */
    static String storytellerName(String def) {
        if (def.isEmpty()) return null;
        String n = def.replaceAll("(Classic|Basic)$", "");
        return n.isEmpty() ? def : n.replaceAll("([a-z])([A-Z])", "$1 $2");
    }

    /** A copy into the backups; returns the copy, or null when it failed. */
    static File backUp(GameInstance gi, File save) {
        File dir = backupsDir(gi);
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        String stamp = new SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(new Date(save.lastModified()));
        String base = save.getName().endsWith(".rws") ? save.getName().substring(0, save.getName().length() - 4) : save.getName();
        File dest = new File(dir, base + " · " + stamp + ".rws");
        for (int n = 2; dest.exists(); n++) dest = new File(dir, base + " · " + stamp + " (" + n + ").rws");
        try {
            copy(save, dest);
            dest.setLastModified(save.lastModified());
            if (dest.length() != save.length()) throw new java.io.IOException("short copy");
            prune(dir, dest);
            return dest.isFile() ? dest : null;
        } catch (Exception e) {
            dest.delete();
            return null;
        }
    }

    /** Where a sync's kept copy came from: shown in Backups, and such copies are never pruned. */
    static final String FROM_PHONE = "phone", FROM_CLOUD = "Steam Cloud", FROM_GOG = "GOG";
    /** A copy made before the mods changed ({@link SaveBeforeMods}, which keeps its own few). */
    static final String FROM_MODS = "mods";

    /**
     * Cloud sync: the version that lost (this phone's or the cloud's) goes into the backups
     * under "name · from · date", where the automatic clean-up never removes it. Null on failure.
     */
    static File keepCopy(GameInstance gi, File save, String baseName, String from) {
        File dir = backupsDir(gi);
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        String stamp = new SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(new Date(save.lastModified()));
        String base = baseName.endsWith(".rws") ? baseName.substring(0, baseName.length() - 4) : baseName;
        File dest = new File(dir, base + " · " + from + " · " + stamp + ".rws");
        for (int n = 2; dest.exists(); n++) dest = new File(dir, base + " · " + from + " · " + stamp + " (" + n + ").rws");
        try {
            copy(save, dest);
            dest.setLastModified(save.lastModified());
            if (dest.length() != save.length()) throw new java.io.IOException("short copy");
            return dest;
        } catch (Exception e) {
            dest.delete();
            return null;
        }
    }

    /**
     * Whether the backups already hold this exact version of a save (same name, same content), so
     * a sync doesn't keep the same 20 MB twice. {@code sha} is the save's SHA-1, or null to skip.
     */
    static boolean hasCopy(GameInstance gi, File save, String sha) {
        if (sha == null) return false;
        String n = save.getName();
        String base = n.endsWith(".rws") ? n.substring(0, n.length() - 4) : n;
        File[] fs = backupsDir(gi).listFiles((d, f) -> f.startsWith(base + " · ") && f.endsWith(".rws"));
        if (fs == null) return false;
        long len = save.length();
        for (File f : fs)   // one made before the mods changed goes again by itself, so it doesn't count
            if (f.length() == len && !FROM_MODS.equals(keptFrom(f)) && sha.equalsIgnoreCase(com.rimdroid.SteamCloudSpike.sha1Hex(f))) return true;
        return false;
    }

    /** "phone", "Steam Cloud" or "GOG" for a copy that {@link #keepCopy} made, "mods" for one of {@link SaveBeforeMods}, else null. */
    static String keptFrom(File backup) {
        String n = backup.getName();
        if (n.contains(" · " + FROM_PHONE + " · ")) return FROM_PHONE;
        if (n.contains(" · " + FROM_CLOUD + " · ")) return FROM_CLOUD;
        if (n.contains(" · " + FROM_GOG + " · ")) return FROM_GOG;
        if (n.contains(" · " + FROM_MODS + " · ")) return FROM_MODS;
        return null;
    }

    /** "Delete": the save goes to the backups, where it can be restored. */
    static boolean remove(GameInstance gi, File save) {
        File copy = backUp(gi, save);
        // The original goes only once its full copy is safely in Backups.
        boolean gone = copy != null && copy.isFile() && copy.length() == save.length() && save.delete();
        if (gone) {
            // Its picture and note go with it, so a new save of the same name never shows the old map.
            File pic = new File(gi.getUserDataDir(), "RimDroid/SaveInfo/" + label(save) + ".jpg");
            if (pic.isFile()) pic.delete();
            File note = new File(gi.getUserDataDir(), "RimDroid/SaveInfo/" + label(save) + ".properties");
            if (note.isFile()) note.delete();
        }
        return gone;
    }

    static List<File> backups(GameInstance gi) {
        File[] fs = backupsDir(gi).listFiles((d, n) -> n.endsWith(".rws"));
        List<File> out = new ArrayList<>();
        if (fs == null) return out;
        Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        out.addAll(Arrays.asList(fs));
        return out;
    }

    /** Puts a backup back among the saves under its own name (or a free one next to it). */
    static File restore(GameInstance gi, File backup) {
        String n = backup.getName();
        int dot = n.indexOf(" · ");
        String base = dot > 0 ? n.substring(0, dot) : n.substring(0, n.length() - 4);
        File dir = savesDir(gi);
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        File dest = freeName(dir, base);
        try {
            copy(backup, dest);
            dest.setLastModified(System.currentTimeMillis());
            return dest;
        } catch (Exception e) {
            dest.delete();
            return null;
        }
    }

    /** Copies a save the player picked into the game's Saves folder. */
    static File importFrom(GameInstance gi, InputStream in, String name) throws Exception {
        File dir = savesDir(gi);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("no Saves folder");
        String base = name == null ? "Imported" : name.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (base.endsWith(".rws")) base = base.substring(0, base.length() - 4);
        File dest = freeName(dir, base.isEmpty() ? "Imported" : base);
        try (OutputStream out = new FileOutputStream(dest)) {
            pipe(in, out);
        } catch (Exception e) {
            dest.delete();
            throw e;
        }
        return dest;
    }

    static File freeName(File dir, String base) {
        File f = new File(dir, base + ".rws");
        for (int n = 2; f.exists(); n++) f = new File(dir, base + " " + n + ".rws");
        return f;
    }

    /**
     * Keeps the newest {@link #KEEP_BACKUPS} backups by when they were made (not by the save's own
     * date, which a backup carries for display: an old save backed up today is a new backup), and
     * never the one just made.
     */
    private static void prune(File dir, File justMade) {
        // Copies kept by cloud sync are never cleaned up: they may be the only one of a version.
        File[] fs = dir.listFiles((d, n) -> n.endsWith(".rws") && keptFrom(new File(d, n)) == null);
        if (fs == null || fs.length <= KEEP_BACKUPS) return;
        java.util.Map<File, Long> made = new java.util.HashMap<>();
        for (File f : fs) made.put(f, madeAt(f));
        Arrays.sort(fs, (a, b) -> Long.compare(made.get(b), made.get(a)));
        int kept = 0;
        for (File f : fs) {
            if (f.equals(justMade) || kept++ < KEEP_BACKUPS) continue;
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** When a backup file was made: its inode change time (setting the display date updates it too). */
    private static long madeAt(File f) {
        try {
            android.system.StructStat st = android.system.Os.stat(f.getPath());
            return Math.max(st.st_ctime * 1000L, f.lastModified());
        } catch (Exception e) {
            return f.lastModified();
        }
    }

    static void copy(File src, File dest) throws Exception {
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dest)) {
            pipe(in, out);
        }
    }

    static void pipe(InputStream in, OutputStream out) throws java.io.IOException {
        byte[] buf = new byte[1 << 16];
        for (int n; (n = in.read(buf)) != -1; ) out.write(buf, 0, n);
    }
}
