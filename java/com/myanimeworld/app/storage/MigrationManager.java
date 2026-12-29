package com.myanimeworld.app.storage;

import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.LegacyReadCodec;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.models.ModelValidator;
import com.myanimeworld.app.models.TitleCodec;
import com.myanimeworld.app.models.TitleUserState;
import com.myanimeworld.app.models.UserStateCodec;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Оркестрация миграции legacy-данных Store -> новая модель (ЭТАП I.2).
 *
 * Контракт безопасности:
 *  - Идемпотентна и safe на re-run: старые ключи НИКОГДА не изменяются и не удаляются,
 *    поэтому повторный запускalways rebuilds из того же исходного снимка.
 *  - Атомарна: новый набор ключей + флаг COMMITTED записываются ОДНИМ Editor.commit().
 *  - Interruption-resistant: сбой ДО фиксации оставляет старые данные нетронутыми,
 *    а новая структура НЕ активна (reads требуют state=COMMITTED) — частичной
 *    активации нет. Сбой ВО ВРЕМЯ фиксации атомарен по определению commit().
 *  - Восстановление: состояние PREPARING/RUNNING/FAILED не блокирует повторный
 *    запуск; COMMITTED — no-op. Параллельные вызовы сериализуются (synchronized),
 *    второй видит COMMITTED и завершается без дублей.
 *  - Конфликты статусов/оценок НЕ разрешаются молча: используется
 *    TitleUserState.mergeDeterministic из I.1 (conflict=true + кандидаты).
 *  - Файлы загрузок НЕ перемещаются и НЕ переименовываются: ключ downloads
 *    только читается для legacy_map, файлы на диске не трогаются.
 *
 * Поток: snapshot исходных ключей -> построение новой структуры -> валидация
 * (в т.ч. codec round-trip) -> атомарная фиксация.
 */
public final class MigrationManager {
    // Legacy ключи Store (только чтение; имена соответствуют Store.java)
    private static final String K_FAVORITES = "favorites";
    private static final String K_HISTORY = "history";
    private static final String K_LIBRARY = "library_v1";
    private static final String K_DOWNLOADS = "downloads";
    private static final String K_NOTIFY_MUTED = "notify_muted_urls";

    private MigrationManager() {}

    /** Результат миграции. */
    public static final class MigrationResult {
        public boolean success = false;
        public boolean alreadyCommitted = false;
        public String state = StorageManager.STATE_NONE;
        public int titlesCount = 0;
        public int episodeStatesCount = 0;
        public final List<String> warnings = new ArrayList<String>();
        public String error = "";
    }

    /** Снимок исходных legacy-данных (только чтение). */
    private static final class Snapshot {
        JSONArray favorites = new JSONArray();
        JSONArray history = new JSONArray();
        JSONArray library = new JSONArray();
        JSONArray downloads = new JSONArray();
        JSONArray notifyMuted = new JSONArray();
    }

    /** Построенная новая структура (в памяти, до фиксации). */
    private static final class Built {
        JSONObject titles;
        JSONObject progress;
        JSONObject legacyMap;
        int titlesCount;
        int episodeStatesCount;
        final List<String> warnings = new ArrayList<String>();
    }

    /** Временный builder одного тайтла. */
    private static final class TitleBuild {
        AnimeTitle title;
        final List<EpisodeUserState> episodeStates = new ArrayList<EpisodeUserState>();
    }

    /**
     * Выполняет миграцию. Потокобезопасен: параллельные вызовы сериализуются;
     * после COMMITTED повторный вызов — no-op.
     */
    public static synchronized MigrationResult migrate(PrefStore store) {
        MigrationResult res = new MigrationResult();
        StorageManager sm = new StorageManager(store);
        String state = sm.getMigrationState();
        if (StorageManager.STATE_COMMITTED.equals(state)) {
            res.alreadyCommitted = true;
            res.success = true;
            res.state = state;
            return res;
        }
        try {
            sm.setMigrationState(StorageManager.STATE_PREPARING);

            // 1) snapshot исходных данных (только чтение старых ключей)
            Snapshot snap = snapshot(store);

            // 2) построение новой структуры в памяти
            Built built = build(snap);
            res.warnings.addAll(built.warnings);
            res.titlesCount = built.titlesCount;
            res.episodeStatesCount = built.episodeStatesCount;

            // 3) валидация (включая codec round-trip)
            validate(built);

            // 4) атомарная фиксация: данные + COMMITTED одним commit()
            sm.setMigrationState(StorageManager.STATE_RUNNING);
            boolean ok = sm.commitMigration(built.titles, built.progress, built.legacyMap);
            if (!ok) {
                res.error = "atomic commit failed";
                res.state = StorageManager.STATE_FAILED;
                try { sm.setMigrationState(StorageManager.STATE_FAILED); } catch (Exception ignored) {}
                return res;
            }
            res.success = true;
            res.state = StorageManager.STATE_COMMITTED;
            return res;
        } catch (Exception e) {
            res.success = false;
            res.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            try { sm.setMigrationState(StorageManager.STATE_FAILED); } catch (Exception ignored) {}
            res.state = sm.getMigrationState();
            return res;
        }
    }

    // ---------------------------------------------------------- snapshot

    private static Snapshot snapshot(PrefStore store) throws JSONException {
        Snapshot s = new Snapshot();
        s.favorites = readArray(store, K_FAVORITES);
        s.history = readArray(store, K_HISTORY);
        s.library = readArray(store, K_LIBRARY);
        s.downloads = readArray(store, K_DOWNLOADS);
        s.notifyMuted = readArray(store, K_NOTIFY_MUTED);
        return s;
    }

    private static JSONArray readArray(PrefStore store, String key) throws JSONException {
        String raw = store.getString(key, null);
        if (raw == null || raw.isEmpty()) return new JSONArray();
        try {
            return new JSONArray(raw);
        } catch (JSONException e) {
            throw new JSONException("corrupted source key '" + key + "': " + e.getMessage());
        }
    }

    // ---------------------------------------------------------- build

    private static Built build(Snapshot snap) throws JSONException {
        Built built = new Built();
        Map<String, TitleBuild> byTitle = new LinkedHashMap<String, TitleBuild>();
        Map<String, String> byLegacyUrl = new LinkedHashMap<String, String>();   // url -> sourceEntryId
        Map<String, String> byLegacyKey = new LinkedHashMap<String, String>();   // download titleKey -> sourceEntryId
        Map<String, List<String>> mergedAliases = new LinkedHashMap<String, List<String>>();

        // порядок важен: библиотека (основное состояние) -> избранное -> история
        collect(byTitle, snap.library, false, byLegacyUrl, mergedAliases, built.warnings);
        collect(byTitle, snap.favorites, true, byLegacyUrl, mergedAliases, built.warnings);
        collect(byTitle, snap.history, false, byLegacyUrl, mergedAliases, built.warnings);

        // downloads: только legacy_map (файлы и ключ не трогаем)
        for (int i = 0; i < snap.downloads.length(); i++) {
            JSONObject item = snap.downloads.optJSONObject(i);
            if (item == null) continue;
            try {
                String titleKey = item.optString("titleKey", "");
                if (titleKey.isEmpty()) continue;
                String seId = LegacyReadCodec.readLegacyDownload(item).id;
                byLegacyKey.put(titleKey, seId);
            } catch (JSONException e) {
                built.warnings.add("download item skipped: " + e.getMessage());
            }
        }

        // собираем titles_v1 / progress_v1 / legacy_map_v1
        JSONArray titlesArr = new JSONArray();
        JSONArray titleStatesArr = new JSONArray();
        JSONArray episodeStatesArr = new JSONArray();
        for (TitleBuild tb : byTitle.values()) {
            titlesArr.put(TitleCodec.encode(tb.title));
            titleStatesArr.put(UserStateCodec.encodeTitleUserState(tb.title.userState));
            for (EpisodeUserState es : tb.episodeStates) {
                episodeStatesArr.put(UserStateCodec.encodeEpisodeUserState(es));
            }
        }
        built.titlesCount = byTitle.size();
        built.episodeStatesCount = episodeStatesArr.length();

        JSONObject aliasMap = new JSONObject();
        for (Map.Entry<String, String> e : byLegacyUrl.entrySet()) aliasMap.put(e.getKey(), e.getValue());

        built.titles = new JSONObject();
        built.titles.put("schema", 1);
        built.titles.put("titles", titlesArr);
        built.titles.put("aliasMap", aliasMap);

        built.progress = new JSONObject();
        built.progress.put("schema", 1);
        built.progress.put("titleStates", titleStatesArr);
        built.progress.put("episodeStates", episodeStatesArr);

        built.legacyMap = new JSONObject();
        built.legacyMap.put("schema", 1);
        built.legacyMap.put("byLegacyUrl", aliasMap);
        JSONObject byKeyObj = new JSONObject();
        for (Map.Entry<String, String> e : byLegacyKey.entrySet()) byKeyObj.put(e.getKey(), e.getValue());
        built.legacyMap.put("byLegacyKey", byKeyObj);
        built.legacyMap.put("mergedAliases", mergedAliasesToJson(mergedAliases));
        built.legacyMap.put("notifyMutedUrls", snap.notifyMuted);
        return built;
    }

    private static JSONObject mergedAliasesToJson(Map<String, List<String>> map) throws JSONException {
        JSONObject o = new JSONObject();
        for (Map.Entry<String, List<String>> e : map.entrySet()) {
            JSONArray arr = new JSONArray();
            for (String s : e.getValue()) arr.put(s);
            o.put(e.getKey(), arr);
        }
        return o;
    }

    private static void collect(Map<String, TitleBuild> byTitle, JSONArray arr, boolean favorite,
                                Map<String, String> byLegacyUrl, Map<String, List<String>> mergedAliases,
                                List<String> warnings) {
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) {
                warnings.add("non-object entry skipped in legacy array");
                continue;
            }
            LegacyReadCodec.ReadResult rr;
            try {
                rr = LegacyReadCodec.readLegacyTitle(obj);
            } catch (JSONException e) {
                warnings.add("entry without url skipped: " + e.getMessage());
                continue;
            }
            if (favorite) rr.userState.favorite = true;

            String url = obj.optString("url", "");
            String prev = byLegacyUrl.put(url, rr.sourceEntry.id);
            if (prev != null && !prev.equals(rr.sourceEntry.id)) {
                List<String> aliases = mergedAliases.get(rr.sourceEntry.id);
                if (aliases == null) { aliases = new ArrayList<String>(); mergedAliases.put(rr.sourceEntry.id, aliases); }
                if (!aliases.contains(url)) aliases.add(url);
                warnings.add("url alias merged: " + url);
            }

            String titleId = rr.title.id;
            TitleBuild tb = byTitle.get(titleId);
            if (tb == null) {
                tb = new TitleBuild();
                tb.title = rr.title; // contains sourceEntry + userState from LegacyReadCodec
                byTitle.put(titleId, tb);
            } else {
                // детерминированное слияние состояний с conflict-механизмом (I.1)
                TitleUserState.MergeResult mr =
                        TitleUserState.mergeDeterministic(tb.title.userState, rr.userState);
                tb.title.userState = mr.merged; // conflict=true сохраняется, не молча max/newest
                tb.title.addOrUpdateSourceEntry(rr.sourceEntry);
            }
            addEpisodeStates(tb, rr);
        }
    }

    /** Per-source прогресс из нормализованных legacy полей (ReadResult). */
    private static void addEpisodeStates(TitleBuild tb, LegacyReadCodec.ReadResult rr) {
        String titleId = rr.title.id;
        String seasonId = rr.sourceEntry.seasonId;
        if (seasonId == null || seasonId.isEmpty()) {
            seasonId = ModelIds.seasonId(titleId, "1");
        }
        String sourceEntryId = rr.sourceEntry.id;
        long updatedTs = rr.legacyUpdatedTs;

        for (String sid : rr.watchedSids) {
            if (sid.isEmpty()) continue;
            mergeEpisode(tb, episodeState(seasonId, sourceEntryId, sid, true, 0, 0, updatedTs));
        }
        if (!rr.legacySid.isEmpty()) {
            boolean lastWatched = rr.watchedSids.contains(rr.legacySid);
            mergeEpisode(tb, episodeState(seasonId, sourceEntryId, rr.legacySid, lastWatched,
                    rr.legacyPosMs, rr.legacyDurMs, updatedTs));
        }
    }

    private static EpisodeUserState episodeState(String seasonId, String sourceEntryId, String sid,
                                                 boolean watched, long posMs, long durMs, long ts) {
        String epId = ModelIds.episodeIdBySid(seasonId, sid);
        EpisodeUserState es = new EpisodeUserState(epId, sourceEntryId, sid);
        es.watched = watched;
        es.positionMs = posMs;
        es.durationMs = durMs;
        es.updatedTs = ts;
        return es;
    }

    /** Слияние per-source states только в рамках одинакового source binding. */
    private static void mergeEpisode(TitleBuild tb, EpisodeUserState es) {
        for (int i = 0; i < tb.episodeStates.size(); i++) {
            EpisodeUserState existing = tb.episodeStates.get(i);
            if (existing.sameSourceBinding(es)) {
                tb.episodeStates.set(i, EpisodeUserState.mergeDeterministic(existing, es));
                return;
            }
        }
        tb.episodeStates.add(es);
    }

    // ---------------------------------------------------------- validate

    private static void validate(Built built) throws Exception {
        JSONArray titles = built.titles.getJSONArray("titles");
        for (int i = 0; i < titles.length(); i++) {
            JSONObject encoded = titles.getJSONObject(i);
            // codec round-trip: данные должны dekодироваться без ошибок
            AnimeTitle t = TitleCodec.decode(encoded);
            List<String> errors = ModelValidator.validateTitle(t);
            if (!errors.isEmpty()) {
                throw new Exception("validation failed for title " + t.id + ": " + errors);
            }
        }
        JSONArray titleStates = built.progress.getJSONArray("titleStates");
        for (int i = 0; i < titleStates.length(); i++) {
            TitleUserState st = UserStateCodec.decodeTitleUserStateWrapped(titleStates.getJSONObject(i));
            List<String> errors = ModelValidator.validateTitleUserState(st);
            if (!errors.isEmpty()) throw new Exception("title state validation failed: " + errors);
        }
        JSONArray episodeStates = built.progress.getJSONArray("episodeStates");
        for (int i = 0; i < episodeStates.length(); i++) {
            EpisodeUserState es = UserStateCodec.decodeEpisodeUserState(episodeStates.getJSONObject(i));
            List<String> errors = ModelValidator.validateEpisodeUserState(es);
            if (!errors.isEmpty()) throw new Exception("episode state validation failed: " + errors);
        }
    }
}
