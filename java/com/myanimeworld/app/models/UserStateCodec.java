package com.myanimeworld.app.models;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

/**
 * JSON-кодек пользовательских состояний (уровень 1: TitleUserState, EpisodeUserState).
 * Schema version: 1 (аддитивные поля опциональны).
 * EpisodeUserState хранит per-source прогресс: sourceEntryId + sid.
 * TitleUserState хранит conflict-флаг и кандидатов для ручного разрешения (дизайн 1.5).
 */
public final class UserStateCodec {
    public static final int SCHEMA_VERSION = 1;
    private UserStateCodec() {}

    public static JSONObject encodeTitleUserState(TitleUserState st) throws JSONException {
        JSONObject root = new JSONObject();
        root.put("schema", SCHEMA_VERSION);
        root.put("type", "title_user_state");
        root.put("state", encodeTitleUserStateBody(st));
        return root;
    }

    public static TitleUserState decodeTitleUserState(JSONObject body) throws JSONException {
        TitleUserState st = new TitleUserState();
        st.titleId = body.optString("titleId", "");
        st.inLibrary = body.optBoolean("inLibrary", false);
        st.favorite = body.optBoolean("favorite", false);
        st.watchStatus = body.optString("watchStatus", "");
        st.rating = body.optInt("rating", 0);
        JSONArray watched = body.optJSONArray("watchedEpisodeIds");
        if (watched != null) for (int i = 0; i < watched.length(); i++) st.watchedEpisodeIds.add(watched.optString(i, ""));
        st.addedTs = body.optLong("addedTs", 0);
        st.updatedTs = body.optLong("updatedTs", 0);
        st.lastWatchTs = body.optLong("lastWatchTs", 0);
        st.conflict = body.optBoolean("conflict", false);
        JSONArray fields = body.optJSONArray("conflictFields");
        if (fields != null) for (int i = 0; i < fields.length(); i++) st.conflictFields.add(fields.optString(i, ""));
        JSONArray wc = body.optJSONArray("watchStatusCandidates");
        if (wc != null) for (int i = 0; i < wc.length(); i++) st.watchStatusCandidates.add(wc.optString(i, ""));
        JSONArray rc = body.optJSONArray("ratingCandidates");
        if (rc != null) for (int i = 0; i < rc.length(); i++) st.ratingCandidates.add(rc.optInt(i, 0));
        // legacy projection (не канонический прогресс)
        st.lastEpisodeId = body.optString("lastEpisodeId", "");
        st.lastPositionMs = body.optLong("lastPositionMs", 0);
        st.lastDurationMs = body.optLong("lastDurationMs", 0);
        List<String> errors = ModelValidator.validateTitleUserState(st);
        if (!ModelValidator.isValidWatchStatus(st.watchStatus)) errors.add("invalid watchStatus: '" + st.watchStatus + "'");
        if (!errors.isEmpty()) throw new JSONException("validation failed: " + errors);
        return st;
    }

    private static JSONObject encodeTitleUserStateBody(TitleUserState st) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("titleId", st.titleId);
        o.put("inLibrary", st.inLibrary);
        o.put("favorite", st.favorite);
        o.put("watchStatus", st.watchStatus);
        o.put("rating", st.rating);
        JSONArray watched = new JSONArray();
        for (String ep : st.sortedWatchedEpisodeIds()) watched.put(ep);
        o.put("watchedEpisodeIds", watched);
        o.put("addedTs", st.addedTs);
        o.put("updatedTs", st.updatedTs);
        o.put("lastWatchTs", st.lastWatchTs);
        o.put("conflict", st.conflict);
        JSONArray fields = new JSONArray();
        for (String f : st.conflictFields) fields.put(f);
        o.put("conflictFields", fields);
        JSONArray wc = new JSONArray();
        for (String c : st.watchStatusCandidates) wc.put(c);
        o.put("watchStatusCandidates", wc);
        JSONArray rc = new JSONArray();
        for (int c : st.ratingCandidates) rc.put(c);
        o.put("ratingCandidates", rc);
        o.put("lastEpisodeId", st.lastEpisodeId);
        o.put("lastPositionMs", st.lastPositionMs);
        o.put("lastDurationMs", st.lastDurationMs);
        return o;
    }

    public static JSONObject encodeEpisodeUserState(EpisodeUserState st) throws JSONException {
        JSONObject root = new JSONObject();
        root.put("schema", SCHEMA_VERSION);
        root.put("type", "episode_user_state");
        JSONObject o = new JSONObject();
        o.put("episodeId", st.episodeId);
        o.put("sourceEntryId", st.sourceEntryId);
        o.put("sid", st.sid);
        o.put("watched", st.watched);
        o.put("positionMs", st.positionMs);
        o.put("durationMs", st.durationMs);
        o.put("updatedTs", st.updatedTs);
        root.put("state", o);
        return root;
    }

    public static EpisodeUserState decodeEpisodeUserState(JSONObject root) throws JSONException {
        if (root == null) throw new JSONException("null root");
        int schema = root.optInt("schema", -1);
        if (schema != SCHEMA_VERSION) {
            throw new JSONException("unsupported schema version: " + schema + " (expected " + SCHEMA_VERSION + ")");
        }
        if (!"episode_user_state".equals(root.optString("type", ""))) {
            throw new JSONException("unexpected type: " + root.optString("type", ""));
        }
        JSONObject o = root.getJSONObject("state");
        EpisodeUserState st = new EpisodeUserState();
        st.episodeId = o.optString("episodeId", "");
        st.sourceEntryId = o.optString("sourceEntryId", "");
        st.sid = o.optString("sid", "");
        st.watched = o.optBoolean("watched", false);
        st.positionMs = o.optLong("positionMs", 0);
        st.durationMs = o.optLong("durationMs", 0);
        st.updatedTs = o.optLong("updatedTs", 0);
        List<String> errors = ModelValidator.validateEpisodeUserState(st);
        if (!errors.isEmpty()) throw new JSONException("validation failed: " + errors);
        return st;
    }

    /** Декодирование TitleUserState из обёртки со schema version. */
    public static TitleUserState decodeTitleUserStateWrapped(JSONObject root) throws JSONException {
        if (root == null) throw new JSONException("null root");
        int schema = root.optInt("schema", -1);
        if (schema != SCHEMA_VERSION) {
            throw new JSONException("unsupported schema version: " + schema + " (expected " + SCHEMA_VERSION + ")");
        }
        if (!"title_user_state".equals(root.optString("type", ""))) {
            throw new JSONException("unexpected type: " + root.optString("type", ""));
        }
        return decodeTitleUserState(root.getJSONObject("state"));
    }
}
