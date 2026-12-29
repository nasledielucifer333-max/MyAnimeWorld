package com.myanimeworld.app.storage;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Unit-тесты миграции ЭТАПА I.2 (Storage + Legacy Migration).
 * Обязательные сценарии: успешная миграция + re-run, прерывания (до записи /
 * во время подготовки / во время фиксации), повреждённые исходные и подготовленные
 * данные, конфликтующие записи, пустое/частичное/большое хранилище, параллельный
 * вызов, восстановление после неудачи, доказательство отсутствия частичной активации.
 *
 * Plain-Java runner. Запуск: java com.myanimeworld.app.storage.MigrationTests
 */
public final class MigrationTests {
    private static int passed = 0;
    private static int failed = 0;

    // legacy ключи (имена как в Store.java)
    private static final String K_FAVORITES = "favorites";
    private static final String K_HISTORY = "history";
    private static final String K_LIBRARY = "library_v1";
    private static final String K_DOWNLOADS = "downloads";
    private static final String K_NOTIFY_MUTED = "notify_muted_urls";

    public static void main(String[] args) throws Exception {
        testSuccessfulMigrationAndRerun();
        testEmptyStorage();
        testPartiallyFilledStorage();
        testLargeStorage();
        testConflictingRecords();
        testCorruptedSourceData();
        testCorruptedPreparedData();
        testInterruptionDuringPreparation();
        testInterruptionDuringCommitAndRecovery();
        testNoPartialActivation();
        testParallelInvocation();
        testOldKeysUntouchedAndDownloadsNotMoved();
        testMergedEpisodeValues(); // замечание Секретаря I.2 п. 4.1.4: конкретные merged values

        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    // ---------------------------------------------------------- helpers

    /** LibraryEntry-подобный JSON (ключи library_v1). */
    private static JSONObject libEntry(String url, String title, String watchStatus, int rating,
                                       String lastSid, long posMs, long durMs, long updatedTs) throws Exception {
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
            JSONArray ws = new JSONArray();
            ws.put(lastSid);
            o.put("watchedSids", ws);
        }
        o.put("addedTs", 10);
        o.put("updatedTs", updatedTs);
        return o;
    }

    /** Anime-подобный JSON (ключи favorites). */
    private static JSONObject favEntry(String url, String title) throws Exception {
        JSONObject o = new JSONObject();
        o.put("url", url);
        o.put("title", title);
        return o;
    }

    /** HistoryEntry-подобный JSON (ключи history: sid/posMs/durMs/ts). */
    private static JSONObject histEntry(String url, String title, String sid, long posMs, long durMs, long ts) throws Exception {
        JSONObject o = new JSONObject();
        o.put("url", url);
        o.put("title", title);
        o.put("sid", sid);
        o.put("posMs", posMs);
        o.put("durMs", durMs);
        o.put("ts", ts);
        return o;
    }

    private static InMemoryPrefStore storeWithLegacy(JSONArray library, JSONArray favorites,
                                                     JSONArray history, JSONArray downloads) {
        InMemoryPrefStore s = new InMemoryPrefStore();
        if (library != null) s.putRaw(K_LIBRARY, library.toString());
        if (favorites != null) s.putRaw(K_FAVORITES, favorites.toString());
        if (history != null) s.putRaw(K_HISTORY, history.toString());
        if (downloads != null) s.putRaw(K_DOWNLOADS, downloads.toString());
        return s;
    }

    // ---------------------------------------------------------- сценарии

    private static void testSuccessfulMigrationAndRerun() throws Exception {
        JSONArray lib = new JSONArray().put(libEntry("/pages/a/", "A", "watching", 8, "501", 60000, 1500000, 100));
        JSONArray fav = new JSONArray().put(favEntry("/pages/a/", "A")).put(favEntry("/pages/b/", "B"));
        JSONArray hist = new JSONArray().put(histEntry("/pages/a/", "A", "501", 70000, 1500000, 120));
        JSONArray dl = new JSONArray();
        JSONObject item = new JSONObject();
        item.put("titleKey", "/pages/a/");
        item.put("sid", "501");
        dl.put(item);
        InMemoryPrefStore store = storeWithLegacy(lib, fav, hist, dl);

        MigrationManager.MigrationResult r = MigrationManager.migrate(store);
        check("migration success", r.success && !r.alreadyCommitted);
        check("state COMMITTED", r.state.equals(StorageManager.STATE_COMMITTED));
        check("titles count = 2 (a merged, b)", r.titlesCount == 2);

        StorageManager sm = new StorageManager(store);
        check("new structure active", sm.isActive());
        JSONObject titles = sm.readTitles();
        check("titles_v1 readable when active", titles != null && titles.getJSONArray("titles").length() == 2);
        check("aliasMap present", titles.getJSONObject("aliasMap").has("/pages/a/"));
        JSONObject progress = sm.readProgress();
        check("progress titleStates", progress.getJSONArray("titleStates").length() == 2);
        check("episode states from library+history merged per-source",
                progress.getJSONArray("episodeStates").length() >= 1);
        JSONObject legacyMap = sm.readLegacyMap();
        check("legacy_map byLegacyKey for download",
                legacyMap.getJSONObject("byLegacyKey").has("/pages/a/"));

        // favorite merged из favorites
        JSONArray states = progress.getJSONArray("titleStates");
        boolean favA = false;
        for (int i = 0; i < states.length(); i++) {
            JSONObject st = states.getJSONObject(i).getJSONObject("state");
            if (st.optString("titleId").startsWith("t") && st.optBoolean("favorite", false)
                    && st.optString("watchStatus", "").equals("watching")) favA = true;
        }
        check("favorite merged with library state", favA);

        // повторный запуск — no-op, без дублей
        MigrationManager.MigrationResult r2 = MigrationManager.migrate(store);
        check("re-run alreadyCommitted no-op", r2.alreadyCommitted && r2.success);
        check("no duplicates after re-run",
                sm.readTitles().getJSONArray("titles").length() == 2);
    }

    private static void testEmptyStorage() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        MigrationManager.MigrationResult r = MigrationManager.migrate(store);
        check("empty storage migrates successfully", r.success && r.titlesCount == 0);
        StorageManager sm = new StorageManager(store);
        check("empty structure active with 0 titles",
                sm.isActive() && sm.readTitles().getJSONArray("titles").length() == 0);
        check("re-run on empty storage no-op", MigrationManager.migrate(store).alreadyCommitted);
    }

    private static void testPartiallyFilledStorage() throws Exception {
        // только library_v1, остальных legacy ключей нет
        InMemoryPrefStore store = new InMemoryPrefStore();
        store.putRaw(K_LIBRARY, new JSONArray().put(libEntry("/pages/p/", "P", "planned", 0, "", 0, 0, 5)).toString());
        MigrationManager.MigrationResult r = MigrationManager.migrate(store);
        check("partially filled storage migrates", r.success && r.titlesCount == 1);
        check("no episode states without sid", r.episodeStatesCount == 0);
    }

    private static void testLargeStorage() throws Exception {
        JSONArray lib = new JSONArray();
        JSONArray fav = new JSONArray();
        JSONArray hist = new JSONArray();
        for (int i = 0; i < 2000; i++) {
            lib.put(libEntry("/pages/t" + i + "/", "T" + i, "watching", (i % 10) + 1,
                    "sid" + i, Math.min(1000L * i, 50000L), 100000, i));
        }
        for (int i = 0; i < 500; i++) fav.put(favEntry("/pages/t" + i + "/", "T" + i));
        for (int i = 0; i < 200; i++) hist.put(histEntry("/pages/t" + i + "/", "T" + i, "sid" + i, 500, 100000, i + 1));
        InMemoryPrefStore store = storeWithLegacy(lib, fav, hist, null);
        long t0 = System.currentTimeMillis();
        MigrationManager.MigrationResult r = MigrationManager.migrate(store);
        long dt = System.currentTimeMillis() - t0;
        check("large storage (2000) migrates", r.success && r.titlesCount == 2000);
        check("large storage no duplicates after favorites/history merge",
                new StorageManager(store).readTitles().getJSONArray("titles").length() == 2000);
        System.out.println("   (large migration took " + dt + " ms)");
        check("re-run large storage no-op", MigrationManager.migrate(store).alreadyCommitted);
    }

    private static void testConflictingRecords() throws Exception {
        // один и тот же url дважды в library с РАЗЛИЧНЫМИ статусом/оценкой
        JSONArray lib = new JSONArray()
                .put(libEntry("/pages/c/", "C", "watching", 9, "", 0, 0, 100))
                .put(libEntry("/pages/c/", "C", "completed", 4, "", 0, 0, 200));
        InMemoryPrefStore store = storeWithLegacy(lib, null, null, null);
        MigrationManager.MigrationResult r = MigrationManager.migrate(store);
        check("conflicting records migrate without data loss", r.success && r.titlesCount == 1);

        JSONObject progress = new StorageManager(store).readProgress();
        JSONObject st = progress.getJSONArray("titleStates").getJSONObject(0).getJSONObject("state");
        check("conflict flag preserved (not silently resolved)", st.optBoolean("conflict", false));
        JSONArray fields = st.getJSONArray("conflictFields");
        check("conflict fields = watchStatus+rating",
                fields.toString().contains("watchStatus") && fields.toString().contains("rating"));
        check("both watchStatus candidates preserved",
                st.getJSONArray("watchStatusCandidates").toString().contains("watching")
                        && st.getJSONArray("watchStatusCandidates").toString().contains("completed"));
        check("both rating candidates preserved",
                st.getJSONArray("ratingCandidates").toString().contains("9")
                        && st.getJSONArray("ratingCandidates").toString().contains("4"));
    }

    private static void testCorruptedSourceData() {
        InMemoryPrefStore store = new InMemoryPrefStore();
        store.putRaw(K_LIBRARY, "{not valid json at all");
        MigrationManager.MigrationResult r = MigrationManager.migrate(store);
        check("corrupted source -> FAILED", !r.success);
        check("state FAILED after corrupted source",
                new StorageManager(store).getMigrationState().equals(StorageManager.STATE_FAILED));
        check("no new keys written on corrupted source",
                store.getString(StorageManager.KEY_TITLES, null) == null);
        check("old corrupted key untouched",
                store.getString(K_LIBRARY, null).equals("{not valid json at all"));
    }

    private static void testCorruptedPreparedData() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        store.putRaw(K_LIBRARY, new JSONArray().put(libEntry("/pages/x/", "X", "watching", 5, "", 0, 0, 1)).toString());
        // подготовленные данные от прошлой неудачной попытки: мусор + FAILED
        store.putRaw(StorageManager.KEY_TITLES, "garbage{{{");
        store.putRaw(StorageManager.KEY_MIGRATION_STATE, StorageManager.STATE_FAILED);
        MigrationManager.MigrationResult r = MigrationManager.migrate(store);
        check("re-run after corrupted prepared data succeeds", r.success);
        JSONObject titles = new StorageManager(store).readTitles();
        check("prepared data rebuilt valid",
                titles != null && titles.getJSONArray("titles").length() == 1);
    }

    private static void testInterruptionDuringPreparation() throws Exception {
        // запись с rating=99 проходит чтение, но падает на валидации при подготовке
        JSONObject bad = libEntry("/pages/bad/", "Bad", "watching", 99, "", 0, 0, 1);
        InMemoryPrefStore store = storeWithLegacy(new JSONArray().put(bad), null, null, null);
        MigrationManager.MigrationResult r = MigrationManager.migrate(store);
        check("interruption during preparation -> not success", !r.success);
        check("state FAILED during preparation",
                new StorageManager(store).getMigrationState().equals(StorageManager.STATE_FAILED));
        check("no partial new data during preparation",
                store.getString(StorageManager.KEY_TITLES, null) == null
                        && store.getString(StorageManager.KEY_PROGRESS, null) == null);
        check("old data intact during preparation", store.contains(K_LIBRARY));
    }

    private static void testInterruptionDuringCommitAndRecovery() throws Exception {
        InMemoryPrefStore store = storeWithLegacy(
                new JSONArray().put(libEntry("/pages/k/", "K", "watching", 5, "", 0, 0, 1)), null, null, null);
        // сбой ровно во время атомарной фиксации (commitMigration)
        store.setFailNextCommits(3); // PREPARING ok? нет: первый commit — PREPARING... считаем вызовы
        // PREPARING(1) RUNNING(2) commitMigration(3) -> падает фиксация
        MigrationManager.MigrationResult r = MigrationManager.migrate(store);
        check("interruption during commit -> not success", !r.success);
        StorageManager sm = new StorageManager(store);
        check("not active after failed commit", !sm.isActive());
        check("no partial activation of new structure", sm.readTitles() == null && sm.readProgress() == null);
        check("old data intact after failed commit", store.contains(K_LIBRARY));

        // восстановление: повторный запуск без сбоев
        MigrationManager.MigrationResult r2 = MigrationManager.migrate(store);
        check("recovery after failure succeeds", r2.success && !r2.alreadyCommitted);
        check("active after recovery", sm.isActive() && sm.readTitles() != null);
        check("no duplicates after recovery", sm.readTitles().getJSONArray("titles").length() == 1);
    }

    private static void testNoPartialActivation() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        StorageManager sm = new StorageManager(store);
        // вручную записываем «готовые» новые данные БЕЗ флага COMMITTED
        JSONObject fake = new JSONObject();
        fake.put("schema", 1);
        fake.put("titles", new JSONArray());
        store.putRaw(StorageManager.KEY_TITLES, fake.toString());
        store.putRaw(StorageManager.KEY_MIGRATION_STATE, StorageManager.STATE_RUNNING); // сброшенный RUNNING
        check("data present but NOT active without COMMITTED", sm.readTitles() == null);
        check("state RUNNING does not activate", !sm.isActive());

        // миграция завершает структуру атомарно
        store.putRaw(K_LIBRARY, new JSONArray().put(libEntry("/pages/z/", "Z", "watching", 5, "", 0, 0, 1)).toString());
        MigrationManager.MigrationResult r = MigrationManager.migrate(store);
        check("migration from interrupted RUNNING state succeeds", r.success);
        check("active only after atomic commit", sm.isActive() && sm.readTitles() != null);
    }

    private static void testParallelInvocation() throws Exception {
        final InMemoryPrefStore store = storeWithLegacy(
                new JSONArray().put(libEntry("/pages/par/", "Par", "watching", 5, "", 0, 0, 1)), null, null, null);
        final MigrationManager.MigrationResult[] results = new MigrationManager.MigrationResult[2];
        Thread t1 = new Thread(new Runnable() {
            @Override public void run() { results[0] = MigrationManager.migrate(store); }
        });
        Thread t2 = new Thread(new Runnable() {
            @Override public void run() { results[1] = MigrationManager.migrate(store); }
        });
        t1.start(); t2.start();
        t1.join(); t2.join();
        check("parallel: both succeeded", results[0].success && results[1].success);
        check("parallel: exactly one did the work (other no-op)",
                (results[0].alreadyCommitted ? 1 : 0) + (results[1].alreadyCommitted ? 1 : 0) == 1);
        StorageManager sm = new StorageManager(store);
        check("parallel: no duplicates", sm.readTitles().getJSONArray("titles").length() == 1);
        check("parallel: state COMMITTED", sm.isActive());
    }

    private static void testOldKeysUntouchedAndDownloadsNotMoved() throws Exception {
        JSONArray lib = new JSONArray().put(libEntry("/pages/d/", "D", "watching", 7, "901", 100, 200, 10));
        JSONArray dl = new JSONArray();
        JSONObject item = new JSONObject();
        item.put("titleKey", "/pages/d/");
        item.put("sid", "901");
        item.put("state", 3);
        dl.put(item);
        InMemoryPrefStore store = storeWithLegacy(lib, null, null, dl);
        String libBefore = store.getString(K_LIBRARY, null);
        String dlBefore = store.getString(K_DOWNLOADS, null);

        MigrationManager.MigrationResult r = MigrationManager.migrate(store);
        check("migration with downloads success", r.success);
        check("old library key NOT modified", store.getString(K_LIBRARY, null).equals(libBefore));
        check("old downloads key NOT modified (files not moved/renamed)",
                store.getString(K_DOWNLOADS, null).equals(dlBefore));
        JSONObject legacyMap = new StorageManager(store).readLegacyMap();
        check("download mapped in legacy_map",
                legacyMap.getJSONObject("byLegacyKey").has("/pages/d/"));
        check("notifyMuted preserved in legacy_map",
                legacyMap.has("notifyMutedUrls"));
    }

    // ---------------------------------------------------------- helpers

    /**
     * Замечание Секретаря I.2 (п. 4.1.4): проверка конкретных merged episode values.
     * library: sid=501, pos=60000, ts=100, watchedSids=[501];
     * history: sid=501, pos=70000, ts=120 (новее).
     * Ожидается ОДНА per-source запись: watched=true (union), positionMs=70000 (свежее ts).
     */
    private static void testMergedEpisodeValues() throws Exception {
        JSONArray lib = new JSONArray().put(libEntry("/pages/m/", "M", "watching", 5, "501", 60000, 1500000, 100));
        JSONArray hist = new JSONArray().put(histEntry("/pages/m/", "M", "501", 70000, 1500000, 120));
        InMemoryPrefStore store = storeWithLegacy(lib, null, hist, null);
        MigrationManager.MigrationResult r = MigrationManager.migrate(store);
        check("merged episode values: migration success", r.success);

        JSONObject progress = new StorageManager(store).readProgress();
        JSONArray eps = progress.getJSONArray("episodeStates");
        check("merged episode values: exactly one per-source state", eps.length() == 1);
        JSONObject st = eps.getJSONObject(0).getJSONObject("state");
        check("merged episode values: sid preserved", st.optString("sid", "").equals("501"));
        check("merged episode values: watched=union(true)", st.optBoolean("watched", false));
        check("merged episode values: position from newer ts (70000)",
                st.optLong("positionMs", -1) == 70000L);
        check("merged episode values: duration preserved", st.optLong("durationMs", -1) == 1500000L);
        check("merged episode values: ts = max(100,120)", st.optLong("updatedTs", -1) == 120L);
        check("merged episode values: source binding present",
                !st.optString("sourceEntryId", "").isEmpty() && !st.optString("episodeId", "").isEmpty());
    }

    private static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }
}
