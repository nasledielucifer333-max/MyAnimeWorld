package com.myanimeworld.app.search;

import com.myanimeworld.app.adapter.AdapterException;
import com.myanimeworld.app.adapter.SourceAdapter;
import com.myanimeworld.app.adapter.SourceCapabilities;
import com.myanimeworld.app.adapter.SourceRegistry;
import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.matching.MatchDecision;
import com.myanimeworld.app.matching.MatchProfile;
import com.myanimeworld.app.matching.MatchingService;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Unified, pure-Java search facade over independent source adapters.
 *
 * <p>Each adapter is called on its own worker. A failure is represented by a
 * {@link SourceError} and never prevents other sources from completing. The
 * returned {@link SearchResult#sources} retains every raw source result, while
 * {@link SearchResult#results} contains stable, deduplicated representatives.
 * Cross-source merging is deliberately conservative: it is allowed only for
 * {@link MatchDecision#autoMergeAllowed()} and never transitively merges a
 * candidate into multiple groups.</p>
 */
public final class UnifiedSearch {
    public static final int MAX_QUERY_LENGTH = 80;
    public static final String EMPTY_QUERY = "EMPTY_QUERY";
    public static final String SEARCH_INTERRUPTED = "SEARCH_INTERRUPTED";

    /** Error belonging to one source; other sources are unaffected. */
    public static final class SourceError {
        public final String sourceId;
        public final String message;
        public final Throwable cause;

        SourceError(String sourceId, Throwable cause) {
            this.sourceId = value(sourceId);
            this.cause = cause;
            this.message = messageOf(cause);
        }
    }

    /** Raw outcome of one adapter, including unsupported-source information. */
    public static final class SourceResult {
        public final String sourceId;
        public final boolean supported;
        public final boolean attempted;
        public final List<SourceTitleSnapshot> results;
        public final SourceError error;

        SourceResult(String sourceId, boolean supported, boolean attempted,
                     List<SourceTitleSnapshot> results, SourceError error) {
            this.sourceId = value(sourceId);
            this.supported = supported;
            this.attempted = attempted;
            this.results = results == null
                    ? new ArrayList<SourceTitleSnapshot>() : new ArrayList<SourceTitleSnapshot>(results);
            this.error = error;
        }

        public boolean isSuccess() {
            return supported && attempted && error == null;
        }
    }

    /** Complete result of a unified search. */
    public static final class SearchResult {
        public final String query;
        public final String normalizedQuery;
        /** Deduplicated representatives, in stable adapter/result order. */
        public final List<SourceTitleSnapshot> results;
        /** Raw results grouped by source, including origins of merged rows. */
        public final List<SourceResult> sources;
        public final List<SourceError> errors;
        /** EMPTY_QUERY or SEARCH_INTERRUPTED; source failures are in errors. */
        public final String error;
        private final Map<SourceTitleSnapshot, List<SourceTitleSnapshot>> origins;

        SearchResult(String query, String normalizedQuery, List<SourceTitleSnapshot> results,
                     List<SourceResult> sources, List<SourceError> errors, String error,
                     Map<SourceTitleSnapshot, List<SourceTitleSnapshot>> origins) {
            this.query = value(query);
            this.normalizedQuery = value(normalizedQuery);
            this.results = results == null
                    ? new ArrayList<SourceTitleSnapshot>() : new ArrayList<SourceTitleSnapshot>(results);
            this.sources = sources == null
                    ? new ArrayList<SourceResult>() : new ArrayList<SourceResult>(sources);
            this.errors = errors == null
                    ? new ArrayList<SourceError>() : new ArrayList<SourceError>(errors);
            this.error = value(error);
            this.origins = origins == null
                    ? new IdentityHashMap<SourceTitleSnapshot, List<SourceTitleSnapshot>>() : origins;
        }

        /** All original snapshots merged into the supplied representative. */
        public List<SourceTitleSnapshot> origins(SourceTitleSnapshot representative) {
            List<SourceTitleSnapshot> out = origins.get(representative);
            return out == null ? new ArrayList<SourceTitleSnapshot>() : new ArrayList<SourceTitleSnapshot>(out);
        }

        /** Source ids represented by a merged row, without duplicates. */
        public List<String> sourceIds(SourceTitleSnapshot representative) {
            List<String> out = new ArrayList<String>();
            for (SourceTitleSnapshot origin : origins(representative)) {
                String id = value(origin.source);
                if (!id.isEmpty() && !out.contains(id)) out.add(id);
            }
            return out;
        }

        public boolean isEmpty() {
            return results.isEmpty();
        }

        public boolean hasErrors() {
            return !errors.isEmpty() || !error.isEmpty();
        }
    }

    private final List<SourceAdapter> adapters;

    public UnifiedSearch(SourceRegistry registry) {
        this(registry == null ? null : registry.all());
    }

    public UnifiedSearch(List<SourceAdapter> adapters) {
        this.adapters = adapters == null
                ? new ArrayList<SourceAdapter>() : new ArrayList<SourceAdapter>(adapters);
    }

    /** Normalize using the same NFKC/lowercase/ё rules as matching, with UI-compatible limit. */
    public static String normalizeQuery(String query) {
        String normalized = MatchProfile.normalize(query);
        if (normalized.length() > MAX_QUERY_LENGTH) {
            normalized = normalized.substring(0, MAX_QUERY_LENGTH).trim();
        }
        return normalized;
    }

    /**
     * Search all available adapters in parallel and wait for their independent outcomes.
     * The returned order is adapter order, not network completion order.
     */
    public SearchResult search(String query) {
        final String rawQuery = value(query);
        final String normalized = normalizeQuery(rawQuery);
        if (normalized.isEmpty()) {
            return new SearchResult(rawQuery, normalized, null, null, null, EMPTY_QUERY, null);
        }

        final List<SourceAdapter> candidates = candidates();
        if (candidates.isEmpty()) {
            return new SearchResult(rawQuery, normalized, null, null, null, "", null);
        }

        List<Callable<SourceResult>> tasks = new ArrayList<Callable<SourceResult>>();
        for (final SourceAdapter adapter : candidates) {
            tasks.add(new Callable<SourceResult>() {
                @Override public SourceResult call() {
                    return searchOne(adapter, normalized);
                }
            });
        }

        ExecutorService executor = Executors.newFixedThreadPool(
                Math.max(1, Math.min(4, candidates.size())));
        List<Future<SourceResult>> futures = null;
        boolean interrupted = false;
        try {
            // invokeAll submits every independent request before waiting for any result.
            futures = executor.invokeAll(tasks);
        } catch (InterruptedException e) {
            interrupted = true;
            Thread.currentThread().interrupt();
        } finally {
            executor.shutdownNow();
        }

        List<SourceResult> sourceResults = new ArrayList<SourceResult>();
        if (futures == null) {
            for (SourceAdapter adapter : candidates) {
                sourceResults.add(errorResult(adapter, new InterruptedException("search interrupted")));
            }
        } else {
            for (int i = 0; i < candidates.size(); i++) {
                SourceAdapter adapter = candidates.get(i);
                if (interrupted) {
                    sourceResults.add(errorResult(adapter, new InterruptedException("search interrupted")));
                    continue;
                }
                try {
                    sourceResults.add(futures.get(i).get());
                } catch (InterruptedException e) {
                    interrupted = true;
                    Thread.currentThread().interrupt();
                    sourceResults.add(errorResult(adapter, e));
                } catch (ExecutionException e) {
                    sourceResults.add(errorResult(adapter, e.getCause() == null ? e : e.getCause()));
                } catch (RuntimeException e) {
                    sourceResults.add(errorResult(adapter, e));
                }
            }
        }
        return merge(rawQuery, normalized, sourceResults, interrupted ? SEARCH_INTERRUPTED : "");
    }

    /** Alias for callers that prefer an explicit all-sources name. */
    public SearchResult searchAll(String query) {
        return search(query);
    }

    private List<SourceAdapter> candidates() {
        Map<String, SourceAdapter> unique = new LinkedHashMap<String, SourceAdapter>();
        for (SourceAdapter adapter : adapters) {
            if (adapter == null) continue;
            String id = sourceId(adapter);
            if (unique.containsKey(id)) continue;
            unique.put(id, adapter);
        }
        return new ArrayList<SourceAdapter>(unique.values());
    }

    private static SourceResult searchOne(SourceAdapter adapter, String normalizedQuery) {
        String id = sourceId(adapter);
        if (adapter == null || id.isEmpty()) {
            return errorResult(adapter, new AdapterException("source id is required"));
        }
        try {
            SourceCapabilities capabilities = adapter.capabilities();
            if (capabilities == null || !capabilities.supportsSearch) {
                return new SourceResult(id, false, false, null, null);
            }
            List<SourceTitleSnapshot> raw = adapter.search(normalizedQuery);
            List<SourceTitleSnapshot> safe = new ArrayList<SourceTitleSnapshot>();
            if (raw != null) {
                for (SourceTitleSnapshot snapshot : raw) {
                    if (snapshot != null) safe.add(copySnapshot(snapshot, id));
                }
            }
            return new SourceResult(id, true, true, safe, null);
        } catch (Exception e) {
            return errorResult(adapter, e);
        }
    }

    private static SourceResult errorResult(SourceAdapter adapter, Throwable error) {
        String id = sourceId(adapter);
        if (adapter == null || id.isEmpty()) {
            return new SourceResult(id, false, false, null,
                    new SourceError(id, error == null ? new AdapterException("unknown source error") : error));
        }
        return new SourceResult(id, true, true, null, new SourceError(id, error));
    }

    private static String sourceId(SourceAdapter adapter) {
        if (adapter == null) return "";
        try {
            return value(adapter.sourceId());
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static SearchResult merge(String rawQuery, String normalizedQuery,
                                      List<SourceResult> sourceResults, String error) {
        List<Group> groups = new ArrayList<Group>();
        Map<String, Group> exact = new LinkedHashMap<String, Group>();
        Map<SourceTitleSnapshot, MatchProfile> profileCache =
                new IdentityHashMap<SourceTitleSnapshot, MatchProfile>();

        for (SourceResult source : sourceResults) {
            if (source == null) continue;
            for (SourceTitleSnapshot snapshot : source.results) {
                if (snapshot == null) continue;
                MatchProfile profile = profile(snapshot, profileCache);
                Group exactGroup = findExact(exact, snapshot);
                if (exactGroup != null) {
                    addOrigin(exactGroup, snapshot, profile, exact);
                    continue;
                }

                Group matched = null;
                int matchCount = 0;
                if (profile != null) {
                    for (Group group : groups) {
                        if (canMerge(profile, group)) {
                            matched = group;
                            matchCount++;
                        }
                    }
                }
                // More than one possible group means a possible transitive merge;
                // keep the new row separate instead of guessing.
                if (matchCount == 1) {
                    addOrigin(matched, snapshot, profile, exact);
                } else {
                    Group group = new Group(snapshot, profile);
                    groups.add(group);
                    addOrigin(group, snapshot, profile, exact);
                }
            }
        }

        List<SourceTitleSnapshot> merged = new ArrayList<SourceTitleSnapshot>();
        Map<SourceTitleSnapshot, List<SourceTitleSnapshot>> origins =
                new IdentityHashMap<SourceTitleSnapshot, List<SourceTitleSnapshot>>();
        for (Group group : groups) {
            merged.add(group.representative);
            origins.put(group.representative, new ArrayList<SourceTitleSnapshot>(group.origins));
        }
        List<SourceError> errors = new ArrayList<SourceError>();
        for (SourceResult source : sourceResults) {
            if (source != null && source.error != null) errors.add(source.error);
        }
        return new SearchResult(rawQuery, normalizedQuery, merged, sourceResults, errors, error, origins);
    }

    private static final class Group {
        final SourceTitleSnapshot representative;
        final List<SourceTitleSnapshot> origins = new ArrayList<SourceTitleSnapshot>();
        final List<MatchProfile> profiles = new ArrayList<MatchProfile>();

        Group(SourceTitleSnapshot representative, MatchProfile profile) {
            this.representative = representative;
        }
    }

    private static void addOrigin(Group group, SourceTitleSnapshot snapshot,
                                  MatchProfile profile, Map<String, Group> exact) {
        group.origins.add(snapshot);
        group.profiles.add(profile);
        for (String key : exactKeys(snapshot)) exact.put(key, group);
    }

    private static Group findExact(Map<String, Group> exact, SourceTitleSnapshot snapshot) {
        for (String key : exactKeys(snapshot)) {
            Group group = exact.get(key);
            if (group != null) return group;
        }
        return null;
    }

    /** Stable identity only; title-only duplicates are left to conservative matching. */
    private static List<String> exactKeys(SourceTitleSnapshot snapshot) {
        List<String> out = new ArrayList<String>();
        String source = value(snapshot.source);
        String section = value(snapshot.sectionKey);
        String sourceKey = value(snapshot.sourceKey);
        if (!sourceKey.isEmpty()) {
            out.add("key|" + source + "|" + sourceKey + "|" + section);
            return out;
        }
        String url = value(snapshot.canonicalUrl);
        if (url.isEmpty()) url = value(snapshot.originalUrl);
        if (!url.isEmpty()) {
            out.add("url|" + source + "|" + url.trim().toLowerCase(Locale.ROOT) + "|" + section);
        }
        return out;
    }

    private static MatchProfile profile(SourceTitleSnapshot snapshot,
                                        Map<SourceTitleSnapshot, MatchProfile> cache) {
        if (cache.containsKey(snapshot)) return cache.get(snapshot);
        MatchProfile profile = null;
        try {
            profile = MatchProfile.fromSnapshot(snapshot);
        } catch (RuntimeException ignored) {
            // Malformed optional metadata must not suppress the raw search result.
        }
        cache.put(snapshot, profile);
        return profile;
    }

    private static boolean canMerge(MatchProfile candidate, Group group) {
        if (candidate == null || group.profiles.isEmpty()) return false;
        for (MatchProfile existing : group.profiles) {
            if (existing == null) return false;
            // Exact same-source identity is handled by exactKeys, not fuzzy matching.
            if (value(candidate.source).equals(value(existing.source))) return false;
            try {
                MatchDecision decision = MatchingService.decide(candidate, existing);
                if (decision == null || !decision.autoMergeAllowed()) return false;
            } catch (RuntimeException e) {
                return false;
            }
        }
        return true;
    }

    /** Defensive copy with authoritative source id; input adapter objects are not mutated. */
    private static SourceTitleSnapshot copySnapshot(SourceTitleSnapshot in, String sourceId) {
        SourceTitleSnapshot out = new SourceTitleSnapshot();
        out.source = value(sourceId);
        out.sourceKey = value(in.sourceKey);
        out.sectionKey = value(in.sectionKey);
        out.originalUrl = value(in.originalUrl);
        out.canonicalUrl = value(in.canonicalUrl);
        out.title = value(in.title);
        out.altNames = copyStrings(in.altNames);
        out.year = in.year;
        out.kind = value(in.kind);
        out.seasonKey = value(in.seasonKey);
        out.seasonNumber = in.seasonNumber;
        out.episodesAvailable = in.episodesAvailable;
        out.episodesTotal = in.episodesTotal;
        out.status = value(in.status);
        out.poster = value(in.poster);
        out.description = value(in.description);
        out.complete = in.complete;
        out.stale = in.stale;
        if (in.episodes != null) for (SourceTitleSnapshot.EpisodeInfo episode : in.episodes) {
            out.episodes.add(episode == null ? null
                    : new SourceTitleSnapshot.EpisodeInfo(episode.sid, episode.label, episode.index));
        }
        if (in.players != null) for (SourceTitleSnapshot.PlayerInfo player : in.players) {
            out.players.add(player == null ? null : new SourceTitleSnapshot.PlayerInfo(
                    player.key, player.name, player.url, player.provider,
                    player.translation, player.broken));
        }
        out.relatedSeasonUrls = copyStrings(in.relatedSeasonUrls);
        return out;
    }

    private static List<String> copyStrings(List<String> input) {
        return input == null ? new ArrayList<String>() : new ArrayList<String>(input);
    }

    private static String messageOf(Throwable error) {
        if (error == null) return "unknown source error";
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
