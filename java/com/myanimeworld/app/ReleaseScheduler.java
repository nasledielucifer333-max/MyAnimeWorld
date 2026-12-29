package com.myanimeworld.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

/** Schedules periodic new-episode checks (JobScheduler + AlarmManager wakeup). */
public final class ReleaseScheduler {
    private static final String TAG = "ReleaseScheduler";
    public static final int JOB_ID = 4201;
    /** One-off job triggered by the alarm wakeup channel; handled by ReleaseJobService. */
    public static final int JOB_ID_ONEOFF = 4203;
    private static final long PERIOD_MS = 30L * 60L * 1000L;
    private static final long FLEX_MS = 10L * 60L * 1000L;
    public static final String ACTION_ALARM_CHECK = "com.myanimeworld.app.action.RELEASE_ALARM_CHECK";
    private static final int ALARM_REQ_CODE = 4202;

    private ReleaseScheduler() {}

    public static synchronized void ensureScheduled(Context ctx) {
        try {
            if (ctx == null) return;
            Context app = ctx.getApplicationContext();
            JobScheduler js = (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);

            boolean enabled = Store.newEpisodeNotifications();
            if (!enabled) {
                cancelJob(js);
                cancelOneOffJob(js);
                cancelAlarm(app);
                Log.i(TAG, "release schedules cancelled (notifications disabled)");
                return;
            }

            ensureJobScheduled(app, js);
            ensureAlarmScheduled(app);
        } catch (Throwable t) {
            Log.w(TAG, "ensureScheduled failed", t);
        }
    }

    private static void ensureJobScheduled(Context app, JobScheduler js) {
        if (js == null) return;
        try {
            JobInfo pending = js.getPendingJob(JOB_ID);
            JobInfo desired = buildJob(app);
            if (pending != null && isSameSchedule(pending, desired)) {
                return;
            }
            if (pending != null) {
                JobInfo previous = pending;
                js.cancel(JOB_ID);
                int result;
                try {
                    result = js.schedule(desired);
                } catch (Throwable t) {
                    Log.w(TAG, "schedule() threw during release job update", t);
                    try {
                        int restore = js.schedule(previous);
                        if (restore != JobScheduler.RESULT_SUCCESS) {
                            Log.w(TAG, "restore previous release job failed after update exception, result=" + restore);
                        } else {
                            Log.w(TAG, "previous release job restored after update exception");
                        }
                    } catch (Throwable rt) {
                        Log.w(TAG, "restore previous release job threw after update exception", rt);
                    }
                    return;
                }
                if (result != JobScheduler.RESULT_SUCCESS) {
                    Log.w(TAG, "schedule() failed for release job update, result=" + result);
                    try {
                        int restore = js.schedule(previous);
                        if (restore != JobScheduler.RESULT_SUCCESS) {
                            Log.w(TAG, "restore previous release job failed, result=" + restore);
                        } else {
                            Log.w(TAG, "previous release job restored after failed update");
                        }
                    } catch (Throwable rt) {
                        Log.w(TAG, "restore previous release job threw after failed update", rt);
                    }
                }
            } else {
                int result = js.schedule(desired);
                if (result != JobScheduler.RESULT_SUCCESS) {
                    Log.w(TAG, "schedule() failed for release job, result=" + result);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "ensureJobScheduled failed", t);
        }
    }

    /**
     * Schedules the one-off alarm-triggered check only when no job with this ID is
     * scheduled or executing. Never call cancel()/schedule() for an existing ID:
     * both stop a currently running execution immediately. This method is static
     * synchronized, so check-and-schedule is atomic with respect to other calls in
     * this process (including ensureScheduled()).
     */
    public static synchronized void scheduleOneOffCheck(Context ctx) {
        try {
            if (ctx == null) return;
            Context app = ctx.getApplicationContext();
            if (!Store.newEpisodeNotifications()) {
                Log.i(TAG, "one-off release check skipped: notifications disabled");
                return;
            }
            JobScheduler js = (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) {
                Log.w(TAG, "one-off release check skipped: no JobScheduler");
                return;
            }
            if (js.getPendingJob(JOB_ID_ONEOFF) != null) {
                Log.i(TAG, "one-off release job already scheduled or running");
                return;
            }
            int result = js.schedule(buildOneOffJob(app));
            if (result != JobScheduler.RESULT_SUCCESS) {
                Log.w(TAG, "schedule() failed for one-off release job, result=" + result);
            } else {
                Log.i(TAG, "one-off release job scheduled");
            }
        } catch (Throwable t) {
            Log.w(TAG, "scheduleOneOffCheck failed", t);
        }
    }

    public static synchronized void scheduleNextAlarm(Context ctx) {
        try {
            if (ctx == null) return;
            Context app = ctx.getApplicationContext();
            if (!Store.newEpisodeNotifications()) {
                cancelAlarm(app);
                return;
            }
            ensureAlarmScheduled(app);
        } catch (Throwable t) {
            Log.w(TAG, "scheduleNextAlarm failed", t);
        }
    }

    private static void ensureAlarmScheduled(Context app) {
        try {
            AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = alarmPendingIntent(app);
            long triggerAt = System.currentTimeMillis() + PERIOD_MS;
            if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            }
            Log.i(TAG, "release alarm scheduled in ~30min");
        } catch (Throwable t) {
            Log.w(TAG, "ensureAlarmScheduled failed", t);
        }
    }

    private static void cancelJob(JobScheduler js) {
        try { if (js != null) js.cancel(JOB_ID); } catch (Throwable ignored) {}
    }

    private static void cancelOneOffJob(JobScheduler js) {
        try { if (js != null) js.cancel(JOB_ID_ONEOFF); } catch (Throwable ignored) {}
    }

    private static void cancelAlarm(Context app) {
        try {
            AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            am.cancel(alarmPendingIntent(app));
        } catch (Throwable ignored) {}
    }

    private static PendingIntent alarmPendingIntent(Context app) {
        Intent i = new Intent(app, ReleaseAlarmReceiver.class);
        i.setAction(ACTION_ALARM_CHECK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(app, ALARM_REQ_CODE, i, flags);
    }

    private static JobInfo buildJob(Context ctx) {
        JobInfo.Builder b = new JobInfo.Builder(JOB_ID, new ComponentName(ctx, ReleaseJobService.class));
        b.setPeriodic(PERIOD_MS, FLEX_MS);
        b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
        b.setPersisted(true);
        return b.build();
    }

    private static JobInfo buildOneOffJob(Context ctx) {
        JobInfo.Builder b = new JobInfo.Builder(JOB_ID_ONEOFF, new ComponentName(ctx, ReleaseJobService.class));
        b.setMinimumLatency(0L);
        b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
        b.setPersisted(true);
        return b.build();
    }

    private static boolean isSameSchedule(JobInfo existing, JobInfo desired) {
        if (existing == null || desired == null) return false;
        if (!existing.getService().equals(desired.getService())) return false;
        if (existing.isPeriodic() != desired.isPeriodic()) return false;
        if (existing.getIntervalMillis() != desired.getIntervalMillis()) return false;
        if (existing.getFlexMillis() != desired.getFlexMillis()) return false;
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            if (existing.getNetworkType() != desired.getNetworkType()) return false;
        }
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            if (existing.isPersisted() != desired.isPersisted()) return false;
        }
        return true;
    }
}
