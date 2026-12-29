package com.myanimeworld.app;

import com.myanimeworld.app.storage.MigrationManager;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;

/**
 * Unit-тесты фасада Store (ЭТАП I.4): совместимость старого API Store,
 * делегирование в новую структуру при COMMITTED, отсутствие двойной записи,
 * per-source прогресс, конфликты, бэкап, загрузки, ошибки хранилища.
 *
 * Plain-JVM: Store.prefs подменяется через рефлексию на MockSharedPreferences;
 * настоящий org.json из json.jar (раньше android.jar в classpath).
 * Запуск из каталога myanimeworld/.
 */
public final class FacadeTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testFallbackModeOldApi();
        testSearchHistoryAtomicReplace();
        testCommittedDelegationAndNoDoubleWrite();
        testCommittedLibraryHistoryProgress();
        testCommittedPerSourceProgress();
        testCommittedConflictsPreserved();
        testHomeSnapshotCache();
        testBackupCompatibility();
        testDownloadsUnaffected();
        testStorageErrorsPredictable();

        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    // ---------------------------------------------------------- setup

    private static MockSharedPreferences newMock() throws Exception {
        MockSharedPreferences mock = new MockSharedPreferences();
        Field f = Store.class.getDeclaredField("prefs");
        f.setAccessible(true);
        f.set(null, mock);
        mock.putRaw("library_migrated_v1", Boolean.TRUE); // пропускаем legacy-миграцию Store
        return mock;
    }

    private static Models.Anime anime(String url, String title) {
        Models.Anime a = new Models.Anime();
        a.url = url;
        a.title = title;
        a.poster = "/poster.jpg";
        a.aid = 100;
        a.year = 2020;
        return a;
    }

    private static JSONObject libEntry(String url, String title, String watchStatus, int rating,
                                       String lastSid, long posMs, long durMs, long ts) throws Exception {
        JSONObject o = new JSONObject();
        o.put("url", url);
        o.put("title", title);
        o.put("aid", 100);
        o.put("season", "1");
        o.put("watchStatus", watchStatus);
        o.put("rating", rating);
        if (lastSid != null && !lastSid.isEmpty()) {
            o.put("lastSid", lastSid);
            o.put("lastPosMs", posMs);
            o.put("lastDurMs", durMs);
            o.put("watchedSids", new JSONArray().put(lastSid));
        }
        o.put("addedTs", 10);
        o.put("updatedTs", ts);
        return o;
    }

    /** Legacy-данные + успешная миграция -> COMMITTED. */
    private static MockSharedPreferences committedMock() throws Exception {
        MockSharedPreferences mock = newMock();
        JSONArray lib = new JSONArray()
                .put(libEntry("/pages/a/", "A", "watching", 8, "501", 60000, 1500000, 100));
        JSONArray fav = new JSONArray();
        JSONObject f = new JSONObject();
        f.put("url", "/pages/a/");
        f.put("title", "A");
        f.put("aid", 100);
        fav.put(f);
        mock.putRaw("library_v1", lib.toString());
        mock.putRaw("favorites", fav.toString());
        MigrationManager.MigrationResult r =
                MigrationManager.migrate(new SharedPreferencesPrefStore(mock));
        if (!r.success) throw new IllegalStateException("setup migration failed: " + r.error);
        return mock;
    }

    // ---------------------------------------------------------- A. fallback mode

    private static void testFallbackModeOldApi() throws Exception {
        MockSharedPreferences mock = newMock(); // migration_state absent -> fallback
        Models.Anime a = anime("/pages/a/", "A");

        check("fallback: toggleFavorite returns true", Store.toggleFavorite(a));
        check("fallback: favorite written to OLD key",
                mock.rawString("favorites") != null && mock.rawString("favorites").contains("/pages/a/"));
        check("fallback: favorites() reads old key", Store.favorites().size() == 1);
        check("fallback: isFavorite", Store.isFavorite("/pages/a/"));

        Store.setWatchStatus(a, Models.WatchStatus.WATCHING);
        check("fallback: setWatchStatus writes OLD library key",
                mock.rawString("library_v1") != null && mock.rawString("library_v1").contains("watching"));
        check("fallback: getWatchStatus", Models.WatchStatus.WATCHING.equals(Store.getWatchStatus("/pages/a/")));
        check("fallback: library() size", Store.library().size() == 1);

        Store.recordWatch(a, "501", "Серия 1", 0);
        check("fallback: recordWatch writes OLD history key",
                mock.rawString("history") != null && mock.rawString("history").contains("501"));
        check("fallback: history() sid", "501".equals(Store.history().get(0).sid));

        Store.recordPosition("/pages/a/", 5000, 100000);
        check("fallback: recordPosition updates history",
                Store.history().get(0).posMs == 5000);

        Store.markEpisodeWatched(a, "501", 0, true);
        check("fallback: markEpisodeWatched -> watchedSids",
                Store.getLibraryEntry("/pages/a/").watchedSids.contains("501"));

        Store.removeFavorite("/pages/a/");
        check("fallback: removeFavorite", Store.favorites().isEmpty());
        check("fallback: old keys still present (not deleted)",
                mock.rawContains("library_v1") && mock.rawContains("history"));
    }

    // ---------------------------------------------------------- B. COMMITTED mode

    private static void testCommittedDelegationAndNoDoubleWrite() throws Exception {
        MockSharedPreferences mock = committedMock();
        check("committed: migration active", StoreFacade.active(mock));

        String favBefore = mock.rawString("favorites");
        String libBefore = mock.rawString("library_v1");

        check("committed: favorites() reads NEW structure", Store.favorites().size() == 1
                && Store.favorites().get(0).url.equals("/pages/a/"));
        check("committed: isFavorite from NEW structure", Store.isFavorite("/pages/a/"));

        Models.Anime b = anime("/pages/b/", "B");
        check("committed: toggleFavorite(B) -> true", Store.toggleFavorite(b));
        check("committed: isFavorite(B) via NEW structure", Store.isFavorite("/pages/b/"));
        check("NO double write: old favorites key unchanged", favBefore.equals(mock.rawString("favorites")));
        check("NO double write: old library key unchanged", libBefore.equals(mock.rawString("library_v1")));

        Store.setWatchStatus(b, Models.WatchStatus.WATCHING);
        check("committed: getWatchStatus(B) from NEW structure",
                Models.WatchStatus.WATCHING.equals(Store.getWatchStatus("/pages/b/")));
        check("NO double write: old library key still unchanged", libBefore.equals(mock.rawString("library_v1")));

        Store.removeFavorite("/pages/a/");
        check("committed: removeFavorite via NEW structure", !Store.isFavorite("/pages/a/"));
        check("NO double write after removeFavorite", favBefore.equals(mock.rawString("favorites")));
    }

    private static void testCommittedLibraryHistoryProgress() throws Exception {
        MockSharedPreferences mock = committedMock();

        check("committed: library() from NEW structure", Store.library().size() == 1);
        check("committed: getWatchStatus(A)=watching (migrated)",
                Models.WatchStatus.WATCHING.equals(Store.getWatchStatus("/pages/a/")));
        check("committed: getLibraryEntry rating migrated", Store.getLibraryEntry("/pages/a/").rating == 8);

        Models.Anime a = anime("/pages/a/", "A");
        Store.setRating(a, 9);
        check("committed: setRating via NEW structure", Store.getLibraryEntry("/pages/a/").rating == 9);

        Store.recordWatch(a, "502", "Серия 2", 1);
        List<Models.HistoryEntry> hist = Store.history();
        check("committed: recordWatch -> history entry", hist.size() == 1
                && "502".equals(hist.get(0).sid));
        check("committed: recordWatch -> watchStatus watching",
                Models.WatchStatus.WATCHING.equals(Store.getWatchStatus("/pages/a/")));

        Store.recordPosition("/pages/a/", 70000, 1500000);
        check("committed: recordPosition -> history posMs",
                Store.history().get(0).posMs == 70000);

        Store.markEpisodeWatched(a, "502", 1, true);
        Models.LibraryEntry e = Store.getLibraryEntry("/pages/a/");
        check("committed: markEpisodeWatched -> watchedSids", e.watchedSids.contains("502"));

        Store.removeHistory("/pages/a/");
        check("committed: removeHistory clears history projection", Store.history().isEmpty());
        check("committed: per-source progress preserved after removeHistory",
                Store.getLibraryEntry("/pages/a/") != null);
    }

    private static void testCommittedPerSourceProgress() throws Exception {
        MockSharedPreferences mock = committedMock();
        Models.Anime a = anime("/pages/a/", "A");
        Store.recordWatch(a, "501", "Серия 1", 0);
        Store.recordPosition("/pages/a/", 111000, 1500000);
        Store.recordWatch(a, "502", "Серия 2", 1);
        Store.recordPosition("/pages/a/", 222000, 1500000);

        // обе серии имеют per-source записи в progress_v1 — ни одна не перезаписана
        StorageManager sm = new StorageManager(new SharedPreferencesPrefStore(mock));
        JSONObject progress = sm.readProgress();
        JSONArray eps = progress.getJSONArray("episodeStates");
        check("per-source: two episode states preserved", eps.length() == 2);
        boolean has501 = false, has502 = false;
        for (int i = 0; i < eps.length(); i++) {
            JSONObject st = eps.getJSONObject(i).getJSONObject("state");
            if ("501".equals(st.optString("sid", "")) && st.optLong("positionMs", -1) == 111000) has501 = true;
            if ("502".equals(st.optString("sid", "")) && st.optLong("positionMs", -1) == 222000) has502 = true;
        }
        check("per-source: positions not overwritten (501=111000, 502=222000)", has501 && has502);
    }

    private static void testCommittedConflictsPreserved() throws Exception {
        MockSharedPreferences mock = newMock();
        // два library entry с ОДНИМ url и РАЗЛИЧНЫМИ статусом/оценкой
        JSONArray lib = new JSONArray()
                .put(libEntry("/pages/c/", "C", "watching", 9, "", 0, 0, 100))
                .put(libEntry("/pages/c/", "C", "completed", 4, "", 0, 0, 200));
        mock.putRaw("library_v1", lib.toString());
        MigrationManager.migrate(new SharedPreferencesPrefStore(mock));

        StorageManager sm = new StorageManager(new SharedPreferencesPrefStore(mock));
        JSONObject progress = sm.readProgress();
        JSONObject st = progress.getJSONArray("titleStates").getJSONObject(0).getJSONObject("state");
        check("conflict: flag preserved in progress_v1", st.optBoolean("conflict", false));
        check("conflict: both watchStatus candidates",
                st.getJSONArray("watchStatusCandidates").toString().contains("watching")
                        && st.getJSONArray("watchStatusCandidates").toString().contains("completed"));
        check("conflict: both rating candidates",
                st.getJSONArray("ratingCandidates").toString().contains("9")
                        && st.getJSONArray("ratingCandidates").toString().contains("4"));
        // Store API не молча выбирает max/newest: watchStatus не выбран
        check("conflict: Store.getWatchStatus не молча выбран (пусто)",
                "".equals(Store.getWatchStatus("/pages/c/")));
        StoreFacade.HomeSnapshot snapshot = StoreFacade.homeFrom(new SharedPreferencesPrefStore(mock));
        check("conflict: snapshot lookup matches storage lookup",
                (StoreFacade.conflictForUrl(snapshot, "/pages/c/") == null)
                        == (StoreFacade.conflictForUrl(mock, "/pages/c/") == null));
    }

    private static void testHomeSnapshotCache() throws Exception {
        MockSharedPreferences mock = committedMock();
        SharedPreferencesPrefStore store = new SharedPreferencesPrefStore(mock);
        StoreFacade.HomeSnapshot first = StoreFacade.homeFrom(store);
        check("snapshot cache: initial snapshot loaded", first != null && first.library.size() == 1);
        check("snapshot cache: unchanged raw values reuse projection",
                first == StoreFacade.homeFrom(store));

        Store.setRating(anime("/pages/a/", "A"), 10);
        StoreFacade.HomeSnapshot changed = StoreFacade.homeFrom(store);
        check("snapshot cache: mutation invalidates projection", changed != first);
        check("snapshot cache: invalidated projection contains new value",
                changed != null && changed.library.get(0).rating == 10);
        check("snapshot cache: new projection is reused while unchanged",
                changed == StoreFacade.homeFrom(store));

        MockSharedPreferences other = committedMock();
        other.putRaw(StorageManager.KEY_TITLES, mock.rawString(StorageManager.KEY_TITLES));
        other.putRaw(StorageManager.KEY_PROGRESS, mock.rawString(StorageManager.KEY_PROGRESS));
        StoreFacade.HomeSnapshot otherSnapshot = StoreFacade.homeFrom(
                new SharedPreferencesPrefStore(other));
        check("snapshot cache: storage identity prevents cross-file reuse",
                otherSnapshot != changed);
    }

    // ---------------------------------------------------------- backup

    private static void testBackupCompatibility() throws Exception {
        // явный v1 export в COMMITTED режиме -> совместимость со старым форматом
        MockSharedPreferences mock = committedMock();
        JSONObject backup = Store.exportBackupV1();
        check("backup: format", "myanimeworld.backup".equals(backup.optString("format", "")));
        check("backup: version 1", backup.optInt("version", -1) == 1);
        check("backup: has favorites/library/history",
                backup.has("favorites") && backup.has("library") && backup.has("history"));
        check("backup: favorites from NEW structure",
                backup.getJSONArray("favorites").length() == 1);
        // checksum валиден по каноническому Store-алгоритму
        JSONObject copy = new JSONObject(backup.toString());
        String checksum = copy.optString("checksum", "");
        copy.remove("checksum");
        check("backup: checksum valid", Store.sha256Hex(Store.canonicalJson(copy)).equals(checksum));

        // import в fallback-режим: старые ключи восстанавливаются
        MockSharedPreferences mock2 = newMock();
        Store.importBackup(backup.toString());
        check("backup import (fallback): favorites restored", Store.favorites().size() == 1);
        check("backup import (fallback): library restored", Store.library().size() == 1);

        // import в COMMITTED режиме: новая структура перестраивается из бэкапа
        MockSharedPreferences mock3 = committedMock();
        Store.importBackup(backup.toString());
        check("backup import (committed): state COMMITTED again",
                StoreFacade.active(mock3));
        check("backup import (committed): favorites via NEW structure",
                Store.favorites().size() == 1 && Store.isFavorite("/pages/a/"));
    }

    // ---------------------------------------------------------- downloads

    private static void testDownloadsUnaffected() throws Exception {
        MockSharedPreferences mock = committedMock();
        String favBefore = mock.rawString("favorites");
        DownloadItem item = new DownloadItem(1, "/pages/a/", "A", "", 1, "Серия 1", "501",
                "https://download.animehubadmin.ru/videos/100/501.mp4");
        item.state = DownloadItem.DOWNLOADING;
        List<DownloadItem> list = new java.util.ArrayList<DownloadItem>();
        list.add(item);
        Store.saveDownloads(list);
        check("downloads: written to OLD downloads key (only place)",
                mock.rawString("downloads") != null && mock.rawString("downloads").contains("501"));
        check("downloads: downloads() reads them back", Store.downloads().size() == 1);
        check("downloads: no double write to favorites/library",
                favBefore.equals(mock.rawString("favorites"))
                        && mock.rawString("library_v1") != null);
    }

    // ---------------------------------------------------------- search history

    private static void testSearchHistoryAtomicReplace() throws Exception {
        MockSharedPreferences mock = newMock();
        Store.saveSearchHistory(Arrays.asList("B", "A"));
        check("search history: atomic replace preserves newest-first order",
                Store.searchHistory().equals(Arrays.asList("B", "A")));
        check("search history: persisted JSON contains both entries",
                mock.rawString("search_history_v1") != null
                        && mock.rawString("search_history_v1").contains("B")
                        && mock.rawString("search_history_v1").contains("A"));
        Store.addSearchHistory("C");
        check("search history: add keeps existing entries",
                Store.searchHistory().equals(Arrays.asList("C", "B", "A")));
        Store.saveSearchHistory(Arrays.asList("B", "A"));
        check("search history: replace does not append stale entries",
                Store.searchHistory().equals(Arrays.asList("B", "A")));
    }

    // ---------------------------------------------------------- errors

    private static void testStorageErrorsPredictable() throws Exception {
        MockSharedPreferences mock = committedMock();
        // повреждённые новые данные при COMMITTED -> predictable empty, не краш
        mock.putRaw(StorageManager.KEY_TITLES, "garbage{{{");
        check("error: favorites() on corrupted titles_v1 -> empty, no crash",
                Store.favorites().isEmpty());
        // фасад самовосстанавливается: запись перестраивает структуру, без краша,
        // старые ключи не трогаются
        String favBefore = mock.rawString("favorites");
        boolean noCrash = true;
        try {
            Store.toggleFavorite(anime("/pages/x/", "X"));
        } catch (Throwable t) {
            noCrash = false;
        }
        check("error: toggleFavorite on corrupted state -> no crash", noCrash);
        check("error: old favorites key untouched after corrupted-state write",
                favBefore.equals(mock.rawString("favorites")));

        // сбой commit -> false, без краша и без частичной записи
        MockSharedPreferences mock2 = committedMock();
        mock2.setFailNextCommits(1);
        check("error: toggleFavorite on commit failure -> false, no crash",
                !Store.toggleFavorite(anime("/pages/y/", "Y")));
        check("error: old keys untouched after failed commit",
                mock2.rawString("favorites") != null);
    }

    // ---------------------------------------------------------- helpers

    private static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }
}
