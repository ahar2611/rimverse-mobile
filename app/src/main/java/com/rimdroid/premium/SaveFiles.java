package com.rimdroid.premium;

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
        Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (File f : fs) {
            Info i = info(f);
            out.add(new Save(f, i.colony != null ? i.colony : "Your colony", i.day));
        }
        return out;
    }

    static final class Info {
        String colony;
        int day;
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
            boolean inFactions = false, playerFaction = false;
            long read = 0;
            for (String line; (line = r.readLine()) != null && read < 64L * 1024 * 1024; ) {
                read += line.length() + 1;
                if (!inFactions) {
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
            prune(dir);
            return dest;
        } catch (Exception e) {
            dest.delete();
            return null;
        }
    }

    /** "Delete": the save goes to the backups, where it can be restored. */
    static boolean remove(GameInstance gi, File save) {
        File copy = backUp(gi, save);
        return copy != null && save.delete();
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

    private static void prune(File dir) {
        File[] fs = dir.listFiles((d, n) -> n.endsWith(".rws"));
        if (fs == null || fs.length <= KEEP_BACKUPS) return;
        Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (int i = KEEP_BACKUPS; i < fs.length; i++) fs[i].delete();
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
