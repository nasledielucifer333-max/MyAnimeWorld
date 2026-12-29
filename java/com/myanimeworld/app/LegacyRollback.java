package com.myanimeworld.app;

import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.TitleCodec;
import com.myanimeworld.app.models.TitleUserState;
import com.myanimeworld.app.models.UserStateCodec;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Canonical -> legacy projection used only by RolloutManager.rollback. */
public final class LegacyRollback {
    private LegacyRollback() {}

    /**
     * Synchronizes the three legacy user-data arrays before fallback. Downloads,
     * settings and release state remain in their existing legacy keys.
     * Returns false without writing if canonical data cannot be decoded.
     */
    public static boolean syncToLegacy(PrefStore store) {
        if (store == null) return false;
        StorageManager sm = new StorageManager(store);
        if (!sm.isCommitted()) return true;
        try {
            JSONObject titlesJson = sm.readTitles();
            JSONObject progressJson = sm.readProgress();
            if (titlesJson == null || progressJson == null) return false;

            Map<String, AnimeTitle> byId = new LinkedHashMap<String, AnimeTitle>();
            Map<String, String> entryToTitle = new LinkedHashMap<String, String>();
            JSONArray titles = titlesJson.getJSONArray("titles");
            for (int i = 0; i < titles.length(); i++) {
                AnimeTitle t = TitleCodec.decode(titles.getJSONObject(i));
                byId.put(t.id, t);
                for (AnimeSourceEntry se : t.sourceEntries) entryToTitle.put(se.id, t.id);
            }
            JSONArray titleStates = progressJson.optJSONArray("titleStates");
            if (titleStates != null) {
                for (int i = 0; i < titleStates.length(); i++) {
                    TitleUserState us = UserStateCodec.decodeTitleUserStateWrapped(
                            titleStates.getJSONObject(i));
                    AnimeTitle t = byId.get(us.titleId);
                    if (t != null) t.userState = us;
                }
            }
            List<EpisodeUserState> episodes = new ArrayList<EpisodeUserState>();
            JSONArray episodeStates = progressJson.optJSONArray("episodeStates");
            if (episodeStates != null) {
                for (int i = 0; i < episodeStates.length(); i++) {
                    episodes.add(UserStateCodec.decodeEpisodeUserState(episodeStates.getJSONObject(i)));
                }
            }

            JSONArray favorites = new JSONArray();
            JSONArray library = new JSONArray();
            JSONArray history = new JSONArray();
            for (AnimeTitle t : byId.values()) {
                TitleUserState us = t.userState;
                if (us.favorite) favorites.put(animeOf(t).toJson());
                if (us.inLibrary) library.put(libraryEntryOf(t, episodes, entryToTitle).toJson());
                if (us.lastWatchTs > 0 || !us.lastEpisodeId.isEmpty()) {
                    history.put(historyEntryOf(t, episodes, entryToTitle).toJson());
                }
            }
            sortLibrary(library);
            sortHistory(history);
            while (history.length() > 200) history.remove(history.length() - 1);

            return store.edit()
                    .putString("favorites", favorites.toString())
                    .putString("history", history.toString())
                    .putString("library_v1", library.toString())
                    .commit();
        } catch (Exception e) {
            return false;
        }
    }

    private static Models.Anime animeOf(AnimeTitle t) {
        Models.Anime a = new Models.Anime();
        AnimeSourceEntry se = t.sourceEntries.isEmpty() ? null : t.sourceEntries.get(0);
        if (se != null) {
            a.url = se.url;
            a.source = se.source;
            a.aid = parseAid(se.externalId);
            if (a.aid == 0) a.aid = parseAid(se.sourceKey);
        }
        a.title = t.canonicalTitle;
        a.poster = t.poster;
        a.year = t.year;
        return a;
    }

    private static int parseAid(String value) {
        try { return Integer.parseInt(value); } catch (Exception e) { return 0; }
    }

    private static List<EpisodeUserState> episodesOf(AnimeTitle t, List<EpisodeUserState> all,
                                                      Map<String, String> entryToTitle) {
        List<EpisodeUserState> out = new ArrayList<EpisodeUserState>();
        for (EpisodeUserState es : all) {
            if (t.id.equals(entryToTitle.get(es.sourceEntryId))) out.add(es);
        }
        return out;
    }

    private static EpisodeUserState findEpisode(AnimeTitle t, String episodeId,
                                                 List<EpisodeUserState> all,
                                                 Map<String, String> entryToTitle) {
        for (EpisodeUserState es : episodesOf(t, all, entryToTitle)) {
            if (es.episodeId.equals(episodeId)) return es;
        }
        return null;
    }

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

    private static Models.LibraryEntry libraryEntryOf(AnimeTitle t, List<EpisodeUserState> all,
                                                       Map<String, String> entryToTitle) {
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
        EpisodeUserState last = findEpisode(t, us.lastEpisodeId, all, entryToTitle);
        if (last != null) e.lastSid = last.sid;
        e.lastEpIndex = episodeIndexOf(t, us.lastEpisodeId);
        e.lastEpLabel = labelOf(t, us.lastEpisodeId);
        for (EpisodeUserState es : episodesOf(t, all, entryToTitle)) {
            if (es.watched && !e.watchedSids.contains(es.sid)) e.watchedSids.add(es.sid);
        }
        e.watchedCount = e.watchedSids.size();
        return e;
    }

    private static Models.HistoryEntry historyEntryOf(AnimeTitle t, List<EpisodeUserState> all,
                                                       Map<String, String> entryToTitle) {
        Models.HistoryEntry h = new Models.HistoryEntry();
        Models.Anime a = animeOf(t);
        h.url = a.url;
        h.title = a.title;
        h.poster = a.poster;
        h.source = a.source;
        h.year = a.year;
        h.aid = a.aid;
        TitleUserState us = t.userState;
        EpisodeUserState last = findEpisode(t, us.lastEpisodeId, all, entryToTitle);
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
        return h;
    }

    private static void sortLibrary(JSONArray array) throws Exception {
        List<JSONObject> list = new ArrayList<JSONObject>();
        for (int i = 0; i < array.length(); i++) list.add(array.getJSONObject(i));
        Collections.sort(list, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject x, JSONObject y) {
                long tx = Math.max(x.optLong("updatedTs", 0), x.optLong("lastWatchTs", 0));
                long ty = Math.max(y.optLong("updatedTs", 0), y.optLong("lastWatchTs", 0));
                return Long.compare(ty, tx);
            }
        });
        for (int i = 0; i < list.size(); i++) array.put(i, list.get(i));
    }

    private static void sortHistory(JSONArray array) throws Exception {
        List<JSONObject> list = new ArrayList<JSONObject>();
        for (int i = 0; i < array.length(); i++) list.add(array.getJSONObject(i));
        Collections.sort(list, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject x, JSONObject y) {
                return Long.compare(y.optLong("ts", 0), x.optLong("ts", 0));
            }
        });
        for (int i = 0; i < list.size(); i++) array.put(i, list.get(i));
    }
}
