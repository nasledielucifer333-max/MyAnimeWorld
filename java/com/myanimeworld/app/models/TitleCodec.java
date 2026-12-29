package com.myanimeworld.app.models;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

/**
 * JSON-кодек графа AnimeTitle (сезоны, серии, источники, общее состояние).
 * Schema version: 1 (аддитивные поля опциональны, старые данные декодируются с defaults).
 * Десериализация отклоняет неизвестные версии; данные проходят ModelValidator.validateTitle.
 */
public final class TitleCodec {
    public static final int SCHEMA_VERSION = 1;
    private TitleCodec() {}

    public static JSONObject encode(AnimeTitle t) throws JSONException {
        JSONObject root = new JSONObject();
        root.put("schema", SCHEMA_VERSION);
        root.put("type", "anime_title");
        root.put("title", encodeTitle(t));
        return root;
    }

    public static AnimeTitle decode(JSONObject root) throws JSONException {
        if (root == null) throw new JSONException("null root");
        int schema = root.optInt("schema", -1);
        if (schema != SCHEMA_VERSION) {
            throw new JSONException("unsupported schema version: " + schema + " (expected " + SCHEMA_VERSION + ")");
        }
        if (!"anime_title".equals(root.optString("type", ""))) {
            throw new JSONException("unexpected type: " + root.optString("type", ""));
        }
        AnimeTitle t = decodeTitle(root.getJSONObject("title"));
        List<String> errors = ModelValidator.validateTitle(t);
        if (!errors.isEmpty()) throw new JSONException("validation failed: " + errors);
        return t;
    }

    private static JSONObject encodeTitle(AnimeTitle t) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", t.id);
        o.put("canonicalTitle", t.canonicalTitle);
        JSONArray alts = new JSONArray();
        for (String a : t.altNames) alts.put(a);
        o.put("altNames", alts);
        o.put("year", t.year);
        o.put("poster", t.poster);
        o.put("description", t.description);
        JSONArray seasons = new JSONArray();
        for (AnimeSeason s : t.seasons) seasons.put(encodeSeason(s));
        o.put("seasons", seasons);
        JSONArray entries = new JSONArray();
        for (AnimeSourceEntry e : t.sourceEntries) entries.put(encodeSourceEntry(e));
        o.put("sourceEntries", entries);
        if (t.userState.titleId.isEmpty()) t.userState.titleId = t.id;
        o.put("userState", UserStateCodec.encodeTitleUserState(t.userState).optJSONObject("state"));
        return o;
    }

    private static AnimeTitle decodeTitle(JSONObject o) throws JSONException {
        AnimeTitle t = new AnimeTitle();
        t.id = o.getString("id");
        t.canonicalTitle = o.optString("canonicalTitle", "");
        JSONArray alts = o.optJSONArray("altNames");
        if (alts != null) for (int i = 0; i < alts.length(); i++) t.altNames.add(alts.optString(i, ""));
        t.year = o.optInt("year", 0);
        t.poster = o.optString("poster", "");
        t.description = o.optString("description", "");
        JSONArray seasons = o.optJSONArray("seasons");
        if (seasons != null) for (int i = 0; i < seasons.length(); i++) t.seasons.add(decodeSeason(seasons.getJSONObject(i)));
        JSONArray entries = o.optJSONArray("sourceEntries");
        if (entries != null) for (int i = 0; i < entries.length(); i++) t.sourceEntries.add(decodeSourceEntry(entries.getJSONObject(i)));
        JSONObject us = o.optJSONObject("userState");
        t.userState = us == null ? new TitleUserState(t.id) : UserStateCodec.decodeTitleUserState(us);
        if (t.userState.titleId.isEmpty()) t.userState.titleId = t.id;
        return t;
    }

    private static JSONObject encodeSeason(AnimeSeason s) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", s.id);
        o.put("titleId", s.titleId);
        o.put("kind", s.kind);
        o.put("seasonKey", s.seasonKey);
        o.put("number", s.number);
        o.put("title", s.title);
        JSONArray eps = new JSONArray();
        for (AnimeEpisode e : s.episodes) eps.put(encodeEpisode(e));
        o.put("episodes", eps);
        return o;
    }

    private static AnimeSeason decodeSeason(JSONObject o) throws JSONException {
        AnimeSeason s = new AnimeSeason();
        s.id = o.getString("id");
        s.titleId = o.optString("titleId", "");
        s.kind = o.optString("kind", SeasonKind.UNKNOWN);
        if (!SeasonKind.isValid(s.kind)) s.kind = SeasonKind.UNKNOWN;
        s.seasonKey = o.optString("seasonKey", "1");
        s.number = o.optInt("number", 0);
        s.title = o.optString("title", "");
        JSONArray eps = o.optJSONArray("episodes");
        if (eps != null) for (int i = 0; i < eps.length(); i++) s.episodes.add(decodeEpisode(eps.getJSONObject(i)));
        return s;
    }

    private static JSONObject encodeEpisode(AnimeEpisode e) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", e.id);
        o.put("seasonId", e.seasonId);
        o.put("number", e.number);
        o.put("label", e.label);
        JSONArray refs = new JSONArray();
        for (AnimeEpisodeRef r : e.sourceRefs) {
            JSONObject ro = new JSONObject();
            ro.put("sourceEntryId", r.sourceEntryId);
            ro.put("sourceEpisodeSid", r.sourceEpisodeSid);
            ro.put("label", r.label);
            ro.put("confirmed", r.confirmed);
            ro.put("sourceIndex", r.sourceIndex);
            refs.put(ro);
        }
        o.put("sourceRefs", refs);
        return o;
    }

    private static AnimeEpisode decodeEpisode(JSONObject o) throws JSONException {
        AnimeEpisode e = new AnimeEpisode();
        e.id = o.getString("id");
        e.seasonId = o.optString("seasonId", "");
        e.number = o.optInt("number", 0);
        e.label = o.optString("label", "");
        JSONArray refs = o.optJSONArray("sourceRefs");
        if (refs != null) for (int i = 0; i < refs.length(); i++) {
            JSONObject ro = refs.getJSONObject(i);
            AnimeEpisodeRef r = new AnimeEpisodeRef();
            r.sourceEntryId = ro.optString("sourceEntryId", "");
            r.sourceEpisodeSid = ro.optString("sourceEpisodeSid", "");
            r.label = ro.optString("label", "");
            // Missing confirmation is unconfirmed; legacy mappings require explicit
            // confirmMapping (or a separate migration policy) before use.
            r.confirmed = ro.optBoolean("confirmed", false);
            r.sourceIndex = ro.optInt("sourceIndex", -1);
            e.sourceRefs.add(r);
        }
        return e;
    }

    private static JSONObject encodeSourceEntry(AnimeSourceEntry e) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", e.id);
        o.put("titleId", e.titleId);
        o.put("seasonId", e.seasonId);
        o.put("source", e.source);
        o.put("sourceKey", e.sourceKey);
        o.put("sectionKey", e.sectionKey);
        o.put("url", e.url);
        o.put("externalId", e.externalId);
        o.put("available", e.available);
        o.put("lastCheckedTs", e.lastCheckedTs);
        JSONArray sids = new JSONArray();
        for (String sid : e.episodeSids) sids.put(sid);
        o.put("episodeSids", sids);
        return o;
    }

    private static AnimeSourceEntry decodeSourceEntry(JSONObject o) throws JSONException {
        AnimeSourceEntry e = new AnimeSourceEntry();
        e.id = o.getString("id");
        e.titleId = o.optString("titleId", "");
        e.seasonId = o.optString("seasonId", "");
        e.source = o.optString("source", "animakima");
        e.sourceKey = o.optString("sourceKey", "");
        e.sectionKey = o.optString("sectionKey", "");
        e.url = o.optString("url", "");
        e.externalId = o.optString("externalId", "");
        e.available = o.optBoolean("available", true);
        e.lastCheckedTs = o.optLong("lastCheckedTs", 0);
        JSONArray sids = o.optJSONArray("episodeSids");
        if (sids != null) for (int i = 0; i < sids.length(); i++) e.episodeSids.add(sids.optString(i, ""));
        return e;
    }
}
