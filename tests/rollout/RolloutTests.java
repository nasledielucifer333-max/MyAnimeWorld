package com.myanimeworld.app;

import com.myanimeworld.app.storage.InMemoryPrefStore;
import com.myanimeworld.app.storage.MigrationManager;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Set;

/** Rollout tests (I.8): flags, staged batches, monitoring, rollback and atomic failures. */
public final class RolloutTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testFeatureFlagAndFacadeToggle();
        testStagedMigrationAndIdempotency();
        testStagedMatchesFullWithAliasesAndDownloads();
        testMonitoringCollection();
        testRollbackAndDisabledFlag();
        testRollbackProjectsCanonicalChanges();
        testFailuresAreAtomic();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static JSONObject entry(int i) throws Exception {
        JSONObject o = new JSONObject();
        o.put("url", "/pages/title-" + i + "/");
        o.put("title", "Title " + i);
        o.put("aid", 100 + i);
        o.put("season", "1");
        o.put("watchStatus", "watching");
        o.put("rating", (i % 9) + 1);
        o.put("lastSid", String.valueOf(500 + i));
        o.put("lastPosMs", 1000L * i);
        o.put("lastDurMs", 100000);
        o.put("watchedSids", new JSONArray().put(String.valueOf(500 + i)));
        o.put("addedTs", 10);
        o.put("updatedTs", 100 + i);
        return o;
    }

    private static InMemoryPrefStore storeWithTitles(int count) throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        JSONArray library = new JSONArray();
        for (int i = 0; i < count; i++) library.put(entry(i));
        store.putRaw("library_v1", library.toString());
        store.putRaw("favorites", "[]");
        store.putRaw("history", "[]");
        store.putRaw("downloads", "[]");
        store.putRaw("notify_muted_urls", "[]");
        return store;
    }

    private static InMemoryPrefStore richStore() throws Exception {
        InMemoryPrefStore store = storeWithTitles(2);
        JSONObject favorite = entry(0);
        store.putRaw("favorites", new JSONArray().put(favorite).toString());
        JSONObject history = entry(0);
        history.put("lastSid", "history-sid");
        history.put("lastPosMs", 70000);
        history.put("updatedTs", 200);
        store.putRaw("history", new JSONArray().put(history).toString());
        JSONObject download = new JSONObject();
        download.put("titleKey", "/pages/title-0/");
        download.put("sid", "500");
        store.putRaw("downloads", new JSONArray().put(download).toString());
        store.putRaw("notify_muted_urls", new JSONArray().put("/pages/muted/").toString());
        return store;
    }

    private static void testFeatureFlagAndFacadeToggle() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        check("flag: unknown fails closed", !FeatureFlags.isEnabled(store, "unknown"));
        check("flag: new model compatible default", FeatureFlags.isEnabled(store,
                FeatureFlags.NEW_MODEL, FeatureFlags.NEW_MODEL_DEFAULT));
        check("flag: disable persisted", FeatureFlags.setEnabled(store, FeatureFlags.NEW_MODEL, false)
                && !FeatureFlags.isEnabled(store, FeatureFlags.NEW_MODEL, true));
        check("flag: enable persisted", FeatureFlags.setEnabled(store, FeatureFlags.NEW_MODEL, true)
                && FeatureFlags.isEnabled(store, FeatureFlags.NEW_MODEL, false));
        check("flag: toggle", !FeatureFlags.toggle(store, FeatureFlags.NEW_MODEL, true)
                && FeatureFlags.toggle(store, FeatureFlags.NEW_MODEL, false));

        MockSharedPreferences prefs = new MockSharedPreferences();
        SharedPreferencesPrefStore ps = new SharedPreferencesPrefStore(prefs);
        StorageManager sm = new StorageManager(ps);
        JSONObject titles = new JSONObject().put("schema", 1)
                .put("titles", new JSONArray()).put("aliasMap", new JSONObject());
        JSONObject progress = new JSONObject().put("schema", 1)
                .put("titleStates", new JSONArray()).put("episodeStates", new JSONArray());
        check("flag: test COMMITTED fixture", sm.commitMigration(titles, progress, new JSONObject()));
        check("flag: COMMITTED active by compatible default", StoreFacade.active(prefs));
        FeatureFlags.setEnabled(ps, FeatureFlags.NEW_MODEL, false);
        check("flag: disabling facade at runtime", !StoreFacade.active(prefs));
        FeatureFlags.setEnabled(ps, FeatureFlags.NEW_MODEL, true);
        check("flag: re-enabling facade at runtime", StoreFacade.active(prefs));
    }

    private static void testStagedMigrationAndIdempotency() throws Exception {
        InMemoryPrefStore store = storeWithTitles(5);
        String legacy = store.getString("library_v1", null);
        RolloutManager.RolloutResult r = RolloutManager.start(store, 2);
        check("staged: success", r.success);
        check("staged: 5 titles / batch size 2 -> 3 batches", r.totalBatches == 3
                && r.batchesCompleted == 3);
        check("staged: all titles migrated", r.titlesCount == 5);
        check("staged: COMMITTED", r.state.equals(StorageManager.STATE_COMMITTED)
                && new StorageManager(store).isCommitted());
        check("staged: legacy key unchanged", legacy.equals(store.getString("library_v1", null)));
        JSONObject titles = new StorageManager(store).readTitles();
        check("staged: canonical title count", titles.getJSONArray("titles").length() == 5);

        MigrationMonitor.Metrics metrics = new MigrationMonitor(store).snapshot();
        check("staged: monitor run success", metrics.successfulRuns == 1);
        check("staged: monitor batch count", metrics.batchesCompleted == 3
                && metrics.batchRecords.size() == 3);
        check("staged: monitor title/performance metrics", metrics.titlesMigrated == 5
                && metrics.totalDurationMs >= 0 && metrics.lastDurationMs >= 0);

        InMemoryPrefStore full = storeWithTitles(5);
        MigrationManager.MigrationResult fullResult = MigrationManager.migrate(full);
        check("staged: full migration fixture success", fullResult.success);
        check("staged: same title ids as full I.2 migration", titleIds(new StorageManager(store).readTitles())
                .equals(titleIds(new StorageManager(full).readTitles())));
        check("staged: same episode bindings as full I.2 migration", episodeBindings(new StorageManager(store).readProgress())
                .equals(episodeBindings(new StorageManager(full).readProgress())));

        RolloutManager.RolloutResult again = RolloutManager.start(store, 2);
        check("staged: re-run is idempotent", again.success && again.alreadyCommitted);
        check("staged: re-run does not duplicate titles", new StorageManager(store).readTitles()
                .getJSONArray("titles").length() == 5);
    }

    private static void testStagedMatchesFullWithAliasesAndDownloads() throws Exception {
        InMemoryPrefStore staged = richStore();
        InMemoryPrefStore full = richStore();
        RolloutManager.RolloutResult stagedResult = RolloutManager.start(staged, 1);
        MigrationManager.MigrationResult fullResult = MigrationManager.migrate(full);
        check("rich staged: success", stagedResult.success);
        check("rich full: success", fullResult.success);
        StorageManager stagedSm = new StorageManager(staged);
        StorageManager fullSm = new StorageManager(full);
        check("rich staged: same titles", titleIds(stagedSm.readTitles()).equals(titleIds(fullSm.readTitles())));
        check("rich staged: same episode bindings", episodeBindings(stagedSm.readProgress())
                .equals(episodeBindings(fullSm.readProgress())));
        JSONObject stagedMap = stagedSm.readLegacyMap();
        JSONObject fullMap = fullSm.readLegacyMap();
        check("rich staged: legacy URL aliases preserved", stagedMap.optJSONObject("byLegacyUrl").toString()
                .equals(fullMap.optJSONObject("byLegacyUrl").toString()));
        check("rich staged: download mapping preserved", stagedMap.optJSONObject("byLegacyKey").toString()
                .equals(fullMap.optJSONObject("byLegacyKey").toString()));
        check("rich staged: mute list preserved", stagedMap.optJSONArray("notifyMutedUrls").toString()
                .equals(fullMap.optJSONArray("notifyMutedUrls").toString()));
        check("rich staged: legacy downloads untouched",
                staged.getString("downloads", null).equals(full.getString("downloads", null)));
    }

    private static Set<String> titleIds(JSONObject titles) throws Exception {
        Set<String> out = new HashSet<String>();
        JSONArray array = titles.getJSONArray("titles");
        for (int i = 0; i < array.length(); i++) {
            out.add(array.getJSONObject(i).getJSONObject("title").getString("id"));
        }
        return out;
    }

    private static Set<String> episodeBindings(JSONObject progress) throws Exception {
        Set<String> out = new HashSet<String>();
        JSONArray array = progress.getJSONArray("episodeStates");
        for (int i = 0; i < array.length(); i++) {
            JSONObject state = array.getJSONObject(i).getJSONObject("state");
            out.add(state.getString("episodeId") + "|" + state.getString("sourceEntryId")
                    + "|" + state.getString("sid"));
        }
        return out;
    }

    private static void testMonitoringCollection() {
        InMemoryPrefStore store = new InMemoryPrefStore();
        MigrationMonitor monitor = new MigrationMonitor(store);
        monitor.runStarted(2);
        monitor.batchSucceeded(1, 2, 2, 3, 10);
        monitor.batchFailed(2, 2, "boom", 20);
        monitor.runFailed("boom", 30);
        MigrationMonitor.Metrics m = monitor.snapshot();
        check("monitor: run/failure counters", m.runs == 1 && m.failedRuns == 1);
        check("monitor: batch counters", m.batchesCompleted == 1 && m.batchesFailed == 1);
        check("monitor: migrated counts", m.titlesMigrated == 2 && m.episodeStatesMigrated == 3);
        check("monitor: error and performance", "boom".equals(m.lastError)
                && m.lastDurationMs == 30 && m.totalDurationMs == 30);
        check("monitor: batch records", m.batchRecords.size() == 2
                && m.batchRecords.get(0).success && !m.batchRecords.get(1).success);
        MigrationMonitor.Metrics reloaded = new MigrationMonitor(store).snapshot();
        check("monitor: metrics persisted", reloaded.failedRuns == 1
                && reloaded.batchRecords.size() == 2 && "boom".equals(reloaded.lastError));
        reloaded = new MigrationMonitor(store).snapshot();
        monitor.rollback();
        check("monitor: rollback metric", new MigrationMonitor(store).snapshot().rolledBackRuns == 1);
    }

    private static void testRollbackAndDisabledFlag() throws Exception {
        InMemoryPrefStore disabled = storeWithTitles(2);
        FeatureFlags.setEnabled(disabled, FeatureFlags.NEW_MODEL, false);
        String legacy = disabled.getString("library_v1", null);
        RolloutManager.RolloutResult skipped = RolloutManager.start(disabled, 1);
        check("rollout: disabled flag skips migration", skipped.skipped && skipped.success);
        check("rollout: disabled flag leaves legacy state", !new StorageManager(disabled).isCommitted()
                && legacy.equals(disabled.getString("library_v1", null)));

        InMemoryPrefStore store = storeWithTitles(2);
        check("rollback: fixture migrated", RolloutManager.start(store, 1).success);
        String canonical = store.getString(StorageManager.KEY_TITLES, null);
        legacy = store.getString("library_v1", null);
        RolloutManager.RolloutResult rollback = RolloutManager.rollback(store);
        check("rollback: succeeded", rollback.success && "ROLLED_BACK".equals(rollback.status));
        check("rollback: flag disabled", !FeatureFlags.isEnabled(store, FeatureFlags.NEW_MODEL, true));
        check("rollback: canonical retained", canonical.equals(store.getString(StorageManager.KEY_TITLES, null)));
        check("rollback: legacy keys retained", store.getString("favorites", null) != null
                && store.getString("history", null) != null
                && store.getString("library_v1", null) != null);
        check("rollback: state and metric", "ROLLED_BACK".equals(
                RolloutManager.rolloutState(store).optString("status", ""))
                && new MigrationMonitor(store).snapshot().rolledBackRuns == 1);
        check("rollback: re-enable possible", FeatureFlags.setEnabled(store, FeatureFlags.NEW_MODEL, true)
                && FeatureFlags.isEnabled(store, FeatureFlags.NEW_MODEL, false));
    }

    private static void useStorePrefs(MockSharedPreferences prefs) throws Exception {
        Field f = Store.class.getDeclaredField("prefs");
        f.setAccessible(true);
        f.set(null, prefs);
    }

    private static void testRollbackProjectsCanonicalChanges() throws Exception {
        MockSharedPreferences prefs = new MockSharedPreferences();
        prefs.putRaw("library_migrated_v1", Boolean.TRUE);
        prefs.putRaw("library_v1", new JSONArray().put(entry(0)).toString());
        prefs.putRaw("favorites", "[]");
        prefs.putRaw("history", "[]");
        prefs.putRaw("downloads", "[]");
        prefs.putRaw("notify_muted_urls", "[]");
        SharedPreferencesPrefStore ps = new SharedPreferencesPrefStore(prefs);
        check("rollback projection: fixture committed", MigrationManager.migrate(ps).success);

        Models.Anime a = new Models.Anime();
        a.url = "/pages/title-0/";
        a.title = "Title 0";
        a.aid = 100;
        StoreFacade.recordWatch(prefs, a, "newSid", "Новая серия", 0);
        StoreFacade.recordPosition(prefs, a.url, 123456, 200000);
        StoreFacade.setRating(prefs, a, 9);
        StoreFacade.markEpisodeWatched(prefs, a, "newSid", 0, true);
        StoreFacade.toggleFavorite(prefs, a);
        useStorePrefs(prefs);
        check("rollback projection: canonical change active", StoreFacade.active(prefs));

        RolloutManager.RolloutResult result = RolloutManager.rollback(ps);
        check("rollback projection: rollback succeeded", result.success);
        check("rollback projection: facade disabled", !StoreFacade.active(prefs));
        check("rollback projection: legacy library position", Store.getLibraryEntry(a.url).lastPosMs == 123456);
        check("rollback projection: legacy library rating", Store.getLibraryEntry(a.url).rating == 9);
        check("rollback projection: legacy watched sid", Store.getLibraryEntry(a.url).watchedSids.contains("newSid"));
        check("rollback projection: legacy history", Store.history().size() == 1
                && "newSid".equals(Store.history().get(0).sid)
                && Store.history().get(0).posMs == 123456);
        check("rollback projection: legacy favorites", Store.favorites().size() == 1);
        check("rollback projection: canonical keys retained", prefs.getString(StorageManager.KEY_TITLES, null) != null);
    }

    private static void testFailuresAreAtomic() throws Exception {
        InMemoryPrefStore malformed = storeWithTitles(2);
        malformed.putRaw("library_v1", "not-json");
        RolloutManager.RolloutResult bad = RolloutManager.start(malformed, 1);
        check("failure: malformed legacy rejected", !bad.success);
        check("failure: malformed legacy not activated", !new StorageManager(malformed).isCommitted()
                && malformed.getString(StorageManager.KEY_TITLES, null) == null);

        InMemoryPrefStore invalid = storeWithTitles(2);
        JSONArray library = new JSONArray(invalid.getString("library_v1", null));
        library.getJSONObject(0).put("rating", 99);
        invalid.putRaw("library_v1", library.toString());
        String invalidLegacy = invalid.getString("library_v1", null);
        RolloutManager.RolloutResult invalidResult = RolloutManager.start(invalid, 1);
        check("failure: invalid batch rejected", !invalidResult.success);
        check("failure: invalid batch not partially active", !new StorageManager(invalid).isCommitted()
                && invalid.getString(StorageManager.KEY_TITLES, null) == null
                && invalidLegacy.equals(invalid.getString("library_v1", null)));

        InMemoryPrefStore commitFailure = storeWithTitles(3);
        String legacy = commitFailure.getString("library_v1", null);
        commitFailure.setFailNextCommits(1);
        RolloutManager.RolloutResult commitResult = RolloutManager.start(commitFailure, 1);
        check("failure: final commit failure reported", !commitResult.success);
        check("failure: final commit is atomic", !new StorageManager(commitFailure).isCommitted()
                && commitFailure.getString(StorageManager.KEY_TITLES, null) == null
                && commitFailure.getString(StorageManager.KEY_PROGRESS, null) == null
                && legacy.equals(commitFailure.getString("library_v1", null)));

        MockSharedPreferences brokenCanonical = new MockSharedPreferences();
        SharedPreferencesPrefStore brokenPs = new SharedPreferencesPrefStore(brokenCanonical);
        StorageManager brokenSm = new StorageManager(brokenPs);
        JSONObject emptyTitles = new JSONObject().put("schema", 1)
                .put("titles", new JSONArray()).put("aliasMap", new JSONObject());
        JSONObject emptyProgress = new JSONObject().put("schema", 1)
                .put("titleStates", new JSONArray()).put("episodeStates", new JSONArray());
        brokenSm.commitMigration(emptyTitles, emptyProgress, new JSONObject());
        brokenCanonical.putRaw(StorageManager.KEY_TITLES, "garbage");
        FeatureFlags.setEnabled(brokenPs, FeatureFlags.NEW_MODEL, true);
        RolloutManager.RolloutResult rollbackFailure = RolloutManager.rollback(brokenPs);
        check("failure: rollback projection failure reported", !rollbackFailure.success);
        check("failure: rollback does not disable flag on projection error",
                FeatureFlags.isEnabled(brokenPs, FeatureFlags.NEW_MODEL, false));
        check("failure: rollback projection error state", "FAILED".equals(
                RolloutManager.rolloutState(brokenPs).optString("status", "")));
    }

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }
}
