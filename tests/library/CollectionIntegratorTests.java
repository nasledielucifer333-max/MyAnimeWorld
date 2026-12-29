package com.myanimeworld.app.library;

import com.myanimeworld.app.MockSharedPreferences;
import com.myanimeworld.app.Models;
import com.myanimeworld.app.Store;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSeason;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.models.SeasonKind;
import com.myanimeworld.app.models.TitleCodec;
import com.myanimeworld.app.models.UserStateCodec;
import com.myanimeworld.app.storage.MigrationManager;
import com.myanimeworld.app.storage.InMemoryPrefStore;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;
import com.myanimeworld.app.storage.StorageManager;
import com.myanimeworld.app.sync.ProgressSynchronizer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plain-JVM integration tests for Stage V.4 collection management. */
public final class CollectionIntegratorTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testLibraryRemovalPersistenceAndAtomicity();
        testRemoveByUrlAcrossSources();
        testFavoritesAndWatchStatuses();
        testReconcileAndOrphanDetection();
        testExternalManagerChangesAreVisible();
        testStoreIntegrationHooksFallback();
        testStoreIntegrationHooksCommitted();
        testStoreRemoveRollbackOnCollectionCommitFailure();
        testPartialV1BackupPreservesUnknownReferences();
        testBackupV1RoundTripAndOldBackup();
        testBackupV2RoundTrip();
        testOrphanPruningDuringRestore();
        testProgressSynchronizationAfterRestart();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static Models.Anime anime(String title, String url, String source) {
        Models.Anime anime = new Models.Anime();
        anime.title = title;
        anime.url = url;
        anime.source = source;
        return anime;
    }

    private static Models.LibraryEntry entry(Models.Anime anime, String status) {
        Models.LibraryEntry entry = new Models.LibraryEntry();
        entry.url = anime.url;
        entry.title = anime.title;
        entry.source = anime.source;
        entry.watchStatus = status;
        entry.addedTs = 1;
        entry.updatedTs = 1;
        return entry;
    }

    private static AnimeTitle canonical(String url) {
        String id = ModelIds.legacyTitleId("animakima", url);
        AnimeTitle title = new AnimeTitle(id, "Canonical");
        title.sourceEntries.add(new AnimeSourceEntry(
                ModelIds.sourceEntryId(id, "animakima", ""), id, "",
                "animakima", "", url));
        return title;
    }

    private static void useMock(MockSharedPreferences mock) throws Exception {
        Field field = Store.class.getDeclaredField("prefs");
        field.setAccessible(true);
        field.set(null, mock);
    }

    private static void testLibraryRemovalPersistenceAndAtomicity() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection first = manager.create("First", 100);
        Models.Anime a = anime("A", "/pages/a/", "animakima");
        Models.Anime b = anime("B", "/pages/b/", "animakima");
        manager.addTitle(first.id, a, 200);
        manager.addTitle(first.id, b, 200);
        LibraryCollection canonicalCollection = manager.create("Canonical", 100);
        AnimeTitle canonicalA = canonical(a.url);
        manager.addCanonicalTitle(canonicalCollection.id, canonicalA, 200);

        CollectionIntegrator integrator = new CollectionIntegrator(store);
        CollectionIntegrator.Result removed = integrator.removeLibraryTitle(entry(a, Models.WatchStatus.WATCHING));
        check("library removal: reports changed collections", removed.changed
                && removed.collectionsChanged == 2);
        check("library removal: legacy key removed, other title retained",
                !integrator.get(first.id).containsTitle(CollectionManager.titleKey(a))
                        && integrator.get(first.id).containsTitle(CollectionManager.titleKey(b)));
        check("library removal: deterministic canonical alias removed",
                integrator.get(canonicalCollection.id).titleKeys.isEmpty());

        CollectionIntegrator reloaded = new CollectionIntegrator(store);
        check("library removal: persists across restart",
                !reloaded.get(first.id).containsTitle(CollectionManager.titleKey(a))
                        && reloaded.get(first.id).containsTitle(CollectionManager.titleKey(b)));

        InMemoryPrefStore atomicStore = new InMemoryPrefStore();
        CollectionManager atomicManager = new CollectionManager(atomicStore);
        LibraryCollection atomicCollection = atomicManager.create("Atomic", 100);
        atomicManager.addTitle(atomicCollection.id, a, 200);
        CollectionIntegrator atomic = new CollectionIntegrator(atomicStore);
        atomicStore.setFailNextCommits(1);
        boolean failed = false;
        try {
            atomic.removeLibraryTitle(entry(a, Models.WatchStatus.WATCHING));
        } catch (IllegalStateException expected) {
            failed = true;
        }
        check("library removal: failed commit is atomic", failed
                && atomic.get(atomicCollection.id).containsTitle(CollectionManager.titleKey(a))
                && new CollectionIntegrator(atomicStore).get(atomicCollection.id)
                        .containsTitle(CollectionManager.titleKey(a)));
        check("library removal: retry succeeds", atomic.removeLibraryTitle(
                entry(a, Models.WatchStatus.WATCHING)).changed
                && atomic.get(atomicCollection.id).titleKeys.isEmpty());
    }

    private static void testRemoveByUrlAcrossSources() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection collection = manager.create("Sources", 100);
        Models.Anime alternate = anime("Alternate", "/pages/alternate/", "animego");
        manager.addTitle(collection.id, alternate, 200);
        CollectionIntegrator integrator = new CollectionIntegrator(store);
        check("library removal: URL removes alternate-source legacy key",
                integrator.removeLibraryTitleByUrl(alternate.url).changed
                        && integrator.get(collection.id).titleKeys.isEmpty());
    }

    private static void testFavoritesAndWatchStatuses() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection collection = manager.create("Favorites", 100);
        Models.Anime keep = anime("Keep", "/pages/keep/", "animakima");
        manager.addTitle(collection.id, keep, 200);
        CollectionIntegrator integrator = new CollectionIntegrator(store);
        Models.Anime favoriteA = anime("Favorite A", "/pages/fav-a/", "animakima");
        Models.Anime favoriteB = anime("Favorite B", "/pages/fav-b/", "animego");

        integrator.addFavorites(collection.id, Arrays.asList(favoriteA, favoriteB, favoriteA));
        LibraryCollection added = integrator.get(collection.id);
        check("favorites: additive sync preserves user membership and deduplicates",
                added.titleKeys.size() == 3 && added.containsTitle(CollectionManager.titleKey(keep))
                        && added.containsTitle(CollectionManager.titleKey(favoriteA))
                        && added.containsTitle(CollectionManager.titleKey(favoriteB)));
        integrator.syncFavorites(collection.id, Collections.singletonList(favoriteB));
        LibraryCollection mirrored = integrator.get(collection.id);
        check("favorites: explicit mirror has exactly favorite keys", mirrored.titleKeys.size() == 1
                && mirrored.containsTitle(CollectionManager.titleKey(favoriteB)));

        Models.LibraryEntry watching = entry(anime("W", "/pages/w/", "animakima"),
                Models.WatchStatus.WATCHING);
        Models.LibraryEntry planned = entry(anime("P", "/pages/p/", "animakima"),
                Models.WatchStatus.PLANNED);
        Models.LibraryEntry none = entry(anime("N", "/pages/n/", "animakima"),
                Models.WatchStatus.NONE);
        List<Models.LibraryEntry> library = Arrays.asList(watching, planned, none);
        check("statuses: filter preserves matching entries", Collections.singletonList(watching).equals(
                CollectionIntegrator.filterByWatchStatus(library, Models.WatchStatus.WATCHING)));
        Map<String, List<String>> byStatus = CollectionIntegrator.titleKeysByWatchStatus(library);
        check("statuses: projection includes empty status and legacy keys", byStatus.size() == 3
                && byStatus.get(Models.WatchStatus.WATCHING).equals(
                        Collections.singletonList(CollectionManager.titleKey(watching)))
                && byStatus.get(Models.WatchStatus.NONE).equals(
                        Collections.singletonList(CollectionManager.titleKey(none))));
    }

    private static void testReconcileAndOrphanDetection() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection collection = manager.create("Reconcile", 100);
        Models.Anime valid = anime("Valid", "/pages/valid/", "animakima");
        Models.Anime orphan = anime("Orphan", "/pages/orphan/", "animakima");
        manager.addTitleKeys(collection.id, Arrays.asList(
                CollectionManager.titleKey(valid), CollectionManager.titleKey(orphan)), 200);
        CollectionIntegrator integrator = new CollectionIntegrator(store);

        CollectionIntegrator.Result result = integrator.reconcile(
                Collections.singletonList(entry(valid, Models.WatchStatus.WATCHING)),
                Collections.<Models.Anime>emptyList(), Collections.<AnimeTitle>emptyList());
        check("reconcile: removes only references absent from snapshot", result.changed
                && integrator.get(collection.id).titleKeys.equals(
                        Collections.singletonList(CollectionManager.titleKey(valid))));
        Set<String> validKeys = new HashSet<String>(
                Collections.singletonList(CollectionManager.titleKey(valid)));
        check("orphans: pure check finds removed key", CollectionIntegrator.findOrphanedTitleKeys(
                integrator.list(), validKeys).isEmpty());

        check("reconcile: unknown snapshot is a no-op", !integrator.reconcile(null, null, null).changed);
    }

    private static void testExternalManagerChangesAreVisible() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection collection = manager.create("Live", 100);
        CollectionIntegrator integrator = new CollectionIntegrator(store);
        Models.Anime external = anime("External", "/pages/external/", "animakima");
        CollectionManager externalManager = new CollectionManager(store);
        externalManager.addTitle(collection.id, external, 200);
        check("integration: changes from CollectionManager are visible without restart",
                integrator.get(collection.id).containsTitle(CollectionManager.titleKey(external)));
    }

    private static void testStoreIntegrationHooksFallback() throws Exception {
        MockSharedPreferences prefs = new MockSharedPreferences();
        prefs.putRaw("library_migrated_v1", Boolean.TRUE);
        useMock(prefs);
        Models.Anime anime = anime("Store", "https://example.invalid/store/", "animakima");
        Store.setWatchStatus(anime, Models.WatchStatus.WATCHING);
        SharedPreferencesPrefStore prefStore = new SharedPreferencesPrefStore(prefs);
        CollectionManager manager = new CollectionManager(prefStore);
        LibraryCollection collection = manager.create("Store", 100);
        manager.addTitle(collection.id, anime, 200);

        JSONObject exported = Store.exportBackup();
        check("Store export: collections are included automatically",
                exported.optJSONObject(CollectionIntegrator.BACKUP_COLLECTIONS_KEY) != null
                        && CollectionIntegrator.readCollectionsFromBackup(exported).size() == 1);
        Store.removeFromLibrary(anime.url);
        check("Store remove: library entry is removed", Store.getLibraryEntry(anime.url) == null);
        check("Store remove: collections pruned and existing manager sees update",
                manager.get(collection.id).titleKeys.isEmpty());
        useMock(new MockSharedPreferences());
    }

    private static void testStoreIntegrationHooksCommitted() throws Exception {
        Models.Anime anime = anime("Committed", "https://example.invalid/committed/", "animakima");
        Models.LibraryEntry entry = entry(anime, Models.WatchStatus.WATCHING);
        MockSharedPreferences prefs = new MockSharedPreferences();
        prefs.putRaw("library_migrated_v1", Boolean.TRUE);
        prefs.putRaw("library_v1", new JSONArray().put(entry.toJson()).toString());
        prefs.putRaw("favorites", new JSONArray().toString());
        MigrationManager.MigrationResult migration = MigrationManager.migrate(
                new SharedPreferencesPrefStore(prefs));
        if (!migration.success) throw new Exception("migration failed: " + migration.error);
        useMock(prefs);
        SharedPreferencesPrefStore prefStore = new SharedPreferencesPrefStore(prefs);
        CollectionManager manager = new CollectionManager(prefStore);
        LibraryCollection collection = manager.create("Committed", 100);
        manager.addTitle(collection.id, anime, 200);

        JSONObject exported = Store.exportBackup();
        check("Store committed export: v2 includes collections", exported.optInt("version", -1) == 2
                && exported.optJSONObject(CollectionIntegrator.BACKUP_COLLECTIONS_KEY) != null
                && CollectionIntegrator.readCollectionsFromBackup(exported).size() == 1);
        Store.removeFromLibrary(anime.url);
        check("Store committed remove: canonical library and collections updated",
                Store.getLibraryEntry(anime.url) == null && manager.get(collection.id).titleKeys.isEmpty());
        useMock(new MockSharedPreferences());
    }

    private static void testStoreRemoveRollbackOnCollectionCommitFailure() throws Exception {
        assertStoreRemoveRollback(false);
        assertStoreRemoveRollback(true);
    }

    private static void assertStoreRemoveRollback(boolean committed) throws Exception {
        Models.Anime anime = anime("Rollback", "https://example.invalid/rollback-" + committed + "/", "animakima");
        MockSharedPreferences prefs = new MockSharedPreferences();
        prefs.putRaw("library_migrated_v1", Boolean.TRUE);
        useMock(prefs);
        if (committed) {
            Models.LibraryEntry entry = entry(anime, Models.WatchStatus.WATCHING);
            prefs.putRaw("library_v1", new JSONArray().put(entry.toJson()).toString());
            prefs.putRaw("favorites", new JSONArray().toString());
            MigrationManager.MigrationResult migration = MigrationManager.migrate(
                    new SharedPreferencesPrefStore(prefs));
            if (!migration.success) throw new Exception("migration failed: " + migration.error);
        } else {
            Store.setWatchStatus(anime, Models.WatchStatus.WATCHING);
        }
        SharedPreferencesPrefStore prefStore = new SharedPreferencesPrefStore(prefs);
        CollectionManager manager = new CollectionManager(prefStore);
        LibraryCollection collection = manager.create("Rollback", 100);
        manager.addTitle(collection.id, anime, 200);

        String libraryKey = committed ? StorageManager.KEY_TITLES : "library_v1";
        String libraryBefore = prefs.rawString(libraryKey);
        String progressBefore = committed ? prefs.rawString(StorageManager.KEY_PROGRESS) : null;
        String collectionsBefore = prefs.rawString(CollectionStore.STORAGE_KEY);
        prefs.setFailNextCommitsForKey(CollectionStore.STORAGE_KEY, 1);
        boolean threw = false;
        try {
            Store.removeFromLibrary(anime.url);
        } catch (RuntimeException expected) {
            threw = true;
        }
        String mode = committed ? "committed" : "fallback";
        check("transaction: " + mode + " collection failure is reported", threw);
        boolean libraryRestored = libraryBefore.equals(prefs.rawString(libraryKey))
                && (!committed || progressBefore.equals(prefs.rawString(StorageManager.KEY_PROGRESS)));
        check("transaction: " + mode + " library state is rolled back", libraryRestored
                && Store.getLibraryEntry(anime.url) != null);
        check("transaction: " + mode + " collection reference is rolled back",
                collectionsBefore.equals(prefs.rawString(CollectionStore.STORAGE_KEY))
                        && manager.get(collection.id).containsTitle(CollectionManager.titleKey(anime)));
        useMock(new MockSharedPreferences());
    }

    private static void testPartialV1BackupPreservesUnknownReferences() throws Exception {
        Models.Anime favorite = anime("Favorite", "https://example.invalid/favorite/", "animakima");
        Models.Anime libraryOnly = anime("Library only", "https://example.invalid/library-only/", "animakima");
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection collection = manager.create("Partial", 100);
        manager.addTitle(collection.id, libraryOnly, 200);
        AnimeTitle libraryTitle = canonical(libraryOnly.url);
        manager.addCanonicalTitle(collection.id, libraryTitle, 200);
        manager.addTitle(collection.id, favorite, 200);
        CollectionIntegrator source = new CollectionIntegrator(store);
        JSONObject base = new JSONObject();
        base.put("format", "myanimeworld.backup");
        base.put("version", 1);
        base.put("favorites", new JSONArray().put(favorite.toJson()));
        JSONObject augmented = source.exportBackup(base);

        CollectionIntegrator target = new CollectionIntegrator(new InMemoryPrefStore());
        CollectionIntegrator.RestoreResult result = target.restoreBackup(augmented);
        check("partial v1: unknown library and canonical references are preserved",
                result.collectionsPresent && result.removedTitleKeys.isEmpty()
                        && target.list().get(0).titleKeys.size() == 3
                        && target.list().get(0).containsTitle(CollectionManager.titleKey(libraryOnly))
                        && target.list().get(0).containsTitle(CollectionManager.titleKey(libraryTitle))
                        && target.list().get(0).containsTitle(CollectionManager.titleKey(favorite)));
        check("partial v1: restore reports that pruning was skipped", !result.warnings.isEmpty());
    }

    private static void testBackupV1RoundTripAndOldBackup() throws Exception {
        Models.Anime anime = anime("Backup", "https://example.invalid/backup/", "animakima");
        JSONObject base = backupV1(anime);
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection collection = manager.create("Backup", 100);
        manager.addTitle(collection.id, anime, 200);
        CollectionIntegrator source = new CollectionIntegrator(store);
        JSONObject augmented = source.exportBackup(base);
        check("backup v1: collections field and checksum added", augmented.optInt("version", -1) == 1
                && augmented.optJSONObject(CollectionIntegrator.BACKUP_COLLECTIONS_KEY) != null
                && augmented.optString("checksum", "").matches("[0-9a-f]{64}"));

        MockSharedPreferences targetPrefs = new MockSharedPreferences();
        useMock(targetPrefs);
        Store.importBackup(augmented.toString());
        CollectionIntegrator target = new CollectionIntegrator(
                new SharedPreferencesPrefStore(targetPrefs));
        CollectionIntegrator.RestoreResult restored = target.restoreBackup(augmented);
        check("backup v1: Store import accepts augmented checksum and collections restore",
                restored.collectionsPresent && restored.collectionsRestored == 1
                        && target.list().get(0).containsTitle(CollectionManager.titleKey(anime)));

        JSONObject oldBase = new JSONObject(base.toString());
        oldBase.remove(CollectionIntegrator.BACKUP_COLLECTIONS_KEY);
        oldBase.remove("checksum");
        CollectionIntegrator.RestoreResult old = target.restoreBackup(oldBase);
        check("backup v1: old backup without collections preserves current state",
                !old.collectionsPresent && target.list().size() == 1);
        useMock(new MockSharedPreferences());
    }

    private static void testBackupV2RoundTrip() throws Exception {
        AnimeTitle title = canonical("https://example.invalid/v2/");
        Models.Anime legacy = anime("V2", title.sourceEntries.get(0).url, "animakima");
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection collection = manager.create("V2", 100);
        manager.addCanonicalTitle(collection.id, title, 200);
        manager.addTitle(collection.id, legacy, 200);
        CollectionIntegrator source = new CollectionIntegrator(store);

        JSONObject base = new JSONObject();
        base.put("format", "myanimeworld.backup");
        base.put("version", 2);
        base.put("favorites", new JSONArray());
        base.put("history", new JSONArray());
        base.put("library", new JSONArray());
        base.put("titles", new JSONObject().put("schema", 1)
                .put("titles", new JSONArray().put(TitleCodec.encode(title)))
                .put("aliasMap", new JSONObject()));
        base.put("progress", new JSONObject().put("schema", 1)
                .put("titleStates", new JSONArray())
                .put("episodeStates", new JSONArray())
                .put("canonicalProgress", new JSONArray()));
        JSONObject augmented = source.exportBackup(base);

        MockSharedPreferences targetPrefs = new MockSharedPreferences();
        useMock(targetPrefs);
        Store.importBackup(augmented.toString());
        CollectionIntegrator target = new CollectionIntegrator(
                new SharedPreferencesPrefStore(targetPrefs));
        CollectionIntegrator.RestoreResult restored = target.restoreBackup(augmented);
        check("backup v2: Store import accepts canonical backup and both key forms survive",
                restored.collectionsPresent && restored.collectionsRestored == 1
                        && target.list().get(0).titleKeys.size() == 2
                        && target.list().get(0).containsTitle(CollectionManager.titleKey(title))
                        && target.list().get(0).containsTitle(CollectionManager.titleKey(legacy)));
        useMock(new MockSharedPreferences());
    }

    private static void testOrphanPruningDuringRestore() throws Exception {
        Models.Anime orphan = anime("Orphan", "https://example.invalid/orphan/", "animakima");
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection collection = manager.create("Orphan", 100);
        manager.addTitle(collection.id, orphan, 200);
        AnimeTitle orphanTitle = canonical(orphan.url);
        manager.addCanonicalTitle(collection.id, orphanTitle, 200);
        CollectionIntegrator source = new CollectionIntegrator(store);
        JSONObject base = new JSONObject();
        base.put("format", "myanimeworld.backup");
        base.put("version", 1);
        base.put("favorites", new JSONArray());
        base.put("history", new JSONArray());
        base.put("library", new JSONArray());
        JSONObject augmented = source.exportBackup(base);

        CollectionIntegrator target = new CollectionIntegrator(new InMemoryPrefStore());
        CollectionIntegrator.RestoreResult result = target.restoreBackup(augmented);
        check("restore: orphaned legacy and canonical references are pruned before commit",
                result.collectionsPresent
                        && result.removedTitleKeys.contains(CollectionManager.titleKey(orphan))
                        && result.removedTitleKeys.contains(CollectionManager.titleKey(orphanTitle))
                        && target.list().get(0).titleKeys.isEmpty());
    }

    private static JSONObject backupV1(Models.Anime anime) throws Exception {
        MockSharedPreferences prefs = new MockSharedPreferences();
        Models.LibraryEntry entry = entry(anime, Models.WatchStatus.WATCHING);
        prefs.putRaw("favorites", new JSONArray().put(anime.toJson()).toString());
        prefs.putRaw("library_v1", new JSONArray().put(entry.toJson()).toString());
        useMock(prefs);
        return Store.exportBackup();
    }

    private static void testProgressSynchronizationAfterRestart() throws Exception {
        ProgressFixture fixture = progressFixture();
        CollectionIntegrator integrator = new CollectionIntegrator(fixture.store);
        ProgressSynchronizer.Result first = integrator.synchronizeProgress();
        check("progress: Stage II startup synchronization succeeds", first.success
                && first.titlesSynchronized == 1);
        JSONArray canonical = fixture.sm.readProgress().optJSONArray("canonicalProgress");
        check("progress: canonical aggregate and per-source position are preserved", canonical != null
                && canonical.length() == 1 && fixture.sm.readEpisodeStates().size() == 1
                && fixture.sm.readEpisodeStates().get(0).positionMs == 1000);

        CollectionIntegrator reloaded = new CollectionIntegrator(fixture.store);
        ProgressSynchronizer.Result second = reloaded.synchronizeProgress();
        check("progress: restart synchronization is idempotent", second.success && !second.changed);
    }

    private static ProgressFixture progressFixture() throws Exception {
        ProgressFixture fixture = new ProgressFixture();
        fixture.store = new InMemoryPrefStore();
        fixture.sm = new StorageManager(fixture.store);
        String titleId = ModelIds.legacyTitleId("animakima", "/pages/progress/");
        AnimeTitle title = new AnimeTitle(titleId, "Progress");
        title.userState.inLibrary = true;
        title.userState.watchStatus = Models.WatchStatus.WATCHING;
        String seasonId = ModelIds.seasonId(titleId, "1");
        AnimeSeason season = new AnimeSeason(seasonId, titleId, SeasonKind.SEASON, "1");
        season.number = 1;
        String sourceId = ModelIds.sourceEntryId(titleId, "animakima", "");
        AnimeSourceEntry source = new AnimeSourceEntry(sourceId, titleId, seasonId,
                "animakima", "", "/pages/progress/");
        source.episodeSids.add("501");
        title.sourceEntries.add(source);
        String episodeId = ModelIds.episodeId(seasonId, 1);
        AnimeEpisode episode = new AnimeEpisode(episodeId, seasonId, 1);
        episode.label = "Серия 1";
        episode.sourceRefs.add(new AnimeEpisodeRef(sourceId, "501", true));
        season.episodes.add(episode);
        title.seasons.add(season);
        fixture.title = title;
        fixture.episodeId = episodeId;
        fixture.sourceId = sourceId;

        JSONObject titles = new JSONObject().put("schema", 1)
                .put("titles", new JSONArray().put(TitleCodec.encode(title)))
                .put("aliasMap", new JSONObject());
        EpisodeUserState state = new EpisodeUserState(episodeId, sourceId, "501");
        state.watched = true;
        state.positionMs = 1000;
        state.durationMs = 2000;
        state.updatedTs = 10;
        JSONObject progress = new JSONObject().put("schema", 1)
                .put("titleStates", new JSONArray().put(UserStateCodec.encodeTitleUserState(title.userState)))
                .put("episodeStates", new JSONArray().put(UserStateCodec.encodeEpisodeUserState(state)))
                .put("canonicalProgress", new JSONArray());
        if (!fixture.sm.commitMigration(titles, progress, new JSONObject())) {
            throw new Exception("could not seed progress fixture");
        }
        return fixture;
    }

    private static final class ProgressFixture {
        InMemoryPrefStore store;
        StorageManager sm;
        AnimeTitle title;
        String episodeId;
        String sourceId;
    }

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("OK   " + name);
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }
}
