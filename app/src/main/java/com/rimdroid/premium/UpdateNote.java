package com.rimdroid.premium;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import androidx.core.app.NotificationCompat;

import com.rimdroid.R;

/** The app's own update in the notifications: one quiet one for each version, and one that it is in. */
final class UpdateNote {
    /** Home opens with the new version's sheet; {@link #ACTION_INSTALL} starts to install it as well. */
    static final String ACTION_SHOW = "com.rimverse.UPDATE_SHOW", ACTION_INSTALL = "com.rimverse.UPDATE_INSTALL";
    private static final String QUIET = "rd_update", DONE = "rd_updated";
    private static final int ID = 4244;

    private UpdateNote() {}

    /** The new version is on the phone. False: nothing was shown, since the app is in front or may not. */
    static boolean ready(Context c, String version) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null || inFront() || !nm.areNotificationsEnabled()) return false;
        nm.createNotificationChannel(silent(new NotificationChannel(QUIET, c.getString(R.string.pd_upd_channel), NotificationManager.IMPORTANCE_LOW)));
        return show(nm, note(c, QUIET, c.getString(R.string.pd_upd_title, version), c.getString(R.string.pd_upd_note))
                .setContentIntent(open(c, ACTION_INSTALL))
                .addAction(0, c.getString(R.string.pd_wn_title), open(c, ACTION_SHOW)));
    }

    /** Android closes the app while it installs: says for a moment at the top that it is back. */
    static void done(Context c, String version) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        nm.createNotificationChannel(silent(new NotificationChannel(DONE, c.getString(R.string.pd_upd_channel_done), NotificationManager.IMPORTANCE_HIGH)));
        show(nm, note(c, DONE, c.getString(R.string.pd_upd_done, version), c.getString(R.string.pd_upd_done_meta))
                .setTimeoutAfter(10L * 60 * 1000)
                .setContentIntent(PendingIntent.getActivity(c, 0, new Intent(c, PremiumActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)));
    }

    static void cancel(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(ID);
    }

    private static NotificationCompat.Builder note(Context c, String channel, String title, String text) {
        return new NotificationCompat.Builder(c, channel)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true);
    }

    private static boolean show(NotificationManager nm, NotificationCompat.Builder b) {
        try {
            Notification n = b.build();
            nm.notify(ID, n);
            return true;
        } catch (SecurityException e) {   // not allowed
            return false;
        }
    }

    private static NotificationChannel silent(NotificationChannel ch) {
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.setShowBadge(false);
        return ch;
    }

    private static PendingIntent open(Context c, String action) {
        Intent i = new Intent(c, UpdateNoteActivity.class).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static boolean inFront() {
        ActivityManager.RunningAppProcessInfo me = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(me);
        return me.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
    }
}
