package com.rimdroid.premium;

import android.content.Context;
import android.util.Log;

import com.rimdroid.game.GameInstance;
import com.rimdroid.game.GameInstanceManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * Saves and game settings that came back with the phone's backup wait in files/restored/ until
 * there is a game to put them in (see {@link SaveBackupAgent}). Once setup has made a game copy,
 * this moves them in: into the game copy of the same name when there is one, else the one Home
 * plays. Nothing already there is replaced: a save with the same name and different content
 * comes in as "name (old phone)", and the game's own settings files stay as setup wrote them.
 */
final class RestoredSaves {
    private RestoredSaves() {}

    private static final String TAG = "RimverseBackup";

    static boolean waiting(Context c) {
        return new File(c.getFilesDir(), SaveBackupAgent.RESTORED + "/instances").isDirectory();
    }

    /** Moves what waits into the game; returns how many saves came in (0 when there is no game yet). */
    static int adopt(Context c, GameInstance home) {
        File root = new File(c.getFilesDir(), SaveBackupAgent.RESTORED);
        File[] from = new File(root, "instances").listFiles(File::isDirectory);
        if (from == null || from.length == 0) {
            SaveBackupAgent.deleteTree(root);
            return 0;
        }
        List<GameInstance> all = GameInstanceManager.requireSingleton().getInstances();
        int saves = 0;
        boolean placed = false;
        for (File old : from) {
            GameInstance to = null;
            for (GameInstance gi : all) {
                if (gi.getName().equals(old.getName()) && gi.isInstalled()) { to = gi; break; }
            }
            if (to == null) to = home;
            if (to == null || !to.isInstalled()) continue;
            File src = new File(old, SaveBackupAgent.USER_DATA);
            File dst = to.getUserDataDir();
            try {
                saves += moveSaves(new File(src, "Saves"), new File(dst, "Saves"),
                        new File(src, "RimDroid/SaveInfo"), new File(dst, "RimDroid/SaveInfo"));
                copyMissing(new File(src, "Config"), new File(dst, "Config"));
                SaveBackupAgent.deleteTree(old);
                placed = true;
            } catch (IOException e) {
                Log.w(TAG, "restored saves not moved yet", e);
            }
        }
        File[] left = new File(root, "instances").listFiles();
        if (placed && (left == null || left.length == 0)) SaveBackupAgent.deleteTree(root);
        if (saves > 0) Log.i(TAG, saves + " restored saves moved into the game");
        return saves;
    }

    private static int moveSaves(File from, File to, File infoFrom, File infoTo) throws IOException {
        File[] fs = from.listFiles((d, n) -> n.endsWith(".rws"));
        if (fs == null) return 0;
        if (!to.isDirectory() && !to.mkdirs()) throw new IOException("no Saves folder: " + to);
        int n = 0;
        for (File f : fs) {
            String label = SaveBackupAgent.label(f);
            File target = new File(to, f.getName());
            if (target.exists()) {
                if (target.length() == f.length() && target.lastModified() == f.lastModified()) continue;
                label = free(to, label + " (old phone)");
                target = new File(to, label + ".rws");
            }
            copy(f, target);
            n++;
            for (String ext : new String[]{".jpg", ".properties"}) {
                File side = new File(infoFrom, SaveBackupAgent.label(f) + ext);
                File sideTo = new File(infoTo, label + ext);
                if (side.isFile() && !sideTo.exists()) {
                    if (!infoTo.isDirectory() && !infoTo.mkdirs()) continue;
                    copy(side, sideTo);
                }
            }
        }
        return n;
    }

    private static String free(File dir, String label) {
        String l = label;
        for (int i = 2; new File(dir, l + ".rws").exists(); i++) l = label + " " + i;
        return l;
    }

    private static void copyMissing(File from, File to) throws IOException {
        File[] fs = from.listFiles(File::isFile);
        if (fs == null) return;
        if (!to.isDirectory() && !to.mkdirs()) throw new IOException("no Config folder: " + to);
        for (File f : fs) {
            File t = new File(to, f.getName());
            if (!t.exists()) copy(f, t);
        }
    }

    private static void copy(File from, File to) throws IOException {
        File tmp = new File(to.getParentFile(), to.getName() + ".part");
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 16];
            for (int r; (r = in.read(buf)) > 0; ) out.write(buf, 0, r);
        }
        if (!tmp.renameTo(to)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new IOException("couldn't place " + to);
        }
        //noinspection ResultOfMethodCallIgnored
        to.setLastModified(from.lastModified());
    }
}
