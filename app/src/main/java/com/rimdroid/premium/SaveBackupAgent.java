package com.rimdroid.premium;

import android.app.backup.BackupAgent;
import android.app.backup.BackupDataInput;
import android.app.backup.BackupDataOutput;
import android.app.backup.FullBackupDataOutput;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The phone's own backup (Android Auto Backup to the Google account, and a new phone's
 * device-to-device transfer) takes only what a player would miss: each game copy's saves and game
 * settings, and the launcher's own settings. Never the game, expansions, mods, logs or caches, and
 * never anything to do with a Steam sign-in (that is Keystore-locked to this phone anyway).
 *
 * <p>Android skips an app's whole cloud backup above 25 MB, which every install passes by far
 * with the game in it: that is why nothing was backed up before. Saves can pass it too, so the
 * cloud backup keeps the newest that fit under {@link #CLOUD_BUDGET}: the newest save of each
 * colony first, then the newer of the rest. A transfer to a new phone has no cap and takes all.
 *
 * <p>Runs in Android's restricted backup mode: the app's own Application never starts, so this
 * uses no launcher singletons, only plain files and preferences.
 *
 * <p>Restore puts nothing into a game copy directly: a new phone has no game yet. The files land
 * in {@code files/restored/} and {@link RestoredSaves} moves them into the first game copy once
 * setup has made one, never over a save that is already there.
 */
public class SaveBackupAgent extends BackupAgent {
    private static final String TAG = "RimverseBackup";

    /** Under Android's 25 MB, with room for the settings and the archive's own overhead. */
    static final long CLOUD_BUDGET = 20L * 1024 * 1024;

    static final String USER_DATA = "unity3d/Ludeon Studios/RimWorld by Ludeon Studios";
    static final String RESTORED = "restored";
    private static final String STAGE = "backup-stage";
    private static final String SETTINGS_FILE = "settings.json";

    /** Whole preference files that are only the player's choices. */
    private static final String[] PREF_FILES = {"rimdroid_gamepad", "controls_editor"};

    /** Settings outside the switches (pd_* booleans) that are the player's own picks. */
    private static final Set<String> PREF_KEYS = new HashSet<>(Arrays.asList(
            "pd_home_bg", "pd_data_always", "pd_fps_override", "text_zoom",
            "pd_pet_met", "pd_pet_happy", "pd_pet_at", "pd_pet_fed_day", "pd_pet_fed"));

    /** pd_* booleans that are this phone's state, not a choice. */
    private static final Set<String> PREF_SKIP = new HashSet<>(Arrays.asList(
            "pd_cloud_push_pending", "pd_upd_pre", "pd_upd_allow_asked"));

    @Override
    public void onBackup(ParcelFileDescriptor oldState, BackupDataOutput data, ParcelFileDescriptor newState) {
        // Key/value backup is not used: fullBackupOnly in the manifest.
    }

    @Override
    public void onRestore(BackupDataInput data, int appVersionCode, ParcelFileDescriptor newState) {
    }

    @Override
    public void onFullBackup(FullBackupDataOutput data) throws IOException {
        boolean transfer = (data.getTransportFlags() & FLAG_DEVICE_TO_DEVICE_TRANSFER) != 0;
        long quota = data.getQuota();
        long budget = transfer ? Long.MAX_VALUE
                : Math.max(0, Math.min(CLOUD_BUDGET, (quota > 0 ? quota : CLOUD_BUDGET) - 2L * 1024 * 1024));
        long used = 0;

        // The launcher's settings: switches and picks only, written out as one small file.
        File stage = new File(getFilesDir(), STAGE);
        File settings = new File(stage, SETTINGS_FILE);
        if (writeSettings(settings)) {
            fullBackupFile(settings, data);
            used += settings.length();
        }
        File sp = new File(getDataDir(), "shared_prefs");
        for (String name : PREF_FILES) {
            File f = new File(sp, name + ".xml");
            if (!f.isFile()) continue;
            fullBackupFile(f, data);
            used += f.length();
        }

        int saves = 0, leftOut = 0;
        long savesBytes = 0;
        boolean on = prefs(this).getBoolean(BackupSwitch.KEY_ON, true);
        File[] instances = new File(getFilesDir(), "instances").listFiles(File::isDirectory);
        if (on && instances != null) {
            Arrays.sort(instances, (a, b) -> a.getName().compareTo(b.getName()));
            // Game settings first: small, and a colony is no fun with the wrong controls.
            for (File inst : instances) {
                File[] cfg = new File(inst, USER_DATA + "/Config").listFiles(File::isFile);
                if (cfg == null) continue;
                for (File f : cfg) {
                    if (used + f.length() > budget) continue;
                    fullBackupFile(f, data);
                    used += f.length();
                }
            }
            // Then the saves, in the order a player would want them back.
            for (File save : saveOrder(instances)) {
                File user = save.getParentFile().getParentFile();
                List<File> with = new ArrayList<>();
                with.add(save);
                String label = label(save);
                for (String ext : new String[]{".jpg", ".properties"}) {
                    File side = new File(user, "RimDroid/SaveInfo/" + label + ext);
                    if (side.isFile()) with.add(side);
                }
                long size = 0;
                for (File f : with) size += f.length();
                if (used + size > budget) {
                    leftOut++;
                    Log.i(TAG, "left out (over the backup size): " + save.getName() + " " + save.length());
                    continue;
                }
                for (File f : with) fullBackupFile(f, data);
                used += size;
                savesBytes += save.length();
                saves++;
            }
        }
        Log.i(TAG, (transfer ? "transfer" : "cloud") + " backup: " + saves + " saves, " + leftOut
                + " left out, " + used + " bytes of " + (transfer ? "no cap" : String.valueOf(budget)));
        if (!transfer) BackupSwitch.noteBackup(this, used, saves, leftOut);
        deleteTree(stage);
    }

    /** Every save of every game copy: the newest of each colony first, then the rest, newest first. */
    private static List<File> saveOrder(File[] instances) {
        List<File> all = new ArrayList<>();
        for (File inst : instances) {
            File[] fs = new File(inst, USER_DATA + "/Saves").listFiles((d, n) -> n.endsWith(".rws"));
            if (fs != null) all.addAll(Arrays.asList(fs));
        }
        all.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        List<File> first = new ArrayList<>(), rest = new ArrayList<>();
        Set<String> colonies = new HashSet<>();
        for (File f : all) {
            String colony = SaveFiles.info(f).colony;
            String key = f.getParentFile().getAbsolutePath() + "|"
                    + (colony != null ? colony.toLowerCase() : label(f).replaceAll("^Autosave-\\d+$", "Autosave"));
            if (colonies.add(key)) first.add(f);
            else rest.add(f);
        }
        first.addAll(rest);
        return first;
    }

    private boolean writeSettings(File out) {
        try {
            SharedPreferences p = prefs(this);
            JSONObject o = new JSONObject();
            for (Map.Entry<String, ?> e : p.getAll().entrySet()) {
                String k = e.getKey();
                Object v = e.getValue();
                boolean pick = PREF_KEYS.contains(k)
                        || (k.startsWith("pd_") && v instanceof Boolean && !PREF_SKIP.contains(k));
                if (!pick || v == null) continue;
                JSONObject typed = new JSONObject();
                typed.put("t", v instanceof Boolean ? "b" : v instanceof Integer ? "i" : v instanceof Long ? "l"
                        : v instanceof Float ? "f" : "s");
                typed.put("v", v instanceof Float ? ((Float) v).doubleValue() : v);
                o.put(k, typed);
            }
            File dir = out.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return false;
            try (FileOutputStream w = new FileOutputStream(out)) {
                w.write(o.toString().getBytes(StandardCharsets.UTF_8));
            }
            return true;
        } catch (Exception e) {
            Log.w(TAG, "settings not written", e);
            return false;
        }
    }

    /**
     * A game copy's files wait in files/restored/ (the game isn't on the new phone yet); the
     * launcher's settings go back right away, and only where this install has none of its own.
     */
    @Override
    public void onRestoreFile(ParcelFileDescriptor data, long size, File destination, int type, long mode,
                              long mtime) throws IOException {
        File files = getFilesDir();
        String path = destination.getCanonicalPath();
        String instances = new File(files, "instances").getCanonicalPath() + File.separator;
        if (path.startsWith(instances)) {
            destination = new File(new File(files, RESTORED), "instances/" + path.substring(instances.length()));
        }
        // Written here rather than by BackupAgent's own onRestoreFile: that one checks each file
        // against the XML rules, whose folder includes only match folders that already exist,
        // and on a new phone none of these do (seen on the emulator: every save was skipped).
        if (type == TYPE_DIRECTORY) {
            //noinspection ResultOfMethodCallIgnored
            destination.mkdirs();
            return;
        }
        File parent = destination.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("no folder for " + destination);
        // The stream belongs to the backup system: read exactly this file's bytes, never close it.
        java.io.FileInputStream in = new java.io.FileInputStream(data.getFileDescriptor());
        try (FileOutputStream out = new FileOutputStream(destination)) {
            byte[] buf = new byte[1 << 16];
            long left = size;
            while (left > 0) {
                int r = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (r <= 0) throw new IOException("backup stream ended early for " + destination);
                out.write(buf, 0, r);
                left -= r;
            }
        }
        if (mtime > 0) {
            //noinspection ResultOfMethodCallIgnored
            destination.setLastModified(mtime * 1000);
        }
    }

    @Override
    public void onRestoreFinished() {
        File settings = new File(new File(getFilesDir(), STAGE), SETTINGS_FILE);
        try {
            if (settings.isFile()) {
                JSONObject o = new JSONObject(new String(java.nio.file.Files.readAllBytes(settings.toPath()),
                        StandardCharsets.UTF_8));
                SharedPreferences p = prefs(this);
                SharedPreferences.Editor ed = p.edit();
                for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                    String k = it.next();
                    if (p.contains(k)) continue;
                    JSONObject typed = o.getJSONObject(k);
                    switch (typed.getString("t")) {
                        case "b": ed.putBoolean(k, typed.getBoolean("v")); break;
                        case "i": ed.putInt(k, typed.getInt("v")); break;
                        case "l": ed.putLong(k, typed.getLong("v")); break;
                        case "f": ed.putFloat(k, (float) typed.getDouble("v")); break;
                        default: ed.putString(k, typed.getString("v"));
                    }
                }
                ed.commit();
            }
        } catch (Exception e) {
            Log.w(TAG, "settings not restored", e);
        }
        deleteTree(settings.getParentFile());
        Log.i(TAG, "restore finished; saves wait in files/" + RESTORED);
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(com.rimdroid.C.shprefs.NAME, Context.MODE_PRIVATE);
    }

    static String label(File save) {
        String n = save.getName();
        return n.endsWith(".rws") ? n.substring(0, n.length() - 4) : n;
    }

    static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
