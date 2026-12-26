package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.rimdroid.LauncherPreferences;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModUpdates;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * A copy of the newest save before the game first opens with other mods than last time (one was
 * switched on or off, updated, added or removed). Saving with a changed list can lose what a mod had
 * stored, and until then the save is still as it was: this copy keeps it so, in Colonies → Backups.
 *
 * It is made at Play and not at the switch itself: switching a mod off and on again changes nothing,
 * and every way a mod can change (Mods page, updates, shared lists, a file manager) ends here.
 */
final class SaveBeforeMods {
    private static final String TAG = "RimDroid/SaveBeforeMods";

    /** Copies of this kind kept per game copy; they never push out the player's own backups. */
    static final int KEEP = 5;
    /** Free space that must be left after the copy. */
    private static final long SPARE = 300L * 1024 * 1024;
    private static final String KEY = "pd_mods_played_";   // + game copy: what it last opened with

    private SaveBeforeMods() {}

    /** Play, off the UI thread, once the list for this start is final. */
    static void starting(Context app, GameInstance gi) {
        try {
            File dir = new File(gi.getGamePath());
            Map<String, String> now = versions(dir);
            String mark = mark(now);
            SharedPreferences p = LauncherPreferences.requireSingleton().getSharedPrefs();
            String key = KEY + gi.getName(), last = p.getString(key, null);
            File save = newest(SaveFiles.savesDir(gi));
            if (save != null && !mark.equals(last)) {
                Collection<String> before = last == null ? SaveFiles.info(save).modIds : null;
                if (changed(last, mark, before, now.keySet())) {
                    File backups = SaveFiles.backupsDir(gi);
                    if (!have(backups, save)) {
                        if (gi.getUserDataDir().getUsableSpace() < save.length() + SPARE) {
                            Log.w(TAG, "no room for a copy of " + save.length() + " bytes");
                            return;   // asked again at the next start
                        }
                        long t = android.os.SystemClock.uptimeMillis();
                        copy(save, backups);
                        prune(backups);
                        Log.i(TAG, "other mods than last time: newest save copied, " + save.length() + " bytes in "
                                + (android.os.SystemClock.uptimeMillis() - t) + " ms");
                    }
                }
            }
            p.edit().putString(key, mark).apply();
        } catch (Throwable t) {
            Log.w(TAG, "no copy before the mods changed: " + t);
        }
    }

    /**
     * The mods this start loads, each with its version. Left out: the game's own, and what the app
     * brings and updates by itself (Harmony, Mobile UI), which no save depends on.
     */
    private static Map<String, String> versions(File dir) {
        Map<String, String> out = new TreeMap<>();
        Map<String, ModList.Mod> byId = ModList.byId(ModList.installed(dir));
        for (String id : ModList.loadedOrder(ModList.activeOrder(dir), byId)) {
            ModList.Mod m = byId.get(id);
            if (m == null || m.official || SaveMods.keptOn(id)) continue;
            out.put(id, version(m.folder));
        }
        return out;
    }

    /** Steam's number for the copy, or for one that came another way its About.xml's size and date. */
    static String version(File folder) {
        long v = ModUpdates.installedVersion(folder);
        if (v != 0) return Long.toUnsignedString(v);
        File about = new File(folder, "About/About.xml");
        return about.length() + "@" + about.lastModified() / 1000;
    }

    /** One short line for a list of mods and versions, whatever their order. */
    static String mark(Map<String, String> versions) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : new TreeMap<>(versions).entrySet())
            b.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 16; i++) hex.append(String.format(Locale.ROOT, "%02x", h[i]));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            return b.toString();
        }
    }

    /**
     * Whether this start's mods aren't the last one's. Not known for the first start after this came
     * in: then the list inside the save decides, which names the mods but not their versions.
     */
    static boolean changed(String last, String now, Collection<String> inSave, Set<String> on) {
        if (last != null) return !last.equals(now);
        if (inSave == null || inSave.isEmpty()) return false;   // unreadable: nothing to go by
        Set<String> saved = new HashSet<>();
        for (String id : inSave)
            if (!id.startsWith("ludeon.rimworld") && !SaveMods.keptOn(id)) saved.add(id);
        return !saved.equals(on);
    }

    static File newest(File saves) {
        File[] fs = saves.listFiles((d, n) -> n.endsWith(".rws"));
        File best = null;
        if (fs != null) for (File f : fs)
            if ((best == null || f.lastModified() > best.lastModified()) && WholeSave.is(f)) best = f;
        return best;
    }

    private static String base(File save) {
        String n = save.getName();
        return n.endsWith(".rws") ? n.substring(0, n.length() - 4) : n;
    }

    /** This very version of the save is among the backups already, whoever made that copy. */
    static boolean have(File backups, File save) {
        String start = base(save) + " · ";
        File[] fs = backups.listFiles((d, n) -> n.startsWith(start) && n.endsWith(".rws"));
        if (fs == null) return false;
        for (File f : fs)
            if (f.length() == save.length() && Math.abs(f.lastModified() - save.lastModified()) < 2000) return true;
        return false;
    }

    /** Written under another name first: a copy cut short never looks like a good one. */
    static File copy(File save, File backups) throws IOException {
        if (!backups.isDirectory() && !backups.mkdirs()) throw new IOException("cannot create " + backups);
        String name = base(save) + " · " + SaveFiles.FROM_MODS + " · "
                + new SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(new Date(save.lastModified()));
        File dest = new File(backups, name + ".rws");
        for (int n = 2; dest.exists(); n++) dest = new File(backups, name + " (" + n + ").rws");
        File part = new File(backups, "copy.part");
        long date = save.lastModified();
        try {
            try (InputStream in = new FileInputStream(save); OutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[1 << 17];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
            if (part.length() != save.length()) throw new IOException("short copy");
            if (!part.setLastModified(date) || !part.renameTo(dest)) throw new IOException("cannot finish " + dest.getName());
            return dest;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
        }
    }

    /** Keeps the newest {@link #KEEP} copies of this kind; every other backup stays as it is. */
    static void prune(File backups) {
        File[] fs = backups.listFiles((d, n) -> n.endsWith(".rws") && n.contains(" · " + SaveFiles.FROM_MODS + " · "));
        if (fs == null || fs.length <= KEEP) return;
        Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (int i = KEEP; i < fs.length; i++) //noinspection ResultOfMethodCallIgnored
            fs[i].delete();
    }
}
