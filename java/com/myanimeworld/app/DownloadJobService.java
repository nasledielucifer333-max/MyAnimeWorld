package com.myanimeworld.app;

import android.app.Notification;
import android.app.job.JobParameters;
import android.app.job.JobService;
import android.os.Build;
import android.util.Log;

import java.util.HashMap;
import java.util.Map;

/**
 * UIDT host for API 34+. One execution = one JobParameters = one handle = one host lease.
 * The queue owns the worker/files/state; this service only accepts the execution, publishes
 * the queue notification through setNotification, handles onStopJob and finishes the handle.
 */
public class DownloadJobService extends JobService {
    private static final String TAG = "MawDownloadJob";

    private static final int HANDLE_LIVE = 1;
    private static final int HANDLE_STOPPED = 2;
    private static final int HANDLE_FINISHED = 3;

    private static final class Handle {
        final JobParameters params;
        final long generation;
        int state = HANDLE_LIVE;
        int stopReason = JobParameters.STOP_REASON_UNDEFINED;
        boolean retry;
        long lastTransferredBytes = -1;

        Handle(JobParameters params, long generation) {
            this.params = params;
            this.generation = generation;
        }
    }

    private final Map<Long, Handle> handles = new HashMap<>();

    private final DownloadQueue.HostCallback callback = new DownloadQueue.HostCallback() {
        @Override public void onNotification(long generation, Notification notification) {
            Handle h = handles.get(generation);
            if (h == null || h.state != HANDLE_LIVE) return;
            if (!DownloadQueue.get(DownloadJobService.this).isLeaseActive(generation)) return;
            postNotification(h, notification);
        }

        @Override public void onNetworkProgress(long generation, long transferredDownloadBytes,
                                               long remainingEstimateBytes) {
            if (Build.VERSION.SDK_INT < 34) return;
            Handle h = handles.get(generation);
            if (h == null || h.state != HANDLE_LIVE || h.params == null) return;
            DownloadQueue q = DownloadQueue.get(DownloadJobService.this);
            // Only report progress while this generation still owns the ACTIVE lease.
            if (!q.isLeaseActive(generation)) return;
            try {
                if (remainingEstimateBytes > 0) {
                    updateEstimatedNetworkBytes(h.params, remainingEstimateBytes, 0);
                }
                if (transferredDownloadBytes >= 0
                        && transferredDownloadBytes >= h.lastTransferredBytes) {
                    h.lastTransferredBytes = transferredDownloadBytes;
                    updateTransferredNetworkBytes(h.params, transferredDownloadBytes, 0);
                }
            } catch (Throwable t) {
                Log.w(TAG, "network progress update failed for gen " + generation, t);
            }
        }

        @Override public void onWorkerExited(long generation) {
            Handle h = handles.get(generation);
            if (h != null) {
                if (h.state == HANDLE_LIVE) {
                    finishHandleOnce(h, false); // wantsReschedule is always false for completion
                }
                // STOPPED handles never get jobFinished() (onStopJob was called).
                handles.remove(generation);
            }
            // Always release the queue lease, even if the handle was already lost/stopped,
            // otherwise the queue stays busy forever and no pending lease can be promoted.
            try {
                DownloadQueue.get(DownloadJobService.this).releaseLease(generation);
            } catch (Throwable ignored) {}
        }
    };

    /** Finishes a handle at most once, and only from LIVE. Never for STOPPED/FINISHED. */
    private void finishHandleOnce(Handle h, boolean wantsReschedule) {
        if (h == null || h.state != HANDLE_LIVE) return;
        h.state = HANDLE_FINISHED;
        try {
            jobFinished(h.params, wantsReschedule);
        } catch (Throwable t) {
            Log.w(TAG, "jobFinished failed for gen " + h.generation, t);
        }
    }

    private void postNotification(Handle h, Notification n) {
        if (Build.VERSION.SDK_INT < 34 || h == null || h.state != HANDLE_LIVE || h.params == null) return;
        try {
            setNotification(h.params, DownloadQueue.NOTIF_ID, n,
                    JobService.JOB_END_NOTIFICATION_POLICY_REMOVE);
        } catch (Throwable t) {
            Log.w(TAG, "setNotification failed for gen " + h.generation, t);
        }
    }

    private Handle findByParams(JobParameters params) {
        if (params == null) return null;
        for (Handle h : handles.values()) {
            if (h.params == params) return h;
        }
        return null;
    }

    @Override public boolean onStartJob(JobParameters params) {
        if (Build.VERSION.SDK_INT < 34) return false;
        if (params == null) return false;
        DownloadQueue q = DownloadQueue.get(this);
        Handle same = findByParams(params);
        if (same != null) {
            if (same.state == HANDLE_LIVE) {
                // Defensive duplicate delivery of the same live execution: keep one handle/worker.
                return true;
            }
            // Never reuse a stopped/lost/finished handle record.
            handles.remove(same.generation);
        }
        // No runnable work (empty, paused, or restored and awaiting explicit user resume):
        // return false and do NOT call jobFinished(); the system treats the job as done.
        if (!q.hasRunnableWork() || q.isPaused()) return false;

        long active = q.activeLeaseGeneration();
        DownloadQueue.LeaseResult lr;
        if (active > 0) {
            Handle old = handles.get(active);
            if (old != null && old.params == params && old.state == HANDLE_LIVE) return true;
            // Anomalous delivery while the old worker is ACTIVE: abort the old generation,
            // keep this execution as a pending lease; the old handle is finished only if LIVE.
            lr = q.acquireReplacementLease(DownloadQueue.HOST_UIDT, callback, active);
        } else {
            lr = q.acquireLease(DownloadQueue.HOST_UIDT, callback);
        }

        if (lr.result == DownloadQueue.LEASE_STARTED || lr.result == DownloadQueue.LEASE_PENDING) {
            final long gen = lr.lease.generation;
            final Handle h = new Handle(params, gen);
            handles.put(gen, h);
            // The UIDT notification is tied to this execution's JobParameters.
            postNotification(h, q.buildNotification());
            if (lr.result == DownloadQueue.LEASE_STARTED) {
                if (!q.activateLease(gen)) {
                    // The worker could not be started: do not leave a live handle/notification.
                    handles.remove(gen);
                    q.releaseLease(gen);
                    return false;
                }
            }
            return true;
        }
        if (lr.result == DownloadQueue.LEASE_BUSY_ACTIVE) {
            Log.w(TAG, "onStartJob while another execution is ACTIVE; no second worker started");
        } else if (lr.result == DownloadQueue.LEASE_BUSY) {
            Log.w(TAG, "onStartJob while host is still releasing; will retry after release");
        }
        // Arrange a retry after the busy host is released (DownloadScheduler only sets a flag
        // while busy and must never schedule() now).
        DownloadScheduler.requestStart(this, "uidt_busy");
        // No runnable work or host cannot accept: execution is already finished, no jobFinished().
        return false;
    }

    @Override public boolean onStopJob(JobParameters params) {
        if (Build.VERSION.SDK_INT < 34) return false;
        if (params == null) return false;
        int reason = params.getStopReason();
        Handle h = findByParams(params);
        DownloadQueue q = DownloadQueue.get(this);
        if (h == null) {
            // Lost handle (e.g. service recreated after process restart). Never reuse it and
            // never finish it; keep queue/partial state untouched.
            boolean retry = shouldRetry(reason) && q.hasRunnableWork() && !q.isPaused();
            if (reason == JobParameters.STOP_REASON_TIMEOUT_ABANDONED) {
                Log.w(TAG, "onStopJob TIMEOUT_ABANDONED for an already lost handle; "
                        + "activeGen=" + q.activeLeaseGeneration()
                        + " queueBusy=" + q.hasHostBusy()
                        + " hasRunnable=" + q.hasRunnableWork()
                        + " paused=" + q.isPaused()
                        + " waitingForUserResume=" + q.isWaitingForUserResume()
                        + " retry=" + retry);
            } else {
                Log.w(TAG, "onStopJob for unknown handle reason=" + reason + " retry=" + retry);
            }
            return retry;
        }
        if (h.state == HANDLE_FINISHED) return false;
        if (h.state == HANDLE_STOPPED) {
            // Duplicate stop callback: keep the original stop decision, never finish the handle.
            return h.retry;
        }

        h.state = HANDLE_STOPPED; // never jobFinished() after onStopJob()
        h.stopReason = reason;
        q.requestHostStop(h.generation, reason);
        boolean willNotify = q.willWorkerExitNotify(h.generation);
        if (!willNotify) handles.remove(h.generation);

        boolean retry = shouldRetry(reason) && q.hasRunnableWork() && !q.isPaused();
        h.retry = retry;
        if (reason == JobParameters.STOP_REASON_TIMEOUT_ABANDONED) {
            // Diagnostic: the system abandoned the old execution (e.g. worker did not unblock
            // in time). Keep WAITING/partial state, never reuse this handle, and only let a
            // new execution start after the old worker exits (pending lease gate) or after
            // process restore + explicit user resume.
            Log.w(TAG, "onStopJob TIMEOUT_ABANDONED gen=" + h.generation
                    + " willWorkerExitNotify=" + willNotify
                    + " activeGen=" + q.activeLeaseGeneration()
                    + " queueBusy=" + q.hasHostBusy()
                    + " activeLease=" + q.hasActiveLease()
                    + " hasRunnable=" + q.hasRunnableWork()
                    + " paused=" + q.isPaused()
                    + " retry=" + retry
                    + " (WAITING state and partial file preserved)");
        } else {
            Log.i(TAG, "onStopJob gen=" + h.generation + " reason=" + reason + " retry=" + retry
                    + " willWorkerExitNotify=" + willNotify);
        }
        // No jobFinished() after onStopJob().
        return retry;
    }

    /**
     * Retry policy: true only for temporary system reasons. Timeout, timeout-abandoned,
     * user/app cancellation and background/standby restrictions end the execution;
     * the saved queue and partial file remain for explicit continuation.
     */
    static boolean shouldRetry(int reason) {
        switch (reason) {
            case JobParameters.STOP_REASON_PREEMPT:
            case JobParameters.STOP_REASON_DEVICE_STATE:
            case JobParameters.STOP_REASON_CONSTRAINT_BATTERY_NOT_LOW:
            case JobParameters.STOP_REASON_CONSTRAINT_CHARGING:
            case JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY:
            case JobParameters.STOP_REASON_CONSTRAINT_DEVICE_IDLE:
            case JobParameters.STOP_REASON_CONSTRAINT_STORAGE_NOT_LOW:
            case JobParameters.STOP_REASON_QUOTA:
            case JobParameters.STOP_REASON_SYSTEM_PROCESSING:
                return true;
            case JobParameters.STOP_REASON_UNDEFINED:
            case JobParameters.STOP_REASON_CANCELLED_BY_APP:
            case JobParameters.STOP_REASON_TIMEOUT:
            case JobParameters.STOP_REASON_TIMEOUT_ABANDONED:
            case JobParameters.STOP_REASON_USER:
            case JobParameters.STOP_REASON_BACKGROUND_RESTRICTION:
            case JobParameters.STOP_REASON_APP_STANDBY:
            case JobParameters.STOP_REASON_ESTIMATED_APP_LAUNCH_TIME_CHANGED:
            default:
                return false;
        }
    }
}
