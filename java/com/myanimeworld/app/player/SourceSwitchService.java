package com.myanimeworld.app.player;

import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.episode.CanonicalEpisodeService;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.TitleUserState;
import com.myanimeworld.app.models.UserStateCodec;
import com.myanimeworld.app.progress.CanonicalProgress;
import com.myanimeworld.app.progress.UnifiedProgressService;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic pure-Java source switching (Stage III.2).
 *
 * PlaybackOptionResolver supplies only confirmed cached playback options.
 * UnifiedProgressService remains the writer of per-source and canonical progress.
 * No position or duration is copied between source bindings. The canonical
 * history projection is updated in titles_v1 and progress_v1.titleStates in one
 * commit after the progress write; a failed projection commit triggers rollback.
 */
public final class SourceSwitchService {
    public static final String ERROR_INVALID_REQUEST = "INVALID_REQUEST";
    public static final String ERROR_EPISODE_NOT_IN_TITLE = "EPISODE_NOT_IN_TITLE";
    public static final String ERROR_INVALID_SOURCE_ENTRY = "INVALID_SOURCE_ENTRY";
    public static final String ERROR_STORAGE_NOT_ACTIVE = "STORAGE_NOT_ACTIVE";
    public static final String ERROR_TARGET_SOURCE_NOT_FOUND = "TARGET_SOURCE_NOT_FOUND";
    public static final String ERROR_TARGET_NOT_AVAILABLE = "TARGET_NOT_AVAILABLE";
    public static final String ERROR_AMBIGUOUS_PLAYER = "AMBIGUOUS_PLAYER";
    public static final String ERROR_PLAYER_NOT_FOUND = "PLAYER_NOT_FOUND";
    public static final String ERROR_FROM_STATE_NOT_FOUND = "FROM_STATE_NOT_FOUND";
    public static final String ERROR_BINDING_CONFLICT = "BINDING_CONFLICT";
    public static final String ERROR_PROGRESS = "PROGRESS_ERROR";

    public static final String WARNING_NO_TARGET_POSITION = "NO_TARGET_POSITION";
    public static final String WARNING_POSITION_NOT_RESTORABLE = "POSITION_NOT_RESTORABLE";
    public static final String WARNING_WATCHED_CONFLICT = "WATCHED_CONFLICT";
    public static final String WARNING_ROLLBACK_FAILED = "ROLLBACK_FAILED";

    private final UnifiedProgressService progress;
    private final StorageManager storage;

    public SourceSwitchService(UnifiedProgressService progress, StorageManager storage) {
        if (progress == null || storage == null) {
            throw new IllegalArgumentException("progress and storage are required");
        }
        this.progress = progress;
        this.storage = storage;
    }

    public SourceSwitchService(PrefStore store) {
        this(new UnifiedProgressService(requireStore(store)), new StorageManager(store));
    }

    private static PrefStore requireStore(PrefStore store) {
        if (store == null) throw new IllegalArgumentException("store is required");
        return store;
    }

    /** Input context for one deterministic switch. */
    public static final class Request {
        public AnimeTitle title;
        public AnimeEpisode episode;
        public List<SourceTitleSnapshot> snapshots = new ArrayList<SourceTitleSnapshot>();
        public String fromSourceEntryId = "";
        public String toSourceEntryId = "";
        /** Optional confirmed source sid; empty means the unique confirmed ref. */
        public String fromSid = "";
        /** Optional player key; required only when several players are available. */
        public String toPlayerKey = "";
        /** Explicit timestamp; the service never reads the wall clock. */
        public long timestampMs = 0;
        /** Optional explicit watched value for the target; null preserves it. */
        public Boolean watched = null;
    }

    private static final class RefSelection {
        AnimeEpisodeRef ref;
        String error = PlaybackOptionResolver.REASON_UNCONFIRMED_MAPPING;
    }

    /**
     * Switches to the requested source. A missing target episode/player fails
     * before any write. A missing target position does not fail the switch, but
     * is reported through positionRestored=false and positionWarning.
     */
    public SourceSwitchResult switchSource(Request request) {
        SourceSwitchResult out = new SourceSwitchResult();
        if (request == null || request.title == null || request.episode == null
                || request.timestampMs < 0) {
            return fail(out, ERROR_INVALID_REQUEST);
        }
        out.titleId = value(request.title.id);
        out.canonicalEpisodeId = value(request.episode.id);
        out.fromSourceEntryId = value(request.fromSourceEntryId);
        out.toSourceEntryId = value(request.toSourceEntryId);
        AnimeEpisode canonical = findEpisode(request.title, request.episode.id);
        if (canonical == null) return fail(out, ERROR_EPISODE_NOT_IN_TITLE);
        out.canonicalEpisodeId = canonical.id;
        if (out.fromSourceEntryId.isEmpty() || out.toSourceEntryId.isEmpty()) {
            return fail(out, ERROR_INVALID_SOURCE_ENTRY);
        }

        JSONObject originalTitlesObject = storage.readTitles();
        JSONObject originalProgressObject = storage.readProgress();
        if (originalTitlesObject == null || originalProgressObject == null) {
            return fail(out, ERROR_STORAGE_NOT_ACTIVE);
        }
        String originalTitles = originalTitlesObject.toString();
        String originalProgress = originalProgressObject.toString();
        TitleUserState originalUserState = TitleUserState.copyOf(request.title.userState);
        boolean mayHaveChanged = false;
        try {
            List<PlaybackOption> options = PlaybackOptionResolver.resolve(
                    request.title, canonical, request.snapshots);
            out.options.addAll(options);
            PlaybackOption selected = selectTarget(options, out.toSourceEntryId,
                    value(request.toPlayerKey), out);
            if (selected == null) return out;
            out.selectedOption = selected;
            out.toSid = value(selected.sid);
            // Label/index fallback may return a new snapshot sid. The confirmed
            // ref remains the binding for canonical lookup and per-source state.
            out.toBindingSid = value(selected.confirmedSid);
            if (out.toBindingSid.isEmpty()) out.toBindingSid = out.toSid;
            out.toLabel = value(selected.label);
            out.playerUrl = value(selected.playerUrl);
            out.playerKey = value(selected.playerKey);

            AnimeEpisode mapped = CanonicalEpisodeService.findCanonical(
                    request.title, out.toSourceEntryId, out.toBindingSid);
            if (mapped == null || !canonical.id.equals(mapped.id)) {
                return fail(out, PlaybackOptionResolver.REASON_UNCONFIRMED_MAPPING);
            }

            RefSelection fromRef = confirmedRef(canonical, out.fromSourceEntryId,
                    value(request.fromSid));
            if (fromRef.ref == null) return fail(out, fromRef.error);
            List<EpisodeUserState> states = storage.readEpisodeStates();
            EpisodeUserState from = findState(states, out.fromSourceEntryId,
                    fromRef.ref.sourceEpisodeSid);
            if (from == null) return fail(out, ERROR_FROM_STATE_NOT_FOUND);
            if (!from.episodeId.isEmpty() && !canonical.id.equals(from.episodeId)) {
                return fail(out, ERROR_BINDING_CONFLICT);
            }
            out.fromState = EpisodeUserState.copyOf(from);
            out.fromState.episodeId = canonical.id;

            EpisodeUserState existingTarget = findState(states, out.toSourceEntryId, out.toBindingSid);
            boolean targetExisted = existingTarget != null;
            EpisodeUserState target;
            if (existingTarget == null) {
                target = new EpisodeUserState(canonical.id, out.toSourceEntryId, out.toBindingSid);
                target.watched = request.watched != null ? request.watched.booleanValue() : false;
                target.updatedTs = request.timestampMs;
            } else {
                if (!existingTarget.episodeId.isEmpty()
                        && !canonical.id.equals(existingTarget.episodeId)) {
                    return fail(out, ERROR_BINDING_CONFLICT);
                }
                target = EpisodeUserState.copyOf(existingTarget);
                target.episodeId = canonical.id;
                if (request.watched != null) {
                    boolean changed = target.watched != request.watched.booleanValue();
                    target.watched = request.watched.booleanValue();
                    if (changed) target.updatedTs = request.timestampMs;
                }
            }

            out.positionRestored = targetExisted && isRestorable(existingTarget);
            if (out.positionRestored) {
                out.positionMs = existingTarget.positionMs;
                out.durationMs = existingTarget.durationMs;
            } else {
                out.positionMs = 0;
                out.durationMs = 0;
                out.positionWarning = targetExisted
                        ? WARNING_POSITION_NOT_RESTORABLE : WARNING_NO_TARGET_POSITION;
                addWarning(out, out.positionWarning);
            }
            out.toState = EpisodeUserState.copyOf(target);

            mayHaveChanged = true;
            UnifiedProgressService.WriteResult write = progress.writeSourceProgress(
                    request.title, target);
            if (write.unmapped) {
                rollback(originalTitles, originalProgress);
                return fail(out, PlaybackOptionResolver.REASON_UNCONFIRMED_MAPPING);
            }
            for (String warning : write.warnings) addWarning(out, warning);

            CanonicalProgress aggregated = progress.readAggregated(request.title, canonical.id);
            out.watched = aggregated.watched;
            out.watchedConflict = aggregated.conflict
                    && aggregated.conflictFields.contains("watched");
            if (out.watchedConflict) addWarning(out, WARNING_WATCHED_CONFLICT);

            TitleUserState updated = TitleUserState.copyOf(request.title.userState);
            if (updated.titleId.isEmpty()) updated.titleId = request.title.id;
            updated.lastEpisodeId = canonical.id;
            updated.lastWatchTs = Math.max(updated.lastWatchTs, request.timestampMs);
            updated.lastPositionMs = out.positionMs;
            updated.lastDurationMs = out.durationMs;
            updated.updatedTs = Math.max(updated.updatedTs, request.timestampMs);
            // A source switch never removes watched IDs. False/conflicting values
            // remain subject to UnifiedProgressService/manual resolution.
            if (!aggregated.conflict && aggregated.watched
                    && !updated.watchedEpisodeIds.contains(canonical.id)) {
                updated.watchedEpisodeIds.add(canonical.id);
            }

            persistHistoryProjection(request.title, updated);
            request.title.userState = updated;
            out.titleUserState = TitleUserState.copyOf(updated);
            if (!out.historyEpisodeIds.contains(canonical.id)) {
                out.historyEpisodeIds.add(canonical.id);
            }

            List<EpisodeUserState> canonicalStates = readCanonicalStates(request.title, canonical);
            out.sourceStates.addAll(canonicalStates);
            out.fromState = findState(canonicalStates, out.fromSourceEntryId,
                    fromRef.ref.sourceEpisodeSid);
            out.toState = findState(canonicalStates, out.toSourceEntryId, out.toBindingSid);
            if (out.fromState == null || out.toState == null) {
                throw new Exception("canonical source state was not persisted");
            }
            out.success = true;
            out.error = "";
            return out;
        } catch (Exception e) {
            if (mayHaveChanged) {
                request.title.userState = originalUserState;
                out.titleUserState = null;
                out.historyEpisodeIds.clear();
                if (!rollback(originalTitles, originalProgress)) {
                    addWarning(out, WARNING_ROLLBACK_FAILED);
                }
            }
            return fail(out, ERROR_PROGRESS);
        }
    }

    /** Alias with a verb-oriented name for callers. */
    public SourceSwitchResult switchTo(Request request) {
        return switchSource(request);
    }

    private PlaybackOption selectTarget(List<PlaybackOption> options, String targetEntryId,
                                        String playerKey, SourceSwitchResult out) {
        List<PlaybackOption> available = new ArrayList<PlaybackOption>();
        PlaybackOption unavailable = null;
        boolean targetSeen = false;
        for (PlaybackOption option : options) {
            if (option == null || !targetEntryId.equals(value(option.sourceEntryId))) continue;
            targetSeen = true;
            if (!option.available) {
                if (unavailable == null) unavailable = option;
                continue;
            }
            if (playerKey.isEmpty() || playerKey.equals(value(option.playerKey))) {
                available.add(option);
            }
        }
        if (available.isEmpty()) {
            if (unavailable != null && (playerKey.isEmpty()
                    || playerKey.equals(value(unavailable.playerKey)))) {
                fail(out, value(unavailable.reason));
            } else if (!targetSeen) {
                fail(out, ERROR_TARGET_SOURCE_NOT_FOUND);
            } else {
                fail(out, ERROR_PLAYER_NOT_FOUND);
            }
            return null;
        }
        if (available.size() > 1) {
            fail(out, ERROR_AMBIGUOUS_PLAYER);
            return null;
        }
        return available.get(0);
    }

    private static RefSelection confirmedRef(AnimeEpisode episode, String sourceEntryId,
                                              String requestedSid) {
        RefSelection selection = new RefSelection();
        if (episode.sourceRefs == null) return selection;
        for (AnimeEpisodeRef ref : episode.sourceRefs) {
            if (ref == null || !ref.confirmed
                    || !sourceEntryId.equals(value(ref.sourceEntryId))) continue;
            if (!requestedSid.isEmpty() && !requestedSid.equals(value(ref.sourceEpisodeSid))) continue;
            if (selection.ref == null) {
                selection.ref = ref;
                selection.error = "";
            } else if (!sameRef(selection.ref, ref)) {
                selection.ref = null;
                selection.error = PlaybackOptionResolver.REASON_AMBIGUOUS_MAPPING;
                return selection;
            }
        }
        return selection;
    }

    private static boolean sameRef(AnimeEpisodeRef a, AnimeEpisodeRef b) {
        return value(a.sourceEntryId).equals(value(b.sourceEntryId))
                && value(a.sourceEpisodeSid).equals(value(b.sourceEpisodeSid))
                && value(a.label).equals(value(b.label))
                && a.sourceIndex == b.sourceIndex;
    }

    private static EpisodeUserState findState(List<EpisodeUserState> states,
                                               String sourceEntryId, String sid) {
        if (states == null) return null;
        for (EpisodeUserState state : states) {
            if (state != null && sourceEntryId.equals(value(state.sourceEntryId))
                    && sid.equals(value(state.sid))) return EpisodeUserState.copyOf(state);
        }
        return null;
    }

    private static boolean isRestorable(EpisodeUserState state) {
        return state != null && state.durationMs > 0 && state.positionMs >= 0
                && state.positionMs <= state.durationMs;
    }

    private static AnimeEpisode findEpisode(AnimeTitle title, String episodeId) {
        if (title == null || title.seasons == null) return null;
        for (com.myanimeworld.app.models.AnimeSeason season : title.seasons) {
            if (season == null || season.episodes == null) continue;
            for (AnimeEpisode episode : season.episodes) {
                if (episode != null && episodeId.equals(value(episode.id))) return episode;
            }
        }
        return null;
    }

    private List<EpisodeUserState> readCanonicalStates(AnimeTitle title, AnimeEpisode canonical)
            throws Exception {
        List<EpisodeUserState> input = storage.readEpisodeStates();
        Map<String, EpisodeUserState> deduped = new LinkedHashMap<String, EpisodeUserState>();
        for (EpisodeUserState state : input) {
            if (state == null) continue;
            AnimeEpisode mapped = CanonicalEpisodeService.findCanonical(title,
                    state.sourceEntryId, state.sid);
            if (mapped == null || !canonical.id.equals(mapped.id)) continue;
            EpisodeUserState copy = EpisodeUserState.copyOf(state);
            copy.episodeId = canonical.id;
            String key = value(state.sourceEntryId) + "|" + value(state.sid);
            EpisodeUserState previous = deduped.get(key);
            deduped.put(key, previous == null ? copy
                    : EpisodeUserState.mergeDeterministic(previous, copy));
        }
        return new ArrayList<EpisodeUserState>(deduped.values());
    }

    /** Writes both title projections in one atomic PrefStore commit. */
    private void persistHistoryProjection(AnimeTitle title, TitleUserState updated)
            throws Exception {
        JSONObject titlesJson = storage.readTitles();
        JSONObject progressJson = storage.readProgress();
        if (titlesJson == null || progressJson == null) throw new Exception("storage is not active");
        if (!replaceTitleUserState(titlesJson, title.id, updated)) {
            throw new Exception("title is not present in titles_v1");
        }
        replaceTitleState(progressJson, title.id, updated);
        boolean committed = storage.store().edit()
                .putString(StorageManager.KEY_TITLES, titlesJson.toString())
                .putString(StorageManager.KEY_PROGRESS, progressJson.toString())
                .commit();
        if (!committed) throw new Exception("history projection commit failed");
    }

    private static boolean replaceTitleUserState(JSONObject titlesJson, String titleId,
                                                  TitleUserState updated) throws Exception {
        JSONArray titles = titlesJson.optJSONArray("titles");
        if (titles == null) return false;
        JSONArray deduped = new JSONArray();
        boolean found = false;
        for (int i = 0; i < titles.length(); i++) {
            JSONObject wrapper = titles.getJSONObject(i);
            JSONObject body = wrapper.optJSONObject("title");
            if (body == null || !titleId.equals(body.optString("id", ""))) {
                deduped.put(wrapper);
                continue;
            }
            if (found) continue; // canonical title IDs are unique in the projection
            // Patch only the history projection. Re-encoding the cached title
            // would materialize legacy defaults in sourceRefs and silently
            // rewrite confirmed/sourceIndex metadata; preserve the raw graph.
            body.put("userState",
                    UserStateCodec.encodeTitleUserState(updated).optJSONObject("state"));
            deduped.put(wrapper);
            found = true;
        }
        if (!found) return false;
        titlesJson.put("titles", deduped);
        return true;
    }

    private static void replaceTitleState(JSONObject progressJson, String titleId,
                                           TitleUserState updated) throws Exception {
        JSONArray states = progressJson.optJSONArray("titleStates");
        if (states == null) states = new JSONArray();
        JSONArray deduped = new JSONArray();
        boolean found = false;
        for (int i = 0; i < states.length(); i++) {
            JSONObject wrapper = states.getJSONObject(i);
            JSONObject body = wrapper.optJSONObject("state");
            if (body == null || !titleId.equals(body.optString("titleId", ""))) {
                deduped.put(wrapper);
                continue;
            }
            if (found) continue; // one history projection per canonical title
            deduped.put(UserStateCodec.encodeTitleUserState(updated));
            found = true;
        }
        if (!found) deduped.put(UserStateCodec.encodeTitleUserState(updated));
        progressJson.put("titleStates", deduped);
    }

    private boolean rollback(String originalTitles, String originalProgress) {
        PrefStore.Editor editor = storage.store().edit();
        if (originalTitles == null) editor.remove(StorageManager.KEY_TITLES);
        else editor.putString(StorageManager.KEY_TITLES, originalTitles);
        if (originalProgress == null) editor.remove(StorageManager.KEY_PROGRESS);
        else editor.putString(StorageManager.KEY_PROGRESS, originalProgress);
        return editor.commit();
    }

    private static SourceSwitchResult fail(SourceSwitchResult out, String error) {
        out.success = false;
        out.error = error == null || error.isEmpty() ? ERROR_PROGRESS : error;
        return out;
    }

    private static void addWarning(SourceSwitchResult out, String warning) {
        if (warning != null && !warning.isEmpty() && !out.warnings.contains(warning)) {
            out.warnings.add(warning);
        }
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
