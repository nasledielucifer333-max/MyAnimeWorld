package com.myanimeworld.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.myanimeworld.app.library.CollectionIntegrator;
import com.myanimeworld.app.library.CollectionStore;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;

/** Local persistence: favorites, history, library, settings, counters. */
public final class Store {
    private Store() {}

    private static final String PREFS = "maw_prefs";
    private static final String K_FAVS = "favorites";
    private static final String K_HISTORY = "history";
    private static final String K_ADBLOCK = "adblock_enabled";
    private static final String K_QUALITY = "preferred_quality";
    private static final String K_AUTONEXT = "autoplay_next";
    private static final String K_PLAYER = "preferred_player";
    private static final String K_BLOCKED = "blocked_count";
    private static final String K_DOWNLOADS = "downloads";
    private static final String K_LIB = "library_v1";
    private static final String K_MIGRATED = "library_migrated_v1";
    private static final String K_AUTO_MARK = "auto_mark_percent";
    private static final String K_SPEED = "playback_speed";
    private static final String K_LIB_SORT = "library_sort_v1";
    private static final String K_CATALOG_FILTERS = "catalog_filters_v1";
    private static final String K_SEARCH_FILTERS = "search_filters_v1";
    private static final String K_SEARCH_SOURCE = "search_source_v1";
    private static final String K_NOTIFY_NEW = "notify_new_episodes";
    private static final String K_NOTIFY_MUTED = "notify_muted_urls";
    private static final String K_SEEN_RELEASES = "seen_release_events";
    private static final String K_RELEASE_CHECK_TS = "release_check_ts";
    private static final String K_RELEASE_STATE = "release_state_v1";

    // App self-update (GitHub Releases) cache; not part of user backup.
    private static final String K_APP_UPDATE_ETAG = "app_update_etag";
    private static final String K_APP_UPDATE_TS = "app_update_check_ts";
    private static final String K_APP_UPDATE_JSON = "app_update_cached_json";
    private static final int HISTORY_LIMIT = 200;
    private static final int FAV_LIMIT = 500;
    private static final int LIB_LIMIT = 2000;

    // ------------------------------------------------------------ backup limits / whitelists
    static final int BACKUP_MAX_BYTES = 2 * 1024 * 1024;
    private static final int BACKUP_MAX_URL = 2048;
    private static final int BACKUP_MAX_TITLE = 512;
    private static final int BACKUP_MAX_POSTER = 2048;
    private static final int BACKUP_MAX_SMALL = 256;
    private static final int BACKUP_MAX_NOTIFY_MUTED = 500;
    private static final int BACKUP_MAX_RELEASE_STATE = 2000;
    private static final int BACKUP_MAX_WATCHED = 5000;
    private static final Set<String> BACKUP_QUALITY = new HashSet<String>(Arrays.asList("auto", "360p", "720p", "1080p"));
    private static final Set<String> BACKUP_PLAYER = new HashSet<String>(Arrays.asList("auto", "main", "cdnvh", "kodik", "alloha"));
    private static final Set<String> BACKUP_LIBRARY_SORT = new HashSet<String>(Arrays.asList("updated", "title", "rating", "progress", "added"));
    private static final Set<String> BACKUP_SPEEDS = new HashSet<String>(Arrays.asList("0.5", "0.75", "1.0", "1.25", "1.5", "1.75", "2.0"));

    private static SharedPreferences prefs;

    public static synchronized void init(Context c) {
        if (prefs == null) {
            prefs = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            migrateIfNeeded();
        }
    }

    private static SharedPreferences p() {
        if (prefs == null) throw new IllegalStateException("Store not initialised");
        return prefs;
    }

    // ------------------------------------------------------------ favorites

    public static synchronized List<Models.Anime> favorites() {
        if (StoreFacade.active(prefs)) return StoreFacade.favorites(prefs);
        List<Models.Anime> out = new ArrayList<Models.Anime>();
        try {
            JSONArray arr = new JSONArray(p().getString(K_FAVS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Models.Anime a = new Models.Anime();
                a.fromJson(o);
                if (!a.url.isEmpty()) out.add(a);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static void saveFavorites(List<Models.Anime> list) {
        JSONArray arr = new JSONArray();
        for (Models.Anime a : list) arr.put(a.toJson());
        p().edit().putString(K_FAVS, arr.toString()).apply();
    }

    public static synchronized boolean isFavorite(String url) {
        if (StoreFacade.active(prefs)) return StoreFacade.isFavorite(prefs, url);
        if (url == null) return false;
        for (Models.Anime a : favorites()) if (url.equals(a.url)) return true;
        return false;
    }

    /** @return true if the anime is now in favorites. */
    public static synchronized boolean toggleFavorite(Models.Anime a) {
        if (StoreFacade.active(prefs)) return StoreFacade.toggleFavorite(prefs, a);
        if (a == null || a.url == null || a.url.isEmpty()) return false;
        List<Models.Anime> list = favorites();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).url.equals(a.url)) {
                list.remove(i);
                saveFavorites(list);
                return false;
            }
        }
        Models.Anime copy = new Models.Anime();
        copy.url = a.url;
        copy.title = a.title;
        copy.poster = a.poster;
        copy.status = a.status;
        copy.season = a.season;
        copy.episodes = a.episodes;
        copy.country = a.country;
        copy.added = a.added;
        copy.aid = a.aid;
        copy.year = a.year;
        copy.siteRating = a.siteRating;
        copy.source = a.source;
        list.add(0, copy);
        while (list.size() > FAV_LIMIT) list.remove(list.size() - 1);
        saveFavorites(list);
        // ensure library entry exists (without changing status)
        touchLibraryEntry(a);
        return true;
    }

    public static synchronized void removeFavorite(String url) {
        if (StoreFacade.active(prefs)) { StoreFacade.removeFavorite(prefs, url); return; }
        List<Models.Anime> list = favorites();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).url.equals(url)) {
                list.remove(i);
                break;
            }
        }
        saveFavorites(list);
    }

    public static synchronized void clearFavorites() {
        if (StoreFacade.active(prefs)) { StoreFacade.clearFavorites(prefs); return; }
        p().edit().remove(K_FAVS).apply();
    }

    // -------------------------------------------------------------- history

    public static synchronized List<Models.HistoryEntry> history() {
        if (StoreFacade.active(prefs)) return StoreFacade.history(prefs);
        List<Models.HistoryEntry> out = new ArrayList<Models.HistoryEntry>();
        try {
            JSONArray arr = new JSONArray(p().getString(K_HISTORY, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Models.HistoryEntry h = new Models.HistoryEntry();
                h.fromJson(o);
                if (!h.url.isEmpty()) out.add(h);
            }
        } catch (Exception ignored) {}
        Collections.sort(out, new Comparator<Models.HistoryEntry>() {
            @Override public int compare(Models.HistoryEntry a, Models.HistoryEntry b) {
                return Long.compare(b.ts, a.ts);
            }
        });
        return out;
    }

    private static void saveHistory(List<Models.HistoryEntry> list) {
        JSONArray arr = new JSONArray();
        for (Models.HistoryEntry h : list) arr.put(h.toJson());
        p().edit().putString(K_HISTORY, arr.toString()).apply();
    }

    public static synchronized Models.HistoryEntry findHistory(String url) {
        if (StoreFacade.active(prefs)) return StoreFacade.findHistory(prefs, url);
        if (url == null) return null;
        for (Models.HistoryEntry h : history()) if (url.equals(h.url)) return h;
        return null;
    }

    public static synchronized void recordOpen(Models.Anime a) {
        if (StoreFacade.active(prefs)) { StoreFacade.recordOpen(prefs, a); return; }
        if (a == null || a.url == null || a.url.isEmpty()) return;
        // Не пишем "просто открытие страницы" в историю просмотров — история должна
        // показывать реальные просмотры/прогресс. Метаданные обновляем в библиотеке.
        touchLibraryEntry(a);
    }

    public static synchronized void recordWatch(Models.Anime a, String sid, String epLabel, int epIndex) {
        if (StoreFacade.active(prefs)) { StoreFacade.recordWatch(prefs, a, sid, epLabel, epIndex); return; }
        if (a == null || a.url == null || a.url.isEmpty()) return;
        List<Models.HistoryEntry> list = history();
        Models.HistoryEntry found = null;
        for (Models.HistoryEntry h : list) if (h.url.equals(a.url)) { found = h; break; }
        if (found == null) {
            found = new Models.HistoryEntry();
            found.url = a.url;
            found.source = a.source == null ? "" : a.source;
        }
        found.title = a.title;
        if (a.poster != null && !a.poster.isEmpty()) found.poster = a.poster;
        found.status = a.status;
        found.season = a.season;
        found.episodes = a.episodes;
        found.country = a.country;
        if (a.source != null && !a.source.isEmpty()) found.source = a.source;
        boolean sameEpisode = sid != null && sid.equals(found.sid);
        found.sid = sid == null ? "" : sid;
        found.epLabel = epLabel == null ? "" : epLabel;
        found.epIndex = epIndex;
        if (!sameEpisode) {
            found.posMs = 0;
            found.durMs = 0;
        }
        found.ts = System.currentTimeMillis();
        list.remove(found);
        list.add(0, found);
        while (list.size() > HISTORY_LIMIT) list.remove(list.size() - 1);
        saveHistory(list);

        // library sync
        List<Models.LibraryEntry> lib = libraryInternal();
        Models.LibraryEntry e = findLib(lib, a.url);
        if (e == null) { e = entryFromAnime(a); lib.add(0, e); }
        applyAnimeMeta(e, a);
        e.lastSid = found.sid;
        e.lastEpLabel = found.epLabel;
        e.lastEpIndex = found.epIndex;
        e.lastWatchTs = found.ts;
        if (!sameEpisode) { e.lastPosMs = 0; e.lastDurMs = 0; }
        if (e.watchStatus == null || e.watchStatus.isEmpty() || Models.WatchStatus.PLANNED.equals(e.watchStatus)) {
            e.watchStatus = Models.WatchStatus.WATCHING;
        }
        e.updatedTs = System.currentTimeMillis();
        if (e.addedTs == 0) e.addedTs = e.updatedTs;
        saveLibrary(lib);
    }

    public static synchronized void recordPosition(String url, long posMs, long durMs) {
        if (StoreFacade.active(prefs)) { StoreFacade.recordPosition(prefs, url, posMs, durMs); return; }
        if (url == null) return;
        List<Models.HistoryEntry> list = history();
        for (Models.HistoryEntry h : list) {
            if (h.url.equals(url)) {
                h.posMs = Math.max(0, posMs);
                h.durMs = Math.max(0, durMs);
                h.ts = System.currentTimeMillis();
                saveHistory(list);
                // sync to library
                List<Models.LibraryEntry> lib = libraryInternal();
                Models.LibraryEntry e = findLib(lib, url);
                if (e != null) {
                    e.lastPosMs = h.posMs;
                    e.lastDurMs = h.durMs;
                    e.lastWatchTs = h.ts;
                    e.updatedTs = System.currentTimeMillis();
                    saveLibrary(lib);
                }
                return;
            }
        }
    }

    public static synchronized void removeHistory(String url) {
        if (StoreFacade.active(prefs)) { StoreFacade.removeHistory(prefs, url); return; }
        List<Models.HistoryEntry> list = history();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).url.equals(url)) {
                list.remove(i);
                break;
            }
        }
        saveHistory(list);
    }

    public static synchronized void clearHistory() {
        if (StoreFacade.active(prefs)) { StoreFacade.clearHistory(prefs); return; }
        p().edit().remove(K_HISTORY).apply();
    }

    // ------------------------------------------------------------- library

    private static List<Models.LibraryEntry> libraryInternal() {
        List<Models.LibraryEntry> out = new ArrayList<Models.LibraryEntry>();
        try {
            JSONArray arr = new JSONArray(p().getString(K_LIB, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Models.LibraryEntry e = new Models.LibraryEntry();
                e.fromJson(o);
                if (e.url != null && !e.url.isEmpty()) out.add(e);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static void saveLibrary(List<Models.LibraryEntry> list) {
        while (list.size() > LIB_LIMIT) list.remove(list.size() - 1);
        JSONArray arr = new JSONArray();
        for (Models.LibraryEntry e : list) arr.put(e.toJson());
        p().edit().putString(K_LIB, arr.toString()).apply();
    }

    private static void saveLibrarySync(List<Models.LibraryEntry> list) {
        while (list.size() > LIB_LIMIT) list.remove(list.size() - 1);
        JSONArray arr = new JSONArray();
        for (Models.LibraryEntry e : list) arr.put(e.toJson());
        if (!p().edit().putString(K_LIB, arr.toString()).commit()) {
            throw new IllegalStateException("Could not save library");
        }
    }

    private static Models.LibraryEntry findLib(List<Models.LibraryEntry> list, String url) {
        if (url == null) return null;
        for (Models.LibraryEntry e : list) if (url.equals(e.url)) return e;
        return null;
    }

    private static void applyAnimeMeta(Models.LibraryEntry e, Models.Anime a) {
        if (a == null || e == null) return;
        if (a.title != null && !a.title.isEmpty()) e.title = a.title;
        if (a.poster != null && !a.poster.isEmpty()) e.poster = a.poster;
        if (a.status != null && !a.status.isEmpty()) e.watchStatus = e.watchStatus; // keep user watch status
        if (a.episodes != null && !a.episodes.isEmpty()) e.episodes = a.episodes;
        if (a.season != null && !a.season.isEmpty()) e.season = a.season;
        if (a.country != null && !a.country.isEmpty()) e.country = a.country;
        if (a.aid != 0) e.aid = a.aid;
        if (a.year > 0) e.year = a.year;
        if (a.siteRating > 0) e.siteRating = a.siteRating;
        if (a.source != null && !a.source.isEmpty()) e.source = a.source;
    }

    private static Models.LibraryEntry entryFromAnime(Models.Anime a) {
        Models.LibraryEntry e = new Models.LibraryEntry();
        e.url = a.url;
        e.title = a.title;
        e.poster = a.poster;
        e.episodes = a.episodes;
        e.season = a.season;
        e.country = a.country;
        e.aid = a.aid;
        e.year = a.year;
        e.siteRating = a.siteRating;
        e.source = a.source == null ? "" : a.source;
        e.watchStatus = Models.WatchStatus.NONE;
        e.addedTs = System.currentTimeMillis();
        e.updatedTs = e.addedTs;
        return e;
    }

    private static void touchLibraryEntry(Models.Anime a) {
        if (a == null || a.url == null || a.url.isEmpty()) return;
        List<Models.LibraryEntry> lib = libraryInternal();
        Models.LibraryEntry e = findLib(lib, a.url);
        if (e == null) {
            e = entryFromAnime(a);
            lib.add(0, e);
            saveLibrary(lib);
        } else {
            applyAnimeMeta(e, a);
            saveLibrary(lib);
        }
    }

    public static synchronized List<Models.LibraryEntry> library() {
        if (StoreFacade.active(prefs)) return StoreFacade.library(prefs);
        List<Models.LibraryEntry> out = libraryInternal();
        Collections.sort(out, new Comparator<Models.LibraryEntry>() {
            @Override public int compare(Models.LibraryEntry a, Models.LibraryEntry b) {
                long ta = Math.max(a.updatedTs, a.lastWatchTs);
                long tb = Math.max(b.updatedTs, b.lastWatchTs);
                return Long.compare(tb, ta);
            }
        });
        return out;
    }

    public static synchronized List<Models.LibraryEntry> libraryByStatus(String status) {
        if (StoreFacade.active(prefs)) return StoreFacade.libraryByStatus(prefs, status);
        List<Models.LibraryEntry> out = new ArrayList<Models.LibraryEntry>();
        for (Models.LibraryEntry e : library()) {
            if (status == null || status.isEmpty()) {
                if (e.watchStatus == null || e.watchStatus.isEmpty()) out.add(e);
            } else if (status.equals(e.watchStatus)) {
                out.add(e);
            }
        }
        return out;
    }

    public static synchronized List<Models.LibraryEntry> continueWatching(int limit) {
        if (StoreFacade.active(prefs)) return StoreFacade.continueWatching(prefs, limit);
        List<Models.LibraryEntry> out = new ArrayList<Models.LibraryEntry>();
        for (Models.LibraryEntry e : library()) {
            if (e.lastWatchTs <= 0) continue;
            if (Models.WatchStatus.COMPLETED.equals(e.watchStatus)) continue;
            // "Запланировано"/"Брошено" без реального прогресса не показываем в "Продолжить".
            if (Models.WatchStatus.PLANNED.equals(e.watchStatus) && e.lastPosMs <= 0 && e.watchedCount <= 0) continue;
            if (Models.WatchStatus.DROPPED.equals(e.watchStatus) && e.lastPosMs <= 0 && e.watchedCount <= 0) continue;
            out.add(e);
            if (out.size() >= limit) break;
        }
        return out;
    }

    public static synchronized Models.LibraryEntry getLibraryEntry(String url) {
        if (StoreFacade.active(prefs)) return StoreFacade.getLibraryEntry(prefs, url);
        if (url == null) return null;
        for (Models.LibraryEntry e : libraryInternal()) if (url.equals(e.url)) return e;
        return null;
    }

    public static synchronized void setWatchStatus(Models.Anime a, String status) {
        if (StoreFacade.active(prefs)) { StoreFacade.setWatchStatus(prefs, a, status); return; }
        if (a == null || a.url == null || a.url.isEmpty()) return;
        List<Models.LibraryEntry> lib = libraryInternal();
        Models.LibraryEntry e = findLib(lib, a.url);
        if (e == null) { e = entryFromAnime(a); lib.add(0, e); }
        applyAnimeMeta(e, a);
        e.watchStatus = status == null ? Models.WatchStatus.NONE : status;
        e.updatedTs = System.currentTimeMillis();
        if (e.addedTs == 0) e.addedTs = e.updatedTs;
        saveLibrary(lib);
    }

    public static synchronized String getWatchStatus(String url) {
        if (StoreFacade.active(prefs)) return StoreFacade.getWatchStatus(prefs, url);
        Models.LibraryEntry e = getLibraryEntry(url);
        return e == null ? Models.WatchStatus.NONE : (e.watchStatus == null ? Models.WatchStatus.NONE : e.watchStatus);
    }

    public static synchronized void setRating(Models.Anime a, int rating) {
        if (StoreFacade.active(prefs)) { StoreFacade.setRating(prefs, a, rating); return; }
        if (a == null || a.url == null || a.url.isEmpty()) return;
        List<Models.LibraryEntry> lib = libraryInternal();
        Models.LibraryEntry e = findLib(lib, a.url);
        if (e == null) { e = entryFromAnime(a); lib.add(0, e); }
        applyAnimeMeta(e, a);
        e.rating = Math.max(0, Math.min(10, rating));
        e.updatedTs = System.currentTimeMillis();
        if (e.addedTs == 0) e.addedTs = e.updatedTs;
        saveLibrary(lib);
    }

    public static synchronized void markEpisodeWatched(Models.Anime a, String sid, int idx, boolean watched) {
        if (StoreFacade.active(prefs)) { StoreFacade.markEpisodeWatched(prefs, a, sid, idx, watched); return; }
        if (a == null || a.url == null || a.url.isEmpty()) return;
        List<Models.LibraryEntry> lib = libraryInternal();
        Models.LibraryEntry e = findLib(lib, a.url);
        if (e == null) { e = entryFromAnime(a); lib.add(0, e); }
        applyAnimeMeta(e, a);
        e.markWatched(sid, idx, watched);
        e.updatedTs = System.currentTimeMillis();
        if (e.addedTs == 0) e.addedTs = e.updatedTs;
        saveLibrary(lib);
    }

    /** Batch: mark all episodes of a title as watched/unwatched with a single library save. */
    public static synchronized void markAllEpisodesWatched(Models.TitleInfo a, boolean watched) {
        if (a == null || a.episodeList == null) return;
        markEpisodesWatched(a, 0, a.episodeList.size() - 1, watched);
    }

    /** Mark an inclusive episode range with one storage read and one write. */
    public static synchronized void markEpisodesWatched(Models.TitleInfo a, int fromIndex, int toIndex, boolean watched) {
        if (a == null || a.url == null || a.url.isEmpty() || a.episodeList == null) return;
        int from = Math.max(0, fromIndex);
        int to = Math.min(toIndex, a.episodeList.size() - 1);
        if (from > to) return;
        if (StoreFacade.active(prefs)) {
            StoreFacade.markEpisodesWatched(prefs, a, from, to, watched);
            return;
        }
        List<Models.LibraryEntry> lib = libraryInternal();
        Models.LibraryEntry e = findLib(lib, a.url);
        if (e == null) { e = entryFromAnime(a); lib.add(0, e); }
        applyAnimeMeta(e, a);
        java.util.Set<String> sids = new java.util.HashSet<String>(e.watchedSids);
        java.util.Set<Integer> indexes = new java.util.HashSet<Integer>(e.watchedIdx);
        java.util.Set<String> removedSids = new java.util.HashSet<String>();
        java.util.Set<Integer> removedIndexes = new java.util.HashSet<Integer>();
        for (int i = from; i <= to; i++) {
            Models.Episode ep = a.episodeList.get(i);
            if (ep == null) continue;
            String sid = ep.sid == null ? "" : ep.sid;
            if (watched) {
                if (!sid.isEmpty() && sids.add(sid)) e.watchedSids.add(sid);
                if (indexes.add(i)) e.watchedIdx.add(i);
            } else {
                if (!sid.isEmpty() && sids.remove(sid)) removedSids.add(sid);
                if (indexes.remove(i)) removedIndexes.add(i);
            }
        }
        if (!removedSids.isEmpty()) e.watchedSids.removeAll(removedSids);
        if (!removedIndexes.isEmpty()) e.watchedIdx.removeAll(removedIndexes);
        e.watchedCount = Math.max(e.watchedSids.size(), e.watchedIdx.size());
        e.updatedTs = System.currentTimeMillis();
        if (e.addedTs == 0) e.addedTs = e.updatedTs;
        saveLibrary(lib);
    }

    public static synchronized void setTotalEpisodesKnown(String url, int total) {
        if (StoreFacade.active(prefs)) { StoreFacade.setTotalEpisodesKnown(prefs, url, total); return; }
        if (url == null || total <= 0) return;
        List<Models.LibraryEntry> lib = libraryInternal();
        Models.LibraryEntry e = findLib(lib, url);
        if (e == null) return;
        if (e.totalEpisodesKnown != total) {
            e.totalEpisodesKnown = total;
            saveLibrary(lib);
        }
    }

    public static synchronized void removeFromLibrary(String url) {
        LibraryRemovalSnapshot snapshot = new LibraryRemovalSnapshot(prefs);
        try {
            if (StoreFacade.active(prefs)) {
                StoreFacade.removeFromLibrary(prefs, url);
            } else {
                List<Models.LibraryEntry> lib = libraryInternal();
                Models.LibraryEntry entry = findLib(lib, url);
                if (entry != null) { lib.remove(entry); saveLibrarySync(lib); }
            }
            removeFromCollections(url);
        } catch (RuntimeException e) {
            try {
                snapshot.restore(prefs);
            } catch (RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            throw e;
        }
    }

    private static final class LibraryRemovalSnapshot {
        private final Set<String> keys = new HashSet<String>(Arrays.asList(
                K_LIB, StorageManager.KEY_TITLES, StorageManager.KEY_PROGRESS,
                StorageManager.KEY_LEGACY_MAP, StorageManager.KEY_MIGRATION_STATE,
                CollectionStore.STORAGE_KEY));
        private final Map<String, String> values = new HashMap<String, String>();

        LibraryRemovalSnapshot(SharedPreferences prefs) {
            Map<String, ?> all = prefs.getAll();
            for (String key : keys) {
                Object value = all.get(key);
                if (value != null) values.put(key, String.valueOf(value));
            }
        }

        void restore(SharedPreferences prefs) {
            SharedPreferences.Editor editor = prefs.edit();
            for (String key : keys) {
                String value = values.get(key);
                if (value == null) editor.remove(key);
                else editor.putString(key, value);
            }
            if (!editor.commit()) throw new IllegalStateException("Could not rollback library removal");
        }
    }

    private static void removeFromCollections(String url) {
        try {
            CollectionIntegrator integrator = new CollectionIntegrator(
                    new SharedPreferencesPrefStore(p()));
            integrator.removeLibraryTitleByUrl(url);
        } catch (Exception e) {
            throw new IllegalStateException("Could not remove title from collections", e);
        }
    }

    /** Sort mode chosen for library lists (updated, title, rating, progress, added). */
    public static String librarySort() {
        String s = p().getString(K_LIB_SORT, "updated");
        return s == null || s.isEmpty() ? "updated" : s;
    }
    public static void setLibrarySort(String s) {
        p().edit().putString(K_LIB_SORT, s == null || s.isEmpty() ? "updated" : s).apply();
    }

    public static CatalogFilters catalogFilters() {
        return CatalogFilters.fromJson(p().getString(K_CATALOG_FILTERS, ""));
    }
    public static void saveCatalogFilters(CatalogFilters f) {
        if (f == null) { p().edit().remove(K_CATALOG_FILTERS).apply(); return; }
        p().edit().putString(K_CATALOG_FILTERS, f.serialize()).apply();
    }
    public static CatalogFilters searchFilters() {
        return CatalogFilters.fromJson(p().getString(K_SEARCH_FILTERS, ""));
    }
    public static void saveSearchFilters(CatalogFilters f) {
        if (f == null) { p().edit().remove(K_SEARCH_FILTERS).apply(); return; }
        p().edit().putString(K_SEARCH_FILTERS, f.serialize()).apply();
    }

    public static String searchSource() {
        String v = p().getString(K_SEARCH_SOURCE, Source.ANIMAKIMA);
        if (Source.ANIMEGO.equals(v) || Source.ANIMEFOX.equals(v) || Source.ANIMAKIMA.equals(v) || Source.ALL.equals(v)) return v;
        return Source.ANIMAKIMA;
    }
    public static void setSearchSource(String src) {
        String v = src == null ? Source.ANIMAKIMA : src;
        if (!Source.ANIMAKIMA.equals(v) && !Source.ANIMEGO.equals(v) && !Source.ANIMEFOX.equals(v) && !Source.ALL.equals(v)) v = Source.ANIMAKIMA;
        p().edit().putString(K_SEARCH_SOURCE, v).apply();
    }

    // ---------------------------------------------------------- notifications
    public static boolean newEpisodeNotifications() { return p().getBoolean(K_NOTIFY_NEW, true); }
    public static void setNewEpisodeNotifications(boolean v) { p().edit().putBoolean(K_NOTIFY_NEW, v).apply(); }

    static List<String> stringList(String key) {
        List<String> out = new ArrayList<String>();
        try {
            JSONArray a = new JSONArray(p().getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) {
                String s = a.optString(i, "");
                if (s != null && !s.isEmpty()) out.add(s);
            }
        } catch (Exception ignored) {}
        return out;
    }
    private static void saveStringList(String key, List<String> list) {
        JSONArray a = new JSONArray();
        if (list != null) for (String s : list) if (s != null && !s.isEmpty()) a.put(s);
        p().edit().putString(key, a.toString()).apply();
    }

    public static synchronized boolean isNotifyMuted(String url) {
        return url != null && stringList(K_NOTIFY_MUTED).contains(url);
    }
    public static synchronized void setNotifyMuted(String url, boolean muted) {
        if (url == null || url.isEmpty()) return;
        List<String> cur = stringList(K_NOTIFY_MUTED);
        cur.remove(url);
        if (muted) cur.add(url);
        saveStringList(K_NOTIFY_MUTED, cur);
    }

    public static synchronized List<String> seenReleaseEvents() { return stringList(K_SEEN_RELEASES); }
    public static synchronized void saveSeenReleaseEvents(List<String> list) {
        saveStringList(K_SEEN_RELEASES, list);
    }
    public static long releaseCheckTs() { return p().getLong(K_RELEASE_CHECK_TS, 0); }
    public static void setReleaseCheckTs(long ts) { p().edit().putLong(K_RELEASE_CHECK_TS, ts).apply(); }

    // ---------------------------------------------------------- app self-update

    public static long appUpdateCheckTs() { return p().getLong(K_APP_UPDATE_TS, 0L); }
    public static void setAppUpdateCheckTs(long ts) { p().edit().putLong(K_APP_UPDATE_TS, ts).apply(); }

    public static String appUpdateEtag() {
        String v = p().getString(K_APP_UPDATE_ETAG, "");
        return v == null ? "" : v;
    }
    public static void setAppUpdateEtag(String etag) {
        p().edit().putString(K_APP_UPDATE_ETAG, etag == null ? "" : etag).apply();
    }

    public static String appUpdateCachedJson() {
        String v = p().getString(K_APP_UPDATE_JSON, "");
        return v == null ? "" : v;
    }
    public static void setAppUpdateCachedJson(String json) {
        p().edit().putString(K_APP_UPDATE_JSON, json == null ? "" : json).apply();
    }

    public static void clearAppUpdateCache() {
        p().edit().remove(K_APP_UPDATE_ETAG).remove(K_APP_UPDATE_TS).remove(K_APP_UPDATE_JSON).apply();
    }

    /** Baselines of episode lists per title URL (JSON object {url: {avail, latestSid, latestLabel, ts}}). */
    public static synchronized JSONObject releaseState() {
        try {
            String raw = p().getString(K_RELEASE_STATE, "");
            if (raw != null && !raw.isEmpty()) return new JSONObject(raw);
        } catch (Exception ignored) {}
        return new JSONObject();
    }
    public static synchronized void saveReleaseState(JSONObject state) {
        p().edit().putString(K_RELEASE_STATE, state == null ? "{}" : state.toString()).apply();
    }

    // ------------------------------------------------------------- settings

    public static boolean adblockEnabled() { return p().getBoolean(K_ADBLOCK, true); }
    public static void setAdblockEnabled(boolean v) { p().edit().putBoolean(K_ADBLOCK, v).apply(); }
    public static String quality() { return p().getString(K_QUALITY, "auto"); }
    public static void setQuality(String q) { p().edit().putString(K_QUALITY, q).apply(); }
    public static boolean autoplayNext() { return p().getBoolean(K_AUTONEXT, true); }
    public static void setAutoplayNext(boolean v) { p().edit().putBoolean(K_AUTONEXT, v).apply(); }
    public static String playerPref() { return p().getString(K_PLAYER, "auto"); }
    public static void setPlayerPref(String key) { p().edit().putString(K_PLAYER, key == null || key.isEmpty() ? "auto" : key).apply(); }
    public static int autoMarkPercent() { return Math.max(50, Math.min(100, p().getInt(K_AUTO_MARK, 90))); }
    public static void setAutoMarkPercent(int v) { p().edit().putInt(K_AUTO_MARK, Math.max(50, Math.min(100, v))).apply(); }
    public static float playbackSpeed() {
        try { return Float.parseFloat(p().getString(K_SPEED, "1.0")); } catch (Exception e) { return 1.0f; }
    }
    public static void setPlaybackSpeed(float v) {
        if (v < 0.5f) v = 0.5f; if (v > 2f) v = 2f;
        p().edit().putString(K_SPEED, String.valueOf(v)).apply();
    }

    public static void resetSettings() {
        p().edit().remove(K_ADBLOCK).remove(K_QUALITY).remove(K_AUTONEXT).remove(K_PLAYER).remove(K_AUTO_MARK).remove(K_SPEED).apply();
    }

    // ---------------------------------------------------------------- stats

    public static synchronized long blockedCount() { return p().getLong(K_BLOCKED, 0); }
    public static synchronized void addBlocked(long n) { if (n <= 0) return; p().edit().putLong(K_BLOCKED, blockedCount() + n).apply(); }
    public static synchronized void resetBlocked() { p().edit().remove(K_BLOCKED).apply(); }

    // ---------------------------------------------------------------- downloads

    public static synchronized List<DownloadItem> downloads() {
        return DownloadItem.fromJsonArray(parseJsonArray(p().getString(K_DOWNLOADS, "[]")));
    }

    public static synchronized void saveDownloads(List<DownloadItem> list) {
        JSONArray arr = new JSONArray();
        if (list != null) {
            for (DownloadItem it : list) {
                if (it != null) arr.put(it.toJson());
            }
        }
        // Download state is critical for crash/process-death recovery: write it synchronously
        // instead of apply() so a transition reported to the host cannot be lost on immediate kill.
        p().edit().putString(K_DOWNLOADS, arr.toString()).commit();
    }

    private static org.json.JSONArray parseJsonArray(String s) {
        try { return new org.json.JSONArray(s); } catch (Exception e) { return new org.json.JSONArray(); }
    }

    // ------------------------------------------------------------ migration / backup

    private static void migrateIfNeeded() {
        if (p().getBoolean(K_MIGRATED, false)) return;
        try {
            List<Models.LibraryEntry> lib = libraryInternal();
            // import history
            List<Models.HistoryEntry> hist = history();
            for (Models.HistoryEntry h : hist) {
                if (h == null || h.url == null || h.url.isEmpty()) continue;
                Models.LibraryEntry e = findLib(lib, h.url);
                if (e == null) { e = entryFromAnime(h); lib.add(e); }
                applyAnimeMeta(e, h);
                if (e.lastWatchTs == 0) e.lastWatchTs = h.ts;
                if ((e.lastSid == null || e.lastSid.isEmpty()) && h.sid != null && !h.sid.isEmpty()) {
                    e.lastSid = h.sid; e.lastEpLabel = h.epLabel; e.lastEpIndex = h.epIndex;
                }
                if (e.lastPosMs == 0) e.lastPosMs = h.posMs;
                if (e.lastDurMs == 0) e.lastDurMs = h.durMs;
                if (e.watchStatus == null || e.watchStatus.isEmpty()) e.watchStatus = Models.WatchStatus.WATCHING;
                if (e.addedTs == 0) e.addedTs = h.ts > 0 ? h.ts : System.currentTimeMillis();
                e.updatedTs = Math.max(e.updatedTs, h.ts);
            }
            // ensure favorites exist as entries (no status forced)
            for (Models.Anime f : favorites()) {
                if (f == null || f.url == null || f.url.isEmpty()) continue;
                Models.LibraryEntry e = findLib(lib, f.url);
                if (e == null) { e = entryFromAnime(f); lib.add(e); }
                applyAnimeMeta(e, f);
            }
            saveLibrary(lib);
        } catch (Exception ignored) {}
        p().edit().putBoolean(K_MIGRATED, true).apply();
    }


    // ------------------------------------------------------------- search history

    private static final String K_SEARCH = "search_history_v1";

    public static synchronized List<String> searchHistory() {
        List<String> out = new ArrayList<String>();
        try {
            JSONArray a = new JSONArray(p().getString(K_SEARCH, "[]"));
            for (int i = 0; i < a.length(); i++) {
                String s = a.optString(i, "").trim();
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static synchronized void addSearchHistory(String q) {
        if (q == null) return;
        String s = q.trim();
        if (s.isEmpty()) return;
        List<String> cur = searchHistory();
        List<String> next = new ArrayList<String>();
        next.add(s);
        for (String x : cur) {
            if (x == null) continue;
            if (x.equalsIgnoreCase(s)) continue;
            next.add(x);
            if (next.size() >= 20) break;
        }
        saveSearchHistory(next);
    }

    /** Atomically replaces search history in newest-first order. */
    public static synchronized void saveSearchHistory(List<String> values) {
        JSONArray a = new JSONArray();
        if (values != null) {
            Set<String> seen = new HashSet<String>();
            for (String value : values) {
                if (value == null) continue;
                String query = value.trim();
                if (query.isEmpty() || !seen.add(query.toLowerCase(Locale.ROOT))) continue;
                a.put(query);
                if (a.length() >= 20) break;
            }
        }
        p().edit().putString(K_SEARCH, a.toString()).apply();
    }

    public static synchronized void clearSearchHistory() {
        p().edit().remove(K_SEARCH).apply();
    }

    public static synchronized JSONObject exportBackup() throws Exception {
        if (StoreFacade.active(prefs)) return StoreFacade.exportBackup(prefs);
        try {
            JSONObject root = new JSONObject();
            root.put("format", "myanimeworld.backup");
            root.put("version", 1);
            root.put("exportedAt", System.currentTimeMillis());
            root.put("favorites", backupArrayFromPrefs(K_FAVS));
            root.put("history", backupArrayFromPrefs(K_HISTORY));
            root.put("library", backupArrayFromPrefs(K_LIB));

            JSONObject settings = new JSONObject();
            settings.put("adblock", exportBooleanSetting(K_ADBLOCK, true, "adblock"));
            settings.put("quality", exportEnumStringSetting(K_QUALITY, "auto", BACKUP_QUALITY, "quality"));
            settings.put("autoplay_next", exportBooleanSetting(K_AUTONEXT, true, "autoplay_next"));
            settings.put("player", exportEnumStringSetting(K_PLAYER, "auto", BACKUP_PLAYER, "player"));
            settings.put("auto_mark_percent", exportIntSetting(K_AUTO_MARK, 90, 50, 100, "auto_mark_percent"));
            settings.put("playback_speed", exportPlaybackSpeedSetting());
            settings.put("library_sort", exportEnumStringSetting(K_LIB_SORT, "updated", BACKUP_LIBRARY_SORT, "library_sort"));
            settings.put("notify_new_episodes", exportBooleanSetting(K_NOTIFY_NEW, true, "notify_new_episodes"));
            root.put("settings", settings);

            root.put("catalog_filters", backupObjectFromPrefs(K_CATALOG_FILTERS, new CatalogFilters().toJson()));
            root.put("search_filters", backupObjectFromPrefs(K_SEARCH_FILTERS, new CatalogFilters().toJson()));
            root.put("notify_muted", backupStringArray(K_NOTIFY_MUTED, BACKUP_MAX_NOTIFY_MUTED));
            root.put("release_state", backupObjectFromPrefs(K_RELEASE_STATE, new JSONObject()));

            // Ensure the exported backup passes the same validation/limits as import.
            validateBackupRootForImport(new JSONObject(root.toString()), false);

            String checksum = sha256Hex(canonicalJson(root));
            root.put("checksum", checksum);

            // Final exported file must be within import size limit.
            byte[] bytes = root.toString(2).getBytes("UTF-8");
            if (bytes.length > BACKUP_MAX_BYTES) {
                throw new Exception("Резервная копия превышает допустимый размер (макс. 2 МБ)");
            }
            return withCollections(root);
        } catch (Exception e) {
            String msg = e.getMessage();
            if (msg == null || msg.trim().isEmpty()) msg = "Не удалось создать резервную копию";
            throw new Exception(msg);
        }
    }

    private static JSONObject withCollections(JSONObject root) throws Exception {
        return new CollectionIntegrator(new SharedPreferencesPrefStore(p())).exportBackup(root);
    }

    /** Explicit v1-compatible export, including when the new structure is active. */
    public static synchronized JSONObject exportBackupV1() throws Exception {
        if (StoreFacade.active(prefs)) return StoreFacade.exportBackupV1(prefs);
        return exportBackup();
    }

    public static synchronized String importBackup(String json) throws Exception {
        if (StoreFacade.isV2Backup(json) || StoreFacade.active(prefs)) {
            return StoreFacade.importBackup(prefs, json);
        }
        return importBackupIntoOldKeys(json);
    }

    /** Оригинальная логика импорта в старые ключи (вызывается фасадом при COMMITTED). */
    static synchronized String importBackupIntoOldKeys(String json) throws Exception {
        if (json == null || json.trim().isEmpty()) throw new Exception("Пустой файл резервной копии");
        // Preliminary structural scan before JSON parsing / checksum copy / prefs changes.
        preScanJsonStructure(json);
        final JSONObject root;
        try {
            root = new JSONObject(json);
        } catch (Exception e) {
            throw new Exception("Повреждённый JSON резервной копии");
        }
        // ---- phase A: validate everything in memory, no prefs writes ----
        ValidatedBackup vb = validateBackupRootForImport(root, true);

        // ---- phase B: apply atomically after successful validation ----
        SharedPreferences.Editor ed = p().edit();
        ed.putString(K_FAVS, vb.favs.toString());
        ed.putString(K_HISTORY, vb.hist.toString());
        ed.putString(K_LIB, vb.lib.toString());
        // full restore of managed settings keys (missing => defaults)
        ed.putBoolean(K_ADBLOCK, vb.settings.optBoolean("adblock", true));
        ed.putString(K_QUALITY, vb.settings.optString("quality", "auto"));
        ed.putBoolean(K_AUTONEXT, vb.settings.optBoolean("autoplay_next", true));
        ed.putString(K_PLAYER, vb.settings.optString("player", "auto"));
        ed.putInt(K_AUTO_MARK, vb.settings.optInt("auto_mark_percent", 90));
        ed.putString(K_SPEED, vb.settings.optString("playback_speed", "1.0"));
        ed.putString(K_LIB_SORT, vb.settings.optString("library_sort", "updated"));
        ed.putBoolean(K_NOTIFY_NEW, vb.settings.optBoolean("notify_new_episodes", true));
        ed.putString(K_CATALOG_FILTERS, vb.catalogFilters.toString());
        ed.putString(K_SEARCH_FILTERS, vb.searchFilters.toString());
        ed.putString(K_NOTIFY_MUTED, vb.muted.toString());
        ed.putString(K_RELEASE_STATE, vb.releaseState.toString());
        ed.putBoolean(K_MIGRATED, true);
        ed.apply();
        return "Импортировано: библиотека " + vb.lib.length() + ", история " + vb.hist.length() + ", избранное " + vb.favs.length();
    }

    private static final class ValidatedBackup {
        final JSONArray favs;
        final JSONArray hist;
        final JSONArray lib;
        final JSONObject settings;
        final JSONObject catalogFilters;
        final JSONObject searchFilters;
        final JSONArray muted;
        final JSONObject releaseState;
        ValidatedBackup(JSONArray favs, JSONArray hist, JSONArray lib, JSONObject settings,
                        JSONObject catalogFilters, JSONObject searchFilters, JSONArray muted, JSONObject releaseState) {
            this.favs = favs;
            this.hist = hist;
            this.lib = lib;
            this.settings = settings;
            this.catalogFilters = catalogFilters;
            this.searchFilters = searchFilters;
            this.muted = muted;
            this.releaseState = releaseState;
        }
    }

    private static ValidatedBackup validateBackupRootForImport(JSONObject root, boolean verifyChecksum) throws Exception {
        String fmt = optStringStrict(root, "format", "");
        if (!"myanimeworld.backup".equals(fmt)) throw new Exception("Неизвестный формат резервной копии");
        int ver = optIntStrict(root, "version", 0);
        if (ver != 1) throw new Exception("Неподдерживаемая версия резервной копии: " + ver);

        // unknown root keys are ignored for forward compatibility; known keys validated strictly
        Set<String> allowedRoot = new HashSet<String>(Arrays.asList(
                "format", "version", "exportedAt", "favorites", "history", "library",
                "settings", "catalog_filters", "search_filters", "notify_muted", "release_state", "checksum"));

        // depth/size safety before recursive canonicalization
        JSONObject copyForChecksum = new JSONObject(root.toString());
        copyForChecksum.remove("checksum");
        validateJsonDepth(copyForChecksum, 0);

        // checksum (optional for old backups)
        if (verifyChecksum && root.has("checksum")) {
            String expected = optStringStrict(root, "checksum", "").trim().toLowerCase(Locale.US);
            if (!expected.matches("[0-9a-f]{64}")) throw new Exception("Некорректный checksum резервной копии");
            String actual = sha256Hex(canonicalJson(copyForChecksum));
            if (!expected.equals(actual)) throw new Exception("Неверный checksum резервной копии");
        }

        JSONArray favs = validateFavorites(root.opt("favorites"), true);
        JSONArray hist = validateHistory(root.opt("history"), true);
        JSONArray lib = validateLibrary(root.opt("library"), true);
        JSONObject settings = validateSettings(root.opt("settings"), true);
        JSONObject catalogFilters = validateCatalogFilters(root.opt("catalog_filters"), true);
        JSONObject searchFilters = validateCatalogFilters(root.opt("search_filters"), true);
        JSONArray muted = validateMuted(root.opt("notify_muted"), true);
        JSONObject releaseState = validateReleaseState(root.opt("release_state"), true);
        return new ValidatedBackup(favs, hist, lib, settings, catalogFilters, searchFilters, muted, releaseState);
    }

    // ------------------------------------------------------------ backup validation

    private static JSONArray backupArrayFromPrefs(String key) throws Exception {
        String raw = p().getString(key, "[]");
        if (raw == null || raw.trim().isEmpty()) return new JSONArray();
        try {
            return new JSONArray(raw);
        } catch (Exception e) {
            throw new Exception("Повреждены локальные данные (" + key + ") — экспорт невозможен");
        }
    }
    private static JSONObject backupObjectFromPrefs(String key, JSONObject def) throws Exception {
        String raw = p().getString(key, "");
        if (raw == null || raw.trim().isEmpty()) {
            return def == null ? new JSONObject() : def;
        }
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            throw new Exception("Повреждены локальные данные (" + key + ") — экспорт невозможен");
        }
    }
    private static JSONArray backupStringArray(String key, int max) throws Exception {
        String raw = p().getString(key, "[]");
        if (raw == null || raw.trim().isEmpty()) return new JSONArray();
        final JSONArray a;
        try {
            a = new JSONArray(raw);
        } catch (Exception e) {
            throw new Exception("Повреждены локальные данные (" + key + ") — экспорт невозможен");
        }
        if (a.length() > max) {
            throw new Exception("Слишком много элементов в " + key + " (макс. " + max + ") — экспорт невозможен");
        }
        JSONArray out = new JSONArray();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        for (int i = 0; i < a.length(); i++) {
            Object it = a.opt(i);
            if (!(it instanceof String)) {
                throw new Exception("Некорректные данные в " + key + " — экспорт невозможен");
            }
            String s = (String) it;
            if (s.trim().isEmpty() || s.length() > BACKUP_MAX_URL) {
                throw new Exception("Некорректные данные в " + key + " — экспорт невозможен");
            }
            if (!seen.add(s)) {
                throw new Exception("Некорректные данные в " + key + " (дубликат) — экспорт невозможен");
            }
            out.put(s);
        }
        return out;
    }

    private static boolean exportBooleanSetting(String key, boolean def, String name) throws Exception {
        if (!p().contains(key)) return def;
        Object raw = p().getAll().get(key);
        if (!(raw instanceof Boolean)) throw new Exception("Некорректное значение настройки " + name + " — экспорт невозможен");
        return ((Boolean) raw).booleanValue();
    }

    private static String exportEnumStringSetting(String key, String def, Set<String> allowed, String name) throws Exception {
        if (!p().contains(key)) return def;
        Object raw = p().getAll().get(key);
        if (!(raw instanceof String)) throw new Exception("Некорректное значение настройки " + name + " — экспорт невозможен");
        String v = (String) raw;
        if (!allowed.contains(v)) throw new Exception("Некорректное значение настройки " + name + " — экспорт невозможен");
        return v;
    }

    private static int exportIntSetting(String key, int def, int min, int max, String name) throws Exception {
        if (!p().contains(key)) return def;
        Object raw = p().getAll().get(key);
        if (!(raw instanceof Integer) && !(raw instanceof Long)) {
            throw new Exception("Некорректное значение настройки " + name + " — экспорт невозможен");
        }
        long v = ((Number) raw).longValue();
        if (v < min || v > max) throw new Exception("Некорректное значение настройки " + name + " — экспорт невозможен");
        return (int) v;
    }

    private static String exportPlaybackSpeedSetting() throws Exception {
        if (!p().contains(K_SPEED)) return "1.0";
        Object raw = p().getAll().get(K_SPEED);
        if (!(raw instanceof String)) throw new Exception("Некорректное значение настройки playback_speed — экспорт невозможен");
        return canonicalPlaybackSpeed((String) raw);
    }

    private static String normalizeQuality(String v) { return BACKUP_QUALITY.contains(v) ? v : "auto"; }
    private static String normalizePlayer(String v) { return BACKUP_PLAYER.contains(v) ? v : "auto"; }
    private static String normalizeLibrarySort(String v) { return BACKUP_LIBRARY_SORT.contains(v) ? v : "updated"; }

    private static final float[] BACKUP_SPEED_VALUES = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f};
    private static final String[] BACKUP_SPEED_CANON = {"0.5", "0.75", "1.0", "1.25", "1.5", "1.75", "2.0"};

    /** Canonicalizes a playback speed to a supported preset string; rejects unsupported/invalid values. */
    private static String canonicalPlaybackSpeed(String raw) throws Exception {
        if (raw == null) throw new Exception("Недопустимое значение настройки playback_speed");
        String s = raw.trim();
        if (s.isEmpty() || s.length() > BACKUP_MAX_SMALL) throw new Exception("Недопустимое значение настройки playback_speed");
        final float v;
        try { v = Float.parseFloat(s); } catch (Exception e) { throw new Exception("Недопустимое значение настройки playback_speed"); }
        if (Float.isNaN(v) || Float.isInfinite(v)) throw new Exception("Недопустимое значение настройки playback_speed");
        for (int i = 0; i < BACKUP_SPEED_VALUES.length; i++) {
            if (Math.abs(v - BACKUP_SPEED_VALUES[i]) < 0.001f) return BACKUP_SPEED_CANON[i];
        }
        throw new Exception("Недопустимое значение настройки playback_speed");
    }

    private static String canonicalPlaybackSpeed(float v) throws Exception {
        if (Float.isNaN(v) || Float.isInfinite(v)) throw new Exception("Недопустимое значение настройки playback_speed");
        for (int i = 0; i < BACKUP_SPEED_VALUES.length; i++) {
            if (Math.abs(v - BACKUP_SPEED_VALUES[i]) < 0.001f) return BACKUP_SPEED_CANON[i];
        }
        throw new Exception("Недопустимое значение настройки playback_speed");
    }

    private static void requireString(JSONObject o, String key, int max, boolean required) throws Exception {
        if (!o.has(key)) { if (required) throw new Exception("Некорректная структура: отсутствует поле " + key); return; }
        Object v = o.opt(key);
        if (!(v instanceof String)) throw new Exception("Некорректная структура: поле " + key + " должно быть строкой");
        if (((String) v).length() > max) throw new Exception("Некорректная структура: поле " + key + " слишком длинное");
    }
    private static void requireOptString(JSONObject o, String key, int max) throws Exception {
        if (!o.has(key) || o.isNull(key)) return;
        Object v = o.opt(key);
        if (!(v instanceof String)) throw new Exception("Некорректная структура: поле " + key + " должно быть строкой");
        if (((String) v).length() > max) throw new Exception("Некорректная структура: поле " + key + " слишком длинное");
    }
    private static void requireOptInt(JSONObject o, String key, int min, int max) throws Exception {
        if (!o.has(key) || o.isNull(key)) return;
        Object v = o.opt(key);
        if (!(v instanceof Integer) && !(v instanceof Long)) throw new Exception("Некорректная структура: поле " + key + " должно быть числом");
        long n = ((Number) v).longValue();
        if (n < min || n > max) throw new Exception("Некорректная структура: поле " + key + " вне допустимого диапазона");
    }
    private static void requireOptLong(JSONObject o, String key, long min, long max) throws Exception {
        if (!o.has(key) || o.isNull(key)) return;
        Object v = o.opt(key);
        if (!(v instanceof Integer) && !(v instanceof Long)) throw new Exception("Некорректная структура: поле " + key + " должно быть числом");
        long n = ((Number) v).longValue();
        if (n < min || n > max) throw new Exception("Некорректная структура: поле " + key + " вне допустимого диапазона");
    }
    private static void requireOptBool(JSONObject o, String key) throws Exception {
        if (!o.has(key) || o.isNull(key)) return;
        Object v = o.opt(key);
        if (!(v instanceof Boolean)) throw new Exception("Некорректная структура: поле " + key + " должно быть boolean");
    }

    private static String optStringStrict(JSONObject o, String key, String def) throws Exception {
        if (!o.has(key) || o.isNull(key)) return def;
        Object v = o.opt(key);
        if (!(v instanceof String)) throw new Exception("Некорректная структура: поле " + key + " должно быть строкой");
        return (String) v;
    }
    private static int optIntStrict(JSONObject o, String key, int def) throws Exception {
        if (!o.has(key) || o.isNull(key)) return def;
        Object v = o.opt(key);
        if (!(v instanceof Integer) && !(v instanceof Long)) throw new Exception("Некорректная структура: поле " + key + " должно быть числом");
        long n = ((Number) v).longValue();
        if (n < Integer.MIN_VALUE || n > Integer.MAX_VALUE) throw new Exception("Некорректная структура: поле " + key + " вне диапазона");
        return (int) n;
    }

    private static JSONArray validateAnimeArray(Object v, int limit, String name, boolean allowMissing) throws Exception {
        if (v == null || v == JSONObject.NULL) {
            if (allowMissing) return new JSONArray();
            throw new Exception("Некорректная структура: отсутствует " + name);
        }
        if (!(v instanceof JSONArray)) throw new Exception("Некорректная структура: " + name + " должен быть массивом");
        JSONArray a = (JSONArray) v;
        if (a.length() > limit) throw new Exception("Превышен лимит: " + name + " (макс. " + limit + ")");
        JSONArray out = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            Object it = a.opt(i);
            if (!(it instanceof JSONObject)) throw new Exception("Некорректная структура: элемент " + name + " должен быть объектом");
            JSONObject o = (JSONObject) it;
            validateAnimeObject(o, name);
            out.put(normalizeAnimeObject(o, false));
        }
        return out;
    }

    private static void validateAnimeObject(JSONObject o, String name) throws Exception {
        requireString(o, "url", BACKUP_MAX_URL, false);
        requireOptString(o, "title", BACKUP_MAX_TITLE);
        requireOptString(o, "poster", BACKUP_MAX_POSTER);
        requireOptString(o, "status", BACKUP_MAX_SMALL);
        requireOptString(o, "season", BACKUP_MAX_SMALL);
        requireOptString(o, "episodes", BACKUP_MAX_SMALL);
        requireOptString(o, "country", BACKUP_MAX_SMALL);
        requireOptString(o, "added", BACKUP_MAX_SMALL);
        requireOptString(o, "source", BACKUP_MAX_SMALL);
        requireOptInt(o, "aid", 0, Integer.MAX_VALUE);
        requireOptInt(o, "year", 0, 3000);
        requireOptInt(o, "siteRating", 0, 10);
        String url = o.optString("url", "");
        if (url.trim().isEmpty()) throw new Exception("Некорректная структура: пустой url в " + name);
        requireHttpUrl(url, "url");
        String poster = o.optString("poster", "");
        if (poster != null && !poster.trim().isEmpty()) requireHttpUrl(poster, "poster");
    }

    private static JSONObject normalizeAnimeObject(JSONObject o, boolean includeBaseOnly) throws Exception {
        JSONObject n = new JSONObject();
        n.put("url", trimMax(o.optString("url", ""), BACKUP_MAX_URL));
        n.put("title", trimMax(o.optString("title", ""), BACKUP_MAX_TITLE));
        n.put("poster", trimMax(o.optString("poster", ""), BACKUP_MAX_POSTER));
        n.put("status", trimMax(o.optString("status", ""), BACKUP_MAX_SMALL));
        n.put("season", trimMax(o.optString("season", ""), BACKUP_MAX_SMALL));
        n.put("episodes", trimMax(o.optString("episodes", ""), BACKUP_MAX_SMALL));
        n.put("country", trimMax(o.optString("country", ""), BACKUP_MAX_SMALL));
        n.put("added", trimMax(o.optString("added", ""), BACKUP_MAX_SMALL));
        n.put("aid", Math.max(0, o.optInt("aid", 0)));
        String source = trimMax(o.optString("source", ""), BACKUP_MAX_SMALL);
        if (!source.isEmpty()) n.put("source", source);
        int year = o.optInt("year", 0); if (year > 0) n.put("year", Math.min(3000, year));
        int siteRating = o.optInt("siteRating", 0); if (siteRating > 0) n.put("siteRating", Math.min(10, siteRating));
        return n;
    }

    private static JSONArray validateFavorites(Object v, boolean allowMissing) throws Exception {
        return validateAnimeArray(v, FAV_LIMIT, "favorites", allowMissing);
    }

    private static JSONArray validateHistory(Object v, boolean allowMissing) throws Exception {
        if (v == null || v == JSONObject.NULL) {
            if (allowMissing) return new JSONArray();
            throw new Exception("Некорректная структура: отсутствует history");
        }
        if (!(v instanceof JSONArray)) throw new Exception("Некорректная структура: history должен быть массивом");
        JSONArray a = (JSONArray) v;
        if (a.length() > HISTORY_LIMIT) throw new Exception("Превышен лимит: history (макс. " + HISTORY_LIMIT + ")");
        JSONArray out = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            Object it = a.opt(i);
            if (!(it instanceof JSONObject)) throw new Exception("Некорректная структура: элемент history должен быть объектом");
            JSONObject o = (JSONObject) it;
            validateAnimeObject(o, "history");
            requireOptString(o, "sid", BACKUP_MAX_SMALL);
            requireOptString(o, "epLabel", BACKUP_MAX_SMALL);
            requireOptInt(o, "epIndex", -1, 100000);
            requireOptLong(o, "ts", 0, Long.MAX_VALUE);
            requireOptLong(o, "posMs", 0, Long.MAX_VALUE);
            requireOptLong(o, "durMs", 0, Long.MAX_VALUE);
            JSONObject n = normalizeAnimeObject(o, false);
            n.put("sid", trimMax(o.optString("sid", ""), BACKUP_MAX_SMALL));
            n.put("epLabel", trimMax(o.optString("epLabel", ""), BACKUP_MAX_SMALL));
            n.put("epIndex", o.optInt("epIndex", -1));
            n.put("ts", Math.max(0L, o.optLong("ts", 0)));
            n.put("posMs", Math.max(0L, o.optLong("posMs", 0)));
            n.put("durMs", Math.max(0L, o.optLong("durMs", 0)));
            out.put(n);
        }
        return out;
    }

    private static JSONArray validateLibrary(Object v, boolean allowMissing) throws Exception {
        if (v == null || v == JSONObject.NULL) {
            if (allowMissing) return new JSONArray();
            throw new Exception("Некорректная структура: отсутствует library");
        }
        if (!(v instanceof JSONArray)) throw new Exception("Некорректная структура: library должен быть массивом");
        JSONArray a = (JSONArray) v;
        if (a.length() > LIB_LIMIT) throw new Exception("Превышен лимит: library (макс. " + LIB_LIMIT + ")");
        JSONArray out = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            Object it = a.opt(i);
            if (!(it instanceof JSONObject)) throw new Exception("Некорректная структура: элемент library должен быть объектом");
            JSONObject o = (JSONObject) it;
            validateAnimeObject(o, "library");
            requireOptString(o, "watchStatus", BACKUP_MAX_SMALL);
            requireOptString(o, "lastSid", BACKUP_MAX_SMALL);
            requireOptString(o, "lastEpLabel", BACKUP_MAX_SMALL);
            requireOptInt(o, "rating", 0, 10);
            requireOptInt(o, "watchedCount", 0, 100000);
            // epIndex is not a LibraryEntry field (HistoryEntry uses it); ignore if absent, reject if wrong type/range
            if (o.has("epIndex") && !o.isNull("epIndex")) requireOptInt(o, "epIndex", -1, 100000);
            requireOptInt(o, "lastEpIndex", -1, 100000);
            requireOptLong(o, "lastPosMs", 0, Long.MAX_VALUE);
            requireOptLong(o, "lastDurMs", 0, Long.MAX_VALUE);
            requireOptLong(o, "lastWatchTs", 0, Long.MAX_VALUE);
            requireOptLong(o, "addedTs", 0, Long.MAX_VALUE);
            requireOptLong(o, "updatedTs", 0, Long.MAX_VALUE);
            requireOptInt(o, "totalEpisodesKnown", 0, 100000);
            String ws = o.optString("watchStatus", Models.WatchStatus.NONE);
            if (ws == null) ws = "";
            if (!isValidWatchStatus(ws)) throw new Exception("Некорректная структура: недопустимый watchStatus");
            JSONArray watchedSids = validateStringArray(o.opt("watchedSids"), BACKUP_MAX_WATCHED, "watchedSids", true, BACKUP_MAX_SMALL);
            JSONArray watchedIdx = validateIntArray(o.opt("watchedIdx"), BACKUP_MAX_WATCHED, "watchedIdx", true, -1, 100000);
            JSONObject n = normalizeAnimeObject(o, false);
            n.put("watchStatus", ws);
            n.put("rating", clampInt(o.optInt("rating", 0), 0, 10));
            n.put("watchedCount", clampInt(o.optInt("watchedCount", 0), 0, 100000));
            n.put("lastSid", trimMax(o.optString("lastSid", ""), BACKUP_MAX_SMALL));
            n.put("lastEpLabel", trimMax(o.optString("lastEpLabel", ""), BACKUP_MAX_SMALL));
            n.put("lastEpIndex", o.optInt("lastEpIndex", -1));
            n.put("lastPosMs", Math.max(0L, o.optLong("lastPosMs", 0)));
            n.put("lastDurMs", Math.max(0L, o.optLong("lastDurMs", 0)));
            n.put("lastWatchTs", Math.max(0L, o.optLong("lastWatchTs", 0)));
            n.put("addedTs", Math.max(0L, o.optLong("addedTs", 0)));
            n.put("updatedTs", Math.max(0L, o.optLong("updatedTs", 0)));
            n.put("totalEpisodesKnown", clampInt(o.optInt("totalEpisodesKnown", 0), 0, 100000));
            n.put("watchedSids", watchedSids);
            n.put("watchedIdx", watchedIdx);
            out.put(n);
        }
        return out;
    }

    private static boolean isValidWatchStatus(String s) {
        return Models.WatchStatus.NONE.equals(s) || Models.WatchStatus.WATCHING.equals(s)
                || Models.WatchStatus.PLANNED.equals(s) || Models.WatchStatus.COMPLETED.equals(s)
                || Models.WatchStatus.ON_HOLD.equals(s) || Models.WatchStatus.DROPPED.equals(s);
    }

    private static JSONArray validateStringArray(Object v, int limit, String name, boolean allowMissing, int maxLen) throws Exception {
        if (v == null || v == JSONObject.NULL) {
            if (allowMissing) return new JSONArray();
            throw new Exception("Некорректная структура: отсутствует " + name);
        }
        if (!(v instanceof JSONArray)) throw new Exception("Некорректная структура: " + name + " должен быть массивом");
        JSONArray a = (JSONArray) v;
        if (a.length() > limit) throw new Exception("Превышен лимит: " + name + " (макс. " + limit + ")");
        JSONArray out = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            Object it = a.opt(i);
            if (!(it instanceof String)) throw new Exception("Некорректная структура: элемент " + name + " должен быть строкой");
            String s = (String) it;
            if (s.length() > maxLen) throw new Exception("Некорректная структура: элемент " + name + " слишком длинный");
            out.put(s);
        }
        return out;
    }
    private static JSONArray validateIntArray(Object v, int limit, String name, boolean allowMissing, int min, int max) throws Exception {
        if (v == null || v == JSONObject.NULL) {
            if (allowMissing) return new JSONArray();
            throw new Exception("Некорректная структура: отсутствует " + name);
        }
        if (!(v instanceof JSONArray)) throw new Exception("Некорректная структура: " + name + " должен быть массивом");
        JSONArray a = (JSONArray) v;
        if (a.length() > limit) throw new Exception("Превышен лимит: " + name + " (макс. " + limit + ")");
        JSONArray out = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            Object it = a.opt(i);
            if (!(it instanceof Integer) && !(it instanceof Long)) throw new Exception("Некорректная структура: элемент " + name + " должен быть числом");
            long n = ((Number) it).longValue();
            if (n < min || n > max) throw new Exception("Некорректная структура: элемент " + name + " вне диапазона");
            out.put((int) n);
        }
        return out;
    }

    private static JSONObject validateSettings(Object v, boolean allowMissing) throws Exception {
        JSONObject def = new JSONObject();
        def.put("adblock", true);
        def.put("quality", "auto");
        def.put("autoplay_next", true);
        def.put("player", "auto");
        def.put("auto_mark_percent", 90);
        def.put("playback_speed", "1.0");
        def.put("library_sort", "updated");
        def.put("notify_new_episodes", true);
        if (v == null || v == JSONObject.NULL) {
            if (allowMissing) return def;
            throw new Exception("Некорректная структура: отсутствует settings");
        }
        if (!(v instanceof JSONObject)) throw new Exception("Некорректная структура: settings должен быть объектом");
        JSONObject o = (JSONObject) v;
        Set<String> allowed = new HashSet<String>(Arrays.asList(
                "adblock", "quality", "autoplay_next", "player", "auto_mark_percent",
                "playback_speed", "library_sort", "notify_new_episodes"));
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (!allowed.contains(k)) throw new Exception("Некорректная структура: неизвестная настройка " + k);
        }
        requireOptBool(o, "adblock");
        requireOptBool(o, "autoplay_next");
        requireOptBool(o, "notify_new_episodes");
        requireOptString(o, "quality", BACKUP_MAX_SMALL);
        requireOptString(o, "player", BACKUP_MAX_SMALL);
        requireOptString(o, "library_sort", BACKUP_MAX_SMALL);
        // playback_speed may be number (old exports) or string
        if (o.has("playback_speed") && !o.isNull("playback_speed")) {
            Object pv = o.opt("playback_speed");
            if (!(pv instanceof String) && !(pv instanceof Number)) throw new Exception("Некорректная структура: поле playback_speed должно быть числом или строкой");
            if (pv instanceof String && ((String) pv).length() > BACKUP_MAX_SMALL) throw new Exception("Некорректная структура: поле playback_speed слишком длинное");
            if (pv instanceof Number) {
                double dv = ((Number) pv).doubleValue();
                if (Double.isNaN(dv) || Double.isInfinite(dv)) throw new Exception("Недопустимое значение настройки playback_speed");
            }
        }
        requireOptInt(o, "auto_mark_percent", 50, 100);

        JSONObject out = new JSONObject();
        out.put("adblock", o.has("adblock") ? o.optBoolean("adblock", true) : def.getBoolean("adblock"));
        out.put("autoplay_next", o.has("autoplay_next") ? o.optBoolean("autoplay_next", true) : def.getBoolean("autoplay_next"));
        out.put("notify_new_episodes", o.has("notify_new_episodes") ? o.optBoolean("notify_new_episodes", true) : def.getBoolean("notify_new_episodes"));
        String quality = o.has("quality") ? o.optString("quality", "auto") : "auto";
        if (!BACKUP_QUALITY.contains(quality)) throw new Exception("Недопустимое значение настройки quality");
        out.put("quality", quality);
        String player = o.has("player") ? o.optString("player", "auto") : "auto";
        if (!BACKUP_PLAYER.contains(player)) throw new Exception("Недопустимое значение настройки player");
        out.put("player", player);
        String sort = o.has("library_sort") ? o.optString("library_sort", "updated") : "updated";
        if (!BACKUP_LIBRARY_SORT.contains(sort)) throw new Exception("Недопустимое значение настройки library_sort");
        out.put("library_sort", sort);
        int amp = o.has("auto_mark_percent") ? o.optInt("auto_mark_percent", 90) : 90;
        if (amp < 50 || amp > 100) throw new Exception("Недопустимое значение настройки auto_mark_percent");
        out.put("auto_mark_percent", amp);
        String speedRaw = o.has("playback_speed") ? String.valueOf(o.opt("playback_speed")) : "1.0";
        String speed = canonicalPlaybackSpeed(speedRaw);
        out.put("playback_speed", speed);
        return out;
    }

    private static JSONObject validateCatalogFilters(Object v, boolean allowMissing) throws Exception {
        if (v == null || v == JSONObject.NULL) {
            if (allowMissing) return new CatalogFilters().toJson();
            throw new Exception("Некорректная структура: отсутствуют фильтры");
        }
        if (!(v instanceof JSONObject)) throw new Exception("Некорректная структура: фильтры должны быть объектом");
        JSONObject o = (JSONObject) v;
        // validate known field types/limits, then normalize via CatalogFilters
        Set<String> allowed = new HashSet<String>(Arrays.asList("genres","ages","types","yearFrom","yearTo","highRating","minEpisodes","minRating","onlyAvailable","onlyDownloaded","libraryStatus","sort"));
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (!allowed.contains(k)) throw new Exception("Некорректная структура: неизвестное поле фильтра " + k);
        }
        validateStringArray(o.opt("genres"), 200, "genres", true, BACKUP_MAX_SMALL);
        validateStringArray(o.opt("ages"), 20, "ages", true, BACKUP_MAX_SMALL);
        validateStringArray(o.opt("types"), 20, "types", true, BACKUP_MAX_SMALL);
        requireOptInt(o, "yearFrom", 0, 3000);
        requireOptInt(o, "yearTo", 0, 3000);
        requireOptBool(o, "highRating");
        requireOptInt(o, "minEpisodes", 0, 100000);
        requireOptInt(o, "minRating", 0, 10);
        requireOptBool(o, "onlyAvailable");
        requireOptBool(o, "onlyDownloaded");
        requireOptString(o, "libraryStatus", BACKUP_MAX_SMALL);
        requireOptString(o, "sort", BACKUP_MAX_SMALL);
        CatalogFilters cf = CatalogFilters.fromJson(o.toString());
        // validate enums after parse
        String sort = cf.sort == null ? "default" : cf.sort;
        boolean sortOk = false;
        for (String s : CatalogFilters.SORT_KEYS) if (s.equals(sort)) { sortOk = true; break; }
        if (!sortOk) throw new Exception("Недопустимое значение фильтра sort");
        String ls = cf.libraryStatus == null ? "" : cf.libraryStatus;
        boolean lsOk = false;
        for (String s : CatalogFilters.LIB_KEYS) if (s.equals(ls)) { lsOk = true; break; }
        if (!lsOk) throw new Exception("Недопустимое значение фильтра libraryStatus");
        if (cf.minRating < 0 || cf.minRating > 10) throw new Exception("Недопустимое значение фильтра minRating");
        boolean meOk = false; for (int me : CatalogFilters.MIN_EP_VALUES) if (me == cf.minEpisodes) { meOk = true; break; }
        if (!meOk) throw new Exception("Недопустимое значение фильтра minEpisodes");
        if (cf.yearFrom < 0 || cf.yearFrom > 3000 || cf.yearTo < 0 || cf.yearTo > 3000) throw new Exception("Недопустимое значение года фильтра");
        return cf.toJson();
    }

    private static JSONArray validateMuted(Object v, boolean allowMissing) throws Exception {
        JSONArray a = validateStringArray(v, BACKUP_MAX_NOTIFY_MUTED, "notify_muted", allowMissing, BACKUP_MAX_URL);
        // notify_muted semantics (Store.isNotifyMuted/setNotifyMuted): URL list, no empty/duplicate entries.
        JSONArray out = new JSONArray();
        HashSet<String> seen = new HashSet<String>();
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i, "");
            if (s.trim().isEmpty()) throw new Exception("Некорректная структура: пустой элемент notify_muted");
            if (!seen.add(s)) throw new Exception("Некорректная структура: дублирующийся элемент notify_muted");
            out.put(s);
        }
        return out;
    }

    private static JSONObject validateReleaseState(Object v, boolean allowMissing) throws Exception {
        if (v == null || v == JSONObject.NULL) {
            if (allowMissing) return new JSONObject();
            throw new Exception("Некорректная структура: отсутствует release_state");
        }
        if (!(v instanceof JSONObject)) throw new Exception("Некорректная структура: release_state должен быть объектом");
        JSONObject o = (JSONObject) v;
        JSONArray names = o.names();
        int count = names == null ? 0 : names.length();
        if (count > BACKUP_MAX_RELEASE_STATE) throw new Exception("Превышен лимит: release_state");
        JSONObject out = new JSONObject();
        if (names != null) {
            // sort keys for stable result
            String[] keys = new String[names.length()];
            for (int i = 0; i < names.length(); i++) keys[i] = names.optString(i, "");
            Arrays.sort(keys);
            for (String key : keys) {
                if (key == null || key.isEmpty()) throw new Exception("Некорректная структура: пустой ключ release_state");
                if (key.length() > BACKUP_MAX_URL) throw new Exception("Некорректная структура: ключ release_state слишком длинный");
                // release_state keys are title page URLs/paths (e.g. /pages/...), confirmed by ReleaseChecker usage.
                requireHttpUrl(key, "release_state key");
                Object it = o.opt(key);
                if (!(it instanceof JSONObject)) throw new Exception("Некорректная структура: запись release_state должна быть объектом");
                JSONObject e = (JSONObject) it;
                Set<String> allowed = new HashSet<String>(Arrays.asList("avail", "latestSid", "latestLabel", "ts"));
                java.util.Iterator<String> it2 = e.keys();
                while (it2.hasNext()) {
                    String k = it2.next();
                    if (!allowed.contains(k)) throw new Exception("Некорректная структура: неизвестное поле release_state");
                }
                requireOptInt(e, "avail", 0, 100000);
                requireOptString(e, "latestSid", BACKUP_MAX_SMALL);
                requireOptString(e, "latestLabel", BACKUP_MAX_SMALL);
                requireOptLong(e, "ts", 0, Long.MAX_VALUE);
                JSONObject ne = new JSONObject();
                ne.put("avail", Math.max(0, e.optInt("avail", 0)));
                ne.put("latestSid", trimMax(e.optString("latestSid", ""), BACKUP_MAX_SMALL));
                ne.put("latestLabel", trimMax(e.optString("latestLabel", ""), BACKUP_MAX_SMALL));
                ne.put("ts", Math.max(0L, e.optLong("ts", 0)));
                out.put(key, ne);
            }
        }
        return out;
    }

    private static String trimMax(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }
    private static int clampInt(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }

    private static void requireHttpUrl(String value, String field) throws Exception {
        if (value == null || value.isEmpty()) throw new Exception("Некорректная структура: пустой " + field);
        if (value.length() > BACKUP_MAX_URL) throw new Exception("Некорректная структура: поле " + field + " слишком длинное");
        // Reject any whitespace/control chars anywhere (including leading/trailing spaces).
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c <= 0x1F || c == 0x7F || Character.isWhitespace(c)) {
                throw new Exception("Некорректная структура: недопустимый URL в поле " + field);
            }
        }
        String lower = value.toLowerCase(Locale.US);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            validateAbsoluteHttpUrl(value, field);
            return;
        }
        // Relative app URL/path used by local data (e.g. /pages/...).
        if (value.startsWith("/") && !value.startsWith("//")) {
            validateRelativeUrlPath(value, field);
            return;
        }
        throw new Exception("Некорректная структура: недопустимая схема URL в поле " + field);
    }

    private static void validateAbsoluteHttpUrl(String value, String field) throws Exception {
        try {
            java.net.URI uri = new java.net.URI(value);
            String scheme = uri.getScheme();
            if (scheme == null) throw new Exception("missing scheme");
            String sl = scheme.toLowerCase(Locale.US);
            if (!"http".equals(sl) && !"https".equals(sl)) throw new Exception("bad scheme");
            String host = uri.getHost();
            if (host == null || host.isEmpty()) throw new Exception("missing host");
            validateHost(host);
        } catch (Exception e) {
            throw new Exception("Некорректная структура: недопустимый URL в поле " + field);
        }
    }

    private static void validateHost(String host) throws Exception {
        if (host == null || host.isEmpty()) throw new Exception("missing host");
        if (host.length() > 253) throw new Exception("host too long");
        if (host.startsWith(".") || host.endsWith(".") || host.contains("..")) throw new Exception("bad host dots");

        // IPv6 literal (URI.getHost() may return bracketed form)
        if (host.startsWith("[") || host.endsWith("]")) {
            if (!(host.startsWith("[") && host.endsWith("]"))) throw new Exception("bad ipv6");
            String inner = host.substring(1, host.length() - 1);
            if (inner.isEmpty()) throw new Exception("bad ipv6");
            validateIpv6Literal(inner);
            return;
        }

        // IPv4 or numeric IP-like host: if it contains only digits and dots, require valid IPv4.
        boolean digitsDotsOnly = true;
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            if (!(c >= '0' && c <= '9') && c != '.') { digitsDotsOnly = false; break; }
        }
        if (digitsDotsOnly) {
            validateIpv4Literal(host);
            return;
        }

        // DNS hostname
        int labelStart = 0;
        int labelCount = 0;
        for (int i = 0; i <= host.length(); i++) {
            char c = (i == host.length()) ? '.' : host.charAt(i);
            if (c == '.') {
                int len = i - labelStart;
                if (len <= 0) throw new Exception("empty label");
                if (len > 63) throw new Exception("label too long");
                char first = host.charAt(labelStart);
                char last = host.charAt(i - 1);
                if (first == '-' || last == '-') throw new Exception("label hyphen");
                labelCount++;
                labelStart = i + 1;
                continue;
            }
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '-';
            if (!ok) throw new Exception("bad host char");
        }
        if (labelCount < 1) throw new Exception("bad host");
    }

    private static void validateIpv4Literal(String host) throws Exception {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) throw new Exception("bad ipv4");
        for (String p : parts) {
            if (p == null || p.isEmpty() || p.length() > 3) throw new Exception("bad ipv4");
            for (int i = 0; i < p.length(); i++) {
                char c = p.charAt(i);
                if (c < '0' || c > '9') throw new Exception("bad ipv4");
            }
            if (p.length() > 1 && p.charAt(0) == '0') throw new Exception("bad ipv4 leading zero");
            int v = Integer.parseInt(p);
            if (v < 0 || v > 255) throw new Exception("bad ipv4 range");
        }
    }

    private static void validateIpv6Literal(String inner) throws Exception {
        // Minimal strict validation: hex groups separated by ':', optional single '::', optional embedded IPv4.
        if (inner.isEmpty() || inner.length() > 45) throw new Exception("bad ipv6");
        boolean hasDoubleColon = inner.indexOf("::") >= 0;
        if (hasDoubleColon && inner.indexOf("::") != inner.lastIndexOf("::")) throw new Exception("bad ipv6");
        String[] parts = inner.split(":", -1);
        int groups = 0;
        boolean sawEmpty = false;
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i];
            if (p.isEmpty()) {
                sawEmpty = true;
                continue;
            }
            // embedded IPv4 in last group
            if (p.indexOf('.') >= 0) {
                if (i != parts.length - 1) throw new Exception("bad ipv6");
                validateIpv4Literal(p);
                groups += 2;
                continue;
            }
            if (p.length() > 4) throw new Exception("bad ipv6");
            for (int j = 0; j < p.length(); j++) {
                char c = p.charAt(j);
                boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
                if (!hex) throw new Exception("bad ipv6");
            }
            groups++;
        }
        if (hasDoubleColon) {
            if (groups > 7) throw new Exception("bad ipv6");
        } else {
            if (!sawEmpty && groups != 8) throw new Exception("bad ipv6");
            if (sawEmpty) throw new Exception("bad ipv6");
        }
    }

    private static void validateRelativeUrlPath(String value, String field) throws Exception {
        // Accept only clean relative paths used by the app; reject backslashes and suspicious scheme-like forms.
        if (value.indexOf('\\') >= 0 || value.indexOf(':') >= 0) {
            throw new Exception("Некорректная структура: недопустимый URL в поле " + field);
        }
    }

    private static final int BACKUP_MAX_JSON_DEPTH = 32;
    private static final int BACKUP_MAX_JSON_BRACKET_TOKENS = 200000;

    /**
     * Preliminary structural scan before JSONObject parsing/copying.
     * Rejects excessive nesting or malformed JSON structure early (no SharedPreferences changes before this).
     * Counts container bracket tokens ({ } [ ]) as a cheap structural-size guard.
     */
    private static void preScanJsonStructure(String json) throws Exception {
        if (json == null) throw new Exception("Повреждённый JSON резервной копии");
        int depth = 0;
        int bracketTokens = 0;
        boolean inString = false;
        boolean escape = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (escape) {
                    escape = false;
                    continue;
                }
                if (c == '\\') {
                    escape = true;
                    continue;
                }
                if (c == '"') {
                    inString = false;
                    continue;
                }
                if (c < 0x20) throw new Exception("Повреждённый JSON резервной копии");
                continue;
            }
            if (c == '"') {
                inString = true;
                continue;
            }
            if (c == '{' || c == '[') {
                depth++;
                bracketTokens++;
                if (depth > BACKUP_MAX_JSON_DEPTH) throw new Exception("Некорректная структура: превышена вложенность JSON");
                if (bracketTokens > BACKUP_MAX_JSON_BRACKET_TOKENS) throw new Exception("Некорректная структура: слишком много структурных элементов JSON");
            } else if (c == '}' || c == ']') {
                depth--;
                bracketTokens++;
                if (depth < 0) throw new Exception("Повреждённый JSON резервной копии");
                if (bracketTokens > BACKUP_MAX_JSON_BRACKET_TOKENS) throw new Exception("Некорректная структура: слишком много структурных элементов JSON");
            } else if (c == ' ' || c == '\n' || c == '\r' || c == '\t'
                    || c == ':' || c == ',' || c == '-' || c == '+' || c == '.'
                    || (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                // allowed JSON token chars; semantic validity is checked by JSONObject parser/validators
            } else {
                throw new Exception("Повреждённый JSON резервной копии");
            }
        }
        if (inString || escape || depth != 0) throw new Exception("Повреждённый JSON резервной копии");
    }

    private static void validateJsonDepth(Object v, int depth) throws Exception {
        if (depth > BACKUP_MAX_JSON_DEPTH) throw new Exception("Некорректная структура: превышена вложенность JSON");
        if (v == null || v == JSONObject.NULL || v instanceof String || v instanceof Number || v instanceof Boolean) return;
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            String[] keys = sortedKeys(o);
            for (String k : keys) {
                if (k == null) continue;
                validateJsonDepth(o.opt(k), depth + 1);
            }
            return;
        }
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            for (int i = 0; i < a.length(); i++) validateJsonDepth(a.opt(i), depth + 1);
            return;
        }
        // unknown type - reject
        throw new Exception("Некорректная структура: неподдерживаемый тип JSON");
    }

    // ------------------------------------------------------------ canonical JSON / checksum

    static String canonicalJson(Object v) throws Exception {
        StringBuilder sb = new StringBuilder();
        writeCanonical(v, sb);
        return sb.toString();
    }

    private static void writeCanonical(Object v, StringBuilder sb) throws Exception {
        if (v == null || v == JSONObject.NULL) { sb.append("null"); return; }
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            String[] keys = sortedKeys(o);
            sb.append('{');
            for (int i = 0; i < keys.length; i++) {
                if (i > 0) sb.append(',');
                writeCanonicalString(keys[i], sb);
                sb.append(':');
                writeCanonical(o.opt(keys[i]), sb);
            }
            sb.append('}');
            return;
        }
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            sb.append('[');
            for (int i = 0; i < a.length(); i++) {
                if (i > 0) sb.append(',');
                writeCanonical(a.opt(i), sb);
            }
            sb.append(']');
            return;
        }
        if (v instanceof String) { writeCanonicalString((String) v, sb); return; }
        if (v instanceof Boolean) { sb.append(((Boolean) v).booleanValue() ? "true" : "false"); return; }
        if (v instanceof Number) {
            if (v instanceof Double || v instanceof Float) {
                double d = ((Number) v).doubleValue();
                if (Double.isNaN(d) || Double.isInfinite(d)) throw new Exception("Некорректная структура: недопустимое число");
                // preserve integer-looking values as integers
                if (d == Math.rint(d) && Math.abs(d) <= 9007199254740991d) {
                    sb.append(String.valueOf((long) d));
                } else {
                    sb.append(String.valueOf(d));
                }
            } else {
                sb.append(String.valueOf(((Number) v).longValue()));
            }
            return;
        }
        // fallback: treat as string
        writeCanonicalString(String.valueOf(v), sb);
    }

    private static String[] sortedKeys(JSONObject o) {
        JSONArray names = o.names();
        int n = names == null ? 0 : names.length();
        String[] keys = new String[n];
        for (int i = 0; i < n; i++) keys[i] = names.optString(i, "");
        Arrays.sort(keys);
        return keys;
    }

    private static void writeCanonicalString(String s, StringBuilder sb) {
        if (s == null) { sb.append("null"); return; }
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format(Locale.US, "\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
    }

    static String sha256Hex(String s) throws Exception {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) sb.append(String.format(Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            throw new Exception("Не удалось проверить checksum резервной копии");
        }
    }
}
