package com.rimdroid;

import android.app.Activity;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

/**
 * Tiny foreground service that runs ONLY to keep the app process at foreground-service priority while a
 * Steam download is in progress. The actual download runs on its own thread (SteamDownloadSpike) in the
 * same process; this service stops Android from freezing/killing that process (and its CM websocket)
 * when the app is backgrounded — which previously dropped the connection mid-download.
 *
 * Start it when a download begins, stop it when it finishes. Uses the DATA_SYNC foreground type
 * (declared in the manifest) + a low-importance ongoing notification.
 */
public class DownloadKeepAliveService extends Service {

    // Its own channel at normal importance (silent: no sound, no buzz), so the bar shows up with the
    // other notifications instead of in the low-priority group at the bottom. "rd_download" was LOW.
    private static final String CHANNEL_ID = "rd_progress";
    private static final int NOTIF_ID = 4242;

    /** Intent extra: what the ongoing notification should say (the service is shared by the
     *  game downloader and the Steam Cloud save sync, which are different activities to the user). */
    private static final String EXTRA_TEXT = "text";
    private static final String DEFAULT_TEXT = "Downloading from Steam — keep the app open";

    /**
     * A start() whose onStartCommand has not run yet. A stop() can land in that window — a download
     * that fails the instant it begins (no network, say) calls it within milliseconds of start() —
     * and stopping a service started with startForegroundService() before it has called
     * startForeground() is not a no-op: Android crashes the app ("Context.startForegroundService()
     * did not then call Service.startForeground()"). So an early stop is only recorded, and the
     * service carries it out itself once it has gone foreground.
     */
    private static boolean startPending;
    /** A stop() that arrived while {@link #startPending}. */
    private static boolean stopPending;

    public static void start(Context ctx) { start(ctx, DEFAULT_TEXT); }

    public static void start(Context ctx, String text) {
        synchronized (DownloadKeepAliveService.class) {
            startPending = true;
            stopPending = false;
        }
        Intent i = new Intent(ctx.getApplicationContext(), DownloadKeepAliveService.class);
        i.putExtra(EXTRA_TEXT, text);
        try {
            ContextCompat.startForegroundService(ctx.getApplicationContext(), i);
        } catch (RuntimeException e) {
            // Refused (e.g. asked from the background): no onStartCommand is coming to clear it.
            synchronized (DownloadKeepAliveService.class) { startPending = false; }
            throw e;
        }
    }

    /** True from onStartCommand until the service ends: progress goes into its notification. */
    private static volatile boolean foreground;

    /** True while a download keeps the service in the foreground. */
    public static boolean running() { return foreground; }
    private static long lastProgressMs;
    private static int lastProgress = -1;

    /**
     * Shows how far a download is in the ongoing notification: a bar with the percent and a short
     * line ("45% · about 3 min left"). Cheap and safe to call often (at most twice a second).
     */
    public static void progress(Context ctx, String title, int percent, String detail) {
        if (!foreground) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (percent == lastProgress || (now - lastProgressMs < 500 && percent < 100)) return;
        lastProgress = percent;
        lastProgressMs = now;
        Context c = ctx.getApplicationContext();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        String line = percent + "%" + (detail != null && !detail.isEmpty() ? " · " + detail : "");
        try {
            nm.notify(NOTIF_ID, live(c, title, line, Math.max(0, Math.min(100, percent))));
        } catch (SecurityException ignored) { /* notifications not allowed */ }
    }

    /**
     * The ongoing download notification: title, a line, and a bar ({@code percent} &lt; 0: still starting).
     * On Android 16+ it asks to be a Live Update, so it sits at the top of the shade and on the lock
     * screen, with the percent in a chip in the status bar, while the player does something else.
     */
    static Notification live(Context c, String title, String text, int percent) {
        if (android.os.Build.VERSION.SDK_INT >= 36) {
            Notification.Builder b = new Notification.Builder(c, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setProgress(100, Math.max(0, percent), percent < 0)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .setContentIntent(openApp(c));
            // Notification.EXTRA_REQUEST_PROMOTED_ONGOING (its setter is newer than our SDK 36 stubs).
            android.os.Bundle promote = new android.os.Bundle();
            promote.putBoolean("android.requestPromotedOngoing", true);
            b.addExtras(promote);
            if (percent >= 0) b.setShortCriticalText(percent + "%");
            return b.build();
        }
        return new NotificationCompat.Builder(c, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(text)
                .setProgress(100, Math.max(0, percent), percent < 0)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setSilent(true)
                .setContentIntent(openApp(c))
                .build();
    }

    private static final String READY_CHANNEL_ID = "rd_ready";
    private static final int READY_NOTIF_ID = 4243;

    /**
     * "Ready to play": one notification when a download the player left running in the background
     * has finished. Not shown while the app is on screen (the screen says it already).
     */
    public static void ready(Context ctx, String title, String text) {
        Context c = ctx.getApplicationContext();
        android.app.ActivityManager.RunningAppProcessInfo me = new android.app.ActivityManager.RunningAppProcessInfo();
        android.app.ActivityManager.getMyMemoryState(me);
        if (me.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return;
        note(c, title, text);
    }

    /** One plain notification that goes with a tap, on the channel of "Ready to play". */
    private static void note(Context c, String title, String text) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (nm.getNotificationChannel(READY_CHANNEL_ID) == null) {
            nm.createNotificationChannel(new NotificationChannel(
                    READY_CHANNEL_ID, "Ready to play", NotificationManager.IMPORTANCE_DEFAULT));
        }
        try {
            nm.notify(READY_NOTIF_ID, new NotificationCompat.Builder(c, READY_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setAutoCancel(true)
                    .setContentIntent(openApp(c))
                    .build());
        } catch (SecurityException ignored) { /* notifications not allowed */ }
    }

    /**
     * What the notification said when Android ended the service: from Android 15 on it may run six hours a day in the
     * background, and an app that goes on after that is closed as crashed. Null: not ended, or picked up again since.
     */
    private static String cutOff;

    @Override
    public void onTimeout(int startId, int fgsType) {
        cutOff();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /** The download can't go on without the app on the screen: say so, and remember to pick it up again. */
    private void cutOff() {
        Log.i("DownloadKeepAlive", "Android's time in the background is used up");
        foreground = false;
        synchronized (DownloadKeepAliveService.class) { cutOff = text; }
        note(this, getString(R.string.pd_dl_paused), getString(R.string.pd_dl_paused_meta));
        getApplication().unregisterActivityLifecycleCallbacks(BACK);   // never twice
        getApplication().registerActivityLifecycleCallbacks(BACK);
    }

    /** Waits for whichever of our screens comes first. */
    private static final Application.ActivityLifecycleCallbacks BACK = new Application.ActivityLifecycleCallbacks() {
        @Override public void onActivityResumed(Activity a) {
            a.getApplication().unregisterActivityLifecycleCallbacks(this);
            onScreen(a.getApplicationContext());
        }
        @Override public void onActivityCreated(Activity a, Bundle b) {}
        @Override public void onActivityStarted(Activity a) {}
        @Override public void onActivityPaused(Activity a) {}
        @Override public void onActivityStopped(Activity a) {}
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
        @Override public void onActivityDestroyed(Activity a) {}
    };

    /** The app is on the screen again, which gives it new time in the background: carry on as before. */
    private static void onScreen(Context ctx) {
        String text;
        synchronized (DownloadKeepAliveService.class) {
            text = cutOff;
            cutOff = null;
        }
        if (text == null) return;
        forgetNote(ctx);
        try {
            start(ctx, text);
        } catch (RuntimeException e) {
            Log.w("DownloadKeepAlive", "not picked up again", e);
        }
    }

    private static void forgetNote(Context ctx) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(READY_NOTIF_ID);
    }

    public static void stop(Context ctx) {
        boolean noted;
        synchronized (DownloadKeepAliveService.class) {
            noted = cutOff != null;
            cutOff = null;
        }
        if (noted) forgetNote(ctx);
        synchronized (DownloadKeepAliveService.class) {
            if (startPending) { stopPending = true; return; }
        }
        ctx.getApplicationContext().stopService(
                new Intent(ctx.getApplicationContext(), DownloadKeepAliveService.class));
    }

    private String text = DEFAULT_TEXT;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        createChannel();
        text = (intent != null && intent.getStringExtra(EXTRA_TEXT) != null)
                ? intent.getStringExtra(EXTRA_TEXT) : DEFAULT_TEXT;
        // The first look, until the first percent arrives: the step, with a moving bar.
        Notification n = live(this, text, getString(R.string.pd_dl_starting), -1);
        boolean allowed = true;
        try {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } catch (IllegalStateException e) {   // today's six hours in the background are used up (Android 15)
            allowed = false;
        }
        foreground = allowed;
        lastProgress = -1;
        boolean stopNow;
        synchronized (DownloadKeepAliveService.class) {
            startPending = false;
            stopNow = stopPending;
            stopPending = false;
        }
        if (!allowed && !stopNow) cutOff();
        // Foreground as promised, so a stop that came early is now safe to honour.
        if (stopNow || !allowed) stopSelf();
        return START_NOT_STICKY;   // don't auto-restart if killed
    }

    @Override
    public void onDestroy() {
        foreground = false;
        super.onDestroy();
    }

    /** Tapping the notification brings the app back where the player left it. */
    private static android.app.PendingIntent openApp(Context ctx) {
        Intent open = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
        if (open == null) return null;
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        return android.app.PendingIntent.getActivity(ctx, 0, open,
                android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (nm.getNotificationChannel("rd_download") != null) nm.deleteNotificationChannel("rd_download");
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Download progress", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setSound(null, null);
            ch.enableVibration(false);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }
}
