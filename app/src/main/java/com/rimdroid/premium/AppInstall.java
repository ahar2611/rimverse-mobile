package com.rimdroid.premium;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;

/**
 * Puts the downloaded version in over this one. Android lets an app update itself without its extra question
 * (from Android 12 on, once "Install unknown apps" is allowed for it); where it still wants to ask, its question comes
 * up here, and where a phone refuses this way altogether, the file goes to the phone's installer as before.
 */
final class AppInstall {
    private static final String TAG = "RimDroid/AppInstall";
    /** No answer from Android after this long: the button comes back. */
    private static final long PATIENCE = 4L * 60 * 1000;

    interface Ends {
        /** 0 to 1, while the file is handed over. */
        void progress(float done);
        /** Android asks, or the player said no: nothing runs any more. */
        void back();
        /** This way doesn't work here: the phone's own installer is next. */
        void refused();
        /** Asked right before the file is given away for good: false once something began that must not be cut off. */
        boolean may();
        /** That was false: nothing was installed. */
        void held();
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static WeakReference<Activity> front = new WeakReference<>(null);
    private static Ends ends;
    private static int session = -1;
    private static boolean asked;

    private AppInstall() {}

    static void start(Activity a, File apk, Ends e) {
        front = new WeakReference<>(a);
        ends = e;
        asked = false;
        Context app = a.getApplicationContext();
        new Thread(() -> {
            try {
                int id = hand(app, apk, e);
                if (id < 0) { UI.post(() -> end(Ends::held)); return; }
                UI.postDelayed(() -> { if (session == id) end(Ends::back); }, PATIENCE);
            } catch (IOException | RuntimeException x) {
                Log.w(TAG, "no session: " + x);
                UI.post(() -> end(Ends::refused));
            }
        }, "rd-update-install").start();
    }

    /** The session's number, or -1 when it was held back. */
    private static int hand(Context c, File apk, Ends e) throws IOException {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        clear(pi);
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName());
        p.setSize(apk.length());
        p.setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER);
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = pi.createSession(p);
        session = id;
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk); OutputStream out = s.openWrite("rimverse.apk", 0, apk.length())) {
                byte[] buf = new byte[1 << 18];
                long done = 0, all = Math.max(1, apk.length()), said = 0;
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    done += n;
                    if (done - said > all / 20) {
                        said = done;
                        float part = done / (float) all;
                        UI.post(() -> { if (ends != null) ends.progress(part); });
                    }
                }
                s.fsync(out);
            }
            if (!e.may()) { s.abandon(); return -1; }
            Intent answer = new Intent(c, UpdateReceiver.class).setAction(UpdateReceiver.ACTION_ANSWER);
            s.commit(PendingIntent.getBroadcast(c, id, answer,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)).getIntentSender());
        }
        return id;
    }

    /** Android's answer; a success never gets here, the new version answers for itself. */
    static void answer(Intent i) {
        int id = i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        Log.i(TAG, "answer " + status + " " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
        if (id != session || ends == null) return;
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @SuppressWarnings("deprecation") Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
            Activity a = front.get();
            asked = true;
            Ends e = ends;
            try {
                if (ask != null && a != null && !a.isFinishing()) a.startActivity(ask);
                e.back();
            } catch (RuntimeException x) {
                Log.w(TAG, "no question: " + x);
                end(Ends::refused);
            }
        } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED && asked) end(Ends::back);
        else if (status != PackageInstaller.STATUS_SUCCESS) end(Ends::refused);
    }

    private interface Tell { void to(Ends e); }

    private static void end(Tell how) {
        Ends e = ends;
        ends = null;
        session = -1;
        if (e != null) how.to(e);
    }

    /** What earlier tries left would keep its room for days. */
    static void clear(Context c) { clear(c.getPackageManager().getPackageInstaller()); }

    private static void clear(PackageInstaller pi) {
        for (PackageInstaller.SessionInfo s : pi.getMySessions()) {
            try {
                pi.abandonSession(s.getSessionId());
            } catch (RuntimeException ignored) { }   // gone by itself
        }
    }
}
