package com.rimdroid.premium;

import android.app.ActivityManager;
import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

/**
 * Saves sync alongside the game's start. While the launcher is still getting saves from Steam
 * Cloud, a small file stands here; the Mobile UI mod (RIMVERSE_SAVES_GATE) waits for it to go
 * before it reads the saves folder, and the start cover stays up meanwhile.
 */
public final class SavesGate {
    /** A gate older than this is left over from a launcher that was stopped: ignored. */
    private static final long STALE_MS = 5 * 60_000;

    /** The start that opened it last: a pull that ends late must not take the next start's gate away. */
    private static int last;

    private SavesGate() {}

    public static File file(Context c) {
        return new File(c.getFilesDir(), "shared/saves-gate");
    }

    /**
     * Stands there when the player sorted out the mods of the save that opens ("Fix and play") and that still holds
     * for the version the cloud brought. The Mobile UI mod looks once the gate is gone; no file, and the game asks.
     */
    public static File modsFile(Context c) {
        return new File(c.getFilesDir(), "shared/load-mods-ok");
    }

    /** Before {@link #close}. A start that isn't the last one any more says nothing. */
    static synchronized void modsSettled(Context c, int opened) {
        if (opened != last) return;
        try (FileOutputStream out = new FileOutputStream(modsFile(c))) {
            out.write('1');
        } catch (Throwable e) { android.util.Log.w("RimDroid", "the mods are sorted out, not written: " + e.getClass().getSimpleName()); }
    }

    /** The answer goes to {@link #close}. */
    static synchronized int open(Context c) {
        File f = file(c);
        modsFile(c).delete();
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory()) dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(Long.toString(System.currentTimeMillis()).getBytes());
        } catch (Throwable e) { android.util.Log.w("RimDroid", "opening the way to the saves: " + e.getClass().getSimpleName()); }
        return ++last;
    }

    static synchronized void close(Context c, int opened) {
        if (opened == last) file(c).delete();
    }

    /** Saves are still coming down, and the launcher that brings them is still running. */
    public static boolean pending(Context c) {
        File f = file(c);
        if (!f.isFile()) return false;
        if (System.currentTimeMillis() - f.lastModified() > STALE_MS) return false;
        if (launcherRunning(c)) return true;
        // Android closed it for its memory while the game loads (seen on a 4 GB phone): nobody else takes
        // the file away any more, and the mod would stand still for 90 seconds waiting for it.
        f.delete();
        return false;
    }

    private static boolean launcherRunning(Context c) {
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningAppProcessInfo> ps = am != null ? am.getRunningAppProcesses() : null;
            if (ps == null) return true;   // can't tell: trust the file (it goes stale on its own)
            for (ActivityManager.RunningAppProcessInfo p : ps)
                if (c.getPackageName().equals(p.processName)) return true;
            return false;
        } catch (Throwable t) {
            return true;
        }
    }
}
