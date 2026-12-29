package com.myanimeworld.app.models;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * ONLY-READ адаптер legacy-форматов Store (ЭТАП I.1, доработка).
 * Читает JSON той же формы, что пишут Models.Anime / Models.LibraryEntry /
 * DownloadItem в ключи SharedPreferences (favorites, history, library_v1, downloads).
 * НИЧЕГО не записывает и не мигрирует: возвращает объекты новой модели в памяти
 * плюс список legacy-полей, которые не имеют прямого целевого поля (сохраняются
 * в unmapped, чтобы исходные данные не терялись).
 *
 * Legacy привязка: sectionKey = "" (вся страница), seasonId выводится из legacy
 * поля season, sourceKey = aid или url.
 */
public final class LegacyReadCodec {
    private LegacyReadCodec() {}

    /** Результат чтения legacy-записи. */
    public static final class ReadResult {
        public AnimeTitle title;
        public AnimeSourceEntry sourceEntry;
        public TitleUserState userState;
        /** legacy-поля без прямого аналога в новой модели (исходные значения сохранены здесь). */
        public List<String> unmapped = new ArrayList<String>();
        // нормализованный прогресс: library использует lastSid/lastPosMs/lastDurMs/updatedTs,
        // history — sid/posMs/durMs/ts. Здесь значения приведены к единому виду.
        public String legacySid = "";
        public long legacyPosMs = 0;
        public long legacyDurMs = 0;
        public long legacyUpdatedTs = 0;
        public List<String> watchedSids = new ArrayList<String>();
    }

    /** Детерминированный ID тайтла для legacy-записи (source+url из JSON). */
    public static String legacyTitleId(JSONObject legacyAnime) {
        String source = legacyAnime.optString("source", "");
        String url = legacyAnime.optString("url", "");
        return ModelIds.legacyTitleId(source, url);
    }

    /** Читает legacy Anime/LibEntry JSON -> тайтл + запись источника + общее состояние. */
    public static ReadResult readLegacyTitle(JSONObject legacy) throws JSONException {
        if (legacy == null) throw new JSONException("null legacy json");
        String url = legacy.optString("url", "");
        if (url.isEmpty()) throw new JSONException("legacy entry has no url");
        ReadResult res = new ReadResult();

        String source = legacy.optString("source", "");
        String titleId = ModelIds.legacyTitleId(source, url);

        AnimeTitle t = new AnimeTitle(titleId, legacy.optString("title", ""));
        t.year = legacy.optInt("year", 0);
        t.poster = legacy.optString("poster", "");
        res.title = t;

        String seasonKey = legacy.optString("season", "");
        String seasonId = ModelIds.seasonId(titleId, seasonKey);
        AnimeSourceEntry se = new AnimeSourceEntry(
                ModelIds.sourceEntryId(titleId, source, ""), titleId, seasonId, source, "", url);
        String aid = legacy.optString("aid", "");
        if (aid.isEmpty() && legacy.optInt("aid", 0) > 0) aid = String.valueOf(legacy.optInt("aid", 0));
        se.externalId = aid;
        se.sourceKey = !aid.isEmpty() ? aid : url;
        res.sourceEntry = se;
        t.sourceEntries.add(se);

        TitleUserState st = new TitleUserState(titleId);
        st.inLibrary = legacy.has("watchStatus") || legacy.has("rating");
        st.favorite = false; // избранное — отдельный legacy ключ, читается readLegacyFavorites
        st.watchStatus = legacy.optString("watchStatus", "");
        st.rating = legacy.optInt("rating", 0);
        // нормализация полей library (last*) и history (без префикса)
        res.legacySid = legacy.has("lastSid")
                ? legacy.optString("lastSid", "") : legacy.optString("sid", "");
        res.legacyPosMs = legacy.has("lastPosMs")
                ? legacy.optLong("lastPosMs", 0) : legacy.optLong("posMs", 0);
        res.legacyDurMs = legacy.has("lastDurMs")
                ? legacy.optLong("lastDurMs", 0) : legacy.optLong("durMs", 0);
        res.legacyUpdatedTs = legacy.has("updatedTs")
                ? legacy.optLong("updatedTs", 0) : legacy.optLong("ts", 0);
        JSONArray ws = legacy.optJSONArray("watchedSids");
        if (ws != null) for (int i = 0; i < ws.length(); i++) res.watchedSids.add(ws.optString(i, ""));
        st.lastPositionMs = res.legacyPosMs;   // legacy projection, не канонический прогресс
        st.lastDurationMs = res.legacyDurMs;
        st.addedTs = legacy.optLong("addedTs", 0);
        st.updatedTs = res.legacyUpdatedTs;
        st.lastWatchTs = legacy.has("lastWatchTs")
                ? legacy.optLong("lastWatchTs", 0) : res.legacyUpdatedTs;
        if (!res.legacySid.isEmpty()) {
            st.lastEpisodeId = ModelIds.episodeIdBySid(seasonId, res.legacySid);
        }
        res.userState = st;
        t.userState = st;

        // legacy-поля без прямого аналога — сохраняем как есть
        if (legacy.has("watchedSids")) res.unmapped.add("watchedSids=" + legacy.optJSONArray("watchedSids"));
        if (legacy.has("watchedIdx")) res.unmapped.add("watchedIdx=" + legacy.optJSONArray("watchedIdx"));
        if (legacy.has("lastEpLabel")) res.unmapped.add("lastEpLabel=" + legacy.optString("lastEpLabel", ""));
        if (legacy.has("episodes")) res.unmapped.add("episodes=" + legacy.optString("episodes", ""));
        if (legacy.has("status")) res.unmapped.add("status(release)=" + legacy.optString("status", ""));
        if (legacy.has("country")) res.unmapped.add("country=" + legacy.optString("country", ""));
        if (legacy.has("added")) res.unmapped.add("added=" + legacy.optString("added", ""));
        return res;
    }

    /** Читает legacy DownloadItem JSON -> запись источника с sid загрузки (only-read). */
    public static AnimeSourceEntry readLegacyDownload(JSONObject item) throws JSONException {
        if (item == null) throw new JSONException("null download json");
        String titleKey = item.optString("titleKey", "");
        if (titleKey.isEmpty()) throw new JSONException("download item has no titleKey");
        String titleId = ModelIds.legacyTitleId("", titleKey);
        AnimeSourceEntry se = new AnimeSourceEntry(
                ModelIds.sourceEntryId(titleId, "animakima", ""), titleId, "", "animakima", "", titleKey);
        String sid = item.optString("sid", "");
        if (!sid.isEmpty() && !se.episodeSids.contains(sid)) se.episodeSids.add(sid);
        return se;
    }

    /** Читает legacy favorites JSON array -> список ReadResult (only-read). */
    public static List<ReadResult> readLegacyFavorites(JSONArray favs) throws JSONException {
        List<ReadResult> out = new ArrayList<ReadResult>();
        if (favs == null) return out;
        for (int i = 0; i < favs.length(); i++) {
            ReadResult r = readLegacyTitle(favs.getJSONObject(i));
            r.userState.favorite = true;
            out.add(r);
        }
        return out;
    }
}
