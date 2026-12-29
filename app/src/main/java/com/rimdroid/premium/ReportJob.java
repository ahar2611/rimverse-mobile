package com.rimdroid.premium;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

import java.io.File;

/**
 * Sends saved reports (and a waiting device result) as soon as the device is online again, without
 * waiting for the launcher to open, and looks for a newer Mobile UI mod when the app had no connection
 * to do it: who plays offline would keep the old one for as long as Home never opens online.
 */
public class ReportJob extends JobService {
    private static final int JOB_ID = 0x52500001;

    /** Ask the system to run once there is a network. Safe to call often: one pending job at a time. */
    static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null || js.getPendingJob(JOB_ID) != null) return;
        js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, ReportJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build());
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            ReportSender.flushQueue(getApplicationContext(), true);
            DeviceResults.flush(getApplicationContext());
            WordOutbox.flushNow();
            LooksWrong.sendWaiting(getApplicationContext(), null);
            MobileUiUpdate.checkNow(getApplicationContext());   // once: the next time Home opens asks again
            File[] left = new File(getFilesDir(), "report-queue").listFiles(File::isDirectory);
            jobFinished(params, (left != null && left.length > 0) || DeviceResults.waiting(getApplicationContext())
                    || WordOutbox.waiting() || LooksWrong.waiting());
        }, "rd-report-job").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) { return true; }
}
