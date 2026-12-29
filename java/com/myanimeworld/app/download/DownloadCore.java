package com.myanimeworld.app.download;

import com.myanimeworld.app.DownloadItem;
import com.myanimeworld.app.storage.PrefStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Pure-Java download queue core. It shares the existing {@code downloads} JSON
 * representation with DownloadQueue/Store, but has no Android or network dependency.
 * A worker can use startNext/updateProgress/complete/fail; persistence is synchronous
 * and a failed commit never replaces the in-memory queue.
 */
public final class DownloadCore {
    public static final String STORAGE_KEY = "downloads";
    public static final int DEFAULT_MAX_ATTEMPTS = 3;
    public static final long DEFAULT_RETRY_BASE_MS = 5000L;

    public static final int QUEUED = DownloadItem.QUEUED;
    public static final int DOWNLOADING = DownloadItem.DOWNLOADING;
    public static final int PAUSED = DownloadItem.PAUSED;
    public static final int COMPLETED = DownloadItem.COMPLETED;
    public static final int FAILED = DownloadItem.FAILED;
    public static final int CANCELLED = DownloadItem.CANCELLED;

    private static final Map<Object, SharedState> SHARED_STATES =
            Collections.synchronizedMap(new WeakHashMap<Object, SharedState>());

    private final PrefStore store;
    private final int maxAttempts;
    private final long retryBaseMs;
    private final SharedState shared;
    private List<DownloadItem> items;

    private static final class SharedState {
        boolean restoredNeedsResume;
    }

    private static SharedState sharedState(PrefStore store) {
        Object identity = store;
        if (store instanceof PrefStore.StorageIdentity) {
            Object storageIdentity = ((PrefStore.StorageIdentity) store).storageIdentity();
            if (storageIdentity != null) identity = storageIdentity;
        }
        synchronized (SHARED_STATES) {
            SharedState state = SHARED_STATES.get(identity);
            if (state == null) {
                state = new SharedState();
                SHARED_STATES.put(identity, state);
            }
            return state;
        }
    }

    public DownloadCore(PrefStore store) throws Exception {
        this(store, DEFAULT_MAX_ATTEMPTS, DEFAULT_RETRY_BASE_MS);
    }

    public DownloadCore(PrefStore store, int maxAttempts, long retryBaseMs) throws Exception {
        if (store == null) throw new IllegalArgumentException("store is required");
        if (maxAttempts <= 0) throw new IllegalArgumentException("maxAttempts must be positive");
        if (retryBaseMs < 0) throw new IllegalArgumentException("retryBaseMs must be non-negative");
        this.store = store;
        this.maxAttempts = maxAttempts;
        this.retryBaseMs = retryBaseMs;
        this.shared = sharedState(store);
        synchronized (shared) {
            items = loadItems();
            recover();
        }
    }

    /** Human-readable Stage VI state name, useful for UI adapters and logs. */
    public static String stateName(int state) {
        switch (state) {
            case QUEUED: return "QUEUED";
            case DOWNLOADING: return "DOWNLOADING";
            case PAUSED: return "PAUSED";
            case COMPLETED: return "COMPLETED";
            case FAILED: return "FAILED";
            case CANCELLED: return "CANCELLED";
            default: return "UNKNOWN";
        }
    }

    public List<DownloadItem> snapshot() {
        synchronized (shared) {
            reloadFromStore();
            return copies(items);
        }
    }

    public List<DownloadItem> list() {
        synchronized (shared) {
            return snapshot();
        }
    }

    public DownloadItem get(int id) {
        synchronized (shared) {
            reloadFromStore();
            DownloadItem item = find(items, id);
            return item == null ? null : copyOf(item);
        }
    }

    /**
     * Adds an item unless a job with the same title/episode identity already exists.
     * Failed and cancelled identities may be enqueued again, matching DownloadQueue;
     * completed jobs remain deduplicated.
     */
    public DownloadItem enqueue(DownloadItem source) {
        synchronized (shared) {
            reloadFromStore();
            if (source == null) throw new IllegalArgumentException("download item is required");
            if (value(source.titleKey).isEmpty() && value(source.url).isEmpty()
                    && value(source.sid).isEmpty()) {
                throw new IllegalArgumentException("title, URL or sid is required");
            }
            String identity = identity(source);
            for (DownloadItem existing : items) {
                if (existing.state != CANCELLED && existing.state != FAILED
                        && identity(existing).equals(identity)) {
                    return copyOf(existing);
                }
            }
            DownloadItem item = copyOf(source);
            item.id = nextId(items);
            item.state = QUEUED;
            item.speed = 0;
            item.nextAttempt = 0;
            item.error = "";
            item.attempts = 0;
            List<DownloadItem> candidate = copies(items);
            candidate.add(item);
            commit(candidate);
            return copyOf(item);
        }
    }

    public DownloadItem add(DownloadItem item) {
        synchronized (shared) {
            return enqueue(item);
        }
    }

    /** Starts the first due queued item, or returns null when none is runnable. */
    public DownloadItem startNext(long nowMs) {
        synchronized (shared) {
            reloadFromStore();
            if (shared.restoredNeedsResume || nowMs < 0 || hasDownloading()) return null;
            for (DownloadItem item : items) {
                if (item.state == QUEUED && (item.nextAttempt <= 0 || item.nextAttempt <= nowMs)) {
                    return startInternal(item.id);
                }
            }
            return null;
        }
    }

    public DownloadItem start(int id) {
        synchronized (shared) {
            reloadFromStore();
            if (shared.restoredNeedsResume) throw new IllegalStateException("explicit resume required");
            return startInternal(id);
        }
    }

    private DownloadItem startInternal(int id) {
        DownloadItem item = find(items, id);
        if (item == null) throw new IllegalArgumentException("download not found: " + id);
        if (item.state == DOWNLOADING) return copyOf(item);
        if (item.state != QUEUED) throw new IllegalStateException("only queued item can start");
        if (hasDownloading()) throw new IllegalStateException("another download is active");
        List<DownloadItem> candidate = copies(items);
        DownloadItem target = find(candidate, id);
        target.state = DOWNLOADING;
        target.speed = 0;
        target.nextAttempt = 0;
        target.error = "";
        commit(candidate);
        return copyOf(target);
    }

    public DownloadItem pause(int id) {
        synchronized (shared) {
            reloadFromStore();
            DownloadItem item = find(items, id);
            if (item == null) throw new IllegalArgumentException("download not found: " + id);
            if (item.state != QUEUED && item.state != DOWNLOADING) return copyOf(item);
            List<DownloadItem> candidate = copies(items);
            DownloadItem target = find(candidate, id);
            target.state = PAUSED;
            target.speed = 0;
            commit(candidate);
            return copyOf(target);
        }
    }

    /** Explicitly resumes an item and releases the recovery gate. */
    public DownloadItem resume(int id) {
        synchronized (shared) {
            reloadFromStore();
            DownloadItem item = find(items, id);
            if (item == null) throw new IllegalArgumentException("download not found: " + id);
            boolean recoveredQueued = item.state == QUEUED && shared.restoredNeedsResume;
            if (item.state != PAUSED && item.state != FAILED && !recoveredQueued) return copyOf(item);
            List<DownloadItem> candidate = copies(items);
            DownloadItem target = find(candidate, id);
            target.state = QUEUED;
            target.error = "";
            target.nextAttempt = 0;
            target.speed = 0;
            commit(candidate);
            shared.restoredNeedsResume = false;
            return copyOf(target);
        }
    }

    public DownloadItem retry(int id) {
        synchronized (shared) {
            reloadFromStore();
            DownloadItem item = find(items, id);
            if (item == null) throw new IllegalArgumentException("download not found: " + id);
            if (item.state != FAILED) return copyOf(item);
            List<DownloadItem> candidate = copies(items);
            DownloadItem target = find(candidate, id);
            target.state = QUEUED;
            target.attempts = 0;
            target.error = "";
            target.nextAttempt = 0;
            target.speed = 0;
            commit(candidate);
            shared.restoredNeedsResume = false;
            return copyOf(target);
        }
    }

    public DownloadItem updateProgress(int id, long downloaded, long total) {
        synchronized (shared) {
            reloadFromStore();
            if (downloaded < 0 || total < -1) throw new IllegalArgumentException("invalid progress");
            DownloadItem item = find(items, id);
            if (item == null) throw new IllegalArgumentException("download not found: " + id);
            if (item.state != DOWNLOADING) throw new IllegalStateException("item is not downloading");
            if (total >= 0 && downloaded > total) throw new IllegalArgumentException("downloaded exceeds total");
            List<DownloadItem> candidate = copies(items);
            DownloadItem target = find(candidate, id);
            target.downloaded = downloaded;
            target.total = total;
            commit(candidate);
            return copyOf(target);
        }
    }

    public DownloadItem complete(int id) {
        synchronized (shared) {
            reloadFromStore();
            DownloadItem item = find(items, id);
            if (item == null) throw new IllegalArgumentException("download not found: " + id);
            return completeInternal(id, item.downloaded, item.total);
        }
    }

    public DownloadItem complete(int id, long downloaded, long total) {
        synchronized (shared) {
            reloadFromStore();
            return completeInternal(id, downloaded, total);
        }
    }

    private DownloadItem completeInternal(int id, long downloaded, long total) {
        if (downloaded < 0 || total < -1) throw new IllegalArgumentException("invalid progress");
        if (total >= 0 && downloaded > total) throw new IllegalArgumentException("downloaded exceeds total");
        DownloadItem item = find(items, id);
        if (item == null) throw new IllegalArgumentException("download not found: " + id);
        if (item.state == COMPLETED) return copyOf(item);
        if (item.state != DOWNLOADING) throw new IllegalStateException("only downloading item can complete");
        List<DownloadItem> candidate = copies(items);
        DownloadItem target = find(candidate, id);
        target.state = COMPLETED;
        target.downloaded = downloaded;
        target.total = total;
        target.speed = 0;
        target.error = "";
        target.nextAttempt = 0;
        commit(candidate);
        clearRecoveryGateIfEmpty();
        return copyOf(target);
    }

    /** Marks a permanent failure without consuming a retry. */
    public DownloadItem fail(int id, String error) {
        synchronized (shared) {
            reloadFromStore();
            DownloadItem item = find(items, id);
            if (item == null) throw new IllegalArgumentException("download not found: " + id);
            if (item.state == COMPLETED || item.state == CANCELLED) return copyOf(item);
            List<DownloadItem> candidate = copies(items);
            DownloadItem target = find(candidate, id);
            target.state = FAILED;
            target.error = value(error);
            target.speed = 0;
            target.nextAttempt = 0;
            commit(candidate);
            clearRecoveryGateIfEmpty();
            return copyOf(target);
        }
    }

    /** Records a retryable failure with linear backoff and a hard attempt limit. */
    public DownloadItem recordFailure(int id, String error, long nowMs) {
        synchronized (shared) {
            return recordFailure(id, error, true, nowMs);
        }
    }

    public DownloadItem recordFailure(int id, String error, boolean retryable, long nowMs) {
        synchronized (shared) {
            reloadFromStore();
            if (nowMs < 0) throw new IllegalArgumentException("nowMs must be non-negative");
            DownloadItem item = find(items, id);
            if (item == null) throw new IllegalArgumentException("download not found: " + id);
            if (item.state == COMPLETED || item.state == CANCELLED) return copyOf(item);
            if (item.state != DOWNLOADING) throw new IllegalStateException("only downloading item can fail");
            List<DownloadItem> candidate = copies(items);
            DownloadItem target = find(candidate, id);
            target.attempts++;
            target.error = value(error);
            target.speed = 0;
            if (retryable && target.attempts < maxAttempts) {
                target.state = QUEUED;
                target.nextAttempt = nextAttempt(nowMs, target.attempts);
            } else {
                target.state = FAILED;
                target.nextAttempt = 0;
            }
            commit(candidate);
            clearRecoveryGateIfEmpty();
            return copyOf(target);
        }
    }

    public DownloadItem cancel(int id) {
        synchronized (shared) {
            reloadFromStore();
            DownloadItem item = find(items, id);
            if (item == null) throw new IllegalArgumentException("download not found: " + id);
            if (item.state == CANCELLED || item.state == COMPLETED) return copyOf(item);
            List<DownloadItem> candidate = copies(items);
            DownloadItem target = find(candidate, id);
            target.state = CANCELLED;
            target.speed = 0;
            target.nextAttempt = 0;
            commit(candidate);
            clearRecoveryGateIfEmpty();
            return copyOf(target);
        }
    }

    /** Removes a non-active queue entry. Active transfers must be cancelled first. */
    public DownloadItem remove(int id) {
        synchronized (shared) {
            reloadFromStore();
            DownloadItem item = find(items, id);
            if (item == null) throw new IllegalArgumentException("download not found: " + id);
            if (item.state == DOWNLOADING) throw new IllegalStateException("cancel download before remove");
            List<DownloadItem> candidate = copies(items);
            for (int i = 0; i < candidate.size(); i++) {
                if (candidate.get(i).id == id) {
                    candidate.remove(i);
                    break;
                }
            }
            commit(candidate);
            clearRecoveryGateIfEmpty();
            return copyOf(item);
        }
    }

    /** Restores an entry after a compensating delete failure. */
    void restore(int index, DownloadItem item, boolean waitingForUserResume) {
        synchronized (shared) {
            reloadFromStore();
            if (item == null) throw new IllegalArgumentException("download item is required");
            if (find(items, item.id) == null) {
                List<DownloadItem> candidate = copies(items);
                int at = Math.max(0, Math.min(index, candidate.size()));
                candidate.add(at, copyOf(item));
                commit(candidate);
            }
            shared.restoredNeedsResume = waitingForUserResume;
        }
    }

    /** Explicit user resume after process death; never starts a transfer by itself. */
    public void resumeAll() {
        synchronized (shared) {
            reloadFromStore();
            List<DownloadItem> candidate = copies(items);
            boolean changed = false;
            for (DownloadItem item : candidate) {
                if (item.state == PAUSED) {
                    item.state = QUEUED;
                    item.error = "";
                    item.nextAttempt = 0;
                    item.speed = 0;
                    changed = true;
                } else if (item.state == QUEUED && item.nextAttempt != 0) {
                    item.nextAttempt = 0;
                    changed = true;
                }
            }
            if (changed) commit(candidate);
            shared.restoredNeedsResume = false;
        }
    }

    public boolean isWaitingForUserResume() {
        synchronized (shared) {
            reloadFromStore();
            return shared.restoredNeedsResume;
        }
    }

    public boolean hasResumableWork() {
        synchronized (shared) {
            reloadFromStore();
            for (DownloadItem item : items) if (isActive(item.state)) return true;
            return false;
        }
    }

    public boolean hasRunnableWork() {
        synchronized (shared) {
            reloadFromStore();
            if (shared.restoredNeedsResume) return false;
            for (DownloadItem item : items) {
                if (item.state == QUEUED || item.state == DOWNLOADING) return true;
            }
            return false;
        }
    }

    private void clearRecoveryGateIfEmpty() {
        if (!shared.restoredNeedsResume) return;
        for (DownloadItem item : items) if (isActive(item.state)) return;
        shared.restoredNeedsResume = false;
    }

    private void recover() throws Exception {
        List<DownloadItem> candidate = copies(items);
        boolean changed = false;
        boolean resumable = false;
        for (DownloadItem item : candidate) {
            if (item.state == DOWNLOADING) {
                item.state = QUEUED;
                item.speed = 0;
                item.nextAttempt = 0;
                changed = true;
            }
            if (isActive(item.state)) resumable = true;
        }
        if (changed) commit(candidate);
        shared.restoredNeedsResume = resumable;
    }

    /** Reloads the latest committed queue without repeating process recovery. */
    private void reloadFromStore() {
        try {
            items = loadItems();
            clearRecoveryGateIfEmpty();
        } catch (Exception e) {
            throw new IllegalStateException("Could not load downloads", e);
        }
    }

    private List<DownloadItem> loadItems() throws Exception {
        String raw = store.getString(STORAGE_KEY, "");
        if (raw == null || raw.trim().isEmpty()) return new ArrayList<DownloadItem>();
        try {
            String trimmed = raw.trim();
            JSONArray array;
            if (trimmed.startsWith("[")) {
                array = new JSONArray(trimmed);
            } else {
                JSONObject root = new JSONObject(trimmed);
                array = root.optJSONArray("items");
                if (array == null) array = root.optJSONArray("downloads");
                if (array == null) throw new Exception("missing downloads array");
            }
            List<DownloadItem> out = new ArrayList<DownloadItem>();
            for (int i = 0; i < array.length(); i++) {
                Object value = array.opt(i);
                if (value == null || value == JSONObject.NULL) continue;
                if (!(value instanceof JSONObject)) throw new Exception("invalid download item at " + i);
                out.add(DownloadItem.fromJson((JSONObject) value));
            }
            return out;
        } catch (Exception e) {
            throw new Exception("Could not load downloads", e);
        }
    }

    private void commit(List<DownloadItem> candidate) {
        write(candidate);
        items = candidate;
    }

    private void write(List<DownloadItem> candidate) {
        JSONArray array = new JSONArray();
        if (candidate != null) for (DownloadItem item : candidate) {
            if (item != null) array.put(item.toJson());
        }
        if (!store.edit().putString(STORAGE_KEY, array.toString()).commit()) {
            throw new IllegalStateException("Could not save downloads");
        }
    }

    private long nextAttempt(long nowMs, int attempt) {
        if (retryBaseMs == 0 || attempt <= 0) return nowMs;
        if (retryBaseMs > Long.MAX_VALUE / attempt) return Long.MAX_VALUE;
        long delay = retryBaseMs * attempt;
        if (nowMs > Long.MAX_VALUE - delay) return Long.MAX_VALUE;
        return nowMs + delay;
    }

    private boolean hasDownloading() {
        for (DownloadItem item : items) if (item.state == DOWNLOADING) return true;
        return false;
    }

    private static boolean isActive(int state) {
        return state == QUEUED || state == DOWNLOADING || state == PAUSED;
    }

    private static String identity(DownloadItem item) {
        String base = value(item.titleKey);
        if (base.isEmpty()) base = value(item.url);
        if (base.isEmpty()) base = value(item.sid);
        if (item.epIndex > 0) return base + "#" + item.epIndex;
        if (!value(item.sid).isEmpty()) return base + "#sid:" + item.sid;
        return base;
    }

    private static int nextId(List<DownloadItem> input) {
        int max = 0;
        for (DownloadItem item : input) if (item.id > max) max = item.id;
        return max + 1;
    }

    private static DownloadItem find(List<DownloadItem> input, int id) {
        for (DownloadItem item : input) if (item.id == id) return item;
        return null;
    }

    private static List<DownloadItem> copies(List<DownloadItem> input) {
        List<DownloadItem> out = new ArrayList<DownloadItem>();
        if (input != null) for (DownloadItem item : input) {
            if (item != null) out.add(copyOf(item));
        }
        return out;
    }

    private static DownloadItem copyOf(DownloadItem in) {
        if (in == null) return null;
        DownloadItem out = new DownloadItem();
        out.id = in.id;
        out.titleKey = in.titleKey;
        out.titleName = in.titleName;
        out.poster = in.poster;
        out.epIndex = in.epIndex;
        out.epLabel = in.epLabel;
        out.sid = in.sid;
        out.url = in.url;
        out.state = in.state;
        out.downloaded = in.downloaded;
        out.total = in.total;
        out.speed = in.speed;
        out.attempts = in.attempts;
        out.error = in.error;
        out.nextAttempt = in.nextAttempt;
        out.lastProgress = in.lastProgress;
        out.lastProgressTime = in.lastProgressTime;
        return out;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
