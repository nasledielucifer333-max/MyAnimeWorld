package com.myanimeworld.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Single owner of the download queue, files, item state and the one download worker.
 * Hosts (UIDT on API 34+, foreground service fallback on API 26-33) only hold a lease,
 * display the notification and receive lifecycle callbacks; they never touch items/files.
 */
public final class DownloadQueue {
    private static DownloadQueue inst;

    public static final String CHANNEL_ID = "maw_downloads";
    public static final int NOTIF_ID = 1001;

    public static final int HOST_UIDT = 1;
    public static final int HOST_FGS = 2;

    public static final int LEASE_STARTED = 1;
    public static final int LEASE_PENDING = 2;
    public static final int LEASE_NO_WORK = 3;
    public static final int LEASE_BUSY = 4;
    public static final int LEASE_BUSY_ACTIVE = 5;

    public static final int LEASE_ACTIVE = 1;
    public static final int LEASE_STOPPING = 2;
    public static final int LEASE_WAITING_FOR_OLD_WORKER = 3;
    public static final int LEASE_ENDED = 4;

    // Why the active transfer is being stopped. Set before abort; consumed in finalizeTransfer.
    public static final int STOP_INTENT_NONE = 0;
    public static final int STOP_PAUSE = 1;
    public static final int STOP_PAUSE_ITEM = 2;
    public static final int STOP_CANCEL_ITEM = 3;
    public static final int STOP_CANCEL_ALL = 4;

    // Internal stop reasons (not Android JobParameters reasons; those are >= 0).
    public static final int REASON_PAUSE = 1001;
    public static final int REASON_PAUSE_ITEM = 1002;
    public static final int REASON_CANCEL_ITEM = 1003;
    public static final int REASON_CANCEL_ALL = 1004;
    public static final int REASON_HOST_DESTROYED = 1005;
    public static final int REASON_HOST_TIMEOUT = 1006;
    public static final int REASON_SUPERSEDED = 1007;

    public static final String ACTION_PAUSE = "com.myanimeworld.app.action.DOWNLOAD_PAUSE";
    public static final String ACTION_CANCEL_ALL = "com.myanimeworld.app.action.DOWNLOAD_CANCEL_ALL";

    private static final int MAX_ATTEMPTS = 3;
    private static final long FREE_SPACE_RESERVE_BYTES = 32L * 1024L * 1024L;
    private static final long NOTIF_THROTTLE_MS = 1500L;
    private static final long NETWORK_UPDATE_MS = 1500L;
    private static final String TAG = "MawDownloadQueue";

    /** Implemented by the active host service. Always called on the main thread. */
    public interface HostCallback {
        void onNotification(long generation, Notification notification);
        /**
         * Throttled transfer statistics for the host's own progress reporting
         * (JobService.updateEstimatedNetworkBytes/updateTransferredNetworkBytes).
         * remainingEstimateBytes is -1 when the total size is not known.
         */
        void onNetworkProgress(long generation, long transferredDownloadBytes, long remainingEstimateBytes);
        void onWorkerExited(long generation);
    }

    public static final class HostLease {
        public final long generation;
        public final int hostType;
        final HostCallback callback;
        int state;
        int stopIntent = STOP_INTENT_NONE;
        int stopReason = 0;
        boolean autoRetry = true;
        long transferredBase = 0;

        HostLease(long generation, int hostType, HostCallback callback, int state) {
            this.generation = generation;
            this.hostType = hostType;
            this.callback = callback;
            this.state = state;
        }
    }

    public static final class LeaseResult {
        public final int result;
        public final HostLease lease;

        LeaseResult(int result, HostLease lease) {
            this.result = result;
            this.lease = lease;
        }
    }

    private static final class TransferToken {
        final long generation;
        final int itemId;
        final Thread ownerThread;
        final Http.TransferControl control = new Http.TransferControl();
        final AtomicBoolean finalized = new AtomicBoolean(false);
        volatile boolean abortRequested = false;
        int stopIntent = STOP_INTENT_NONE;
        int stopReason = 0;
        long lastNotifMs = 0;
        // Progress accounting for this attempt (baseline = bytes already on disk before Http).
        long lastProgressBytes = -1;
        long networkTransferred = 0;
        long networkBaseline = -1;
        long lastNetworkUpdateMs = 0;
        long resumeOffset = 0;

        TransferToken(long generation, int itemId, Thread ownerThread) {
            this.generation = generation;
            this.itemId = itemId;
            this.ownerThread = ownerThread;
        }
    }

    private final Context ctx;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<DownloadItem> items = new ArrayList<>();
    private final List<Runnable> listeners = new ArrayList<>();
    private volatile boolean paused = false;
    // After process death/restore the saved queue is quiescent until an explicit user action.
    private boolean restoredNeedsResume = false;

    private Thread worker;
    private long workerGeneration = 0;
    private long nextGeneration = 0;
    private HostLease currentLease;
    private HostLease pendingLease;
    private TransferToken currentTransfer;

    private DownloadQueue(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        restore();
    }

    public static synchronized DownloadQueue get(Context c) {
        if (inst == null) inst = new DownloadQueue(c.getApplicationContext());
        return inst;
    }

    private void restore() {
        try {
            List<DownloadItem> saved = Store.downloads();
            if (saved == null) return;
            synchronized (this) {
                items.clear();
                boolean resumable = false;
                for (DownloadItem it : saved) {
                    if (it == null) continue;
                    if (it.state == DownloadItem.CANCELLED) continue;
                    if (it.state == DownloadItem.DOWNLOADING) {
                        it.state = DownloadItem.WAITING;
                        it.speed = 0;
                        it.nextAttempt = 0;
                    }
                    if (it.state == DownloadItem.WAITING || it.state == DownloadItem.PAUSED) {
                        resumable = true;
                    }
                    items.add(it);
                }
                // Recovery never auto-starts downloads: the user explicitly resumes from the UI.
                restoredNeedsResume = resumable;
                persist();
            }
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------ observation

    public void addListener(Runnable r) {
        synchronized (this) {
            listeners.add(r);
        }
    }

    public List<DownloadItem> snapshot() {
        synchronized (this) {
            return new ArrayList<>(items);
        }
    }

    private void notifyListeners() {
        List<Runnable> l;
        synchronized (this) {
            l = new ArrayList<>(listeners);
        }
        for (Runnable r : l) {
            try { r.run(); } catch (Exception ignored) {}
        }
    }

    // ------------------------------------------------------------ file helpers

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "downloads");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static String safeName(String name) {
        if (name == null || name.trim().isEmpty()) return "unknown";
        String s = name.trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9')
                    || (ch >= '\u0400' && ch <= '\u04FF') || ch == ' ' || ch == '-' || ch == '_' || ch == '.';
            sb.append(ok ? ch : '_');
        }
        String out = sb.toString().trim();
        while (out.contains("__")) out = out.replace("__", "_");
        if (out.length() > 80) out = out.substring(0, 80).trim();
        if (out.isEmpty()) out = "unknown";
        return out;
    }

    static File titleDir(Context c, String titleKey, String titleName) {
        String base = safeName(titleName == null || titleName.isEmpty() ? titleKey : titleName);
        String suffix = Integer.toHexString((titleKey == null ? "" : titleKey).hashCode());
        File d = new File(dir(c), base + "_" + suffix);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File fileFor(Context c, String titleKey, int epIndex) {
        return fileFor(c, titleKey, "", epIndex);
    }

    static File fileFor(Context c, String titleKey, String titleName, int epIndex) {
        File d = titleDir(c, titleKey, titleName);
        return new File(d, "episode_" + epIndex + ".mp4");
    }

    static boolean fileDone(Context c, String titleKey, String titleName, int epIndex) {
        File f = fileFor(c, titleKey, titleName, epIndex);
        return f.exists() && f.length() > 0;
    }

    static boolean fileDone(Context c, String titleKey, int epIndex) {
        File d = dir(c);
        File f = new File(d, safeName(titleKey) + "_ep" + epIndex + ".mp4");
        return f.exists() && f.length() > 0;
    }

    static long freeBytes(Context c) {
        if (c == null) return -1;
        try {
            File d = dir(c);
            if (d == null || !d.exists() || !d.isDirectory() || !d.canWrite()) return -1;
            long available = new android.os.StatFs(d.getAbsolutePath()).getAvailableBytes();
            return available >= 0 ? available : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static String checkFreeSpace(Context c, File out, DownloadItem it) {
        long total = it == null ? -1 : it.total;
        if (total <= 0) return null;
        long existing = 0;
        try { existing = (out != null && out.exists()) ? out.length() : 0; } catch (Throwable ignored) {}
        long remaining = total > existing ? total - existing : 0;
        if (remaining <= 0) return null;
        long free = freeBytes(c);
        if (free < 0) return null;
        boolean insufficient = free <= FREE_SPACE_RESERVE_BYTES
                || remaining > free - FREE_SPACE_RESERVE_BYTES;
        if (insufficient) {
            return "Недостаточно свободного места: нужно ещё " + mbCeil(remaining)
                    + " МБ, свободно " + mbCeil(free) + " МБ";
        }
        return null;
    }

    private static long mbCeil(long bytes) {
        if (bytes <= 0) return 0;
        return bytes / 1048576L + (bytes % 1048576L == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------ enqueue

    public void enqueue(Models.TitleInfo info, Models.Episode ep, String url) {
        if (url == null || url.isEmpty()) return;
        if (ep == null || info == null) return;
        int idx = epIndexOf(ep, info);
        if (idx < 0) return;
        if (fileDone(ctx, info.url, info.title, idx)) return;
        synchronized (this) {
            for (DownloadItem it : items) {
                if (it.titleKey.equals(info.url) && it.epIndex == idx
                        && it.state != DownloadItem.ERROR && it.state != DownloadItem.CANCELLED) return;
            }
            DownloadItem it = new DownloadItem(nextIdLocked(), info.url, info.title,
                    info.poster == null ? "" : info.poster,
                    idx, ep.label, ep.sid, url);
            it.state = DownloadItem.WAITING;
            items.add(it);
            restoredNeedsResume = false; // explicit user download action
            // Durable before the worker may observe/schedule the new item.
            persist();
            notifyAll();
        }
        notifyListeners();
        DownloadScheduler.requestStart(ctx, "enqueue");
    }

    public boolean existsItem(Models.Episode ep, Models.TitleInfo info) {
        if (ep == null || info == null) return false;
        int idx = epIndexOf(ep, info);
        if (idx < 0) return false;
        for (DownloadItem it : snapshot()) {
            if (it.titleKey.equals(info.url) && it.epIndex == idx) return true;
        }
        return false;
    }

    private static int epIndexOf(Models.Episode ep, Models.TitleInfo info) {
        if (ep == null || info == null || info.episodeList == null) return -1;
        for (int i = 0; i < info.episodeList.size(); i++) {
            if (info.episodeList.get(i).sid.equals(ep.sid)) return i + 1;
        }
        return -1;
    }

    private int nextIdLocked() {
        int max = 0;
        for (DownloadItem it : items) if (it.id > max) max = it.id;
        return max + 1;
    }

    // ------------------------------------------------------------ queue control

    public boolean isPaused() {
        synchronized (this) { return paused; }
    }

    public void setPaused(boolean p) {
        TransferToken toAbort = null;
        boolean shouldStart = false;
        if (p) {
            synchronized (this) {
                paused = true;
                TransferToken tok = currentTransfer;
                if (tok != null) {
                    markTokenStopLocked(tok, STOP_PAUSE, REASON_PAUSE);
                    toAbort = tok;
                }
                notifyAll();
            }
            // Abort the network first; the DOWNLOADING item stays untouched until the owning
            // worker closes its stream and finalizes as PAUSED (partial preserved).
            if (toAbort != null) toAbort.control.abort();
            persist();
            notifyListeners();
        } else {
            synchronized (this) {
                paused = false;
                restoredNeedsResume = false;
                // If a queue pause abort is still in flight, turn it into a normal resume:
                // the worker finalizes as WAITING (partial kept) and the queue can restart.
                clearPauseIntentLocked(0, false);
                for (DownloadItem it : items) {
                    if (it.state == DownloadItem.PAUSED) {
                        it.state = DownloadItem.WAITING;
                        it.nextAttempt = 0;
                    }
                }
                shouldStart = hasRunnableLocked();
                persist();
                notifyAll();
            }
            notifyListeners();
            if (shouldStart) DownloadScheduler.requestStart(ctx, "queue_resume");
        }
    }

    /** Pause a single item (does not pause the whole queue). */
    public void pauseItem(int id) {
        TransferToken toAbort = null;
        boolean changed = false;
        synchronized (this) {
            DownloadItem it = findLocked(id);
            if (it == null) return;
            if (it.state == DownloadItem.WAITING) {
                it.state = DownloadItem.PAUSED;
                it.speed = 0;
                persist();
                changed = true;
            } else if (it.state == DownloadItem.DOWNLOADING) {
                TransferToken tok = currentTransfer;
                if (tok != null && tok.itemId == id) {
                    markTokenStopLocked(tok, STOP_PAUSE_ITEM, REASON_PAUSE_ITEM);
                    toAbort = tok;
                }
                // No direct transition here: the owning worker closes its stream and finalizes.
            }
            notifyAll();
        }
        if (toAbort != null) {
            toAbort.control.abort();
            // If other queued items remain, continue them in a new host after the stop barrier.
            DownloadScheduler.requestStart(ctx, "pause_item");
        }
        if (changed || toAbort != null) notifyListeners();
    }

    public void cancelAll() {
        TransferToken toAbort = null;
        synchronized (this) {
            paused = false;
            for (DownloadItem it : new ArrayList<>(items)) {
                if (it.state == DownloadItem.FINISHED) continue;
                if (it.state == DownloadItem.DOWNLOADING) {
                    TransferToken tok = currentTransfer;
                    if (tok != null && tok.itemId == it.id) {
                        markTokenStopLocked(tok, STOP_CANCEL_ALL, REASON_CANCEL_ALL);
                        toAbort = tok;
                        // Removal/partial deletion happens only in worker finalization after close.
                    }
                } else {
                    it.state = DownloadItem.CANCELLED;
                    it.speed = 0;
                    deletePartial(it);
                    items.remove(it);
                }
            }
            if (restoredNeedsResume && !hasResumableLocked()) restoredNeedsResume = false;
            persist();
            notifyAll();
        }
        if (toAbort != null) toAbort.control.abort();
        updateNotification();
        notifyListeners();
    }

    public void cancel(int id) {
        TransferToken toAbort = null;
        synchronized (this) {
            DownloadItem it = findLocked(id);
            if (it == null) return;
            if (it.state == DownloadItem.DOWNLOADING) {
                TransferToken tok = currentTransfer;
                if (tok == null || tok.itemId != id) return; // invariant guard: never delete a live file
                markTokenStopLocked(tok, STOP_CANCEL_ITEM, REASON_CANCEL_ITEM);
                toAbort = tok;
                // Removal/partial deletion happens only in worker finalization after close.
            } else {
                it.state = DownloadItem.CANCELLED;
                it.speed = 0;
                deletePartial(it);
                items.remove(it);
                if (paused && !hasActiveOrPausedLocked() && hasWaitingLocked()) {
                    paused = false;
                }
                if (restoredNeedsResume && !hasResumableLocked()) restoredNeedsResume = false;
                persist();
            }
            notifyAll();
        }
        if (toAbort != null) {
            toAbort.control.abort();
        }
        // If other items are queued, let a new host continue after the old worker releases.
        DownloadScheduler.requestStart(ctx, "cancel_item");
        updateNotification();
        notifyListeners();
    }

    public void skip(int id) {
        cancel(id);
    }

    public void retry(int id) {
        boolean shouldStart = false;
        synchronized (this) {
            DownloadItem it = findLocked(id);
            if (it != null && it.state == DownloadItem.ERROR) {
                it.state = DownloadItem.WAITING;
                it.attempts = 0;
                it.nextAttempt = 0;
                it.error = "";
                restoredNeedsResume = false;
                shouldStart = true;
                persist();
                notifyAll();
            }
        }
        notifyListeners();
        if (shouldStart) DownloadScheduler.requestStart(ctx, "retry");
    }

    /** Resume a paused item (state back to WAITING). Also unpauses queue so it can actually run. */
    public void resumeItem(int id) {
        boolean shouldStart = false;
        synchronized (this) {
            DownloadItem it = findLocked(id);
            if (it != null && (it.state == DownloadItem.PAUSED || it.state == DownloadItem.ERROR)) {
                it.state = DownloadItem.WAITING;
                it.error = "";
                it.nextAttempt = 0;
                restoredNeedsResume = false;
            }
            clearPauseIntentLocked(id, true);
            paused = false;
            shouldStart = hasRunnableLocked();
            persist();
            notifyAll();
        }
        notifyListeners();
        if (shouldStart) DownloadScheduler.requestStart(ctx, "resume_item");
    }

    /** Explicit user action: resume the saved queue after process death, force-stop or pause. */
    public void resumeAll() {
        boolean shouldStart = false;
        synchronized (this) {
            paused = false;
            restoredNeedsResume = false;
            // A pause abort still finishing must not turn the resumed item back to PAUSED.
            clearPauseIntentLocked(0, true);
            for (DownloadItem it : items) {
                if (it.state == DownloadItem.PAUSED) {
                    it.state = DownloadItem.WAITING;
                    it.error = "";
                    it.nextAttempt = 0;
                } else if (it.state == DownloadItem.WAITING) {
                    it.nextAttempt = 0;
                }
            }
            shouldStart = hasRunnableLocked();
            persist();
            notifyAll();
        }
        notifyListeners();
        if (shouldStart) DownloadScheduler.requestStart(ctx, "resume_all");
    }

    public void remove(int id) {
        boolean active = false;
        synchronized (this) {
            DownloadItem it = findLocked(id);
            if (it == null) return;
            if (it.state == DownloadItem.DOWNLOADING) {
                TransferToken tok = currentTransfer;
                if (tok == null || tok.itemId != id) return; // invariant guard
                active = true;
            } else {
                removeItemLocked(it);
                if (restoredNeedsResume && !hasResumableLocked()) restoredNeedsResume = false;
                persist();
                notifyAll();
            }
        }
        if (active) {
            cancel(id);
            return;
        }
        updateNotification();
        notifyListeners();
    }

    public boolean hasRunnableWork() {
        synchronized (this) { return !restoredNeedsResume && hasRunnableLocked(); }
    }

    /** True when a restored saved queue is waiting for an explicit user resume. */
    public boolean isWaitingForUserResume() {
        synchronized (this) { return restoredNeedsResume; }
    }

    public boolean hasResumableWork() {
        synchronized (this) {
            for (DownloadItem it : items) {
                if (it.state == DownloadItem.WAITING || it.state == DownloadItem.PAUSED
                        || it.state == DownloadItem.DOWNLOADING) return true;
            }
            return false;
        }
    }

    private boolean hasRunnableLocked() {
        if (paused) return false;
        for (DownloadItem it : items) {
            if (it.state == DownloadItem.WAITING || it.state == DownloadItem.DOWNLOADING) return true;
        }
        return false;
    }

    private boolean hasResumableLocked() {
        for (DownloadItem it : items) {
            if (it.state == DownloadItem.WAITING || it.state == DownloadItem.PAUSED
                    || it.state == DownloadItem.DOWNLOADING) return true;
        }
        return false;
    }

    private boolean hasActiveOrPausedLocked() {
        for (DownloadItem it : items) {
            if (it.state == DownloadItem.DOWNLOADING || it.state == DownloadItem.PAUSED) return true;
        }
        return false;
    }

    private boolean hasWaitingLocked() {
        for (DownloadItem it : items) {
            if (it.state == DownloadItem.WAITING) return true;
        }
        return false;
    }

    /** Whether a host lease exists (ACTIVE/STOPPING/pending/finishing). */
    public boolean hasHostBusy() {
        synchronized (this) {
            return currentLease != null || pendingLease != null || (worker != null && worker.isAlive());
        }
    }

    public boolean hasActiveLease() {
        synchronized (this) {
            return currentLease != null && currentLease.state == LEASE_ACTIVE
                    && worker != null && worker.isAlive();
        }
    }

    public boolean isLeaseActive(long generation) {
        synchronized (this) { return isLeaseActiveLocked(generation); }
    }

    /** Generation of the ACTIVE lease, or -1 when there is none. */
    public long activeLeaseGeneration() {
        synchronized (this) {
            if (currentLease != null && currentLease.state == LEASE_ACTIVE) return currentLease.generation;
            return -1L;
        }
    }

    /** True when the queue will deliver onWorkerExited(generation) after the worker leaves. */
    public boolean willWorkerExitNotify(long generation) {
        synchronized (this) {
            return currentLease != null
                    && currentLease.generation == generation
                    && (currentLease.state == LEASE_ACTIVE || currentLease.state == LEASE_STOPPING)
                    && worker != null && worker.isAlive();
        }
    }

    /** Best-effort stop when a service is destroyed or times out, even if its local gen was lost. */
    public void requestHostStopForHost(int hostType, int reason) {
        long gen = -1;
        synchronized (this) {
            if (currentLease != null && currentLease.hostType == hostType
                    && (currentLease.state == LEASE_ACTIVE || currentLease.state == LEASE_STOPPING)) {
                gen = currentLease.generation;
            } else if (pendingLease != null && pendingLease.hostType == hostType) {
                gen = pendingLease.generation;
            }
        }
        if (gen >= 0) requestHostStop(gen, reason);
    }

    /**
     * Host destruction/timeout: abort both the current and any pending lease of this host type.
     * No new worker is promoted after this; the queue and partial files stay persisted for an
     * explicit user resume. onDestroy/onTimeout call this as best-effort cleanup only.
     */
    public void onHostDestroyed(int hostType, int reason) {
        TransferToken toAbort = null;
        synchronized (this) {
            if (pendingLease != null && pendingLease.hostType == hostType) {
                pendingLease.state = LEASE_ENDED;
                pendingLease.stopReason = reason;
                pendingLease = null;
            }
            HostLease l = currentLease;
            if (l != null && l.hostType == hostType) {
                l.stopReason = reason;
                l.autoRetry = false;
                if (l.state == LEASE_ACTIVE || l.state == LEASE_STOPPING) {
                    l.state = LEASE_STOPPING;
                    TransferToken tok = currentTransfer;
                    if (tok != null && tok.generation == l.generation) {
                        if (tok.stopIntent == STOP_INTENT_NONE) tok.stopReason = reason;
                        tok.abortRequested = true;
                        toAbort = tok;
                    }
                }
            }
            notifyAll();
        }
        if (toAbort != null) toAbort.control.abort();
    }

    public void persistState() {
        persist();
    }

    /**
     * Estimated remaining bytes of all runnable items whose total size is known, or -1 if no
     * known total remains. Never fabricates a size for unknown items.
     */
    public long estimateRemainingBytes() {
        synchronized (this) {
            return estimateRemainingLocked(null, 0, -1);
        }
    }

    private long estimateRemainingLocked(DownloadItem current, long currentBytes, long currentTotal) {
        long sum = 0;
        for (DownloadItem it : items) {
            if (it == null) continue;
            long total = -1;
            long done = 0;
            if (it == current) {
                total = currentTotal > 0 ? currentTotal : it.total;
                done = currentBytes;
            } else if (it.state == DownloadItem.WAITING || it.state == DownloadItem.DOWNLOADING) {
                total = it.total;
                if (total > 0) {
                    try {
                        File f = fileFor(ctx, it.titleKey, it.titleName, it.epIndex);
                        if (f.exists()) done = f.length();
                    } catch (Throwable ignored) {}
                }
            }
            if (total > 0 && total > done) sum += total - done;
        }
        return sum > 0 ? sum : -1;
    }

    /** Wakes the single worker when new work arrives during an active host session. */
    public void wakeWorker() {
        synchronized (this) { notifyAll(); }
    }

    private boolean isLeaseActiveLocked(long generation) {
        return currentLease != null
                && currentLease.generation == generation
                && currentLease.state == LEASE_ACTIVE
                && worker != null
                && worker.isAlive()
                && workerGeneration == generation;
    }

    private boolean isTransferActiveLocked(TransferToken token) {
        return token != null
                && !token.finalized.get()
                && !token.abortRequested
                && !token.control.isAborted()
                && currentTransfer == token
                && isLeaseActiveLocked(token.generation);
    }

    // ------------------------------------------------------------ host lease protocol

    public LeaseResult acquireLease(int hostType, HostCallback callback) {
        synchronized (this) {
            if (restoredNeedsResume) return new LeaseResult(LEASE_NO_WORK, null);
            if (pendingLease != null) return new LeaseResult(LEASE_BUSY, null);
            if (currentLease != null) {
                if (currentLease.state == LEASE_STOPPING) {
                    if (paused || !hasRunnableLocked()) return new LeaseResult(LEASE_NO_WORK, null);
                    HostLease p = new HostLease(nextGenerationLocked(), hostType, callback,
                            LEASE_WAITING_FOR_OLD_WORKER);
                    pendingLease = p;
                    return new LeaseResult(LEASE_PENDING, p);
                }
                if (currentLease.state == LEASE_ACTIVE) {
                    return new LeaseResult(LEASE_BUSY_ACTIVE, null);
                }
                return new LeaseResult(LEASE_BUSY, null);
            }
            if (worker != null && worker.isAlive()) return new LeaseResult(LEASE_BUSY, null);
            if (paused || !hasRunnableLocked()) return new LeaseResult(LEASE_NO_WORK, null);
            HostLease l = new HostLease(nextGenerationLocked(), hostType, callback, LEASE_ACTIVE);
            currentLease = l;
            return new LeaseResult(LEASE_STARTED, l);
        }
    }

    /**
     * Defensive handoff for an anomalous duplicate onStartJob with different params while ACTIVE.
     * Stops the old worker, keeps the new execution as pending and never runs two workers.
     */
    public LeaseResult acquireReplacementLease(int hostType, HostCallback callback, long oldGeneration) {
        TransferToken toAbort = null;
        LeaseResult res;
        synchronized (this) {
            if (currentLease == null || currentLease.generation != oldGeneration
                    || currentLease.state != LEASE_ACTIVE) {
                return acquireLease(hostType, callback);
            }
            if (pendingLease != null) return new LeaseResult(LEASE_BUSY, null);
            currentLease.state = LEASE_STOPPING;
            currentLease.stopIntent = STOP_INTENT_NONE;
            currentLease.stopReason = REASON_SUPERSEDED;
            TransferToken tok = currentTransfer;
            if (tok != null && tok.generation == oldGeneration) {
                if (tok.stopIntent == STOP_INTENT_NONE) {
                    tok.stopIntent = STOP_INTENT_NONE;
                    tok.stopReason = REASON_SUPERSEDED;
                }
                tok.abortRequested = true;
                toAbort = tok;
            }
            HostLease p = new HostLease(nextGenerationLocked(), hostType, callback,
                    LEASE_WAITING_FOR_OLD_WORKER);
            pendingLease = p;
            res = new LeaseResult(LEASE_PENDING, p);
            notifyAll();
        }
        if (toAbort != null) toAbort.control.abort();
        return res;
    }

    /** Starts the worker for a freshly acquired ACTIVE lease (after the host set its notification). */
    public boolean activateLease(long generation) {
        synchronized (this) {
            if (currentLease == null || currentLease.generation != generation
                    || currentLease.state != LEASE_ACTIVE) return false;
            if (worker != null && worker.isAlive()) return false;
            if (!startWorkerLocked(generation)) {
                // Never leave an ACTIVE lease without a worker blocking the queue forever.
                currentLease.state = LEASE_ENDED;
                currentLease.stopReason = REASON_HOST_DESTROYED;
                return false;
            }
            return true;
        }
    }

    /**
     * Host calls this after jobFinished()/stopSelf() released the old execution, i.e. after
     * onWorkerExited(generation). Only here is the stop barrier opened: a pending lease is
     * promoted and its worker starts (or the queue becomes idle with no host).
     */
    public void releaseLease(long generation) {
        boolean released = false;
        boolean allowRetry = true;
        HostLease noWorkerLease = null;
        synchronized (this) {
            if (currentLease != null && currentLease.generation == generation
                    && currentLease.state == LEASE_ENDED) {
                HostLease ended = currentLease;
                allowRetry = ended.autoRetry
                        && ended.stopReason != REASON_HOST_DESTROYED
                        && ended.stopReason != REASON_HOST_TIMEOUT;
                HostLease p = pendingLease;
                if (p != null && p.state == LEASE_WAITING_FOR_OLD_WORKER) {
                    pendingLease = null;
                    if (!restoredNeedsResume && !paused && hasRunnableLocked()) {
                        // This is a new execution already accepted by the host while the old
                        // worker was STOPPING; promote it only after the old worker exited.
                        p.state = LEASE_ACTIVE;
                        currentLease = p;
                        if (!startWorkerLocked(p.generation)) {
                            // Worker thread failed to start: finish this pending handle once.
                            p.state = LEASE_ENDED;
                            p.stopReason = REASON_HOST_DESTROYED;
                            currentLease = null;
                            noWorkerLease = p;
                        }
                    } else {
                        currentLease = null;
                        // Accepted execution has no runnable work anymore:
                        // let its host finish this handle once.
                        noWorkerLease = p;
                    }
                } else {
                    currentLease = null;
                }
                released = true;
            }
            notifyAll();
        }
        if (released) {
            if (noWorkerLease != null && noWorkerLease.callback != null) {
                final HostCallback cb = noWorkerLease.callback;
                final long gen = noWorkerLease.generation;
                postMain(new Runnable() {
                    @Override public void run() {
                        try { cb.onWorkerExited(gen); } catch (Throwable ignored) {}
                    }
                });
            }
            notifyListeners();
            if (allowRetry) DownloadScheduler.onHostReleased(ctx);
            else DownloadScheduler.cancelPendingStart();
        }
    }

    /**
     * System stop, pause/cancel stop or host destruction. Never changes item state or deletes a partial:
     * only marks the lease STOPPING and aborts the network stream. The owner worker finalizes.
     */
    public boolean requestHostStop(long generation, int reason) {
        TransferToken toAbort = null;
        synchronized (this) {
            if (pendingLease != null && pendingLease.generation == generation) {
                pendingLease.state = LEASE_ENDED;
                pendingLease.stopReason = reason;
                pendingLease = null;
                notifyAll();
                return true;
            }
            HostLease l = currentLease;
            if (l == null || l.generation != generation) return false;
            if (l.state == LEASE_ACTIVE || l.state == LEASE_STOPPING) {
                l.state = LEASE_STOPPING;
                l.stopReason = reason;
                // Auto-reschedule decisions for Android stop reasons belong to onStopJob's
                // return value (and any queued requestStart is only run after this worker
                // actually exits via releaseLease). autoRetry is disabled by host destruction.
                TransferToken tok = currentTransfer;
                if (tok != null && tok.generation == generation) {
                    if (tok.stopIntent == STOP_INTENT_NONE) tok.stopReason = reason;
                    tok.abortRequested = true;
                    toAbort = tok;
                }
            }
            notifyAll();
        }
        if (toAbort != null) toAbort.control.abort();
        return true;
    }

    private static int stopIntentRank(int stopIntent) {
        switch (stopIntent) {
            case STOP_CANCEL_ALL: return 4;
            case STOP_CANCEL_ITEM: return 3;
            case STOP_PAUSE: return 2;
            case STOP_PAUSE_ITEM: return 1;
            default: return 0;
        }
    }

    /** Cancels a not-yet-finalized pause abort so the transfer finalizes back to WAITING. */
    private void clearPauseIntentLocked(int itemId, boolean includeItemPause) {
        TransferToken tok = currentTransfer;
        if (tok == null || !tok.abortRequested) return;
        if (tok.stopIntent == STOP_PAUSE
                || (includeItemPause && tok.stopIntent == STOP_PAUSE_ITEM
                    && (itemId <= 0 || tok.itemId == itemId))) {
            tok.stopIntent = STOP_INTENT_NONE;
            tok.stopReason = 0;
        }
    }

    private void markTokenStopLocked(TransferToken tok, int stopIntent, int reason) {
        if (tok == null) return;
        // A stronger explicit action (cancel beats pause, cancel-all beats pause) wins.
        if (tok.stopIntent != STOP_INTENT_NONE
                && stopIntentRank(stopIntent) < stopIntentRank(tok.stopIntent)) {
            return;
        }
        tok.stopIntent = stopIntent;
        tok.stopReason = reason;
        tok.abortRequested = true;
        HostLease l = currentLease;
        if (l != null && l.generation == tok.generation
                && (l.state == LEASE_ACTIVE || l.state == LEASE_STOPPING)) {
            l.state = LEASE_STOPPING;
            l.stopIntent = stopIntent;
            l.stopReason = reason;
        }
    }

    private long nextGenerationLocked() {
        return ++nextGeneration;
    }

    // ------------------------------------------------------------ worker

    private boolean startWorkerLocked(final long generation) {
        if (worker != null && worker.isAlive()) return false;
        workerGeneration = generation;
        Thread t = new Thread(new Runnable() {
            @Override public void run() { workerLoop(generation); }
        }, "maw-download-worker-" + generation);
        t.setDaemon(false);
        worker = t;
        try {
            t.start();
            return true;
        } catch (Throwable e) {
            worker = null;
            workerGeneration = 0;
            Log.e(TAG, "could not start download worker for gen " + generation, e);
            return false;
        }
    }

    private void workerLoop(final long generation) {
        try {
            while (true) {
                TransferToken token = null;
                DownloadItem item = null;
                synchronized (this) {
                    if (!isLeaseActiveLocked(generation) || paused) break;
                    if (!hasRunnableLocked()) break;
                    long now = System.currentTimeMillis();
                    DownloadItem next = null;
                    long nextWake = Long.MAX_VALUE;
                    for (DownloadItem it : items) {
                        if (it == null || it.state != DownloadItem.WAITING) continue;
                        long dueAt = it.nextAttempt;
                        if (dueAt <= 0 || dueAt <= now) { next = it; break; }
                        if (dueAt < nextWake) nextWake = dueAt;
                    }
                    if (next == null) {
                        if (nextWake == Long.MAX_VALUE) {
                            waitOn(1000L);
                        } else {
                            long ms = Math.max(250L, Math.min(5000L, nextWake - System.currentTimeMillis()));
                            waitOn(ms);
                        }
                        continue;
                    }
                    next.state = DownloadItem.DOWNLOADING;
                    next.speed = 0;
                    item = next;
                    token = new TransferToken(generation, next.id, Thread.currentThread());
                    currentTransfer = token;
                }
                if (token != null && item != null) processTransfer(token, item);
            }
        } finally {
            HostLease endedLease = null;
            synchronized (this) {
                if (worker == Thread.currentThread()) {
                    worker = null;
                    workerGeneration = 0;
                    currentTransfer = null;
                    HostLease cur = currentLease;
                    if (cur != null && cur.generation == generation) {
                        endedLease = cur;
                        // Close the old execution first. A pending lease stays pending and is
                        // promoted only by releaseLease(oldGen) after onWorkerExited(oldGen).
                        if (cur.state == LEASE_ACTIVE || cur.state == LEASE_STOPPING) {
                            cur.state = LEASE_ENDED;
                        }
                    }
                    notifyAll();
                }
            }
            if (endedLease != null) {
                final HostCallback cb = endedLease.callback;
                final long endedGen = endedLease.generation;
                if (cb != null) {
                    postMain(new Runnable() {
                        @Override public void run() {
                            try { cb.onWorkerExited(endedGen); } catch (Throwable ignored) {}
                        }
                    });
                }
            }
        }
    }

    private void waitOn(long ms) {
        try {
            if (ms > 0) wait(ms);
            else wait();
        } catch (InterruptedException ignored) {}
    }

    private void processTransfer(final TransferToken token, final DownloadItem it) {
        final File out;
        try {
            out = fileFor(ctx, it.titleKey, it.titleName, it.epIndex);
        } catch (Exception e) {
            finalizeTransfer(token, it, null, "other", e);
            return;
        }
        synchronized (this) {
            long existing = 0;
            try { existing = out.exists() ? out.length() : 0; } catch (Throwable ignored) {}
            token.resumeOffset = existing;
            token.networkBaseline = existing;
            token.networkTransferred = 0;
        }
        try { updateNotification(); } catch (Throwable ignored) {}
        try {
            if (token.abortRequested || !isTransferActiveLocked(token)) {
                finalizeTransfer(token, it, out, "stopped", null);
                return;
            }
            String spaceError = checkFreeSpace(ctx, out, it);
            if (spaceError != null) {
                finalizeTransfer(token, it, out, "space", new IOException(spaceError));
                return;
            }
            Http.download(it.url, out,
                    new Http.OnProgress() {
                        @Override public void onProgress(long bytes, long total) {
                            boolean notify = false;
                            HostCallback netCb = null;
                            long netGeneration = 0;
                            long netTransferred = 0;
                            long netRemaining = -1;
                            synchronized (DownloadQueue.this) {
                                if (!isTransferActiveLocked(token)) return;
                                it.downloaded = bytes;
                                if (total > 0) it.total = total;
                                long now = System.currentTimeMillis();
                                if (it.lastProgress > 0 && now > it.lastProgressTime) {
                                    double dt = (now - it.lastProgressTime) / 1000.0;
                                    if (dt > 0) it.speed = (bytes - it.lastProgress) / dt;
                                }
                                it.lastProgress = bytes;
                                it.lastProgressTime = now;
                                if (now - token.lastNotifMs > NOTIF_THROTTLE_MS) {
                                    token.lastNotifMs = now;
                                    notify = true;
                                }
                                // Actual network bytes transferred in this attempt (resume offset
                                // is local data, not traffic). A 200 restart resets the counter
                                // when the reported position drops below the previous position.
                                if (token.networkBaseline < 0) token.networkBaseline = token.resumeOffset;
                                long delta;
                                if (bytes < token.networkBaseline) {
                                    delta = bytes; // server restarted from zero
                                } else {
                                    delta = bytes - token.networkBaseline;
                                }
                                if (delta > 0) {
                                    token.networkTransferred += delta;
                                    token.networkBaseline = bytes;
                                } else if (bytes >= 0) {
                                    token.networkBaseline = bytes;
                                }
                                HostLease l = currentLease;
                                if (l != null && l.generation == token.generation
                                        && l.state == LEASE_ACTIVE && l.callback != null
                                        && (token.lastNetworkUpdateMs == 0
                                            || now - token.lastNetworkUpdateMs >= NETWORK_UPDATE_MS)) {
                                    token.lastNetworkUpdateMs = now;
                                    netCb = l.callback;
                                    netGeneration = token.generation;
                                    netTransferred = l.transferredBase + token.networkTransferred;
                                    netRemaining = estimateRemainingLocked(it, bytes,
                                            total > 0 ? total : it.total);
                                }
                            }
                            if (notify) {
                                updateNotification();
                                notifyListeners();
                            }
                            if (netCb != null) {
                                final HostCallback cb = netCb;
                                final long gen = netGeneration;
                                final long transferred = netTransferred;
                                final long remaining = netRemaining;
                                postMain(new Runnable() {
                                    @Override public void run() {
                                        try {
                                            cb.onNetworkProgress(gen, transferred, remaining);
                                        } catch (Throwable ignored) {}
                                    }
                                });
                            }
                        }
                    },
                    new Http.PauseCheck() {
                        @Override public boolean shouldContinue() {
                            return isTransferActiveLocked(token) && !paused
                                    && it.state == DownloadItem.DOWNLOADING;
                        }
                    },
                    token.control);
            finalizeTransfer(token, it, out, "returned", null);
        } catch (IOException e) {
            finalizeTransfer(token, it, out, "io", e);
        } catch (Throwable e) {
            finalizeTransfer(token, it, out, "other", e);
        }
    }

    /**
     * Exactly one finalization by the worker thread that owned the transfer, after Http has
     * closed FileOutputStream in its own finally block. Generation gate is not used here:
     * STOPPING must still allow this worker to finish its own stopped transfer.
     */
    private void finalizeTransfer(TransferToken token, DownloadItem it, File out, String outcome, Throwable err) {
        if (Thread.currentThread() != token.ownerThread) return;
        if (!token.finalized.compareAndSet(false, true)) return;
        synchronized (this) {
            if (currentTransfer == token) currentTransfer = null;
            HostLease leaseForToken = currentLease != null && currentLease.generation == token.generation
                    ? currentLease : null;
            if (leaseForToken != null && token.networkTransferred > 0) {
                leaseForToken.transferredBase += token.networkTransferred;
            }

            int intent = token.stopIntent;
            boolean stoppedByLease = currentLease != null
                    && currentLease.generation == token.generation
                    && currentLease.state == LEASE_STOPPING;

            if (intent == STOP_CANCEL_ITEM || intent == STOP_CANCEL_ALL) {
                it.state = DownloadItem.CANCELLED;
                it.speed = 0;
                deletePartial(it);
                items.remove(it);
            } else if (intent == STOP_PAUSE || intent == STOP_PAUSE_ITEM
                    || (paused && it.state == DownloadItem.DOWNLOADING)) {
                it.state = DownloadItem.PAUSED;
                it.speed = 0;
                it.downloaded = safeLength(out, it.downloaded);
            } else if (stoppedByLease || token.abortRequested) {
                it.state = DownloadItem.WAITING;
                it.speed = 0;
                it.nextAttempt = 0;
                it.error = "";
                it.downloaded = safeLength(out, it.downloaded);
            } else if ("space".equals(outcome)) {
                it.state = DownloadItem.ERROR;
                it.speed = 0;
                it.error = err != null && err.getMessage() != null ? err.getMessage() : "Недостаточно свободного места";
            } else if ("returned".equals(outcome)) {
                String validationError = validateDownloadedFile(out, it);
                if (validationError != null) {
                    if (shouldDeleteInvalidDownload(out, it, validationError)) {
                        try { if (out != null && out.exists()) out.delete(); } catch (Exception ignored) {}
                    }
                    it.attempts++;
                    if (it.attempts < MAX_ATTEMPTS) {
                        it.state = DownloadItem.WAITING;
                        it.nextAttempt = System.currentTimeMillis() + (it.attempts * 5000L);
                        it.error = "";
                    } else {
                        it.state = DownloadItem.ERROR;
                        it.error = validationError;
                    }
                } else {
                    it.state = DownloadItem.FINISHED;
                    it.error = "";
                }
            } else if ("io".equals(outcome)) {
                IOException e = (IOException) err;
                it.attempts++;
                if (it.attempts < MAX_ATTEMPTS) {
                    it.state = DownloadItem.WAITING;
                    it.nextAttempt = System.currentTimeMillis() + (it.attempts * 5000L);
                } else {
                    it.state = DownloadItem.ERROR;
                    it.error = Http.friendly(e);
                }
            } else {
                it.state = DownloadItem.ERROR;
                it.speed = 0;
                String m = err == null ? null : err.getMessage();
                it.error = (m == null || m.isEmpty()) ? "Ошибка загрузки" : ("Ошибка: " + m);
            }
            // Critical state transition is committed synchronously while still holding the
            // queue lock, so no stale snapshot can overwrite it and the host is only told
            // about completion after the new state is durable.
            persist();
            notifyAll();
        }
        updateNotification();
        notifyListeners();
    }

    private static long safeLength(File f, long fallback) {
        try {
            if (f != null && f.exists()) return f.length();
        } catch (Throwable ignored) {}
        return fallback;
    }

    // ------------------------------------------------------------ notification (content owner)

    private void postMain(Runnable r) {
        try {
            if (Looper.myLooper() == Looper.getMainLooper()) r.run();
            else mainHandler.post(r);
        } catch (Throwable ignored) {}
    }

    private void updateNotification() {
        HostCallback cb;
        long generation;
        synchronized (this) {
            if (currentLease == null || currentLease.callback == null) return;
            cb = currentLease.callback;
            generation = currentLease.generation;
        }
        final Notification n = buildNotification();
        final HostCallback fcb = cb;
        final long fgen = generation;
        postMain(new Runnable() {
            @Override public void run() {
                try { fcb.onNotification(fgen, n); } catch (Throwable ignored) {}
            }
        });
    }

    /** Builds the single download notification. Hosts only publish it; they do not build content. */
    public Notification buildNotification() {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "AniWorld — загрузки",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Фоновые загрузки аниме");
            nm.createNotificationChannel(ch);
        }
        int total = 0; int done = 0; int running = 0;
        for (DownloadItem it : snapshot()) {
            if (it.state == DownloadItem.CANCELLED) continue;
            total++;
            if (it.state == DownloadItem.FINISHED) done++;
            if (it.state == DownloadItem.DOWNLOADING || it.state == DownloadItem.WAITING) running++;
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(ctx, CHANNEL_ID)
                : new Notification.Builder(ctx);
        b.setSmallIcon(R.drawable.ic_download);
        b.setContentTitle("AniWorld");
        b.setContentText("Загрузки: " + done + " из " + total);
        b.setOngoing(true);
        b.setOnlyAlertOnce(true);
        b.setCategory(Notification.CATEGORY_PROGRESS);
        Intent open = new Intent(ctx, MainActivity.class);
        open.putExtra("open_tab", 5);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        b.setContentIntent(PendingIntent.getActivity(ctx, 0, open, piFlags));

        try {
            Intent pause = new Intent(ctx, DownloadActionReceiver.class).setAction(ACTION_PAUSE);
            PendingIntent pausePi = PendingIntent.getBroadcast(ctx, 1, pause, piFlags);
            b.addAction(new Notification.Action.Builder(R.drawable.ic_pause, "Пауза", pausePi).build());
            Intent cancel = new Intent(ctx, DownloadActionReceiver.class).setAction(ACTION_CANCEL_ALL);
            PendingIntent cancelPi = PendingIntent.getBroadcast(ctx, 2, cancel, piFlags);
            b.addAction(new Notification.Action.Builder(R.drawable.ic_close, "Отменить", cancelPi).build());
        } catch (Throwable ignored) {}
        return b.build();
    }

    private void deletePartial(DownloadItem it) {
        try {
            File f = fileFor(ctx, it.titleKey, it.titleName, it.epIndex);
            if (f.exists() && it.state != DownloadItem.FINISHED) {
                f.delete();
            } else if (f.exists() && it.state == DownloadItem.CANCELLED) {
                f.delete();
            }
        } catch (Exception ignored) {}
        try {
            File lf = new File(dir(ctx), safeName(it.titleKey) + "_ep" + it.epIndex + ".mp4");
            if (lf.exists() && it.state != DownloadItem.FINISHED) lf.delete();
        } catch (Exception ignored) {}
    }

    private void removeItemLocked(DownloadItem it) {
        items.remove(it);
        File f = null;
        try {
            f = fileFor(ctx, it.titleKey, it.titleName, it.epIndex);
        } catch (Exception ignored) {}
        if (f != null && f.exists()) {
            f.delete();
        }
        try {
            File lf = new File(dir(ctx), safeName(it.titleKey) + "_ep" + it.epIndex + ".mp4");
            if (lf.exists()) lf.delete();
        } catch (Exception ignored) {}
    }

    private DownloadItem findLocked(int id) {
        for (DownloadItem it : items) {
            if (it.id == id) return it;
        }
        return null;
    }

    private static boolean isHlsUrl(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(java.util.Locale.ROOT);
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        return u.endsWith(".m3u8") || u.endsWith(".m3u");
    }

    private static String validateDownloadedFile(File out, DownloadItem it) {
        if (out == null || !out.exists()) return "Файл не найден после загрузки";
        long len = out.length();
        if (len <= 0) return "Файл пустой";

        if (it != null && it.total > 0 && len != it.total) {
            return "Неполный файл: получено " + len + " из " + it.total;
        }

        String url = it == null ? null : it.url;
        boolean hls = isHlsUrl(url);

        byte[] head = readHead(out, 512);
        String headText = toAsciiHead(head);

        if (looksLikeHtml(headText)) {
            return "Сервер вернул HTML вместо файла";
        }

        String textPrefix = null;
        if (!hls) {
            textPrefix = readUtf8Prefix(out, 4096).trim();
            if (looksLikeHlsPlaylist(textPrefix)) {
                hls = true;
            }
        }

        if (hls) {
            String text = textPrefix != null ? textPrefix : readUtf8Prefix(out, 4096).trim();
            if (text.isEmpty()) return "Плейлист HLS пустой";
            if (looksLikeHlsPlaylist(text)) {
                return null;
            }
            if (looksLikeHtml(text)) return "Сервер вернул HTML вместо плейлиста";
            return "Файл не похож на HLS плейлист";
        }

        if (len < 1024) return "Файл повреждён или пустой";

        if (hasFtyp(head) || hasWebmEbml(head) || hasMpegTsSync(out) || looksLikeBinary(head)) {
            return null;
        }

        if (len >= 64 * 1024) return null;
        return "Файл повреждён или имеет неизвестный формат";
    }

    private static boolean shouldDeleteInvalidDownload(File out, DownloadItem it, String reason) {
        if (out == null || !out.exists()) return false;
        if (reason == null) return true;
        String r = reason.toLowerCase(java.util.Locale.ROOT);
        if (r.contains("html") || r.contains("плейлист") || r.contains("формат") || r.contains("пуст")) return true;
        if (r.contains("неполный файл")) return true;
        return false;
    }

    private static byte[] readHead(File f, int max) {
        java.io.FileInputStream fis = null;
        try {
            fis = new java.io.FileInputStream(f);
            byte[] buf = new byte[max];
            int n = fis.read(buf);
            if (n <= 0) return new byte[0];
            if (n == buf.length) return buf;
            byte[] out = new byte[n];
            System.arraycopy(buf, 0, out, 0, n);
            return out;
        } catch (Exception e) {
            return new byte[0];
        } finally {
            try { if (fis != null) fis.close(); } catch (Throwable ignored) {}
        }
    }

    private static String readUtf8Prefix(File f, int max) {
        byte[] b = readHead(f, max);
        try { return new String(b, "UTF-8"); } catch (Exception e) { return new String(b); }
    }

    private static String toAsciiHead(byte[] b) {
        if (b == null || b.length == 0) return "";
        int n = Math.min(b.length, 256);
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            char c = (char) (b[i] & 0xff);
            if (c == 0) break;
            sb.append(c);
        }
        return sb.toString();
    }

    private static boolean looksLikeHtml(String head) {
        if (head == null) return false;
        String t = head.trim().toLowerCase(java.util.Locale.ROOT);
        return t.startsWith("<!doctype html") || t.startsWith("<html") || t.startsWith("<head") || t.startsWith("<body")
                || t.contains("<html") || t.contains("<!doctype html");
    }

    private static boolean looksLikeHlsPlaylist(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (t.isEmpty()) return false;
        return t.startsWith("#EXTM3U") || t.contains("\n#EXTINF") || t.contains("\n#EXT-X-")
                || t.startsWith("#EXTINF") || t.startsWith("#EXT-X-");
    }

    private static boolean hasFtyp(byte[] b) {
        if (b == null || b.length < 12) return false;
        return b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p';
    }

    private static boolean hasWebmEbml(byte[] b) {
        if (b == null || b.length < 4) return false;
        return (b[0] & 0xff) == 0x1A && (b[1] & 0xff) == 0x45 && (b[2] & 0xff) == 0xDF && (b[3] & 0xff) == 0xA3;
    }

    private static boolean hasMpegTsSync(File f) {
        java.io.FileInputStream fis = null;
        try {
            fis = new java.io.FileInputStream(f);
            byte[] buf = new byte[188 * 3];
            int n = fis.read(buf);
            if (n < 188) return false;
            if ((buf[0] & 0xff) != 0x47) return false;
            if (n >= 189 && (buf[188] & 0xff) != 0x47) return false;
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (fis != null) fis.close(); } catch (Throwable ignored) {}
        }
    }

    private static boolean looksLikeBinary(byte[] b) {
        if (b == null || b.length == 0) return false;
        int printable = 0;
        int total = Math.min(b.length, 256);
        for (int i = 0; i < total; i++) {
            int c = b[i] & 0xff;
            if (c == 0) return true;
            if (c == 9 || c == 10 || c == 13 || (c >= 32 && c < 127)) printable++;
        }
        return printable < total * 0.85;
    }

    // ------------------------------------------------------------ persistence

    private void persist() {
        synchronized (this) {
            try {
                Store.saveDownloads(new ArrayList<>(items));
            } catch (Throwable t) {
                Log.w(TAG, "persist downloads failed", t);
            }
        }
    }
}
