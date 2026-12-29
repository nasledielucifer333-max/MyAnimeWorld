package com.myanimeworld.app;

import android.content.SharedPreferences;

import com.myanimeworld.app.library.CollectionIntegrator;
import com.myanimeworld.app.episode.CanonicalEpisodeService;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.models.ModelValidator;
import com.myanimeworld.app.models.SeasonKind;
import com.myanimeworld.app.models.TitleCodec;
import com.myanimeworld.app.models.TitleUserState;
import com.myanimeworld.app.models.UserStateCodec;
import com.myanimeworld.app.progress.CanonicalProgress;
import com.myanimeworld.app.storage.MigrationManager;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Фасад интеграции новой модели с Store (ЭТАП I.4).
 *
 * Режимы:
 *  - миграция НЕ COMMITTED: Store работает со старыми ключами (оригинальная логика,
 *    фасад не вызывается — Store сам проверяет active() и делегирует только при COMMITTED);
 *  - COMMITTED: методы Store делегируются в StoreFacade и читают/пишут
 *    titles_v1/progress_v1. Старые ключи НЕ удаляются и НЕ записываются —
 *    единый источник истины, двойной записи нет.
 *
 * Маппинг old model <-> новая модель:
 *  - тайтл идентифицируется детерминированно: legacyTitleId(source, url) (как при миграции);
 *  - TitleUserState — авторитетное состояние (progress_v1.titleStates), продублировано
 *    внутри titles_v1 для целостности графа; обе записи фиксируются ОДНИМ commit;
 *  - per-source прогресс — EpisodeUserState (sourceEntryId+sid), не теряется;
 *  - история Store — одна запись на url (последний просмотр): в новой модели это
 *    проекция lastEpisodeId/lastPositionMs/lastDurationMs/lastWatchTs в TitleUserState;
 *  - conflict-механизм I.1 сохраняется: conflict=true + кандидаты читаются/записываются.
 *
 * Известные семантические отличия (документированы, данные не теряются):
 *  - watchedIdx/epIndex в новой модели не хранятся (восстанавливаются best-effort из структуры);
 *  - setTotalEpisodesKnown в новой модели — no-op (поля нет в модели I.1);
 *  - removeFromLibrary снимает/library-флаги, но per-source прогресс сохраняется;
 *  - removeHistory/clearHistory очищают проекцию последнего просмотра, прогресс сохраняется.
 */
public final class StoreFacade {
    private StoreFacade() {}

    /* One immutable-by-convention projection per underlying SharedPreferences file.
     * Raw values are the invalidation key: no time-based expiry or stale-data window. */
    private static final Object SNAPSHOT_CACHE_LOCK = new Object();
    private static Object snapshotCacheIdentity;
    private static String snapshotCacheTitles;
    private static String snapshotCacheProgress;
    private static HomeSnapshot snapshotCache;

    // ------------------------------------------------------------------ mode

    /** true, если миграция завершена и новая структура активна. */
    public static boolean active(SharedPreferences prefs) {
        if (prefs == null) return false;
        try {
            String st = prefs.getString(StorageManager.KEY_MIGRATION_STATE, StorageManager.STATE_NONE);
            if (!StorageManager.STATE_COMMITTED.equals(st)) return false;
            return FeatureFlags.isEnabled(new SharedPreferencesPrefStore(prefs),
                    FeatureFlags.NEW_MODEL, FeatureFlags.NEW_MODEL_DEFAULT);
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ state

    /** Состояние новой структуры в памяти (загрузка/сохранение). */
    private static final class State {
        final Map<String, AnimeTitle> titles = new LinkedHashMap<String, AnimeTitle>();
        final Map<String, String> entryToTitle = new LinkedHashMap<String, String>(); // sourceEntryId -> titleId
        final List<EpisodeUserState> episodes = new ArrayList<EpisodeUserState>();
        final List<CanonicalProgress> canonical = new ArrayList<CanonicalProgress>();
        JSONObject aliasMap = new JSONObject();
    }

    private static State load(SharedPreferences prefs) throws Exception {
        return load(new SharedPreferencesPrefStore(prefs));
    }

    private static State load(PrefStore store) throws Exception {
        StorageManager sm = new StorageManager(store);
        return load(sm.readTitles(), sm.readProgress());
    }

    private static State load(JSONObject titlesJson, JSONObject progressJson) throws Exception {
        State st = new State();
        if (titlesJson != null) {
            JSONObject am = titlesJson.optJSONObject("aliasMap");
            if (am != null) st.aliasMap = am;
            JSONArray arr = titlesJson.getJSONArray("titles");
            for (int i = 0; i < arr.length(); i++) {
                AnimeTitle t = TitleCodec.decode(arr.getJSONObject(i));
                st.titles.put(t.id, t);
                for (AnimeSourceEntry se : t.sourceEntries) st.entryToTitle.put(se.id, t.id);
            }
        }
        if (progressJson != null) {
            // progress.titleStates — авторитетное пользовательское состояние
            JSONArray ts = progressJson.optJSONArray("titleStates");
            if (ts != null) for (int i = 0; i < ts.length(); i++) {
                TitleUserState us = UserStateCodec.decodeTitleUserStateWrapped(ts.getJSONObject(i));
                AnimeTitle t = st.titles.get(us.titleId);
                if (t != null) t.userState = us;
            }
            JSONArray es = progressJson.optJSONArray("episodeStates");
            if (es != null) for (int i = 0; i < es.length(); i++) {
                st.episodes.add(UserStateCodec.decodeEpisodeUserState(es.getJSONObject(i)));
            }
            JSONArray canonical = progressJson.optJSONArray("canonicalProgress");
            if (canonical != null) for (int i = 0; i < canonical.length(); i++) {
                st.canonical.add(CanonicalProgress.fromJson(canonical.getJSONObject(i)));
            }
        }
        return st;
    }

    /** One read-only snapshot shared by home library, history and canonical lookups. */
    public static final class HomeSnapshot {
        private final State state;
        public final List<Models.LibraryEntry> library;
        public final List<Models.HistoryEntry> history;
        public final List<Models.Anime> favorites;
        public final List<AnimeTitle> titles;
        public final List<EpisodeUserState> episodeStates;
        public final List<CanonicalProgress> canonicalProgress;
        public final JSONObject titlesJson;
        public final JSONObject progressJson;

        private HomeSnapshot(State state, JSONObject titlesJson, JSONObject progressJson) {
            this.state = state;
            this.titlesJson = titlesJson;
            this.progressJson = progressJson;
            this.library = libraryOf(state);
            this.history = historyOf(state);
            this.favorites = new ArrayList<Models.Anime>();
            for (AnimeTitle title : state.titles.values()) {
                if (title != null && title.userState != null && title.userState.favorite) {
                    this.favorites.add(animeOf(title));
                }
            }
            this.titles = new ArrayList<AnimeTitle>(state.titles.values());
            this.episodeStates = new ArrayList<EpisodeUserState>();
            for (EpisodeUserState episode : state.episodes) {
                this.episodeStates.add(EpisodeUserState.copyOf(episode));
            }
            this.canonicalProgress = new ArrayList<CanonicalProgress>();
            for (CanonicalProgress progress : state.canonical) {
                this.canonicalProgress.add(CanonicalProgress.copyOf(progress));
            }
        }

        public AnimeTitle findTitle(Models.Anime anime) {
            if (anime == null) return null;
            return findByUrl(state, anime.url, sourceOf(anime));
        }
    }

    /**
     * Read a stable home snapshot. Raw values are re-read before parsing is accepted;
     * concurrent changes cause a bounded retry instead of a mixed projection.
     */
    public static HomeSnapshot homeFrom(PrefStore store) {
        if (store == null) return null;
        try {
            StorageManager sm = new StorageManager(store);
            if (!sm.isActive()) return null;
            String titlesBefore = sm.rawNewKey(StorageManager.KEY_TITLES);
            String progressBefore = sm.rawNewKey(StorageManager.KEY_PROGRESS);
            Object identity = store instanceof PrefStore.StorageIdentity
                    ? ((PrefStore.StorageIdentity) store).storageIdentity() : store;
            if (identity == null) identity = store;
            synchronized (SNAPSHOT_CACHE_LOCK) {
                if (snapshotCache != null && snapshotCacheIdentity == identity
                        && same(snapshotCacheTitles, titlesBefore)
                        && same(snapshotCacheProgress, progressBefore)) {
                    return snapshotCache;
                }
            }
            for (int attempt = 0; attempt < 3; attempt++) {
                if (attempt > 0) {
                    titlesBefore = sm.rawNewKey(StorageManager.KEY_TITLES);
                    progressBefore = sm.rawNewKey(StorageManager.KEY_PROGRESS);
                }
                JSONObject titlesJson = parseRaw(titlesBefore);
                JSONObject progressJson = parseRaw(progressBefore);
                String titlesAfter = sm.rawNewKey(StorageManager.KEY_TITLES);
                String progressAfter = sm.rawNewKey(StorageManager.KEY_PROGRESS);
                if (!same(titlesBefore, titlesAfter) || !same(progressBefore, progressAfter)) continue;
                HomeSnapshot snapshot = new HomeSnapshot(load(titlesJson, progressJson), titlesJson, progressJson);
                synchronized (SNAPSHOT_CACHE_LOCK) {
                    snapshotCacheIdentity = identity;
                    snapshotCacheTitles = titlesAfter;
                    snapshotCacheProgress = progressAfter;
                    snapshotCache = snapshot;
                }
                return snapshot;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static JSONObject parseRaw(String raw) throws Exception {
        return raw == null || raw.isEmpty() ? null : new JSONObject(raw);
    }

    private static boolean same(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    /** Атомарная запись titles_v1 + progress_v1 одним commit (консистентность). */
    private static void save(SharedPreferences prefs, State st) throws Exception {
        for (AnimeTitle t : st.titles.values()) {
            List<String> errors = ModelValidator.validateTitle(t);
            if (!errors.isEmpty()) throw new Exception("validation failed: " + errors);
        }
        JSONArray titlesArr = new JSONArray();
        JSONArray titleStatesArr = new JSONArray();
        for (AnimeTitle t : st.titles.values()) {
            titlesArr.put(TitleCodec.encode(t));
            titleStatesArr.put(UserStateCodec.encodeTitleUserState(t.userState));
        }
        JSONArray episodeStatesArr = new JSONArray();
        for (EpisodeUserState es : st.episodes) {
            List<String> errors = ModelValidator.validateEpisodeUserState(es);
            if (!errors.isEmpty()) throw new Exception("episode state validation failed: " + errors);
            episodeStatesArr.put(UserStateCodec.encodeEpisodeUserState(es));
        }
        JSONObject titlesJson = new JSONObject();
        titlesJson.put("schema", 1);
        titlesJson.put("titles", titlesArr);
        titlesJson.put("aliasMap", st.aliasMap);
        JSONArray canonicalArr = new JSONArray();
        for (CanonicalProgress progress : st.canonical) canonicalArr.put(progress.toJson());
        JSONObject progressJson = new JSONObject();
        progressJson.put("schema", 1);
        progressJson.put("titleStates", titleStatesArr);
        progressJson.put("episodeStates", episodeStatesArr);
        progressJson.put("canonicalProgress", canonicalArr);
        boolean ok = prefs.edit()
                .putString(StorageManager.KEY_TITLES, titlesJson.toString())
                .putString(StorageManager.KEY_PROGRESS, progressJson.toString())
                .commit();
        if (!ok) throw new Exception("storage commit failed");
    }

    // ------------------------------------------------------------------ helpers

    private static String sourceOf(Models.Anime a) {
        if (a.source != null && !a.source.isEmpty()) return a.source;
        return Source.idForUrl(a.url);
    }

    private static AnimeTitle findByUrl(State st, String url) {
        return findByUrl(st, url, Source.idForUrl(url));
    }

    private static AnimeTitle findByUrl(State st, String url, String source) {
        if (url == null || url.isEmpty()) return null;
        // A canonical title can contain several source URLs; do not create a
        // second title when the player opens one of its alternative sources.
        String deterministic = ModelIds.legacyTitleId(source, url);
        AnimeTitle match = null;
        for (AnimeTitle t : st.titles.values()) {
            if (deterministic.equals(t.id)) return t;
            for (AnimeSourceEntry se : t.sourceEntries) {
                if (!url.equals(se.url)) continue;
                if (match != null && match != t) return null;
                match = t;
            }
        }
        return match != null ? match : st.titles.get(deterministic);
    }

    private static AnimeSourceEntry primaryEntry(AnimeTitle t) {
        if (t.sourceEntries.isEmpty()) return null;
        return t.sourceEntries.get(0);
    }

    private static List<AnimeSourceEntry> exactEntriesForUrl(AnimeTitle t, String url) {
        List<AnimeSourceEntry> out = new ArrayList<AnimeSourceEntry>();
        if (url == null) return out;
        for (AnimeSourceEntry se : t.sourceEntries) if (url.equals(se.url)) out.add(se);
        return out;
    }

    private static AnimeSourceEntry entryForUrlAndSource(AnimeTitle t, String url, String source) {
        List<AnimeSourceEntry> exact = exactEntriesForUrl(t, url);
        if (exact.size() == 1) return exact.get(0);
        if (exact.size() > 1) return null;
        if (t.sourceEntries.size() == 1) return primaryEntry(t);
        AnimeSourceEntry selected = null;
        for (AnimeSourceEntry entry : t.sourceEntries) {
            if (!source.equals(entry.source)) continue;
            if (selected != null) return null;
            selected = entry;
        }
        return selected;
    }

    private static AnimeSourceEntry entryForAnime(AnimeTitle t, Models.Anime anime) {
        List<AnimeSourceEntry> exact = exactEntriesForUrl(t, anime.url);
        if (exact.size() > 1) {
            String season = anime.season == null ? "" : anime.season;
            String seasonId = ModelIds.seasonId(t.id, season);
            AnimeSourceEntry selected = null;
            for (AnimeSourceEntry entry : exact) {
                if (!seasonId.equals(entry.seasonId) && !season.equals(entry.sectionKey)) continue;
                if (selected != null) return null;
                selected = entry;
            }
            return selected;
        }
        return entryForUrlAndSource(t, anime.url, sourceOf(anime));
    }

    private static AnimeTitle ensureTitle(State st, Models.Anime a) {
        String source = sourceOf(a);
        String titleId = ModelIds.legacyTitleId(source, a.url);
        AnimeTitle t = findByUrl(st, a.url, source);
        if (t == null) {
            t = new AnimeTitle(titleId, a.title == null ? "" : a.title);
            t.poster = a.poster == null ? "" : a.poster;
            t.year = a.year;
            AnimeSourceEntry se = new AnimeSourceEntry(
                    ModelIds.sourceEntryId(titleId, source, ""), titleId,
                    ModelIds.seasonId(titleId, a.season), source, "", a.url);
            se.sourceKey = a.aid > 0 ? String.valueOf(a.aid) : "";
            se.externalId = a.aid > 0 ? String.valueOf(a.aid) : "";
            t.sourceEntries.add(se);
            st.entryToTitle.put(se.id, titleId);
            st.titles.put(titleId, t);
        } else {
            if (a.title != null && !a.title.isEmpty()) t.canonicalTitle = a.title;
            if (a.poster != null && !a.poster.isEmpty()) t.poster = a.poster;
            if (a.year > 0) t.year = a.year;
            if (exactEntriesForUrl(t, a.url).isEmpty()) {
                AnimeSourceEntry se = new AnimeSourceEntry(
                        ModelIds.sourceEntryId(titleId, source, ""), titleId,
                        ModelIds.seasonId(titleId, a.season), source, "", a.url);
                se.sourceKey = a.aid > 0 ? String.valueOf(a.aid) : "";
                se.externalId = a.aid > 0 ? String.valueOf(a.aid) : "";
                t.addOrUpdateSourceEntry(se);
                st.entryToTitle.put(se.id, titleId);
            }
        }
        return t;
    }

    private static int parseAid(String externalId) {
        try {
            return Integer.parseInt(externalId);
        } catch (Exception e) {
            return 0;
        }
    }

    /** Anime из тайтла (поля релиза, не хранящиеся в новой модели, остаются пустыми). */
    private static Models.Anime animeOf(AnimeTitle t) {
        Models.Anime a = new Models.Anime();
        AnimeSourceEntry se = primaryEntry(t);
        if (se != null) {
            a.url = se.url;
            a.source = se.source;
            a.aid = parseAid(se.externalId);
            a.aid = a.aid == 0 ? parseAid(se.sourceKey) : a.aid;
        }
        a.title = t.canonicalTitle;
        a.poster = t.poster;
        a.year = t.year;
        return a;
    }

    private static List<EpisodeUserState> episodesOf(State st, AnimeTitle t) {
        List<EpisodeUserState> out = new ArrayList<EpisodeUserState>();
        for (EpisodeUserState es : st.episodes) {
            String tid = st.entryToTitle.get(es.sourceEntryId);
            if (t.id.equals(tid)) out.add(es);
        }
        return out;
    }

    private static EpisodeUserState findEpisode(State st, AnimeTitle t, String episodeId) {
        EpisodeUserState found = null;
        for (EpisodeUserState es : episodesOf(st, t)) {
            if (!es.episodeId.equals(episodeId)) continue;
            if (found == null || es.updatedTs > found.updatedTs
                    || (es.updatedTs == found.updatedTs
                    && (es.sourceEntryId + "|" + es.sid).compareTo(found.sourceEntryId + "|" + found.sid) > 0)) {
                found = es;
            }
        }
        return found;
    }

    /** Position writes must select the source entry, not another source with the same canonical episodeId. */
    private static EpisodeUserState findEpisodeForUrl(State st, AnimeTitle t, String url) {
        AnimeSourceEntry entry = entryForUrlAndSource(t, url, Source.idForUrl(url));
        if (entry == null || t.userState.lastEpisodeId == null || t.userState.lastEpisodeId.isEmpty()) return null;
        EpisodeUserState found = null;
        for (EpisodeUserState es : episodesOf(st, t)) {
            if (!es.episodeId.equals(t.userState.lastEpisodeId) || !entry.id.equals(es.sourceEntryId)) continue;
            if (found == null || es.updatedTs >= found.updatedTs) found = es;
        }
        return found;
    }

    private static String episodeIdFor(AnimeTitle t, AnimeSourceEntry se, String seasonId, String sid) {
        AnimeEpisode canonical = CanonicalEpisodeService.findCanonical(t, se.id, sid);
        return canonical != null ? canonical.id : ModelIds.episodeIdBySid(seasonId, sid);
    }

    private static EpisodeUserState upsertEpisode(State st, AnimeTitle t, AnimeSourceEntry se,
                                                  String seasonId, String sid) {
        String epId = episodeIdFor(t, se, seasonId, sid);
        for (EpisodeUserState es : st.episodes) {
            if (es.episodeId.equals(epId) && es.sourceEntryId.equals(se.id) && es.sid.equals(sid)) {
                return es;
            }
        }
        EpisodeUserState es = new EpisodeUserState(epId, se.id, sid);
        st.episodes.add(es);
        return es;
    }

    /** Индекс серии best-effort из структуры сезона (watchedIdx не хранится в модели). */
    private static int episodeIndexOf(AnimeTitle t, String episodeId) {
        int idx = 0;
        for (com.myanimeworld.app.models.AnimeSeason s : t.seasons) {
            for (com.myanimeworld.app.models.AnimeEpisode e : s.episodes) {
                if (e.id.equals(episodeId)) return idx;
                idx++;
            }
        }
        return -1;
    }

    private static String labelOf(AnimeTitle t, String episodeId) {
        for (com.myanimeworld.app.models.AnimeSeason s : t.seasons) {
            for (com.myanimeworld.app.models.AnimeEpisode e : s.episodes) {
                if (e.id.equals(episodeId)) return e.label;
            }
        }
        return "";
    }

    private static AnimeEpisode findCanonicalEpisode(AnimeTitle t, String episodeId) {
        for (com.myanimeworld.app.models.AnimeSeason s : t.seasons) {
            for (AnimeEpisode e : s.episodes) if (e.id.equals(episodeId)) return e;
        }
        return null;
    }

    private static Models.LibraryEntry libraryEntryOf(State st, AnimeTitle t) {
        Models.LibraryEntry e = new Models.LibraryEntry();
        Models.Anime a = animeOf(t);
        e.url = a.url;
        e.title = a.title;
        e.poster = a.poster;
        e.year = a.year;
        e.aid = a.aid;
        e.source = a.source;
        TitleUserState us = t.userState;
        e.watchStatus = us.watchStatus == null ? Models.WatchStatus.NONE : us.watchStatus;
        e.rating = us.rating;
        e.lastWatchTs = us.lastWatchTs;
        e.addedTs = us.addedTs;
        e.updatedTs = us.updatedTs;
        e.lastPosMs = us.lastPositionMs;
        e.lastDurMs = us.lastDurationMs;
        EpisodeUserState last = findEpisode(st, t, us.lastEpisodeId);
        if (last != null) e.lastSid = last.sid;
        e.lastEpIndex = episodeIndexOf(t, us.lastEpisodeId);
        e.lastEpLabel = labelOf(t, us.lastEpisodeId);
        java.util.Set<String> canonicalWatched = new java.util.HashSet<String>();
        java.util.Set<String> legacyWatched = new java.util.HashSet<String>();
        List<EpisodeUserState> eps = episodesOf(st, t);
        for (EpisodeUserState es : eps) {
            if (!es.watched) continue;
            if (!e.watchedSids.contains(es.sid)) e.watchedSids.add(es.sid);
            AnimeEpisode mapped = CanonicalEpisodeService.findCanonical(t, es.sourceEntryId, es.sid);
            if (mapped != null && (es.episodeId.isEmpty() || mapped.id.equals(es.episodeId))) {
                canonicalWatched.add(mapped.id);
            } else {
                legacyWatched.add(es.sourceEntryId + "|" + es.sid);
            }
        }
        // Canonical watched is an effective projection for every confirmed
        // source ref. A watched conflict is not silently projected as a winner.
        for (CanonicalProgress progress : st.canonical) {
            AnimeEpisode episode = findCanonicalEpisode(t, progress.episodeId);
            if (episode == null) continue;
            if (progress.watched) canonicalWatched.add(progress.episodeId);
            if (progress.conflict && progress.conflictFields.contains("watched")) continue;
            if (!progress.watched) continue;
            for (AnimeEpisodeRef ref : episode.sourceRefs) {
                if (!ref.confirmed) continue;
                if (!ref.sourceEpisodeSid.isEmpty() && !e.watchedSids.contains(ref.sourceEpisodeSid)) {
                    e.watchedSids.add(ref.sourceEpisodeSid);
                }
            }
        }
        e.watchedCount = canonicalWatched.size() + legacyWatched.size();
        return e;
    }

    /** UI DTO for a watched conflict that can be resolved explicitly. */
    public static final class ConflictInfo {
        public String titleId = "";
        public String episodeId = "";
        public String title = "";
        public String episodeLabel = "";
        public CanonicalProgress progress;
    }

    /** First watched conflict for a title URL, or null when there is none. */
    public static ConflictInfo conflictForUrl(SharedPreferences prefs, String url) {
        try {
            return conflictForUrl(load(prefs), url);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Conflict lookup on an already loaded snapshot; avoids reparsing storage per card. */
    public static ConflictInfo conflictForUrl(HomeSnapshot snapshot, String url) {
        return snapshot == null ? null : conflictForUrl(snapshot.state, url);
    }

    private static ConflictInfo conflictForUrl(State st, String url) {
        AnimeTitle title = findByUrl(st, url);
        if (title == null) return null;
        for (CanonicalProgress progress : st.canonical) {
            if (!progress.conflict || !progress.conflictFields.contains("watched")) continue;
            AnimeEpisode episode = findCanonicalEpisode(title, progress.episodeId);
            if (episode == null) continue;
            ConflictInfo info = new ConflictInfo();
            info.titleId = title.id;
            info.episodeId = episode.id;
            info.title = title.canonicalTitle;
            info.episodeLabel = episode.label;
            info.progress = progress;
            return info;
        }
        return null;
    }

    /** Canonical/per-source watched projection without requiring library membership. */
    public static boolean isEpisodeWatched(SharedPreferences prefs, String url, String sid, int idx) {
        try {
            State st = load(prefs);
            AnimeTitle title = findByUrl(st, url);
            if (title == null) return false;
            if (libraryEntryOf(st, title).isWatched(sid, idx)) return true;

            // Fallback for entries without a usable sid (films/single videos).
            // It uses the same confirmed canonical mapping and never resolves a conflict.
            AnimeEpisode canonical = null;
            if (sid != null && !sid.isEmpty()) {
                AnimeSourceEntry entry = entryForUrlAndSource(title, url, Source.idForUrl(url));
                if (entry != null) canonical = CanonicalEpisodeService.findCanonical(title, entry.id, sid);
            } else if (idx >= 0) {
                int current = 0;
                for (com.myanimeworld.app.models.AnimeSeason season : title.seasons) {
                    for (AnimeEpisode episode : season.episodes) {
                        if (current++ == idx) { canonical = episode; break; }
                    }
                    if (canonical != null) break;
                }
            }
            if (canonical == null) return false;
            for (CanonicalProgress progress : st.canonical) {
                if (!canonical.id.equals(progress.episodeId)) continue;
                if (progress.conflict && progress.conflictFields.contains("watched")) return false;
                if (progress.watched) return true;
            }
            for (EpisodeUserState state : episodesOf(st, title)) {
                if (!state.watched) continue;
                AnimeEpisode mapped = CanonicalEpisodeService.findCanonical(title, state.sourceEntryId, state.sid);
                if (mapped != null && canonical.id.equals(mapped.id)
                        && (state.episodeId.isEmpty() || canonical.id.equals(state.episodeId))) return true;
            }
            return false;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static long now() {
        return System.currentTimeMillis();
    }

    // ------------------------------------------------------------------ favorites

    public static List<Models.Anime> favorites(SharedPreferences prefs) {
        try {
            State st = load(prefs);
            List<Models.Anime> out = new ArrayList<Models.Anime>();
            for (AnimeTitle t : st.titles.values()) {
                if (t.userState.favorite) out.add(animeOf(t));
            }
            return out;
        } catch (Exception e) {
            return new ArrayList<Models.Anime>();
        }
    }

    public static boolean isFavorite(SharedPreferences prefs, String url) {
        try {
            State st = load(prefs);
            AnimeTitle t = findByUrl(st, url);
            return t != null && t.userState.favorite;
        } catch (Exception e) {
            return false;
        }
    }

    /** @return true если тайтл теперь в избранном. */
    public static boolean toggleFavorite(SharedPreferences prefs, Models.Anime a) {
        if (a == null || a.url == null || a.url.isEmpty()) return false;
        try {
            State st = load(prefs);
            AnimeTitle t = ensureTitle(st, a);
            TitleUserState us = t.userState;
            if (us.favorite) {
                us.favorite = false;
            } else {
                us.favorite = true;
                // как в Store.toggleFavorite: ensure library entry exists
                us.inLibrary = true;
                if (us.addedTs == 0) us.addedTs = now();
                us.updatedTs = now();
            }
            save(prefs, st);
            return us.favorite;
        } catch (Exception e) {
            return false;
        }
    }

    public static void removeFavorite(SharedPreferences prefs, String url) {
        try {
            State st = load(prefs);
            AnimeTitle t = findByUrl(st, url);
            if (t != null) {
                t.userState.favorite = false;
                save(prefs, st);
            }
        } catch (Exception ignored) {}
    }

    public static void clearFavorites(SharedPreferences prefs) {
        try {
            State st = load(prefs);
            for (AnimeTitle t : st.titles.values()) t.userState.favorite = false;
            save(prefs, st);
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------------ history

    /** История: одна запись на url (последний просмотр) — как в Store. */
    public static List<Models.HistoryEntry> history(SharedPreferences prefs) {
        return historyFrom(new SharedPreferencesPrefStore(prefs));
    }

    /** Pure-JVM read entry point for home/projection consumers. */
    public static List<Models.HistoryEntry> historyFrom(PrefStore store) {
        try {
            return historyOf(load(store));
        } catch (Exception e) {
            return new ArrayList<Models.HistoryEntry>();
        }
    }

    private static List<Models.HistoryEntry> historyOf(State st) {
        List<Models.HistoryEntry> out = new ArrayList<Models.HistoryEntry>();
        for (AnimeTitle t : st.titles.values()) {
            TitleUserState us = t.userState;
            if (us.lastWatchTs <= 0 && us.lastEpisodeId.isEmpty()) continue;
            Models.HistoryEntry h = new Models.HistoryEntry();
            Models.Anime a = animeOf(t);
            h.url = a.url;
            h.title = a.title;
            h.poster = a.poster;
            h.source = a.source;
            h.year = a.year;
            h.aid = a.aid;
            EpisodeUserState last = findEpisode(st, t, us.lastEpisodeId);
            if (last != null) {
                h.sid = last.sid;
                h.posMs = last.positionMs;
                h.durMs = last.durationMs;
            } else {
                h.posMs = us.lastPositionMs;
                h.durMs = us.lastDurationMs;
            }
            h.epIndex = episodeIndexOf(t, us.lastEpisodeId);
            h.epLabel = labelOf(t, us.lastEpisodeId);
            h.ts = us.lastWatchTs > 0 ? us.lastWatchTs : us.updatedTs;
            out.add(h);
        }
        Collections.sort(out, new Comparator<Models.HistoryEntry>() {
            @Override public int compare(Models.HistoryEntry x, Models.HistoryEntry y) {
                return Long.compare(y.ts, x.ts);
            }
        });
        while (out.size() > 200) out.remove(out.size() - 1);
        return out;
    }

    public static Models.HistoryEntry findHistory(SharedPreferences prefs, String url) {
        for (Models.HistoryEntry h : history(prefs)) {
            if (url.equals(h.url)) return h;
        }
        return null;
    }

    public static void recordOpen(SharedPreferences prefs, Models.Anime a) {
        if (a == null || a.url == null || a.url.isEmpty()) return;
        try {
            State st = load(prefs);
            AnimeTitle t = ensureTitle(st, a);
            // как touchLibraryEntry: entry exists, статус не меняется
            t.userState.inLibrary = true;
            if (t.userState.addedTs == 0) t.userState.addedTs = now();
            t.userState.updatedTs = now();
            save(prefs, st);
        } catch (Exception ignored) {}
    }

    public static void recordWatch(SharedPreferences prefs, Models.Anime a, String sid,
                                   String epLabel, int epIndex) {
        if (a == null || a.url == null || a.url.isEmpty()) return;
        try {
            State st = load(prefs);
            AnimeTitle t = ensureTitle(st, a);
            AnimeSourceEntry se = entryForAnime(t, a);
            if (se == null) return;
            String seasonId = se.seasonId == null || se.seasonId.isEmpty()
                    ? ModelIds.seasonId(t.id, a.season) : se.seasonId;
            String epId = episodeIdFor(t, se, seasonId, sid);
            String lastSidBefore = "";
            EpisodeUserState lastBefore = findEpisodeForUrl(st, t, a.url);
            if (lastBefore != null) lastSidBefore = lastBefore.sid;
            boolean sameEpisode = sid != null && sid.equals(lastSidBefore);

            EpisodeUserState es = upsertEpisode(st, t, se, seasonId, sid == null ? "" : sid);
            es.updatedTs = now();
            if (!sameEpisode) {
                es.positionMs = 0;
                es.durationMs = 0;
            }

            TitleUserState us = t.userState;
            us.lastEpisodeId = epId;
            us.lastWatchTs = now();
            us.updatedTs = now();
            if (us.addedTs == 0) us.addedTs = us.updatedTs;
            if (!sameEpisode) {
                us.lastPositionMs = 0;
                us.lastDurationMs = 0;
            }
            if (us.watchStatus == null || us.watchStatus.isEmpty()
                    || Models.WatchStatus.PLANNED.equals(us.watchStatus)) {
                us.watchStatus = Models.WatchStatus.WATCHING;
            }
            us.inLibrary = true;
            save(prefs, st);
        } catch (Exception ignored) {}
    }

    public static void recordPosition(SharedPreferences prefs, String url, long posMs, long durMs) {
        if (url == null) return;
        try {
            State st = load(prefs);
            AnimeTitle t = findByUrl(st, url);
            if (t == null) return;
            EpisodeUserState es = findEpisodeForUrl(st, t, url);
            if (es == null) return; // как в Store: нет записи истории — no-op
            es.positionMs = Math.max(0, posMs);
            es.durationMs = Math.max(0, durMs);
            es.updatedTs = now();
            t.userState.lastPositionMs = es.positionMs;
            t.userState.lastDurationMs = es.durationMs;
            t.userState.lastWatchTs = now();
            t.userState.updatedTs = now();
            save(prefs, st);
        } catch (Exception ignored) {}
    }

    /** Очищает проекцию последнего просмотра; per-source прогресс сохраняется. */
    public static void removeHistory(SharedPreferences prefs, String url) {
        try {
            State st = load(prefs);
            AnimeTitle t = findByUrl(st, url);
            if (t != null) {
                clearLastWatch(t.userState);
                save(prefs, st);
            }
        } catch (Exception ignored) {}
    }

    public static void clearHistory(SharedPreferences prefs) {
        try {
            State st = load(prefs);
            for (AnimeTitle t : st.titles.values()) clearLastWatch(t.userState);
            save(prefs, st);
        } catch (Exception ignored) {}
    }

    private static void clearLastWatch(TitleUserState us) {
        us.lastEpisodeId = "";
        us.lastPositionMs = 0;
        us.lastDurationMs = 0;
        us.lastWatchTs = 0;
        us.updatedTs = now();
    }

    // ------------------------------------------------------------------ library

    public static List<Models.LibraryEntry> library(SharedPreferences prefs) {
        return libraryFrom(new SharedPreferencesPrefStore(prefs));
    }

    /** Pure-JVM read entry point for home/projection consumers. */
    public static List<Models.LibraryEntry> libraryFrom(PrefStore store) {
        try {
            return libraryOf(load(store));
        } catch (Exception e) {
            return new ArrayList<Models.LibraryEntry>();
        }
    }

    private static List<Models.LibraryEntry> libraryOf(State st) {
        List<Models.LibraryEntry> out = new ArrayList<Models.LibraryEntry>();
        for (AnimeTitle t : st.titles.values()) {
            if (t.userState.inLibrary) out.add(libraryEntryOf(st, t));
        }
        Collections.sort(out, new Comparator<Models.LibraryEntry>() {
            @Override public int compare(Models.LibraryEntry x, Models.LibraryEntry y) {
                long tx = Math.max(x.updatedTs, x.lastWatchTs);
                long ty = Math.max(y.updatedTs, y.lastWatchTs);
                return Long.compare(ty, tx);
            }
        });
        return out;
    }

    public static List<Models.LibraryEntry> libraryByStatus(SharedPreferences prefs, String status) {
        List<Models.LibraryEntry> out = new ArrayList<Models.LibraryEntry>();
        for (Models.LibraryEntry e : library(prefs)) {
            if (status == null || status.isEmpty()) {
                if (e.watchStatus == null || e.watchStatus.isEmpty()) out.add(e);
            } else if (status.equals(e.watchStatus)) {
                out.add(e);
            }
        }
        return out;
    }

    public static List<Models.LibraryEntry> continueWatching(SharedPreferences prefs, int limit) {
        List<Models.LibraryEntry> out = new ArrayList<Models.LibraryEntry>();
        for (Models.LibraryEntry e : library(prefs)) {
            if (e.lastWatchTs <= 0) continue;
            if (Models.WatchStatus.COMPLETED.equals(e.watchStatus)) continue;
            if (Models.WatchStatus.PLANNED.equals(e.watchStatus) && e.lastPosMs <= 0 && e.watchedCount <= 0) continue;
            if (Models.WatchStatus.DROPPED.equals(e.watchStatus) && e.lastPosMs <= 0 && e.watchedCount <= 0) continue;
            out.add(e);
            if (out.size() >= limit) break;
        }
        return out;
    }

    public static Models.LibraryEntry getLibraryEntry(SharedPreferences prefs, String url) {
        try {
            State st = load(prefs);
            AnimeTitle t = findByUrl(st, url);
            if (t == null || !t.userState.inLibrary) return null;
            return libraryEntryOf(st, t);
        } catch (Exception e) {
            return null;
        }
    }

    public static void setWatchStatus(SharedPreferences prefs, Models.Anime a, String status) {
        if (a == null || a.url == null || a.url.isEmpty()) return;
        try {
            State st = load(prefs);
            AnimeTitle t = ensureTitle(st, a);
            TitleUserState us = t.userState;
            us.watchStatus = status == null ? Models.WatchStatus.NONE : status;
            us.inLibrary = true;
            us.updatedTs = now();
            if (us.addedTs == 0) us.addedTs = us.updatedTs;
            save(prefs, st);
        } catch (Exception ignored) {}
    }

    public static String getWatchStatus(SharedPreferences prefs, String url) {
        try {
            State st = load(prefs);
            AnimeTitle t = findByUrl(st, url);
            if (t == null) return Models.WatchStatus.NONE;
            String s = t.userState.watchStatus;
            return s == null ? Models.WatchStatus.NONE : s;
        } catch (Exception e) {
            return Models.WatchStatus.NONE;
        }
    }

    public static void setRating(SharedPreferences prefs, Models.Anime a, int rating) {
        if (a == null || a.url == null || a.url.isEmpty()) return;
        try {
            State st = load(prefs);
            AnimeTitle t = ensureTitle(st, a);
            TitleUserState us = t.userState;
            us.rating = Math.max(0, Math.min(10, rating));
            us.inLibrary = true;
            us.updatedTs = now();
            if (us.addedTs == 0) us.addedTs = us.updatedTs;
            save(prefs, st);
        } catch (Exception ignored) {}
    }

    public static void markEpisodeWatched(SharedPreferences prefs, Models.Anime a, String sid,
                                          int idx, boolean watched) {
        if (a == null || a.url == null || a.url.isEmpty()) return;
        try {
            State st = load(prefs);
            AnimeTitle t = ensureTitle(st, a);
            AnimeSourceEntry se = entryForAnime(t, a);
            if (se == null) return;
            String seasonId = se.seasonId == null || se.seasonId.isEmpty()
                    ? ModelIds.seasonId(t.id, a.season) : se.seasonId;
            String epId = episodeIdFor(t, se, seasonId, sid);
            EpisodeUserState es = upsertEpisode(st, t, se, seasonId, sid == null ? "" : sid);
            es.watched = watched;
            es.updatedTs = now();
            TitleUserState us = t.userState;
            if (watched) {
                if (!us.watchedEpisodeIds.contains(epId)) us.watchedEpisodeIds.add(epId);
            } else {
                us.watchedEpisodeIds.remove(epId);
            }
            us.inLibrary = true;
            us.updatedTs = now();
            if (us.addedTs == 0) us.addedTs = us.updatedTs;
            save(prefs, st);
        } catch (Exception ignored) {}
    }

    /** В модели I.1 нет поля totalEpisodesKnown — no-op (предсказуемо, данные не теряются). */
    public static void setTotalEpisodesKnown(SharedPreferences prefs, String url, int total) {
        // no-op
    }

    /** Снимает library-флаги; per-source прогресс и watched-эпизоды сохраняются. */
    public static void removeFromLibrary(SharedPreferences prefs, String url) {
        try {
            State st = load(prefs);
            AnimeTitle t = findByUrl(st, url);
            if (t != null) {
                TitleUserState us = t.userState;
                us.inLibrary = false;
                us.watchStatus = Models.WatchStatus.NONE;
                us.rating = 0;
                us.updatedTs = now();
                save(prefs, st);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Could not remove from library", e);
        }
    }

    // ------------------------------------------------------------------ backup

    /**
     * Текущий экспорт при активной новой структуре — version 2.
     * В fallback-режиме Store.exportBackup продолжает возвращать version 1.
     */
    public static JSONObject exportBackup(SharedPreferences prefs) throws Exception {
        return exportBackupV2(prefs);
    }

    /** Version 2: канонические titles/progress + legacy arrays для recovery. */
    public static JSONObject exportBackupV2(SharedPreferences prefs) throws Exception {
        JSONObject root = legacyBackupRoot(prefs);
        root.put("version", 2);
        State st = load(prefs);
        root.put("titles", encodeCanonicalTitles(st));
        root.put("progress", encodeCanonicalProgress(st));
        return withCollections(prefs, finishBackup(root));
    }

    /** Version 1-compatible view для старых приложений и rollback. */
    public static JSONObject exportBackupV1(SharedPreferences prefs) throws Exception {
        JSONObject root = legacyBackupRoot(prefs);
        root.put("version", 1);
        return withCollections(prefs, finishBackup(root));
    }

    /** Legacy arrays/settings общие для v1 и v2; канонические поля добавляет v2. */
    private static JSONObject legacyBackupRoot(SharedPreferences prefs) throws Exception {
        JSONObject root = new JSONObject();
        root.put("format", "myanimeworld.backup");
        root.put("exportedAt", System.currentTimeMillis());

        JSONArray favs = new JSONArray();
        for (Models.Anime a : favorites(prefs)) favs.put(a.toJson());
        root.put("favorites", favs);

        JSONArray hist = new JSONArray();
        for (Models.HistoryEntry h : history(prefs)) hist.put(h.toJson());
        root.put("history", hist);

        JSONArray lib = new JSONArray();
        for (Models.LibraryEntry e : library(prefs)) lib.put(e.toJson());
        root.put("library", lib);

        JSONObject settings = new JSONObject();
        settings.put("adblock", Store.adblockEnabled());
        settings.put("quality", Store.quality());
        settings.put("autoplay_next", Store.autoplayNext());
        settings.put("player", Store.playerPref());
        settings.put("auto_mark_percent", Store.autoMarkPercent());
        settings.put("playback_speed", String.valueOf(Store.playbackSpeed()));
        settings.put("library_sort", Store.librarySort());
        settings.put("notify_new_episodes", Store.newEpisodeNotifications());
        root.put("settings", settings);

        root.put("catalog_filters", Store.catalogFilters().toJson());
        root.put("search_filters", Store.searchFilters().toJson());
        root.put("notify_muted", new JSONArray(Store.stringList("notify_muted_urls")));
        root.put("release_state", Store.releaseState());
        return root;
    }

    private static JSONObject withCollections(SharedPreferences prefs, JSONObject root) throws Exception {
        return new CollectionIntegrator(new SharedPreferencesPrefStore(prefs)).exportBackup(root);
    }

    private static JSONObject finishBackup(JSONObject root) throws Exception {
        root.remove("checksum");
        String checksum = Store.sha256Hex(Store.canonicalJson(root));
        root.put("checksum", checksum);
        byte[] bytes = root.toString(2).getBytes("UTF-8");
        if (bytes.length > Store.BACKUP_MAX_BYTES) {
            throw new Exception("Резервная копия превышает допустимый размер (макс. 2 МБ)");
        }
        return root;
    }

    /** Тот же versioned JSON, что хранится в titles_v1. */
    private static JSONObject encodeCanonicalTitles(State st) throws Exception {
        JSONArray titlesArr = new JSONArray();
        for (AnimeTitle t : st.titles.values()) {
            List<String> errors = ModelValidator.validateTitle(t);
            if (!errors.isEmpty()) throw new Exception("validation failed: " + errors);
            titlesArr.put(TitleCodec.encode(t));
        }
        JSONObject out = new JSONObject();
        out.put("schema", 1);
        out.put("titles", titlesArr);
        out.put("aliasMap", st.aliasMap);
        return out;
    }

    /** Тот же versioned JSON, что хранится в progress_v1. */
    private static JSONObject encodeCanonicalProgress(State st) throws Exception {
        JSONArray titleStatesArr = new JSONArray();
        for (AnimeTitle t : st.titles.values()) {
            titleStatesArr.put(UserStateCodec.encodeTitleUserState(t.userState));
        }
        JSONArray episodeStatesArr = new JSONArray();
        for (EpisodeUserState es : st.episodes) {
            List<String> errors = ModelValidator.validateEpisodeUserState(es);
            if (!errors.isEmpty()) throw new Exception("episode state validation failed: " + errors);
            episodeStatesArr.put(UserStateCodec.encodeEpisodeUserState(es));
        }
        JSONArray canonicalArr = new JSONArray();
        for (CanonicalProgress progress : st.canonical) canonicalArr.put(progress.toJson());
        JSONObject out = new JSONObject();
        out.put("schema", 1);
        out.put("titleStates", titleStatesArr);
        out.put("episodeStates", episodeStatesArr);
        out.put("canonicalProgress", canonicalArr);
        return out;
    }

    /** Быстрый детект v2 для Store.importBackup даже в fallback-режиме. */
    public static boolean isV2Backup(String json) {
        if (json == null) return false;
        try {
            JSONObject root = new JSONObject(json);
            return "myanimeworld.backup".equals(root.optString("format", ""))
                    && root.optInt("version", -1) == 2;
        } catch (Exception e) {
            return false;
        }
    }

    /** Импорт accepts v1 (legacy pipeline) и v2 (canonical atomic restore). */
    public static String importBackup(SharedPreferences prefs, String json) throws Exception {
        int version = backupVersion(json);
        if (version == 2) return importBackupV2(prefs, json);
        if (version == 1) return importBackupV1(prefs, json);
        throw new Exception("Неподдерживаемая версия резервной копии: " + version);
    }

    private static int backupVersion(String json) throws Exception {
        if (json == null || json.trim().isEmpty()) throw new Exception("Пустой файл резервной копии");
        final JSONObject root;
        try {
            root = new JSONObject(json);
        } catch (Exception e) {
            throw new Exception("Повреждённый JSON резервной копии");
        }
        if (!"myanimeworld.backup".equals(root.optString("format", ""))) {
            throw new Exception("Неизвестный формат резервной копии");
        }
        return root.optInt("version", -1);
    }

    /**
     * v1: старый путь — legacy keys -> повторная миграция I.2.
     * Механизм миграции не изменён.
     */
    private static String importBackupV1(SharedPreferences prefs, String json) throws Exception {
        String msg = Store.importBackupIntoOldKeys(json);
        try {
            SharedPreferencesPrefStore ps = new SharedPreferencesPrefStore(prefs);
            StorageManager sm = new StorageManager(ps);
            sm.setMigrationState(StorageManager.STATE_FAILED);
            MigrationManager.MigrationResult r = MigrationManager.migrate(ps);
            if (!r.success) {
                return msg + " | предупреждение: новая структура не обновлена: " + r.error
                        + " (Store работает со старыми ключами)";
            }
        } catch (Exception e) {
            return msg + " | предупреждение: " + e.getMessage();
        }
        return msg;
    }

    /**
     * v2: validate in memory -> decode/validate graph -> one atomic commit of
     * titles_v1 + progress_v1 + legacy_map_v1 + COMMITTED. Legacy keys не удаляются.
     */
    private static String importBackupV2(SharedPreferences prefs, String json) throws Exception {
        JSONObject root = parseV2Backup(json);
        State st = decodeCanonical(root);
        StorageManager sm = new StorageManager(new SharedPreferencesPrefStore(prefs));
        JSONObject legacyMap = sm.readLegacyMap();
        if (legacyMap == null) legacyMap = new JSONObject();
        boolean ok = sm.commitMigration(encodeCanonicalTitles(st), encodeCanonicalProgress(st), legacyMap);
        if (!ok) throw new Exception("Не удалось атомарно сохранить резервную копию v2");
        return "Импортировано (v2): тайтлов " + st.titles.size()
                + ", эпизодных состояний " + st.episodes.size();
    }

    private static JSONObject parseV2Backup(String json) throws Exception {
        int version = backupVersion(json);
        if (version != 2) throw new Exception("Ожидается backup version 2");
        if (json.getBytes("UTF-8").length > Store.BACKUP_MAX_BYTES) {
            throw new Exception("Резервная копия превышает допустимый размер (макс. 2 МБ)");
        }
        final JSONObject root;
        try {
            root = new JSONObject(json);
        } catch (Exception e) {
            throw new Exception("Повреждённый JSON резервной копии");
        }
        if (root.optJSONObject("titles") == null || root.optJSONObject("progress") == null) {
            throw new Exception("Backup v2 обязан содержать канонические titles и progress");
        }
        validateV2LegacyFields(root);
        if (root.has("checksum")) {
            String expected = root.optString("checksum", "").trim().toLowerCase(java.util.Locale.US);
            if (!expected.matches("[0-9a-f]{64}")) throw new Exception("Некорректный checksum резервной копии");
            JSONObject copy = new JSONObject(root.toString());
            copy.remove("checksum");
            String actual = Store.sha256Hex(Store.canonicalJson(copy));
            if (!expected.equals(actual)) throw new Exception("Неверный checksum резервной копии");
        }
        return root;
    }

    /** Legacy arrays are recovery data: validate their shape, never use them to overwrite canonical data silently. */
    private static void validateV2LegacyFields(JSONObject root) throws Exception {
        String[] arrays = {"favorites", "history", "library", "notify_muted"};
        for (String key : arrays) {
            if (!root.has(key)) continue;
            JSONArray arr = root.optJSONArray(key);
            if (arr == null) throw new Exception("Некорректное legacy поле: " + key);
            if (!"notify_muted".equals(key)) {
                for (int i = 0; i < arr.length(); i++) {
                    if (!(arr.opt(i) instanceof JSONObject)) {
                        throw new Exception("Некорректная запись legacy поля: " + key);
                    }
                }
            }
        }
        String[] objects = {"settings", "catalog_filters", "search_filters", "release_state"};
        for (String key : objects) {
            if (root.has(key) && root.optJSONObject(key) == null) {
                throw new Exception("Некорректное legacy поле: " + key);
            }
        }
    }

    /** Десериализация и referential validation без записи в prefs. */
    private static State decodeCanonical(JSONObject root) throws Exception {
        JSONObject titlesJson = root.getJSONObject("titles");
        JSONObject progressJson = root.getJSONObject("progress");
        if (titlesJson.optInt("schema", -1) != 1 || progressJson.optInt("schema", -1) != 1) {
            throw new Exception("Неподдерживаемая schema канонического backup");
        }
        State st = new State();
        JSONObject aliasMap = titlesJson.optJSONObject("aliasMap");
        if (aliasMap != null) st.aliasMap = aliasMap;
        JSONArray titles = titlesJson.getJSONArray("titles");
        for (int i = 0; i < titles.length(); i++) {
            AnimeTitle t = TitleCodec.decode(titles.getJSONObject(i));
            if (st.titles.put(t.id, t) != null) throw new Exception("duplicate title id: " + t.id);
            for (AnimeSourceEntry se : t.sourceEntries) {
                if (st.entryToTitle.put(se.id, t.id) != null) {
                    throw new Exception("duplicate sourceEntry id: " + se.id);
                }
            }
        }

        java.util.Set<String> titleStateIds = new java.util.HashSet<String>();
        JSONArray titleStates = progressJson.getJSONArray("titleStates");
        for (int i = 0; i < titleStates.length(); i++) {
            TitleUserState us = UserStateCodec.decodeTitleUserStateWrapped(titleStates.getJSONObject(i));
            AnimeTitle t = st.titles.get(us.titleId);
            if (t == null) throw new Exception("titleState without title: " + us.titleId);
            if (!titleStateIds.add(us.titleId)) throw new Exception("duplicate titleState: " + us.titleId);
            t.userState = us;
        }

        java.util.Set<String> episodeBindings = new java.util.HashSet<String>();
        JSONArray episodeStates = progressJson.getJSONArray("episodeStates");
        for (int i = 0; i < episodeStates.length(); i++) {
            EpisodeUserState es = UserStateCodec.decodeEpisodeUserState(episodeStates.getJSONObject(i));
            if (!st.entryToTitle.containsKey(es.sourceEntryId)) {
                throw new Exception("episodeState without sourceEntry: " + es.sourceEntryId);
            }
            String binding = es.episodeId + "\u0001" + es.sourceEntryId + "\u0001" + es.sid;
            if (!episodeBindings.add(binding)) throw new Exception("duplicate episode state binding");
            st.episodes.add(es);
        }

        java.util.Set<String> canonicalIds = new java.util.HashSet<String>();
        JSONArray canonical = progressJson.optJSONArray("canonicalProgress");
        if (canonical != null) for (int i = 0; i < canonical.length(); i++) {
            CanonicalProgress progress = CanonicalProgress.fromJson(canonical.getJSONObject(i));
            if (!canonicalIds.add(progress.episodeId)) {
                throw new Exception("duplicate canonical progress: " + progress.episodeId);
            }
            boolean found = false;
            for (AnimeTitle t : st.titles.values()) {
                if (findCanonicalEpisode(t, progress.episodeId) != null) { found = true; break; }
            }
            if (!found) throw new Exception("canonical progress without episode: " + progress.episodeId);
            st.canonical.add(progress);
        }

        for (AnimeTitle t : st.titles.values()) {
            List<String> errors = ModelValidator.validateTitle(t);
            if (!errors.isEmpty()) throw new Exception("validation failed: " + errors);
        }
        for (EpisodeUserState es : st.episodes) {
            List<String> errors = ModelValidator.validateEpisodeUserState(es);
            if (!errors.isEmpty()) throw new Exception("episode state validation failed: " + errors);
        }
        return st;
    }
}
