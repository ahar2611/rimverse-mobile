package com.rimdroid.premium;

import android.util.Log;

import com.rimdroid.CloudSyncState;

import java.io.File;
import java.util.Collection;

/**
 * What happens when a cloud's saves meet this phone's, for Steam Cloud and GOG alike. Nothing is ever lost: where
 * both hold different versions of a save, the newer one keeps the name and the other is kept in Backups, unless it is
 * the one both sides last agreed on (then the other side simply played on). No Android in here but the log.
 */
final class CloudMerge {
    private static final String TAG = "RimDroid/CloudSync";

    /** Where versions that lose go ({@link SaveFiles}). Each says whether the version is safe now. */
    interface Keeper {
        /** An ordinary backup: the newest few are kept. */
        boolean backUp(File save);
        boolean hasCopy(File save, String sha);
        /** A copy that no clean-up removes. */
        boolean keep(File save, boolean fromPhone);
        /** Moves a save to the backups. */
        boolean remove(File save);
    }

    private CloudMerge() {}

    /**
     * @param temp the cloud's versions that differ from the ones here, each with the time it was saved; emptied
     * @param gone names both sides had, which the cloud no longer has
     * @param same names whose version here is the cloud's
     * @return false when the saves folder couldn't be made: nothing was done
     */
    static boolean merge(File saves, File temp, Collection<String> gone, Collection<String> same,
                         CloudSyncState state, Keeper keeper, CloudSync.Result r) {
        // Deleted from the cloud elsewhere (the PC, or Delete everywhere on another phone): a
        // copy here that is still the version both sides last agreed on follows the delete into
        // Backups, or the next push would bring it back. One played on here since stays, and
        // goes up as a save of its own.
        for (String name : gone) {
            File here = new File(saves, name);
            if (!here.isFile()) { state.forget(name); continue; }
            String mine = sha1(here);
            if (mine != null && state.matches(name, mine)) {
                if (keeper.remove(here)) {
                    state.forget(name);
                    r.removed++;
                    Log.i(TAG, "pull: " + name + " was deleted from the cloud; moved to Backups");
                } else {
                    r.unsafe = true;   // still here and still unsynced: nothing may go up
                }
            } else {
                state.forget(name);
                Log.i(TAG, "pull: " + name + " deleted from the cloud but changed here; kept");
            }
        }
        // Saves that already match the cloud: both sides agree on them now.
        for (String name : same) {
            File here = new File(saves, name);
            if (here.isFile()) remember(state, here);
        }
        File[] got = temp.listFiles();
        if (got == null || got.length == 0) return true;
        if (!saves.isDirectory() && !saves.mkdirs()) return false;
        // Only files whose content differs from the one here were downloaded. A version is
        // kept in Backups only when it exists nowhere else: if one side still holds what both
        // agreed on at the last sync, only the other side has moved on (ordinary play).
        for (File f : got) {
            File dest = new File(saves, f.getName());
            if (!dest.exists()) {
                if (move(f, dest)) { r.moved++; remember(state, dest); }
                else r.unsafe = true;
            } else if (f.lastModified() > dest.lastModified() + 2000L) {
                // The cloud's is newer: this phone's version is kept first, then replaced.
                String mine = sha1(dest);
                boolean safe;
                if (mine != null && state.matches(dest.getName(), mine)) {
                    // Played on only elsewhere since: this version came from (or went to) the
                    // cloud. An ordinary backup is enough (the newest 5 are kept).
                    safe = keeper.backUp(dest);
                } else if (keeper.hasCopy(dest, mine)) {
                    safe = true;
                } else {
                    safe = keeper.keep(dest, true);
                    if (safe) r.kept++;
                }
                if (safe && move(f, dest)) {
                    r.moved++;
                    remember(state, dest);
                } else {
                    r.unsafe = true;
                }
            } else {
                // This phone's is newer and will be sent up, replacing the cloud's: keep the
                // cloud's version here first, unless it is the one this phone last synced
                // (then this phone simply played on) or a copy of it is already kept.
                // If keeping fails, nothing may be sent.
                String theirs = sha1(f);
                if (theirs != null && state.matches(f.getName(), theirs)) {
                    Log.i(TAG, "pull: " + f.getName() + " moved on only here; no copy needed");
                } else if (keeper.hasCopy(f, theirs)) {
                    Log.i(TAG, "pull: " + f.getName() + " cloud version already kept");
                } else if (keeper.keep(f, false)) {
                    r.kept++;
                } else {
                    r.unsafe = true;
                }
            }
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
        return true;
    }

    private static void remember(CloudSyncState state, File f) {
        String sha = sha1(f);
        if (sha != null) state.remember(f.getName(), sha);
    }

    /** A file's SHA-1 as hex, what the sync record is built on; null when it can't be read. */
    static String sha1(File f) {
        if (f == null || !f.isFile()) return null;
        try (java.io.InputStream in = new java.io.FileInputStream(f)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) != -1; ) md.update(buf, 0, n);
            StringBuilder s = new StringBuilder();
            for (byte b : md.digest()) s.append(String.format(java.util.Locale.ROOT, "%02x", b));
            return s.toString();
        } catch (Exception e) {
            Log.w(TAG, "can't read " + f.getName() + ": " + e);
            return null;
        }
    }

    private static boolean move(File from, File to) {
        long when = from.lastModified();
        File tmp = new File(to.getPath() + ".rdtmp");
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
        boolean ok = from.renameTo(tmp);
        if (!ok) {
            try {
                java.nio.file.Files.copy(from.toPath(), tmp.toPath());
                ok = true;
            } catch (Exception e) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();   // cut off, on a full disk
                return false;
            }
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.setLastModified(when);
        // rename() replaces the old file in one step: there is never a moment without either.
        return tmp.renameTo(to);
    }
}
