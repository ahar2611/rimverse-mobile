package com.rimdroid.premium;

import android.app.Activity;
import android.widget.Toast;

import com.rimdroid.DownloadKeepAliveService;
import com.rimdroid.Haptics;
import com.rimdroid.InstallerService;
import com.rimdroid.R;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Android closes the app for its new version without a word, also in the middle of a RimWorld update or of a save on
 * its way. So the update asks here first, and while it goes in, no game starts and nothing of that begins by itself.
 */
public final class AtWork {
    enum Hold {
        NONE(0),
        /** Can take many minutes: the player is told, and taps again later. */
        DOWNLOAD(R.string.pd_s_dl_busy),
        /** The rest is over soon: the update waits for it, with these words. */
        RIMWORLD(R.string.pd_gu_pill_installing), SAVES(R.string.pd_sync_running), FILES(R.string.installing);

        final int text;
        Hold(int text) { this.text = text; }
    }

    private static final AtomicInteger SAVES = new AtomicInteger(), FILES = new AtomicInteger();

    private AtWork() {}

    /** Runs a save sync on a thread of its own. */
    static void saves(String thread, Runnable job) { run(SAVES, thread, job); }

    /** Runs something that puts files in their place: a zip's mods, a language, a save. */
    static void files(String thread, Runnable job) { run(FILES, thread, job); }

    private static void run(AtomicInteger count, String thread, Runnable job) {
        count.incrementAndGet();   // from here on, not only once the thread gets its turn
        new Thread(() -> {
            try { job.run(); } finally { count.decrementAndGet(); }
        }, thread).start();
    }

    /** The new version goes in and closes the app any moment: nothing starts now that it would cut off. Says so. */
    static boolean closing(Activity a) {
        if (!AppUpdate.installing()) return false;
        String say = a.getString(R.string.installing);
        if (a instanceof PremiumActivity) ((PremiumActivity) a).say(say, Haptics.WARNING);
        else Toast.makeText(a, say, Toast.LENGTH_SHORT).show();
        return true;
    }

    /** What the app's own update has to wait for right now. */
    static Hold now() {
        GameUpdate.State game = GameUpdate.get().state();
        boolean goesIn = game == GameUpdate.State.INSTALLING;
        // The service and the installer work for the RimWorld update too, up to its end.
        boolean loads = !goesIn && (DownloadKeepAliveService.running() || InstallerService.busy)
                || game == GameUpdate.State.DOWNLOADING || WorkshopDownload.get().atWork()
                || ExpansionDownload.get().running() || PremiumSetup.get().isRunning();
        return of(loads, goesIn, SAVES.get() > 0 || CloudSync.atWork(), FILES.get() > 0);
    }

    static Hold of(boolean loads, boolean rimworldGoesIn, boolean saves, boolean files) {
        return loads ? Hold.DOWNLOAD : rimworldGoesIn ? Hold.RIMWORLD : saves ? Hold.SAVES : files ? Hold.FILES : Hold.NONE;
    }

    /** Why no game may start now (a text), or 0. Asked at the tap on Play, and again right before the game opens. */
    public static int noGameNow() {
        if (AppUpdate.installing()) return R.string.installing;   // it would be closed as it starts
        return GameUpdate.get().gameMayStart() ? 0 : R.string.pd_gu_pill_installing;
    }
}
