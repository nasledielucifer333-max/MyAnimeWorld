package com.myanimeworld.app;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

/**
 * Chooses the download host: UIDT on API 34+ and foreground service fallback on API 26-33.
 * All starts go through this class. schedule() is never called while a host execution is
 * ACTIVE, STOPPING, WAITING_FOR_OLD_WORKER or finishing (ENDED, old handle not yet released).
 */
public final class DownloadScheduler {
    /** Must differ from ReleaseScheduler.JOB_ID = 4201. */
    public static final int JOB_ID = 4301;
    public static final String ACTION_START = "com.myanimeworld.app.action.DOWNLOAD_START";

    /** A start request arrived while a host was busy; retry only after that host is released. */
    private static boolean retryAfterStop = false;

    private DownloadScheduler() {}

    public static synchronized void requestStart(Context c, String reason) {
        requestStartLocked(c, reason);
    }

    private static boolean requestStartLocked(Context c, String reason) {
        if (c == null) return false;
        Context ctx = c.getApplicationContext();
        DownloadQueue q = DownloadQueue.get(ctx);
        if (!q.hasRunnableWork()) {
            // No runnable work (empty, paused, or restored and awaiting explicit user resume).
            retryAfterStop = false;
            return false;
        }
        if (q.isPaused()) return false;
        if (q.hasHostBusy()) {
            // The old execution is still ACTIVE/STOPPING/WAITING_FOR_OLD_WORKER/ENDED.
            // Never call schedule() now: only wake the single worker if it is ACTIVE and
            // remember that scheduling must be reconsidered once the old host is released.
            if (q.hasActiveLease()) q.wakeWorker();
            retryAfterStop = true;
            return false;
        }
        // Safe point: no host lease, no worker, old handle released, stop barrier passed.
        retryAfterStop = false;
        if (Build.VERSION.SDK_INT >= 34) return scheduleUidt(ctx, q);
        return startFgs(ctx);
    }

    /** Called after jobFinished()/stopSelf() actually released the old host execution. */
    public static void onHostReleased(Context c) {
        final Context ctx = c == null ? null : c.getApplicationContext();
        boolean tryNow;
        synchronized (DownloadScheduler.class) {
            tryNow = retryAfterStop;
            retryAfterStop = false;
        }
        if (!tryNow || ctx == null) return;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                requestStart(ctx, "after_host_release");
            }
        });
    }

    /** Drop any queued retry (host destroyed/timed out: never auto-restart). */
    public static synchronized void cancelPendingStart() {
        retryAfterStop = false;
    }

    private static boolean scheduleUidt(Context ctx, DownloadQueue q) {
        try {
            if (Build.VERSION.SDK_INT < 34) return false;
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return false;
            if (!js.canRunUserInitiatedJobs()) return false;
            // If an execution with this id is already pending/running in the system, do not
            // replace it: schedule() would stop the running job. Let it deliver onStartJob().
            if (js.getPendingJob(JOB_ID) != null) return false;

            JobInfo.Builder b = new JobInfo.Builder(JOB_ID,
                    new ComponentName(ctx, DownloadJobService.class));
            b.setUserInitiated(true);
            b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
            // Estimate only when known totals allow it; never fabricate a size for unknown files.
            long estimate = q.estimateRemainingBytes();
            if (estimate > 0) b.setEstimatedNetworkBytes(estimate, 0);

            JobInfo info;
            try {
                b.setPersisted(true); // allowed for UIDT; best effort, recovery never depends on it
                info = b.build();
            } catch (Throwable ignored) {
                b.setPersisted(false);
                info = b.build();
            }
            int result = js.schedule(info);
            return result == JobScheduler.RESULT_SUCCESS;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean startFgs(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT >= 34) return false; // no FGS fallback on API 34+
            Intent i = new Intent(ctx, DownloadService.class);
            i.setAction(ACTION_START);
            ctx.startForegroundService(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
