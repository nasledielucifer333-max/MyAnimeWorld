package com.myanimeworld.app.search;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;

/**
 * Search history, short-lived result cache and in-flight request coordinator.
 *
 * <p>This class is pure Java. Android code supplies a persistent HistoryStore
 * and an Executor; tests can supply a memory store, a direct executor and a
 * mutable Clock. A normalized query identifies both cache entries and requests
 * already being executed.</p>
 */
public final class SearchHistory {
    public static final long DEFAULT_TTL_MS = 5 * 60 * 1000L;
    public static final int DEFAULT_HISTORY_LIMIT = 20;
    public static final String EMPTY_QUERY = "EMPTY_QUERY";
    public static final String EMPTY_RESULT = "EMPTY_RESULT";
    public static final String CANCELLED = "CANCELLED";

    public interface Clock {
        long now();
    }

    /** Persistence boundary; implementations may be SharedPreferences or memory. */
    public interface HistoryStore {
        List<String> load();
        void save(List<String> values);
        void clear();
    }

    public interface SearchTask {
        UnifiedSearch.SearchResult execute(String query) throws Exception;
    }

    public interface Callback {
        void onSuccess(UnifiedSearch.SearchResult result, boolean cached);
        void onError(String message);
    }

    /** Memory store useful for previews and plain-JVM tests. */
    public static final class MemoryHistoryStore implements HistoryStore {
        private final List<String> values = new ArrayList<String>();

        @Override public synchronized List<String> load() {
            return new ArrayList<String>(values);
        }

        @Override public synchronized void save(List<String> next) {
            values.clear();
            if (next != null) values.addAll(next);
        }

        @Override public synchronized void clear() {
            values.clear();
        }
    }

    /** Immutable snapshot used to restore the last search when a screen returns. */
    public static final class SessionState {
        public final String query;
        public final UnifiedSearch.SearchResult result;

        public SessionState(String query, UnifiedSearch.SearchResult result) {
            this.query = query == null ? "" : query;
            this.result = result;
        }
    }

    /** Handle for one caller. Cancelling one caller does not cancel other waiters. */
    public static final class Request {
        private final SearchHistory owner;
        private final String key;
        private InFlight flight;
        private volatile boolean done;
        private volatile boolean cancelled;
        private volatile boolean cached;
        private volatile UnifiedSearch.SearchResult result;

        private Request(SearchHistory owner, String key) {
            this.owner = owner;
            this.key = key;
        }

        public void cancel() {
            if (owner != null) owner.cancel(this);
        }

        public boolean isDone() {
            return done;
        }

        public boolean isCancelled() {
            return cancelled;
        }

        public boolean isCached() {
            return cached;
        }

        public String getKey() {
            return key;
        }

        public UnifiedSearch.SearchResult getResult() {
            return result;
        }
    }

    private static final class CacheEntry {
        final UnifiedSearch.SearchResult result;
        final long timestamp;

        CacheEntry(UnifiedSearch.SearchResult result, long timestamp) {
            this.result = result;
            this.timestamp = timestamp;
        }
    }

    private static final class Waiter {
        final Request request;
        final Callback callback;

        Waiter(Request request, Callback callback) {
            this.request = request;
            this.callback = callback;
        }
    }

    private static final class InFlight {
        final String key;
        final String query;
        final SearchTask task;
        final List<Waiter> waiters = new ArrayList<Waiter>();
        volatile boolean cancelled;
        volatile FutureTask<?> future;
        long stateVersion;
        String stateQuery;

        InFlight(String key, String query, SearchTask task) {
            this.key = key;
            this.query = query;
            this.task = task;
        }
    }

    private static final Executor DIRECT_EXECUTOR = new Executor() {
        @Override public void execute(Runnable command) {
            command.run();
        }
    };

    private static final Clock SYSTEM_CLOCK = new Clock() {
        @Override public long now() {
            return System.currentTimeMillis();
        }
    };

    private static final Callback NOOP_CALLBACK = new Callback() {
        @Override public void onSuccess(UnifiedSearch.SearchResult result, boolean cached) {}
        @Override public void onError(String message) {}
    };

    private final HistoryStore store;
    private final Executor executor;
    private final long ttlMillis;
    private final Clock clock;
    private final List<String> history = new ArrayList<String>();
    private final Map<String, CacheEntry> cache = new LinkedHashMap<String, CacheEntry>();
    private final Map<String, InFlight> inFlight = new HashMap<String, InFlight>();
    private String lastQuery = "";
    private UnifiedSearch.SearchResult lastResult;
    private long stateVersion;

    public SearchHistory(HistoryStore store, Executor executor) {
        this(store, executor, DEFAULT_TTL_MS, SYSTEM_CLOCK);
    }

    public SearchHistory(HistoryStore store, Executor executor, long ttlMillis) {
        this(store, executor, ttlMillis, SYSTEM_CLOCK);
    }

    public SearchHistory(HistoryStore store, Executor executor, long ttlMillis, Clock clock) {
        if (ttlMillis < 0) throw new IllegalArgumentException("negative TTL");
        this.store = store == null ? new MemoryHistoryStore() : store;
        this.executor = executor == null ? DIRECT_EXECUTOR : executor;
        this.ttlMillis = ttlMillis;
        this.clock = clock == null ? SYSTEM_CLOCK : clock;
        loadHistory();
    }

    private void loadHistory() {
        try {
            List<String> loaded = store.load();
            if (loaded == null) return;
            for (String value : loaded) addLoaded(value);
        } catch (RuntimeException ignored) {
            // A broken preference store must not make search unavailable.
        }
    }

    private void addLoaded(String value) {
        String display = cleanDisplay(value);
        if (display.isEmpty()) return;
        String key = keyFor(display);
        for (String existing : history) {
            if (keyFor(existing).equals(key)) return;
        }
        history.add(display);
        while (history.size() > DEFAULT_HISTORY_LIMIT) history.remove(history.size() - 1);
    }

    /** Recent queries, newest first, as a defensive copy. */
    public synchronized List<String> history() {
        return new ArrayList<String>(history);
    }

    public synchronized String lastQuery() {
        return lastQuery;
    }

    public synchronized SessionState lastState() {
        return new SessionState(lastQuery, lastResult);
    }

    /** Clears persistent and in-memory history, but leaves the independent cache intact. */
    public void clearHistory() {
        synchronized (this) {
            history.clear();
            lastQuery = "";
            lastResult = null;
            stateVersion++;
            try {
                store.clear();
            } catch (RuntimeException ignored) {
                // Keep the in-memory clear even if persistence fails.
            }
        }
    }

    public synchronized void clearCache() {
        cache.clear();
    }

    public void clear() {
        clearHistory();
        clearCache();
    }

    public synchronized UnifiedSearch.SearchResult getCached(String query) {
        String key = UnifiedSearch.normalizeQuery(cleanDisplay(query));
        if (key.isEmpty()) return null;
        return cacheGet(key);
    }

    public synchronized void putCached(String query, UnifiedSearch.SearchResult result) {
        String key = UnifiedSearch.normalizeQuery(cleanDisplay(query));
        if (key.isEmpty() || result == null || !value(result.error).isEmpty()) {
            if (!key.isEmpty()) cache.remove(key);
            return;
        }
        cache.put(key, new CacheEntry(result, clock.now()));
    }

    public synchronized void invalidate(String query) {
        String key = UnifiedSearch.normalizeQuery(cleanDisplay(query));
        if (!key.isEmpty()) cache.remove(key);
    }

    public synchronized int cacheSize() {
        long now = clock.now();
        for (Iterator<Map.Entry<String, CacheEntry>> it = cache.entrySet().iterator(); it.hasNext(); ) {
            if (expired(it.next().getValue(), now)) it.remove();
        }
        return cache.size();
    }

    public synchronized int inFlightCount() {
        return inFlight.size();
    }

    /**
     * Executes or joins a query. The returned Request can cancel only this caller;
     * the underlying task is interrupted when its last waiter cancels.
     */
    public Request execute(String rawQuery, SearchTask task, Callback callback) {
        final String display = cleanDisplay(rawQuery);
        final String key = UnifiedSearch.normalizeQuery(display);
        final Callback safeCallback = callback == null ? NOOP_CALLBACK : callback;
        if (key.isEmpty()) {
            Request request = new Request(this, "");
            request.done = true;
            safeCallback.onError(EMPTY_QUERY);
            return request;
        }
        if (task == null) {
            Request request = new Request(this, key);
            request.done = true;
            safeCallback.onError("NULL_TASK");
            return request;
        }

        Request request = new Request(this, key);
        UnifiedSearch.SearchResult hit = null;
        InFlight newFlight = null;
        synchronized (this) {
            addHistory(display);
            long version = ++stateVersion;
            lastQuery = display;
            lastResult = null;
            hit = cacheGet(key);
            if (hit != null) {
                request.done = true;
                request.cached = true;
                request.result = hit;
                lastResult = hit;
            } else {
                InFlight existing = inFlight.get(key);
                if (existing != null && !existing.cancelled) {
                    request.flight = existing;
                    existing.stateVersion = version;
                    existing.stateQuery = display;
                    existing.waiters.add(new Waiter(request, safeCallback));
                } else {
                    newFlight = new InFlight(key, display, task);
                    newFlight.stateVersion = version;
                    newFlight.stateQuery = display;
                    request.flight = newFlight;
                    newFlight.waiters.add(new Waiter(request, safeCallback));
                    inFlight.put(key, newFlight);
                }
            }
        }

        if (hit != null) {
            notifySuccess(safeCallback, hit, true);
            return request;
        }
        if (newFlight != null) schedule(newFlight);
        return request;
    }

    private void schedule(final InFlight flight) {
        FutureTask<Void> future = new FutureTask<Void>(new Runnable() {
            @Override public void run() {
                runFlight(flight);
            }
        }, null);
        flight.future = future;
        if (flight.cancelled) future.cancel(true);
        try {
            executor.execute(future);
        } catch (RuntimeException e) {
            completeFlight(flight, null, messageOf(e));
        }
    }

    private void runFlight(InFlight flight) {
        if (flight.cancelled) return;
        UnifiedSearch.SearchResult result = null;
        String error = null;
        try {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("interrupted");
            result = flight.task.execute(flight.query);
            if (result == null) error = EMPTY_RESULT;
        } catch (Exception e) {
            error = messageOf(e);
        }
        completeFlight(flight, result, error);
    }

    private void completeFlight(InFlight flight, UnifiedSearch.SearchResult result, String error) {
        List<Waiter> waiters;
        boolean cancelled;
        synchronized (this) {
            if (inFlight.get(flight.key) == flight) inFlight.remove(flight.key);
            cancelled = flight.cancelled;
            if (!cancelled && error == null && result != null && value(result.error).isEmpty()) {
                cache.put(flight.key, new CacheEntry(result, clock.now()));
            }
            waiters = new ArrayList<Waiter>(flight.waiters);
            flight.waiters.clear();
            for (Waiter waiter : waiters) {
                waiter.request.done = true;
                if (cancelled) {
                    waiter.request.cancelled = true;
                } else if (error == null) {
                    waiter.request.result = result;
                    waiter.request.cached = false;
                }
            }
            if (!cancelled && flight.stateVersion == stateVersion) {
                lastQuery = flight.stateQuery;
                lastResult = result;
            }
        }
        if (cancelled) return;
        for (Waiter waiter : waiters) {
            if (waiter.request.isCancelled()) continue;
            if (error != null) notifyError(waiter.callback, error);
            else notifySuccess(waiter.callback, result, false);
        }
    }

    private void cancel(Request request) {
        FutureTask<?> toCancel = null;
        synchronized (this) {
            if (request == null || request.done || request.cancelled) return;
            request.cancelled = true;
            request.done = true;
            InFlight flight = request.flight;
            if (flight == null) return;
            for (Iterator<Waiter> it = flight.waiters.iterator(); it.hasNext(); ) {
                if (it.next().request == request) it.remove();
            }
            if (flight.waiters.isEmpty()) {
                flight.cancelled = true;
                if (inFlight.get(flight.key) == flight) inFlight.remove(flight.key);
                toCancel = flight.future;
            }
        }
        if (toCancel != null) toCancel.cancel(true);
    }

    /** Cancels every outstanding caller owned by this coordinator. */
    public void cancelAll() {
        List<Request> requests = new ArrayList<Request>();
        synchronized (this) {
            for (InFlight flight : inFlight.values()) {
                for (Waiter waiter : flight.waiters) requests.add(waiter.request);
            }
        }
        for (Request request : requests) request.cancel();
    }

    private UnifiedSearch.SearchResult cacheGet(String key) {
        CacheEntry entry = cache.get(key);
        if (entry == null) return null;
        if (expired(entry, clock.now())) {
            cache.remove(key);
            return null;
        }
        return entry.result;
    }

    private boolean expired(CacheEntry entry, long now) {
        return ttlMillis == 0 || now - entry.timestamp >= ttlMillis;
    }

    /** Called with the coordinator monitor held by execute(). */
    private void addHistory(String display) {
        String key = keyFor(display);
        for (Iterator<String> it = history.iterator(); it.hasNext(); ) {
            if (keyFor(it.next()).equals(key)) it.remove();
        }
        history.add(0, display);
        while (history.size() > DEFAULT_HISTORY_LIMIT) history.remove(history.size() - 1);
        try {
            store.save(new ArrayList<String>(history));
        } catch (RuntimeException ignored) {
            // The in-memory history remains usable without persistence.
        }
    }

    private static String cleanDisplay(String value) {
        if (value == null) return "";
        String out = value.trim();
        if (out.length() > UnifiedSearch.MAX_QUERY_LENGTH) {
            out = out.substring(0, UnifiedSearch.MAX_QUERY_LENGTH).trim();
        }
        return out;
    }

    private static String keyFor(String value) {
        String display = cleanDisplay(value);
        String normalized = UnifiedSearch.normalizeQuery(display);
        return normalized.isEmpty() ? display.toLowerCase(Locale.ROOT) : normalized;
    }

    private static void notifySuccess(Callback callback, UnifiedSearch.SearchResult result,
                                      boolean cached) {
        try {
            callback.onSuccess(result, cached);
        } catch (RuntimeException ignored) {
            // One screen callback must not break other waiters.
        }
    }

    private static void notifyError(Callback callback, String message) {
        try {
            callback.onError(message);
        } catch (RuntimeException ignored) {
            // See notifySuccess.
        }
    }

    private static String messageOf(Throwable error) {
        if (error == null) return "UNKNOWN_ERROR";
        if (error instanceof InterruptedException) return CANCELLED;
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
