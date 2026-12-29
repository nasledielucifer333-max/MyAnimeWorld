package com.myanimeworld.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

/**
 * Foreground-service host fallback for API 26-33 only. On API 34+ the scheduler never starts it
 * and onStartCommand() stops it immediately if it is somehow started. It shares the same queue
 * lease, generation, stop barrier, HTTP abort and worker finalization as the UIDT host.
 */
public class DownloadService extends Service {
    private static final String TAG = "MawDownloadFgs";

    private final DownloadQueue.HostCallback callback = new DownloadQueue.HostCallback() {
        @Override public void onNotification(long generation, Notification notification) {
            if (destroyed || Build.VERSION.SDK_INT >= 34) return;
            if (!DownloadQueue.get(DownloadService.this).isLeaseActive(generation)) return;
            try {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(DownloadQueue.NOTIF_ID, notification);
            } catch (Throwable ignored) {}
        }

        @Override public void onNetworkProgress(long generation, long transferred, long remaining) {
            // Network byte accounting is reported only through JobService for UIDT.
        }

        @Override public void onWorkerExited(long generation) {
            DownloadQueue q = DownloadQueue.get(DownloadService.this);
            q.releaseLease(generation); // must release even after onDestroy(), or host stays busy
            if (destroyed) return;
            if (q.hasHostBusy() && q.hasRunnableWork()) return; // pending lease was promoted
            stopForegroundCompat();
            try {
                if (lastStartId >= 0) stopSelf(lastStartId);
                else stopSelf();
            } catch (Throwable ignored) {}
        }
    };

    private volatile boolean destroyed = false;
    private int lastStartId = -1;
    private boolean foregroundStarted = false;

    @Override public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 34) {
            // Defense in depth: never publish an FGS notification while UIDT is the only host.
            // onStartCommand() stops this service immediately.
            return;
        }
        // Channel, content and fixed id are owned by DownloadQueue. Must happen within seconds
        // after startForegroundService(), before any queue work.
        startForegroundCompat(DownloadQueue.get(this).buildNotification());
    }

    private boolean startForegroundCompat(Notification n) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(DownloadQueue.NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(DownloadQueue.NOTIF_ID, n);
            }
            foregroundStarted = true;
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "startForeground failed", t);
            return false;
        }
    }

    private void stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
            else stopForeground(true);
        } catch (Throwable ignored) {}
        foregroundStarted = false;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        lastStartId = startId;
        if (Build.VERSION.SDK_INT >= 34) {
            // Defense in depth: UIDT is the only host on API 34+; never run the FGS fallback.
            stopForegroundCompat();
            try { stopSelf(startId); } catch (Throwable ignored) {}
            return START_NOT_STICKY;
        }
        DownloadQueue q = DownloadQueue.get(this);
        if (!startForegroundCompat(q.buildNotification())) {
            try { stopSelf(startId); } catch (Throwable ignored) {}
            return START_NOT_STICKY;
        }
        DownloadQueue.LeaseResult lr = q.acquireLease(DownloadQueue.HOST_FGS, callback);
        if (lr.result == DownloadQueue.LEASE_STARTED) {
            if (!q.activateLease(lr.lease.generation)) {
                q.releaseLease(lr.lease.generation);
                stopForegroundCompat();
                try { stopSelf(startId); } catch (Throwable ignored) {}
            }
        } else if (lr.result == DownloadQueue.LEASE_PENDING) {
            // Old worker is STOPPING; queue promotes this lease and starts one new worker after exit.
        } else if (lr.result == DownloadQueue.LEASE_BUSY_ACTIVE || lr.result == DownloadQueue.LEASE_BUSY) {
            // Duplicate start command: never create a second worker; existing lease stays active.
        } else {
            stopForegroundCompat();
            try { stopSelf(startId); } catch (Throwable ignored) {}
        }
        return START_NOT_STICKY;
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        try {
            DownloadQueue q = DownloadQueue.get(this);
            if (q.hasHostBusy() && q.hasRunnableWork()) {
                // FGS keeps running after swipe from Recents while work is active.
                return;
            }
            stopForegroundCompat();
            if (lastStartId >= 0) stopSelf(lastStartId);
            else stopSelf();
        } catch (Throwable ignored) {}
    }

    @Override public void onDestroy() {
        destroyed = true;
        // Not guaranteed on process death. Only additional best-effort cleanup: abort network
        // and let the owning worker close resources/finalize; never finalize from here.
        stopForegroundCompat();
        try {
            DownloadQueue.get(this).onHostDestroyed(DownloadQueue.HOST_FGS,
                    DownloadQueue.REASON_HOST_DESTROYED);
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private void handleHostTimeout(int startId) {
        try {
            DownloadQueue q = DownloadQueue.get(this);
            q.onHostDestroyed(DownloadQueue.HOST_FGS, DownloadQueue.REASON_HOST_TIMEOUT);
            q.persistState();
        } catch (Throwable ignored) {}
        stopForegroundCompat();
        try { stopSelf(startId); } catch (Throwable ignored) {}
    }

    @Override public void onTimeout(int startId) {
        // API 34 defensive path.
        handleHostTimeout(startId);
    }

    @Override public void onTimeout(int startId, int fgsType) {
        // Android 15+ defensive path; on API 34+ the gate prevents FGS fallback from running.
        handleHostTimeout(startId);
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
