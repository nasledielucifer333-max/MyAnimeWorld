package com.myanimeworld.app.library;

import com.myanimeworld.app.Models;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.storage.InMemoryPrefStore;

import java.util.List;

/** Plain-JVM tests for collection CRUD, membership and transactional persistence. */
public final class CollectionManagerTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testCreateRenameDeleteAndPersistence();
        testMembershipAndTitleKeys();
        testBatchAddAtomicity();
        testReturnedCopiesAreIsolated();
        testFailedCreateRenameCommitAndRetry();
        testFailedMembershipAndDeleteCommitAndRetry();
        testCorruptStorageAndValidation();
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

    private static AnimeTitle canonical(String url) {
        return new AnimeTitle(ModelIds.legacyTitleId("animakima", url), "Canonical");
    }

    private static void testCreateRenameDeleteAndPersistence() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        check("create: initially empty", manager.list().isEmpty());
        LibraryCollection created = manager.create("  Favorites  ", 100);
        check("create: trimmed name and timestamps", "Favorites".equals(created.name)
                && created.createdTs == 100 && created.updatedTs == 100 && !created.id.isEmpty());
        boolean duplicateRejected = false;
        try {
            manager.create("favorites", 101);
        } catch (IllegalArgumentException expected) {
            duplicateRejected = true;
        }
        check("create: case-insensitive duplicate rejected", duplicateRejected && manager.list().size() == 1);

        LibraryCollection renamed = manager.rename(created.id, "Watch later", 200);
        check("rename: new name and monotonic timestamp", "Watch later".equals(renamed.name)
                && renamed.updatedTs == 200);
        CollectionManager reloaded = new CollectionManager(store);
        check("persistence: rename survives reload", "Watch later".equals(reloaded.get(created.id).name));
        LibraryCollection removed = reloaded.delete(created.id);
        check("delete: returns removed collection", removed != null && created.id.equals(removed.id));
        check("delete: persisted empty state", new CollectionManager(store).list().isEmpty());
    }

    private static void testMembershipAndTitleKeys() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection collection = manager.create("Collection", 100);
        Models.Anime legacy = anime("Legacy", "/pages/legacy/", "animego");
        manager.addTitle(collection.id, legacy, 200);
        manager.addTitle(collection.id, legacy, 300);
        AnimeTitle canonical = canonical("/pages/canonical/");
        manager.addCanonicalTitle(collection.id, canonical, 400);
        LibraryCollection current = manager.get(collection.id);
        check("membership: canonical and legacy keys coexist", current.titleKeys.size() == 2
                && current.containsTitle(CollectionManager.titleKey(legacy))
                && current.containsTitle(CollectionManager.titleKey(canonical)));
        check("membership: duplicate add is idempotent", current.titleKeys.size() == 2
                && current.updatedTs == 400);
        check("membership: key prefixes prevent source merging",
                CollectionManager.titleKey(legacy).startsWith("legacy:animego|")
                        && CollectionManager.titleKey(canonical).startsWith("canonical:"));

        manager.removeTitle(collection.id, legacy, 500);
        current = new CollectionManager(store).get(collection.id);
        check("membership: removal persists without touching canonical key", current.titleKeys.size() == 1
                && current.containsTitle(CollectionManager.titleKey(canonical)));
        boolean invalidRejected = false;
        try {
            manager.addTitleKey(collection.id, "not-a-key");
        } catch (IllegalArgumentException expected) {
            invalidRejected = true;
        }
        check("membership: malformed key rejected", invalidRejected);
    }

    private static void testBatchAddAtomicity() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection collection = manager.create("Batch", 100);
        String first = CollectionManager.titleKey(anime("One", "/pages/one/", "animakima"));
        String second = CollectionManager.titleKey(anime("Two", "/pages/two/", "animego"));
        manager.addTitleKeys(collection.id, java.util.Arrays.asList(first, second), 200);
        check("batch: multiple keys added together", manager.get(collection.id).titleKeys.size() == 2);

        String third = CollectionManager.titleKey(anime("Three", "/pages/three/", "animakima"));
        store.setFailNextCommits(1);
        expectCommitFailure("batch: failed commit reports error", new Action() {
            @Override public void run() throws Exception {
                manager.addTitleKeys(collection.id, java.util.Collections.singletonList(third), 300);
            }
        });
        check("batch: failed commit leaves memory and disk unchanged", manager.get(collection.id).titleKeys.size() == 2
                && new CollectionManager(store).get(collection.id).titleKeys.size() == 2);
        manager.addTitleKeys(collection.id, java.util.Collections.singletonList(third), 300);
        check("batch: retry succeeds", manager.get(collection.id).titleKeys.size() == 3);

        boolean invalidRejected = false;
        try {
            manager.addTitleKeys(collection.id, java.util.Arrays.asList(
                    CollectionManager.titleKey(anime("Four", "/pages/four/", "animakima")), "bad-key"), 400);
        } catch (IllegalArgumentException expected) {
            invalidRejected = true;
        }
        check("batch: invalid key prevents partial addition", invalidRejected
                && manager.get(collection.id).titleKeys.size() == 3);
    }

    private static void testReturnedCopiesAreIsolated() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection created = manager.create("Isolation", 100);
        List<LibraryCollection> list = manager.list();
        list.get(0).name = "Changed outside";
        list.get(0).titleKeys.add("canonical:outside");
        LibraryCollection got = manager.get(created.id);
        got.name = "Also changed";
        check("isolation: list/get copies cannot mutate manager state", manager.list().size() == 1
                && "Isolation".equals(manager.get(created.id).name)
                && manager.get(created.id).titleKeys.isEmpty());
    }

    private static void testFailedCreateRenameCommitAndRetry() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        store.setFailNextCommits(1);
        expectCommitFailure("failed create reports error", new Action() {
            @Override public void run() throws Exception { manager.create("A", 100); }
        });
        check("failed create: memory and disk unchanged", manager.list().isEmpty()
                && new CollectionManager(store).list().isEmpty());
        LibraryCollection created = manager.create("A", 100);
        check("failed create: retry succeeds", manager.list().size() == 1);

        store.setFailNextCommits(1);
        expectCommitFailure("failed rename reports error", new Action() {
            @Override public void run() throws Exception { manager.rename(created.id, "B", 200); }
        });
        check("failed rename: memory and disk unchanged", "A".equals(manager.get(created.id).name)
                && "A".equals(new CollectionManager(store).get(created.id).name));
        manager.rename(created.id, "B", 200);
        check("failed rename: retry succeeds", "B".equals(manager.get(created.id).name));
    }

    private static void testFailedMembershipAndDeleteCommitAndRetry() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection created = manager.create("Membership", 100);
        Models.Anime anime = anime("Title", "/pages/title/", "animakima");
        store.setFailNextCommits(1);
        expectCommitFailure("failed add reports error", new Action() {
            @Override public void run() throws Exception { manager.addTitle(created.id, anime, 200); }
        });
        check("failed add: memory and disk unchanged", manager.get(created.id).titleKeys.isEmpty()
                && new CollectionManager(store).get(created.id).titleKeys.isEmpty());
        manager.addTitle(created.id, anime, 200);
        check("failed add: retry succeeds", manager.get(created.id).titleKeys.size() == 1);

        store.setFailNextCommits(1);
        expectCommitFailure("failed remove reports error", new Action() {
            @Override public void run() throws Exception { manager.removeTitle(created.id, anime, 300); }
        });
        check("failed remove: memory and disk unchanged", manager.get(created.id).titleKeys.size() == 1
                && new CollectionManager(store).get(created.id).titleKeys.size() == 1);
        manager.removeTitle(created.id, anime, 300);
        check("failed remove: retry succeeds", manager.get(created.id).titleKeys.isEmpty());

        manager.addTitle(created.id, anime, 400);
        store.setFailNextCommits(1);
        expectCommitFailure("failed delete reports error", new Action() {
            @Override public void run() throws Exception { manager.delete(created.id); }
        });
        check("failed delete: memory and disk unchanged", manager.get(created.id) != null
                && new CollectionManager(store).get(created.id) != null);
        manager.delete(created.id);
        check("failed delete: retry succeeds", manager.list().isEmpty());
    }

    private static void testCorruptStorageAndValidation() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        store.putRaw(CollectionStore.STORAGE_KEY, "garbage{{{");
        boolean rejected = false;
        try {
            new CollectionManager(store);
        } catch (Exception expected) {
            rejected = true;
        }
        check("corrupt storage: reported without erasing raw data", rejected
                && "garbage{{{".equals(store.getString(CollectionStore.STORAGE_KEY, "")));

        InMemoryPrefStore malformedStore = new InMemoryPrefStore();
        String malformed = "{\"schema\":1,\"collections\":[{\"id\":\"c1\",\"name\":\"Bad\","
                + "\"createdTs\":1,\"updatedTs\":1,\"titleKeys\":[\"bad-key\"]}]}";
        malformedStore.putRaw(CollectionStore.STORAGE_KEY, malformed);
        boolean malformedRejected = false;
        try {
            new CollectionManager(malformedStore);
        } catch (Exception expected) {
            malformedRejected = true;
        }
        check("validation: malformed title key JSON rejected without erasing raw data",
                malformedRejected && malformed.equals(malformedStore.getString(
                        CollectionStore.STORAGE_KEY, "")));

        InMemoryPrefStore emptyStore = new InMemoryPrefStore();
        CollectionManager manager = new CollectionManager(emptyStore);
        boolean blankRejected = false;
        try {
            manager.create("   ", 100);
        } catch (IllegalArgumentException expected) {
            blankRejected = true;
        }
        check("validation: blank name rejected", blankRejected && manager.list().isEmpty());
    }

    private interface Action {
        void run() throws Exception;
    }

    private static void expectCommitFailure(String name, Action action) {
        try {
            action.run();
            check(name, false);
        } catch (IllegalStateException expected) {
            check(name, true);
        } catch (Exception other) {
            check(name + " (unexpected " + other.getClass().getSimpleName() + ")", false);
        }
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
