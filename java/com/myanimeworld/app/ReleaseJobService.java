package com.myanimeworld.app;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.util.Log;

/** Background job: checks "Смотрю" titles for new episodes when the system wakes it up. */
public class ReleaseJobService extends JobService {
    private static final String TAG = "ReleaseJobService";
    private static final long WAIT_POLL_MS = 300L;
    private static final long WAIT_DEADLINE_MS = 120000L;

    private final Object lock = new Object();
    private long activeExecutionId; // valid only when activeJobId != -1
    private int activeJobId = -1;
    private JobParameters activeParamsRef; // only for jobFinished(); never used for identity comparison
    private Thread worker;
    private boolean stopRequested;
    private boolean finishOwned;
    private long nextExecutionId = 1L;

    @Override public boolean onStartJob(final JobParameters params) {
        int jobId = params == null ? -1 : params.getJobId();
        if (jobId != ReleaseScheduler.JOB_ID && jobId != ReleaseScheduler.JOB_ID_ONEOFF) {
            // Unknown job id: decline synchronously, do not start work or touch state.
            Log.w(TAG, "onStartJob declined: unknown jobId=" + jobId);
            return false;
        }
        if (!Store.newEpisodeNotifications()) {
            // Job is finished synchronously; do not also call jobFinished() when returning false.
            return false;
        }

        final JobParameters startParams = params;
        final long token;
        synchronized (lock) {
            // Defensive: normal JobScheduler lifecycle should not deliver overlapping onStartJob()
            // for the same periodic jobId before previous execution is finished/stopped.
            if (activeJobId != -1) {
                Thread existing = worker;
                if (existing != null && existing.isAlive()) {
                    // Anomalous duplicate start while an execution is already running.
                    // Do not start a second worker and do not claim this new JobParameters as owned.
                    // Returning false declines this start synchronously (no jobFinished() for this params).
                    Log.w(TAG, "onStartJob declined: active worker still running for jobId=" + activeJobId);
                    return false;
                }
                // Stale state (no live worker): finish stale execution defensively and do not start
                // a new worker in the same callback (JobServiceEngine posts jobFinished asynchronously;
                // avoid same-jobId overlap/conflict). Ask scheduler to reschedule stale execution.
                Log.w(TAG, "onStartJob cleaning stale execution state for jobId=" + activeJobId);
                JobParameters stale = activeParamsRef;
                activeJobId = -1;
                activeParamsRef = null;
                worker = null;
                stopRequested = false;
                finishOwned = false;
                if (stale != null) {
                    jobFinished(stale, true);
                }
                return false;
            }
            activeExecutionId = nextExecutionId++;
            activeJobId = startParams.getJobId();
            activeParamsRef = startParams;
            stopRequested = false;
            finishOwned = false;
            token = activeExecutionId;
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    runCheck(token);
                }
            }, "release-job");
            worker = t;
            t.start();
        }
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        Thread t;
        synchronized (lock) {
            if (activeJobId == -1 || params.getJobId() != activeJobId || finishOwned) {
                // Not active for this jobId, already stop-owned, or finish already owns this execution.
                return false;
            }
            // Identity is by active jobId + local execution token (not JobParameters object reference).
            stopRequested = true;
            activeJobId = -1;
            activeParamsRef = null;
            finishOwned = false;
            t = worker;
            worker = null;
        }
        if (t != null) {
            t.interrupt();
        }
        // System interrupted this execution; ask JobScheduler to reschedule it.
        return true;
    }

    private void runCheck(final long token) {
        boolean interrupted = false;
        boolean failed = false;
        try {
            ReleaseChecker.check(getApplicationContext(), false, null);
            // check() runs asynchronously on its own thread; wait for it to complete before finishing the job.
            long deadline = System.currentTimeMillis() + WAIT_DEADLINE_MS;
            while (System.currentTimeMillis() < deadline) {
                if (isStopRequested(token)) {
                    interrupted = true;
                    break;
                }
                if (!ReleaseChecker.isRunning()) {
                    break;
                }
                try {
                    Thread.sleep(WAIT_POLL_MS);
                } catch (InterruptedException e) {
                    interrupted = true;
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            // If the checker is still running when we stop waiting (deadline/stop/interrupt),
            // treat as interrupted so the job can be rescheduled rather than silently dropped.
            if (!interrupted && ReleaseChecker.isRunning()) {
                interrupted = true;
            }
        } catch (Throwable t) {
            failed = true;
            Log.w(TAG, "release check execution failed", t);
        } finally {
            boolean wantsReschedule = interrupted || failed || Thread.currentThread().isInterrupted();
            synchronized (lock) {
                if (activeJobId != -1 && activeExecutionId == token && !stopRequested && !finishOwned) {
                    // Worker owns completion for this execution. onStopJob() cannot accept stop after this point.
                    // Call jobFinished() inside the lock so there is no window where onStopJob() could
                    // observe RUNNING/claimed state and accept stop before Android receives completion.
                    finishOwned = true;
                    JobParameters toFinish = activeParamsRef;
                    activeJobId = -1;
                    activeParamsRef = null;
                    worker = null;
                    stopRequested = false;
                    if (toFinish != null) {
                        jobFinished(toFinish, wantsReschedule);
                    }
                } else {
                    // Stopped or superseded execution: onStopJob owns stop decision / no completion here.
                    if (activeJobId != -1 && activeExecutionId == token && !finishOwned) {
                        activeJobId = -1;
                        activeParamsRef = null;
                        worker = null;
                    }
                }
            }
        }
    }

    private boolean isStopRequested(final long token) {
        synchronized (lock) {
            return stopRequested || finishOwned || activeJobId == -1 || activeExecutionId != token;
        }
    }
}
