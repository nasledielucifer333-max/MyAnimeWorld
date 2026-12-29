package com.myanimeworld.app.progress;

import com.myanimeworld.app.episode.CanonicalEpisodeService;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeSeason;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.UserStateCodec;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Unified canonical episode progress (Stage II.2).
 *
 * Storage layout remains progress_v1; canonical entries are additive under
 * canonicalProgress. One commitProgress writes episodeStates and
 * canonicalProgress together. Only confirmed CanonicalEpisodeService mappings
 * participate in canonical aggregation; posMs/durMs are never aggregated.
 */
public final class UnifiedProgressService {
    private final StorageManager sm;

    public UnifiedProgressService(StorageManager sm) {
        if (sm == null) throw new IllegalArgumentException("storage manager is required");
        this.sm = sm;
    }

    public UnifiedProgressService(PrefStore store) {
        this(new StorageManager(store));
    }

    public static final class SyncResult {
        public final List<CanonicalProgress> canonicalProgress = new ArrayList<CanonicalProgress>();
        public final List<EpisodeUserState> unmappedStates = new ArrayList<EpisodeUserState>();
        public final List<String> warnings = new ArrayList<String>();
        public final List<String> conflicts = new ArrayList<String>();
        public boolean changed = false;
    }

    public static final class WriteResult {
        public EpisodeUserState sourceState;
        public CanonicalProgress canonical;
        public boolean unmapped = false;
        public boolean conflict = false;
        public boolean changed = false;
        public final List<String> warnings = new ArrayList<String>();
    }

    private static final class ProgressData {
        JSONObject root;
        List<EpisodeUserState> states;
        List<CanonicalProgress> canonical;
    }

    /** Synchronize all canonical episodes of a title and persist atomically if changed. */
    public SyncResult synchronize(AnimeTitle title) throws Exception {
        if (title == null) throw new IllegalArgumentException("title is required");
        return synchronizeInternal(title, loadData());
    }

    /** Synchronize multiple titles with a single load and single atomic commit. */
    public List<SyncResult> synchronizeAll(List<AnimeTitle> titles) throws Exception {
        if (titles == null || titles.isEmpty()) return new ArrayList<SyncResult>();
        ProgressData data = loadData();
        String before = data.root.toString();
        List<SyncResult> results = new ArrayList<SyncResult>();
        // Running canonical map — accumulates across all titles
        Map<String, CanonicalProgress> canonicalMap = mergeExisting(data.canonical);
        for (AnimeTitle title : titles) {
            if (title == null) continue;
            // Sync data.canonical with running map before aggregation
            data.canonical = new ArrayList<CanonicalProgress>(canonicalMap.values());
            String titleBefore = data.root.toString();
            TitleAggregation aggregated = aggregateTitle(title, data);
            SyncResult result = aggregated.result;
            // Fill canonicalProgress for this title's episodes
            for (String id : aggregated.titleEpisodeIds) {
                CanonicalProgress p = aggregated.canonical.get(id);
                if (p != null) result.canonicalProgress.add(CanonicalProgress.copyOf(p));
            }
            for (String id : aggregated.eligible.keySet()) {
                if (!aggregated.titleEpisodeIds.contains(id) && aggregated.canonical.get(id) != null) {
                    result.canonicalProgress.add(CanonicalProgress.copyOf(aggregated.canonical.get(id)));
                }
            }
            for (String id : aggregated.bindingConflicts.keySet()) {
                if (!aggregated.titleEpisodeIds.contains(id) && !aggregated.eligible.containsKey(id)
                        && aggregated.canonical.get(id) != null) {
                    result.canonicalProgress.add(CanonicalProgress.copyOf(aggregated.canonical.get(id)));
                }
            }
            // Merge this title's canonical into running map
            for (CanonicalProgress p : aggregated.canonical.values()) {
                canonicalMap.put(p.episodeId, CanonicalProgress.copyOf(p));
            }
            data.states = aggregated.states;
            // Re-encode root with running canonical map
            data.root.put("episodeStates", encodeStates(data.states));
            JSONArray canonicalArray = new JSONArray();
            for (CanonicalProgress p : canonicalMap.values()) canonicalArray.put(p.toJson());
            data.root.put("canonicalProgress", canonicalArray);
            String titleAfter = data.root.toString();
            result.changed = !titleBefore.equals(titleAfter);
            results.add(result);
        }
        String after = data.root.toString();
        if (!before.equals(after) && !sm.commitProgress(data.root)) {
            throw new Exception("atomic progress commit failed");
        }
        return results;
    }

    /** Read aggregate without writing; positions remain only in source states. */
    public CanonicalProgress readAggregated(AnimeTitle title, String episodeId) throws Exception {
        if (title == null || episodeId == null || episodeId.isEmpty()) {
            throw new IllegalArgumentException("title and episodeId are required");
        }
        ProgressData data = loadData();
        List<EpisodeUserState> states = normalizedConfirmedStates(title, data.states);
        states = dedupe(states);
        List<EpisodeUserState> eligible = new ArrayList<EpisodeUserState>();
        List<EpisodeUserState> bindingConflicts = new ArrayList<EpisodeUserState>();
        for (EpisodeUserState state : states) {
            AnimeEpisode canonical = CanonicalEpisodeService.findCanonical(title,
                    state.sourceEntryId, state.sid);
            if (canonical == null || !episodeId.equals(canonical.id)) continue;
            if (!state.episodeId.isEmpty() && !episodeId.equals(state.episodeId)) {
                bindingConflicts.add(EpisodeUserState.copyOf(state));
            } else {
                eligible.add(EpisodeUserState.copyOf(state));
            }
        }
        return aggregate(episodeId, eligible, bindingConflicts, findById(data.canonical, episodeId));
    }

    /**
     * Write one source state and its canonical aggregate in one atomic commit.
     * An unconfirmed binding is saved only as per-source state; a mismatched binding
     * is saved together with an explicit binding conflict. Neither affects watched aggregation.
     */
    public WriteResult writeSourceProgress(AnimeTitle title, EpisodeUserState sourceState) throws Exception {
        if (title == null || sourceState == null) throw new IllegalArgumentException("title and state are required");
        ProgressData data = loadData();
        data.states = dedupe(data.states);
        AnimeEpisode canonical = CanonicalEpisodeService.findCanonical(title,
                sourceState.sourceEntryId, sourceState.sid);
        if (canonical == null) {
            EpisodeUserState preserved = EpisodeUserState.copyOf(sourceState);
            mergeInto(data.states, preserved);
            SyncResult sync = synchronizeInternal(title, data);
            WriteResult out = new WriteResult();
            out.sourceState = preserved;
            out.unmapped = true;
            out.conflict = !sync.conflicts.isEmpty();
            out.changed = sync.changed;
            out.warnings.add("source binding is not confirmed; per-source progress saved without canonical aggregation");
            out.warnings.addAll(sync.warnings);
            return out;
        }
        boolean mismatched = !sourceState.episodeId.isEmpty() && !canonical.id.equals(sourceState.episodeId);
        for (EpisodeUserState existing : data.states) {
            if (existing.sourceEntryId.equals(sourceState.sourceEntryId)
                    && existing.sid.equals(sourceState.sid) && existing.episodeId.isEmpty()) {
                existing.episodeId = canonical.id;
            }
        }
        EpisodeUserState normalized = EpisodeUserState.copyOf(sourceState);
        if (!mismatched) normalized.episodeId = canonical.id;
        mergeInto(data.states, normalized);
        SyncResult sync = synchronizeInternal(title, data);
        WriteResult out = new WriteResult();
        out.sourceState = normalized;
        out.unmapped = mismatched;
        out.conflict = mismatched || !sync.conflicts.isEmpty();
        out.canonical = findById(sync.canonicalProgress, canonical.id);
        out.changed = sync.changed;
        out.warnings.addAll(sync.warnings);
        if (mismatched) out.warnings.add("source state episodeId conflicts with confirmed mapping; binding conflict preserved");
        if (out.canonical == null) throw new Exception("canonical progress was not produced for " + canonical.id);
        return out;
    }

    /**
     * Manually resolve a watched conflict with an explicit user choice.
     * Only confirmed eligible states are changed; positions, durations and
     * original conflict snapshots are preserved. The write is atomic.
     */
    public SyncResult resolveWatchedConflict(AnimeTitle title, String episodeId, boolean watched) throws Exception {
        if (title == null || episodeId == null || episodeId.isEmpty()) {
            throw new IllegalArgumentException("title and episodeId are required");
        }
        ProgressData data = loadData();
        CanonicalProgress existing = findById(data.canonical, episodeId);
        if (existing == null || !existing.conflict || !existing.conflictFields.contains("watched")) {
            throw new IllegalArgumentException("watched conflict is not present for " + episodeId);
        }
        AnimeEpisode canonical = findEpisodeById(title, episodeId);
        if (canonical == null) throw new IllegalArgumentException("canonical episode not found: " + episodeId);

        List<EpisodeUserState> eligible = new ArrayList<EpisodeUserState>();
        boolean hasWatchedCandidate = false;
        boolean hasUnwatchedCandidate = false;
        for (EpisodeUserState state : data.states) {
            AnimeEpisode mapped = CanonicalEpisodeService.findCanonical(title,
                    state.sourceEntryId, state.sid);
            if (mapped == null || !episodeId.equals(mapped.id)) continue;
            if (!state.episodeId.isEmpty() && !episodeId.equals(state.episodeId)) continue;
            eligible.add(state);
            if (state.watched) hasWatchedCandidate = true;
            else hasUnwatchedCandidate = true;
        }
        if (eligible.isEmpty() || (watched && !hasWatchedCandidate) || (!watched && !hasUnwatchedCandidate)) {
            throw new IllegalArgumentException("chosen watched value is not among conflict candidates");
        }
        for (EpisodeUserState state : eligible) state.watched = watched;

        CanonicalProgress resolved = CanonicalProgress.copyOf(existing);
        resolved.watched = watched;
        if (watched) {
            for (EpisodeUserState state : eligible) {
                resolved.lastWatchedTs = Math.max(resolved.lastWatchedTs, state.updatedTs);
            }
        }
        resolved.conflictFields.remove("watched");
        if (resolved.conflictFields.isEmpty()) resolved.conflict = false;
        for (int i = 0; i < data.canonical.size(); i++) {
            if (episodeId.equals(data.canonical.get(i).episodeId)) {
                data.canonical.set(i, resolved);
                break;
            }
        }
        return synchronizeInternal(title, data);
    }

    // ---------------------------------------------------------- load / save

    private ProgressData loadData() throws Exception {
        return loadData(sm.readProgress());
    }

    private ProgressData loadData(JSONObject root) throws Exception {
        if (root == null) throw new Exception("new structure not active (not COMMITTED) or progress is corrupted");
        ProgressData data = new ProgressData();
        data.root = root;
        data.states = new ArrayList<EpisodeUserState>();
        JSONArray states = root.optJSONArray("episodeStates");
        if (states != null) for (int i = 0; i < states.length(); i++) {
            data.states.add(UserStateCodec.decodeEpisodeUserState(states.getJSONObject(i)));
        }
        data.canonical = new ArrayList<CanonicalProgress>();
        JSONArray canonical = root.optJSONArray("canonicalProgress");
        if (canonical != null) for (int i = 0; i < canonical.length(); i++) {
            data.canonical.add(CanonicalProgress.fromJson(canonical.getJSONObject(i)));
        }
        return data;
    }

    private SyncResult synchronizeInternal(AnimeTitle title, ProgressData data) throws Exception {
        String before = data.root.toString();
        TitleAggregation aggregated = aggregateTitle(title, data);
        SyncResult result = aggregated.result;
        data.states = aggregated.states;
        data.root.put("episodeStates", encodeStates(aggregated.states));
        JSONArray canonicalArray = new JSONArray();
        for (CanonicalProgress progress : aggregated.canonical.values()) canonicalArray.put(progress.toJson());
        data.root.put("canonicalProgress", canonicalArray);
        String after = data.root.toString();
        result.changed = !before.equals(after);
        if (result.changed && !sm.commitProgress(data.root)) {
            throw new Exception("atomic progress commit failed");
        }

        for (String id : aggregated.titleEpisodeIds) {
            CanonicalProgress progress = aggregated.canonical.get(id);
            if (progress != null) result.canonicalProgress.add(CanonicalProgress.copyOf(progress));
        }
        for (String id : aggregated.eligible.keySet()) {
            if (!aggregated.titleEpisodeIds.contains(id) && aggregated.canonical.get(id) != null) {
                result.canonicalProgress.add(CanonicalProgress.copyOf(aggregated.canonical.get(id)));
            }
        }
        for (String id : aggregated.bindingConflicts.keySet()) {
            if (!aggregated.titleEpisodeIds.contains(id) && !aggregated.eligible.containsKey(id)
                    && aggregated.canonical.get(id) != null) {
                result.canonicalProgress.add(CanonicalProgress.copyOf(aggregated.canonical.get(id)));
            }
        }
        return result;
    }

    /**
     * Read canonical progress for several titles from one JSON snapshot.
     * This method never mutates the supplied JSON or commits storage.
     */
    public Map<String, Map<String, CanonicalProgress>> readAll(
            List<AnimeTitle> titles, JSONObject progressJson) throws Exception {
        if (titles == null) throw new IllegalArgumentException("titles are required");
        ProgressData data = loadData(progressJson);
        Map<String, Map<String, CanonicalProgress>> out =
                new LinkedHashMap<String, Map<String, CanonicalProgress>>();
        for (AnimeTitle title : titles) {
            if (title == null) continue;
            TitleAggregation aggregated = aggregateTitle(title, data);
            Map<String, CanonicalProgress> titleOut = new LinkedHashMap<String, CanonicalProgress>();
            for (String id : aggregated.titleEpisodeIds) {
                CanonicalProgress value = aggregated.canonical.get(id);
                if (value != null) titleOut.put(id, CanonicalProgress.copyOf(value));
            }
            for (String id : aggregated.eligible.keySet()) {
                if (!aggregated.titleEpisodeIds.contains(id) && aggregated.canonical.get(id) != null) {
                    titleOut.put(id, CanonicalProgress.copyOf(aggregated.canonical.get(id)));
                }
            }
            for (String id : aggregated.bindingConflicts.keySet()) {
                if (!aggregated.titleEpisodeIds.contains(id) && !aggregated.eligible.containsKey(id)
                        && aggregated.canonical.get(id) != null) {
                    titleOut.put(id, CanonicalProgress.copyOf(aggregated.canonical.get(id)));
                }
            }
            out.put(title.id, titleOut);
        }
        return out;
    }

    private static final class TitleAggregation {
        List<EpisodeUserState> states;
        Map<String, List<EpisodeUserState>> eligible;
        Map<String, List<EpisodeUserState>> bindingConflicts;
        Map<String, CanonicalProgress> canonical;
        Set<String> titleEpisodeIds;
        final SyncResult result = new SyncResult();
    }

    private TitleAggregation aggregateTitle(AnimeTitle title, ProgressData data) {
        TitleAggregation out = new TitleAggregation();
        out.states = dedupe(normalizedConfirmedStates(title, data.states));
        out.eligible = new LinkedHashMap<String, List<EpisodeUserState>>();
        out.bindingConflicts = new LinkedHashMap<String, List<EpisodeUserState>>();

        for (EpisodeUserState state : out.states) {
            AnimeEpisode canonical = CanonicalEpisodeService.findCanonical(title,
                    state.sourceEntryId, state.sid);
            if (canonical == null) {
                out.result.unmappedStates.add(EpisodeUserState.copyOf(state));
                out.result.warnings.add("unconfirmed source binding preserved: "
                        + state.sourceEntryId + "|" + state.sid);
                continue;
            }
            if (!state.episodeId.isEmpty() && !canonical.id.equals(state.episodeId)) {
                add(out.bindingConflicts, canonical.id, state);
                out.result.conflicts.add("episodeId binding mismatch: " + canonical.id
                        + " vs " + state.episodeId + " for " + state.sourceEntryId + "|" + state.sid);
            } else {
                add(out.eligible, canonical.id, state);
            }
        }

        out.canonical = mergeExisting(data.canonical);
        out.titleEpisodeIds = new LinkedHashSet<String>();
        for (AnimeSeason season : title.seasons) {
            for (AnimeEpisode episode : season.episodes) out.titleEpisodeIds.add(episode.id);
        }
        Set<String> ids = new LinkedHashSet<String>(out.titleEpisodeIds);
        ids.addAll(out.eligible.keySet());
        ids.addAll(out.bindingConflicts.keySet());
        for (String id : ids) {
            boolean hasExisting = out.canonical.containsKey(id);
            boolean hasStates = out.eligible.containsKey(id) || out.bindingConflicts.containsKey(id);
            if (!hasExisting && !hasStates) continue;
            CanonicalProgress aggregated = aggregate(id, out.eligible.get(id),
                    out.bindingConflicts.get(id), out.canonical.get(id));
            out.canonical.put(id, aggregated);
            if (aggregated.conflict) out.result.conflicts.add(id + ": " + aggregated.conflictFields);
        }
        return out;
    }

    // ---------------------------------------------------------- aggregation / conflicts

    private static CanonicalProgress aggregate(String episodeId, List<EpisodeUserState> eligible,
                                                List<EpisodeUserState> bindingConflicts,
                                                CanonicalProgress existing) {
        CanonicalProgress out = new CanonicalProgress(episodeId);
        long lastWatchedTs = existing == null ? 0 : existing.lastWatchedTs;
        boolean anyWatched = false;
        boolean anyUnwatched = false;
        if (eligible != null) for (EpisodeUserState state : eligible) {
            out.watched = out.watched || state.watched;
            if (state.watched) {
                anyWatched = true;
                lastWatchedTs = Math.max(lastWatchedTs, state.updatedTs);
            } else {
                anyUnwatched = true;
            }
        }
        out.lastWatchedTs = lastWatchedTs;
        if (existing != null) copyConflictMetadata(existing, out);
        if (anyWatched && anyUnwatched) addConflict(out, "watched", eligible);
        if (existing != null && existing.watched != out.watched) {
            addConflict(out, "watched", eligible);
            if (!out.hasPreviousCanonicalState) {
                out.hasPreviousCanonicalState = true;
                out.previousWatched = existing.watched;
                out.previousLastWatchedTs = existing.lastWatchedTs;
            }
        }
        if (bindingConflicts != null && !bindingConflicts.isEmpty()) {
            addConflict(out, "binding", bindingConflicts);
        }
        return out;
    }

    private static void copyConflictMetadata(CanonicalProgress from, CanonicalProgress to) {
        to.conflict = from.conflict;
        for (String field : from.conflictFields) if (!to.conflictFields.contains(field)) {
            to.conflictFields.add(field);
        }
        for (EpisodeUserState state : from.conflictStates) addConflictState(to, state);
        to.hasPreviousCanonicalState = from.hasPreviousCanonicalState;
        to.previousWatched = from.previousWatched;
        to.previousLastWatchedTs = from.previousLastWatchedTs;
    }

    private static void addConflict(CanonicalProgress out, String field, List<EpisodeUserState> states) {
        out.conflict = true;
        if (!out.conflictFields.contains(field)) out.conflictFields.add(field);
        if (states != null) for (EpisodeUserState state : states) addConflictState(out, state);
    }

    private static void addConflictState(CanonicalProgress out, EpisodeUserState state) {
        if (state == null) return;
        String key = stateKey(state);
        for (EpisodeUserState existing : out.conflictStates) {
            if (stateKey(existing).equals(key)) return;
        }
        out.conflictStates.add(EpisodeUserState.copyOf(state));
    }

    private static String stateKey(EpisodeUserState state) {
        return state.episodeId + "|" + state.sourceEntryId + "|" + state.sid + "|"
                + state.watched + "|" + state.positionMs + "|" + state.durationMs + "|" + state.updatedTs;
    }

    // ---------------------------------------------------------- state normalization / dedupe

    private static List<EpisodeUserState> normalizedConfirmedStates(AnimeTitle title,
                                                                     List<EpisodeUserState> input) {
        List<EpisodeUserState> out = new ArrayList<EpisodeUserState>();
        if (input == null) return out;
        for (EpisodeUserState state : input) {
            if (state == null) continue;
            AnimeEpisode canonical = CanonicalEpisodeService.findCanonical(title,
                    state.sourceEntryId, state.sid);
            if (canonical != null && state.episodeId.isEmpty()) {
                EpisodeUserState normalized = EpisodeUserState.copyOf(state);
                normalized.episodeId = canonical.id;
                out.add(normalized);
            } else {
                out.add(EpisodeUserState.copyOf(state));
            }
        }
        return out;
    }

    private static List<EpisodeUserState> dedupe(List<EpisodeUserState> input) {
        List<EpisodeUserState> out = new ArrayList<EpisodeUserState>();
        if (input == null) return out;
        for (EpisodeUserState state : input) {
            if (state == null) continue;
            boolean merged = false;
            for (int i = 0; i < out.size(); i++) {
                if (out.get(i).sameSourceBinding(state)) {
                    out.set(i, EpisodeUserState.mergeDeterministic(out.get(i), state));
                    merged = true;
                    break;
                }
            }
            if (!merged) out.add(EpisodeUserState.copyOf(state));
        }
        return out;
    }

    private static void mergeInto(List<EpisodeUserState> states, EpisodeUserState state) {
        for (int i = 0; i < states.size(); i++) {
            if (states.get(i).sameSourceBinding(state)) {
                states.set(i, EpisodeUserState.mergeDeterministic(states.get(i), state));
                return;
            }
        }
        states.add(EpisodeUserState.copyOf(state));
    }

    // ---------------------------------------------------------- canonical map / JSON

    private static Map<String, CanonicalProgress> mergeExisting(List<CanonicalProgress> input) {
        Map<String, CanonicalProgress> out = new LinkedHashMap<String, CanonicalProgress>();
        if (input == null) return out;
        for (CanonicalProgress progress : input) {
            if (progress == null) continue;
            CanonicalProgress previous = out.get(progress.episodeId);
            if (previous == null) {
                out.put(progress.episodeId, CanonicalProgress.copyOf(progress));
            } else {
                out.put(progress.episodeId, mergeExistingProgress(previous, progress));
            }
        }
        return out;
    }

    private static CanonicalProgress mergeExistingProgress(CanonicalProgress a, CanonicalProgress b) {
        CanonicalProgress out = CanonicalProgress.copyOf(a);
        out.watched = a.watched || b.watched;
        out.lastWatchedTs = Math.max(a.lastWatchedTs, b.lastWatchedTs);
        out.conflict = a.conflict || b.conflict;
        for (String field : b.conflictFields) if (!out.conflictFields.contains(field)) {
            out.conflictFields.add(field);
        }
        for (EpisodeUserState state : b.conflictStates) addConflictState(out, state);
        if (b.hasPreviousCanonicalState && !out.hasPreviousCanonicalState) {
            out.hasPreviousCanonicalState = true;
            out.previousWatched = b.previousWatched;
            out.previousLastWatchedTs = b.previousLastWatchedTs;
        } else if (a.hasPreviousCanonicalState && b.hasPreviousCanonicalState) {
            out.previousWatched = a.previousWatched || b.previousWatched;
            out.previousLastWatchedTs = Math.max(a.previousLastWatchedTs, b.previousLastWatchedTs);
        }
        return out;
    }

    private static JSONArray encodeStates(List<EpisodeUserState> states) throws Exception {
        JSONArray out = new JSONArray();
        for (EpisodeUserState state : states) out.put(UserStateCodec.encodeEpisodeUserState(state));
        return out;
    }

    private static AnimeEpisode findEpisodeById(AnimeTitle title, String episodeId) {
        for (AnimeSeason season : title.seasons) {
            for (AnimeEpisode episode : season.episodes) {
                if (episodeId.equals(episode.id)) return episode;
            }
        }
        return null;
    }

    private static CanonicalProgress findById(List<CanonicalProgress> input, String id) {
        if (input == null) return null;
        for (CanonicalProgress progress : input) {
            if (progress != null && id.equals(progress.episodeId)) return progress;
        }
        return null;
    }

    private static void add(Map<String, List<EpisodeUserState>> map, String key, EpisodeUserState state) {
        List<EpisodeUserState> list = map.get(key);
        if (list == null) { list = new ArrayList<EpisodeUserState>(); map.put(key, list); }
        list.add(EpisodeUserState.copyOf(state));
    }

}
