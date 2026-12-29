package com.myanimeworld.app.progress;

import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.ModelValidator;
import com.myanimeworld.app.models.UserStateCodec;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Canonical progress for one AnimeEpisode (Stage II.2).
 *
 * There is deliberately NO canonical positionMs/durationMs: those values stay
 * in per-source EpisodeUserState. watched is aggregated with OR over confirmed
 * mappings; lastWatchedTs is monotonic max. Conflicts retain full source
 * snapshots and, when needed, the previous canonical watched/ts values.
 */
public final class CanonicalProgress {
    public static final int SCHEMA_VERSION = 1;

    public String episodeId = "";
    public boolean watched = false;
    public long lastWatchedTs = 0;
    public boolean conflict = false;
    public final List<String> conflictFields = new ArrayList<String>();
    /** Full per-source states involved in a conflict (audit, not aggregated progress). */
    public final List<EpisodeUserState> conflictStates = new ArrayList<EpisodeUserState>();
    public boolean hasPreviousCanonicalState = false;
    public boolean previousWatched = false;
    public long previousLastWatchedTs = 0;

    public CanonicalProgress() {}

    public CanonicalProgress(String episodeId) {
        this.episodeId = episodeId == null ? "" : episodeId;
    }

    public List<String> validate() {
        List<String> errors = new ArrayList<String>();
        if (episodeId == null || episodeId.isEmpty()) errors.add("empty canonical episodeId");
        if (lastWatchedTs < 0) errors.add("negative lastWatchedTs");
        if (conflict && conflictFields.isEmpty()) errors.add("conflict=true but conflictFields empty");
        if (hasPreviousCanonicalState && previousLastWatchedTs < 0) {
            errors.add("negative previousLastWatchedTs");
        }
        for (EpisodeUserState state : conflictStates) {
            errors.addAll(ModelValidator.validateEpisodeUserState(state));
        }
        return errors;
    }

    public JSONObject toJson() throws JSONException {
        List<String> errors = validate();
        if (!errors.isEmpty()) throw new JSONException("canonical progress validation failed: " + errors);
        JSONObject state = new JSONObject();
        state.put("episodeId", episodeId);
        state.put("watched", watched);
        state.put("lastWatchedTs", lastWatchedTs);
        state.put("conflict", conflict);
        JSONArray fields = new JSONArray();
        for (String field : conflictFields) fields.put(field);
        state.put("conflictFields", fields);
        JSONArray states = new JSONArray();
        for (EpisodeUserState conflictState : conflictStates) {
            states.put(UserStateCodec.encodeEpisodeUserState(conflictState));
        }
        state.put("conflictStates", states);
        state.put("hasPreviousCanonicalState", hasPreviousCanonicalState);
        state.put("previousWatched", previousWatched);
        state.put("previousLastWatchedTs", previousLastWatchedTs);
        JSONObject root = new JSONObject();
        root.put("schema", SCHEMA_VERSION);
        root.put("type", "canonical_episode_progress");
        root.put("state", state);
        return root;
    }

    public static CanonicalProgress fromJson(JSONObject root) throws JSONException {
        if (root == null) throw new JSONException("null canonical progress root");
        if (root.optInt("schema", -1) != SCHEMA_VERSION) {
            throw new JSONException("unsupported canonical progress schema");
        }
        if (!"canonical_episode_progress".equals(root.optString("type", ""))) {
            throw new JSONException("unexpected canonical progress type");
        }
        JSONObject state = root.getJSONObject("state");
        CanonicalProgress out = new CanonicalProgress(state.optString("episodeId", ""));
        out.watched = state.optBoolean("watched", false);
        out.lastWatchedTs = state.optLong("lastWatchedTs", 0);
        out.conflict = state.optBoolean("conflict", false);
        JSONArray fields = state.optJSONArray("conflictFields");
        if (fields != null) for (int i = 0; i < fields.length(); i++) {
            out.conflictFields.add(fields.optString(i, ""));
        }
        JSONArray states = state.optJSONArray("conflictStates");
        if (states != null) for (int i = 0; i < states.length(); i++) {
            out.conflictStates.add(UserStateCodec.decodeEpisodeUserState(states.getJSONObject(i)));
        }
        out.hasPreviousCanonicalState = state.optBoolean("hasPreviousCanonicalState", false);
        out.previousWatched = state.optBoolean("previousWatched", false);
        out.previousLastWatchedTs = state.optLong("previousLastWatchedTs", 0);
        List<String> errors = out.validate();
        if (!errors.isEmpty()) throw new JSONException("canonical progress validation failed: " + errors);
        return out;
    }

    public static CanonicalProgress copyOf(CanonicalProgress other) {
        if (other == null) return new CanonicalProgress();
        CanonicalProgress out = new CanonicalProgress(other.episodeId);
        out.watched = other.watched;
        out.lastWatchedTs = other.lastWatchedTs;
        out.conflict = other.conflict;
        out.conflictFields.addAll(other.conflictFields);
        for (EpisodeUserState state : other.conflictStates) out.conflictStates.add(EpisodeUserState.copyOf(state));
        out.hasPreviousCanonicalState = other.hasPreviousCanonicalState;
        out.previousWatched = other.previousWatched;
        out.previousLastWatchedTs = other.previousLastWatchedTs;
        return out;
    }
}
