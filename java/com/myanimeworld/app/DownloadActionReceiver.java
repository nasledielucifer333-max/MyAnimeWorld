package com.myanimeworld.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Notification actions: only mutate the queue; never start a foreground service or activity. */
public class DownloadActionReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (action == null) return;
        try {
            DownloadQueue q = DownloadQueue.get(context);
            if (DownloadQueue.ACTION_PAUSE.equals(action)) {
                q.setPaused(true);
            } else if (DownloadQueue.ACTION_CANCEL_ALL.equals(action)) {
                q.cancelAll();
            }
        } catch (Throwable ignored) {}
    }
}
