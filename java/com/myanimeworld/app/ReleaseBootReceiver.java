package com.myanimeworld.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Re-schedules release checks after boot/app update. */
public class ReleaseBootReceiver extends BroadcastReceiver {
    private static final String TAG = "MawRelease";

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            Context app = context == null ? null : context.getApplicationContext();
            if (app == null) return;
            String action = intent == null ? null : intent.getAction();
            Log.i(TAG, "boot/update receiver action=" + action);
            Store.init(app);
            ReleaseScheduler.ensureScheduled(app);
        } catch (Throwable t) {
            Log.w(TAG, "boot receiver failed", t);
        }
    }
}
