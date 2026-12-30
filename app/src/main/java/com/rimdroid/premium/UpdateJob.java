package com.rimdroid.premium;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/**
 * A few times a day, on Wi-Fi: is a newer Rimverse out? Then it is downloaded and one quiet notification says so
 * ({@link AppUpdate#background}). Never while the game runs. After the phone starts anew it waits until the app was
 * opened once, so it needs no permission for that.
 */
public class UpdateJob extends JobService {
    private static final int JOB_ID = 0x52500002;
    private static final long EVERY = 6L * 60 * 60 * 1000, AGAIN = 30L * 60 * 1000;

    private volatile boolean stopped;

    /** {@link #keep} for the screen, which must not wait: a phone that has only just started answers slowly. */
    static void keepSoon(Context c) {
        new Thread(() -> keep(c), "rd-update-keep").start();
    }

    /** Keeps it going, or takes it out when it is switched off. Safe to call often. */
    static synchronized void keep(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        boolean there = js.getPendingJob(JOB_ID) != null;
        if (!AppUpdate.auto()) { if (there) js.cancel(JOB_ID); return; }
        if (there) return;
        js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, UpdateJob.class))
                .setPeriodic(EVERY)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresBatteryNotLow(true)
                .setBackoffCriteria(AGAIN, JobInfo.BACKOFF_POLICY_LINEAR)
                .build());
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        stopped = false;
        new Thread(() -> {
            boolean again = AppUpdate.background(getApplicationContext(), () -> stopped);
            if (!stopped) jobFinished(params, again);
        }, "rd-update-job").start();
        return true;
    }

    /** The Wi-Fi is gone, or Android needs the time: what came so far stays for the next run. */
    @Override
    public boolean onStopJob(JobParameters params) {
        stopped = true;
        return true;
    }
}
