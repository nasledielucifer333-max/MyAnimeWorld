package com.myanimeworld.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * AlarmManager wakeup channel for release checks. Minimal trigger only: schedules a
 * one-off JobScheduler job (system holds the wakeup while it runs) and always
 * re-plans the next alarm. No network check and no polling in the receiver.
 */
public class ReleaseAlarmReceiver extends BroadcastReceiver {
    private static final String TAG = "MawRelease";

    @Override
    public void onReceive(Context context, Intent intent) {
        Context app = context == null ? null : context.getApplicationContext();
        try {
            Log.i(TAG, "alarm received");
            if (app == null) return;
            Store.init(app);
            if (!Store.newEpisodeNotifications()) {
                Log.i(TAG, "alarm skipped: notifications disabled");
                return;
            }
            try {
                ReleaseScheduler.scheduleOneOffCheck(app);
            } catch (Throwable t) {
                Log.w(TAG, "alarm one-off job schedule failed", t);
            }
        } catch (Throwable t) {
            Log.w(TAG, "alarm receiver failed", t);
        } finally {
            try {
                if (app != null) {
                    // Always schedule next wakeup when enabled, even if the
                    // one-off job scheduling above failed.
                    ReleaseScheduler.scheduleNextAlarm(app);
                }
            } catch (Throwable ignored) {}
        }
    }
}
