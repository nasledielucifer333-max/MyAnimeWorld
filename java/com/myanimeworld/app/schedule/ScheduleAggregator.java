package com.myanimeworld.app.schedule;

import com.myanimeworld.app.matching.MatchProfile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Async-capable schedule aggregation over independent source gateways.
 *
 * <p>No Android or ReleaseChecker dependency is introduced. A gateway returns
 * raw ScheduleItems; the aggregator isolates failures, retains last known
 * snapshots for partial results, conservatively deduplicates episodes and
 * records conflicting confirmed dates instead of choosing one arbitrarily.</p>
 */
public final class ScheduleAggregator {
    public static final long DEFAULT_TTL_MS = 5 * 60 * 1000L;
    public static final long DEFAULT_MIN_INTERVAL_MS = 1000L;

    public interface SourceGateway {
        String sourceId();
        List<ScheduleItem> load() throws Exception;
    }

    public interface Callback {
        void onResult(AggregateResult result);
    }

    public interface Clock {
        long now();
    }

    public static final class SourceError {
        public final String sourceId;
        public final String message;

        SourceError(String sourceId, String message) {
            this.sourceId = value(sourceId);
            this.message = value(message);
        }
    }

    public static final class SourceOutcome {
        public final String sourceId;
        public final boolean success;
        public final boolean cached;
        public final int itemCount;
        public final String error;

        SourceOutcome(String sourceId, boolean success, boolean cached, int itemCount, String error) {
            this.sourceId = value(sourceId);
            this.success = success;
            this.cached = cached;
            this.itemCount = itemCount;
            this.error = value(error);
        }
    }

    public static final class Conflict {
        public final String key;
        public final List<String> sources;
        public final List<Long> releaseTimesMs;
        public final List<ScheduleItem> items;

        Conflict(String key, List<String> sources, List<Long> releaseTimesMs,
                 List<ScheduleItem> items) {
            this.key = value(key);
            this.sources = new ArrayList<String>(sources);
            this.releaseTimesMs = new ArrayList<Long>(releaseTimesMs);
            this.items = copyItems(items);
        }
    }

    public static final class AggregateResult {
        public final List<ScheduleItem> items;
        public final List<SourceError> errors;
        public final List<Conflict> conflicts;
        public final List<SourceOutcome> sources;
        public final Map<String, List<ScheduleItem>> origins;
        public final boolean stale;
        public final boolean fromCache;

        AggregateResult(List<ScheduleItem> items, List<SourceError> errors,
                        List<Conflict> conflicts, List<SourceOutcome> sources,
                        Map<String, List<ScheduleItem>> origins, boolean stale, boolean fromCache) {
            this.items = copyItems(items);
            this.errors = new ArrayList<SourceError>(errors);
            this.conflicts = new ArrayList<Conflict>(conflicts);
            this.sources = new ArrayList<SourceOutcome>(sources);
            this.origins = copyOrigins(origins);
            this.stale = stale;
            this.fromCache = fromCache;
        }

        public boolean isPartial() {
            return !errors.isEmpty() && !items.isEmpty();
        }

        public boolean isEmpty() {
            return items.isEmpty();
        }

        AggregateResult withFromCache(boolean cacheFlag) {
            return new AggregateResult(items, errors, conflicts, sources, origins, stale, cacheFlag);
        }
    }

    /** Handle for one asynchronous caller; cancelling one waiter preserves others. */
    public static final class Request {
        private final ScheduleAggregator owner;
        private Flight flight;
        private volatile boolean done;
        private volatile boolean cancelled;
        private volatile AggregateResult result;

        private Request(ScheduleAggregator owner) {
            this.owner = owner;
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

        public AggregateResult getResult() {
            return result;
        }
    }

    private static final class GatewayEntry {
        final String id;
        final SourceGateway gateway;

        GatewayEntry(String id, SourceGateway gateway) {
            this.id = id;
            this.gateway = gateway;
        }
    }

    private static final class SourceSnapshot {
        final List<ScheduleItem> items;
        final long fetchedAtMs;

        SourceSnapshot(List<ScheduleItem> items, long fetchedAtMs) {
            this.items = copyItems(items);
            this.fetchedAtMs = fetchedAtMs;
        }
    }

    private static final class Merged {
        ScheduleItem item;
        final Set<String> keys = new LinkedHashSet<String>();
        final List<ScheduleItem> origins = new ArrayList<ScheduleItem>();
        boolean conflict;

        Merged(ScheduleItem item) {
            this.item = item.copy();
            this.origins.add(item.copy());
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

    private static final class Flight {
        final boolean force;
        final List<Waiter> waiters = new ArrayList<Waiter>();
        volatile boolean cancelled;
        volatile FutureTask<?> future;

        Flight(boolean force) {
            this.force = force;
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
        @Override public void onResult(AggregateResult result) {}
    };

    private static final Pattern NUMBER = Pattern.compile("(\\d+)");

    private final List<GatewayEntry> gateways;
    private final Executor executor;
    private final long ttlMillis;
    private final long minIntervalMillis;
    private final Clock clock;
    private final Object aggregationLock = new Object();

    private final Map<String, SourceSnapshot> lastBySource = new LinkedHashMap<String, SourceSnapshot>();
    private AggregateResult cachedResult;
    private long cachedAtMs;
    private long lastRequestAtMs;
    private boolean hasRequested;
    private long cacheGeneration;
    private Flight inFlight;

    public ScheduleAggregator(List<SourceGateway> gateways, Executor executor) {
        this(gateways, executor, DEFAULT_TTL_MS, DEFAULT_MIN_INTERVAL_MS, SYSTEM_CLOCK);
    }

    public ScheduleAggregator(List<SourceGateway> gateways, Executor executor,
                              long ttlMillis, long minIntervalMillis, Clock clock) {
        if (ttlMillis < 0 || minIntervalMillis < 0) {
            throw new IllegalArgumentException("negative cache/interval");
        }
        this.gateways = gateways(gateways);
        this.executor = executor == null ? DIRECT_EXECUTOR : executor;
        this.ttlMillis = ttlMillis;
        this.minIntervalMillis = minIntervalMillis;
        this.clock = clock == null ? SYSTEM_CLOCK : clock;
    }

    /** Synchronous aggregation, useful for storage adapters and deterministic tests. */
    public AggregateResult aggregate() {
        return aggregate(false);
    }

    public AggregateResult aggregate(boolean force) {
        synchronized (aggregationLock) {
            AggregateResult hit = freshCache(force);
            if (hit != null) return hit;
            long now = clock.now();
            synchronized (this) {
                if (throttled(now) && cachedResult != null) {
                    return cachedResult.withFromCache(true);
                }
                lastRequestAtMs = now;
                hasRequested = true;
            }
            return performAggregation();
        }
    }

    public Request aggregateAsync() {
        return aggregateAsync(false, null);
    }

    public Request aggregateAsync(Callback callback) {
        return aggregateAsync(false, callback);
    }

    public Request aggregateAsync(boolean force, Callback callback) {
        Request request = new Request(this);
        Callback safeCallback = callback == null ? NOOP_CALLBACK : callback;
        Flight flight = null;
        AggregateResult hit = null;
        synchronized (this) {
            if (inFlight != null) {
                request.flight = inFlight;
                inFlight.waiters.add(new Waiter(request, safeCallback));
                return request;
            }
            hit = freshCache(force);
            if (hit == null && throttled(clock.now()) && cachedResult != null) {
                hit = cachedResult.withFromCache(true);
            }
            if (hit == null) {
                flight = new Flight(force);
                request.flight = flight;
                flight.waiters.add(new Waiter(request, safeCallback));
                inFlight = flight;
            }
        }
        if (hit != null) {
            request.done = true;
            request.result = hit;
            notifyResult(safeCallback, hit);
            return request;
        }
        schedule(flight);
        return request;
    }

    public synchronized AggregateResult getCached() {
        return cachedResult;
    }

    public synchronized void clearCache() {
        cachedResult = null;
        cachedAtMs = 0;
        lastBySource.clear();
        lastRequestAtMs = 0;
        hasRequested = false;
        cacheGeneration++;
    }

    private AggregateResult freshCache(boolean force) {
        synchronized (this) {
            if (force || cachedResult == null || ttlMillis == 0) return null;
            long age = clock.now() - cachedAtMs;
            if (age < 0 || age >= ttlMillis) return null;
            return cachedResult.withFromCache(true);
        }
    }

    private boolean throttled(long now) {
        return hasRequested && minIntervalMillis > 0 && now - lastRequestAtMs < minIntervalMillis;
    }

    private void schedule(final Flight flight) {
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
            completeFlight(flight, failureResult(messageOf(e)), messageOf(e));
        }
    }

    private void runFlight(Flight flight) {
        if (flight.cancelled) return;
        AggregateResult result;
        String error = null;
        try {
            result = aggregate(flight.force);
        } catch (Throwable t) {
            error = messageOf(t);
            result = failureResult(error);
        }
        completeFlight(flight, result, error);
    }

    private void completeFlight(Flight flight, AggregateResult result, String error) {
        List<Waiter> waiters;
        synchronized (this) {
            if (inFlight == flight) inFlight = null;
            waiters = new ArrayList<Waiter>(flight.waiters);
            flight.waiters.clear();
            for (Waiter waiter : waiters) {
                waiter.request.done = true;
                if (flight.cancelled) {
                    waiter.request.cancelled = true;
                } else {
                    waiter.request.result = result;
                }
            }
        }
        if (flight.cancelled) return;
        for (Waiter waiter : waiters) {
            if (!waiter.request.isCancelled()) notifyResult(waiter.callback, result);
        }
    }

    private void cancel(Request request) {
        FutureTask<?> toCancel = null;
        synchronized (this) {
            if (request == null || request.done || request.cancelled) return;
            request.cancelled = true;
            request.done = true;
            Flight flight = request.flight;
            if (flight == null) return;
            for (int i = flight.waiters.size() - 1; i >= 0; i--) {
                if (flight.waiters.get(i).request == request) flight.waiters.remove(i);
            }
            if (flight.waiters.isEmpty()) {
                flight.cancelled = true;
                if (inFlight == flight) inFlight = null;
                toCancel = flight.future;
            }
        }
        if (toCancel != null) toCancel.cancel(true);
    }

    private AggregateResult performAggregation() {
        final long generation;
        final Map<String, SourceSnapshot> snapshots = new LinkedHashMap<String, SourceSnapshot>();
        synchronized (this) {
            generation = cacheGeneration;
            for (Map.Entry<String, SourceSnapshot> entry : lastBySource.entrySet()) {
                SourceSnapshot old = entry.getValue();
                snapshots.put(entry.getKey(), new SourceSnapshot(old.items, old.fetchedAtMs));
            }
        }

        List<SourceOutcome> outcomes = new ArrayList<SourceOutcome>();
        List<SourceError> errors = new ArrayList<SourceError>();
        long now = clock.now();
        for (GatewayEntry entry : gateways) {
            try {
                List<ScheduleItem> loaded = entry.gateway.load();
                List<ScheduleItem> safe = prepareItems(entry.id, loaded);
                snapshots.put(entry.id, new SourceSnapshot(safe, now));
                outcomes.add(new SourceOutcome(entry.id, true, false, safe.size(), ""));
            } catch (Throwable t) {
                String message = messageOf(t);
                errors.add(new SourceError(entry.id, message));
                SourceSnapshot old = snapshots.get(entry.id);
                outcomes.add(new SourceOutcome(entry.id, false, old != null,
                        old == null ? 0 : old.items.size(), message));
            }
        }

        Map<String, SourceSnapshot> next = new LinkedHashMap<String, SourceSnapshot>();
        Map<String, Merged> merged = new LinkedHashMap<String, Merged>();
        Set<Merged> mergedValues = new LinkedHashSet<Merged>();
        boolean fromCache = false;
        for (SourceOutcome outcome : outcomes) if (outcome.cached) fromCache = true;
        for (GatewayEntry entry : gateways) {
            SourceSnapshot snapshot = snapshots.get(entry.id);
            if (snapshot == null) continue;
            next.put(entry.id, snapshot);
            for (ScheduleItem item : snapshot.items) mergeItem(merged, mergedValues, item);
        }

        List<ScheduleItem> items = new ArrayList<ScheduleItem>();
        Map<String, List<ScheduleItem>> origins = new LinkedHashMap<String, List<ScheduleItem>>();
        List<Conflict> conflicts = new ArrayList<Conflict>();
        for (Merged value : mergedValues) {
            items.add(value.item);
            origins.put(value.item.internalId, copyItems(value.origins));
            if (value.conflict) conflicts.add(conflict(value));
        }
        Collections.sort(items, new Comparator<ScheduleItem>() {
            @Override public int compare(ScheduleItem left, ScheduleItem right) {
                boolean leftDate = left.hasConfirmedReleaseTime();
                boolean rightDate = right.hasConfirmedReleaseTime();
                if (leftDate != rightDate) return leftDate ? -1 : 1;
                if (leftDate && !left.releaseAtMs.equals(right.releaseAtMs)) {
                    return left.releaseAtMs.compareTo(right.releaseAtMs);
                }
                int title = MatchProfile.normalize(left.title).compareTo(
                        MatchProfile.normalize(right.title));
                if (title != 0) return title;
                return value(left.internalId).compareTo(value(right.internalId));
            }
        });
        Collections.sort(conflicts, new Comparator<Conflict>() {
            @Override public int compare(Conflict left, Conflict right) {
                return left.key.compareTo(right.key);
            }
        });

        boolean stale = !errors.isEmpty();
        if (ttlMillis > 0) {
            for (SourceSnapshot snapshot : next.values()) {
                if (now - snapshot.fetchedAtMs >= ttlMillis) {
                    stale = true;
                    break;
                }
            }
        }
        AggregateResult result = new AggregateResult(items, errors, conflicts, outcomes,
                origins, stale, fromCache);
        synchronized (this) {
            if (generation == cacheGeneration) {
                lastBySource.clear();
                lastBySource.putAll(next);
                cachedResult = result;
                cachedAtMs = now;
            }
        }
        return result;
    }

    private AggregateResult failureResult(String message) {
        return new AggregateResult(new ArrayList<ScheduleItem>(),
                new ArrayList<SourceError>(Collections.singletonList(
                        new SourceError("aggregator", message))),
                new ArrayList<Conflict>(), new ArrayList<SourceOutcome>(),
                new LinkedHashMap<String, List<ScheduleItem>>(), true, false);
    }

    private static List<ScheduleItem> prepareItems(String sourceId, List<ScheduleItem> input) {
        List<ScheduleItem> out = new ArrayList<ScheduleItem>();
        if (input == null) return out;
        for (ScheduleItem source : input) {
            if (source == null) continue;
            ScheduleItem item = source.copy();
            if (!item.hasConfirmedReleaseTime()) item.clearReleaseTime();
            if (item.confidence == null) item.confidence = ScheduleItem.Confidence.UNCONFIRMED;
            item.sourceId = value(sourceId);
            out.add(item);
        }
        return out;
    }

    private static void mergeItem(Map<String, Merged> index, Set<Merged> values, ScheduleItem item) {
        Set<String> keys = keysFor(item);
        Merged target = null;
        for (String key : keys) {
            Merged candidate = index.get(key);
            if (candidate != null) {
                target = candidate;
                break;
            }
        }
        if (target == null) {
            ScheduleItem unique = item.copy();
            if (value(unique.internalId).isEmpty() || internalIdUsed(values, unique.internalId)) {
                unique.internalId = ScheduleItem.newInternalId();
            }
            target = new Merged(unique);
            values.add(target);
            Set<String> uniqueKeys = keysFor(unique);
            target.keys.addAll(uniqueKeys);
            for (String key : uniqueKeys) index.put(key, target);
            return;
        }
        target.origins.add(item.copy());
        target.keys.addAll(keys);
        for (String key : keys) index.put(key, target);
        recompute(target);
    }

    private static boolean internalIdUsed(Set<Merged> values, String internalId) {
        for (Merged merged : values) {
            if (value(merged.item.internalId).equals(value(internalId))) return true;
        }
        return false;
    }

    private static void recompute(Merged merged) {
        ScheduleItem preferred = merged.origins.get(0);
        Long confirmed = null;
        boolean conflict = merged.conflict;
        ScheduleItem.Confidence confidence = ScheduleItem.Confidence.UNCONFIRMED;
        long created = 0;
        long updated = 0;
        for (ScheduleItem origin : merged.origins) {
            if (origin.updatedAtMs > preferred.updatedAtMs) preferred = origin;
            if (origin.hasConfirmedReleaseTime()) {
                if (confirmed == null) confirmed = origin.releaseAtMs;
                else if (!confirmed.equals(origin.releaseAtMs)) conflict = true;
            }
            if (confidenceRank(origin.confidence) > confidenceRank(confidence)) confidence = origin.confidence;
            if (origin.createdAtMs > 0 && (created == 0 || origin.createdAtMs < created)) {
                created = origin.createdAtMs;
            }
            updated = Math.max(updated, origin.updatedAtMs);
        }

        ScheduleItem item = preferred.copy();
        item.internalId = merged.item.internalId;
        for (ScheduleItem origin : merged.origins) fillMissing(item, origin);
        item.createdAtMs = created;
        item.updatedAtMs = updated;
        item.confidence = confidence;
        merged.conflict = conflict;
        if (conflict) {
            item.clearReleaseTime();
            if (item.confidence == ScheduleItem.Confidence.CONFIRMED) {
                item.confidence = ScheduleItem.Confidence.LIKELY;
            }
        } else if (confirmed != null) {
            item.setConfirmedReleaseTime(confirmed);
        } else {
            item.clearReleaseTime();
        }
        merged.item = item;
    }

    private static void fillMissing(ScheduleItem target, ScheduleItem origin) {
        if (value(target.titleUrl).isEmpty()) target.titleUrl = origin.titleUrl;
        if (value(target.title).isEmpty()) target.title = origin.title;
        if (value(target.poster).isEmpty()) target.poster = origin.poster;
        if (value(target.episodeSid).isEmpty()) target.episodeSid = origin.episodeSid;
        if (value(target.episodeLabel).isEmpty()) target.episodeLabel = origin.episodeLabel;
        if (target.episodeNumber == null) target.episodeNumber = origin.episodeNumber;
        if (value(target.season).isEmpty()) target.season = origin.season;
        if (value(target.sourceId).equals(value(origin.sourceId))) {
            if (value(target.sourceEntryId).isEmpty()) target.sourceEntryId = origin.sourceEntryId;
            if (value(target.sourceEpisodeSid).isEmpty()) target.sourceEpisodeSid = origin.sourceEpisodeSid;
            if (value(target.sourceUrl).isEmpty()) target.sourceUrl = origin.sourceUrl;
        }
    }

    private static Conflict conflict(Merged merged) {
        Set<String> sources = new LinkedHashSet<String>();
        Set<Long> dates = new LinkedHashSet<Long>();
        for (ScheduleItem origin : merged.origins) {
            if (!value(origin.sourceId).isEmpty()) sources.add(origin.sourceId);
            if (origin.hasConfirmedReleaseTime()) dates.add(origin.releaseAtMs);
        }
        List<Long> sortedDates = new ArrayList<Long>(dates);
        Collections.sort(sortedDates);
        return new Conflict(merged.item.internalId, new ArrayList<String>(sources),
                sortedDates, merged.origins);
    }

    private static Set<String> keysFor(ScheduleItem item) {
        Set<String> out = new LinkedHashSet<String>();
        String source = value(item.sourceId);
        String entry = value(item.sourceEntryId);
        String sourceSid = value(item.sourceEpisodeSid);
        String season = seasonKey(item);
        if (!source.isEmpty() && !entry.isEmpty() && !sourceSid.isEmpty()) {
            out.add("source|" + source + "|" + entry + "|" + sourceSid + "|season:" + season);
        }
        if (!source.isEmpty() && !value(item.sourceUrl).isEmpty() && !sourceSid.isEmpty()) {
            out.add("url|" + source + "|" + value(item.sourceUrl).toLowerCase(Locale.ROOT)
                    + "|" + sourceSid + "|season:" + season);
        }
        String title = MatchProfile.normalize(item.title);
        String episode = episodeKey(item);
        if (!title.isEmpty() && !episode.isEmpty()) {
            out.add("title|" + title + "|season:" + season + "|" + episode);
        }
        if (!value(item.internalId).isEmpty()) {
            out.add("id|" + item.internalId + "|season:" + season);
        }
        return out;
    }

    private static String seasonKey(ScheduleItem item) {
        String season = MatchProfile.normalize(item.season);
        return season.isEmpty() ? "unknown" : season;
    }

    private static String episodeKey(ScheduleItem item) {
        if (item.episodeNumber != null) return "number:" + item.episodeNumber;
        String label = MatchProfile.normalize(item.episodeLabel);
        if (!label.isEmpty()) {
            Matcher matcher = NUMBER.matcher(label);
            if (matcher.find()) return "number:" + matcher.group(1);
            return "label:" + label;
        }
        return "";
    }

    private static List<ScheduleItem> copyItems(List<ScheduleItem> input) {
        List<ScheduleItem> out = new ArrayList<ScheduleItem>();
        if (input != null) for (ScheduleItem item : input) if (item != null) out.add(item.copy());
        return out;
    }

    private static Map<String, List<ScheduleItem>> copyOrigins(
            Map<String, List<ScheduleItem>> input) {
        Map<String, List<ScheduleItem>> out = new LinkedHashMap<String, List<ScheduleItem>>();
        if (input != null) for (Map.Entry<String, List<ScheduleItem>> entry : input.entrySet()) {
            out.put(entry.getKey(), copyItems(entry.getValue()));
        }
        return out;
    }

    private static List<GatewayEntry> gateways(List<SourceGateway> input) {
        List<GatewayEntry> out = new ArrayList<GatewayEntry>();
        Set<String> seen = new LinkedHashSet<String>();
        if (input == null) return out;
        for (SourceGateway gateway : input) {
            if (gateway == null) continue;
            try {
                String id = value(gateway.sourceId()).trim();
                if (id.isEmpty() || !seen.add(id)) continue;
                out.add(new GatewayEntry(id, gateway));
            } catch (RuntimeException ignored) {
                // A broken gateway is omitted; other sources can still aggregate.
            }
        }
        return out;
    }

    private static void notifyResult(Callback callback, AggregateResult result) {
        try {
            callback.onResult(result);
        } catch (RuntimeException ignored) {
            // One caller must not prevent other waiters from receiving the result.
        }
    }

    private static String messageOf(Throwable error) {
        if (error == null) return "UNKNOWN_ERROR";
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }

    private static int confidenceRank(ScheduleItem.Confidence confidence) {
        if (confidence == ScheduleItem.Confidence.CONFIRMED) return 3;
        if (confidence == ScheduleItem.Confidence.LIKELY) return 2;
        return 1;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
