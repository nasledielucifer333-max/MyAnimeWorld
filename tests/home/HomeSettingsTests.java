package com.myanimeworld.app.home;

import com.myanimeworld.app.storage.InMemoryPrefStore;

import java.util.Arrays;
import java.util.List;

/** Plain-JVM tests for home-section defaults, ordering and persistence. */
public final class HomeSettingsTests {
    private static int passed = 0;
    private static int failed = 0;

    private interface Case { void run() throws Exception; }
    private interface Action { void run(); }

    public static void main(String[] args) throws Exception {
        run("defaults", new Case() { public void run() { testDefaults(); } });
        run("hide and show", new Case() { public void run() { testHideSection(); } });
        run("reorder sections", new Case() { public void run() { testReorderSections(); } });
        run("persistence after restart", new Case() { public void run() { testPersistenceAfterRestart(); } });
        run("reset and corrupt data", new Case() { public void run() { testResetAndCorruptData(); } });
        run("invalid operations", new Case() { public void run() { testInvalidOperations(); } });
        run("failed visibility commit and retry", new Case() { public void run() { testFailedVisibilityCommit(); } });
        run("failed move commit and retry", new Case() { public void run() { testFailedMoveCommit(); } });
        run("failed reorder commit and retry", new Case() { public void run() { testFailedReorderCommit(); } });
        run("failed reset commit and retry", new Case() { public void run() { testFailedResetCommit(); } });
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void run(String name, Case test) {
        try {
            test.run();
            passed++;
            System.out.println("OK: " + name);
        } catch (Throwable error) {
            failed++;
            System.out.println("FAIL: " + name + " -> " + error);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void expectFailure(Action action, String message) {
        boolean failed = false;
        try {
            action.run();
        } catch (RuntimeException expected) {
            failed = true;
        }
        check(failed, message);
    }

    private static void checkOrder(HomeSettings settings, HomeSection... expected) {
        check(settings.getOrder().equals(Arrays.asList(expected)),
                "wrong order: " + settings.getOrder());
    }

    private static void testDefaults() {
        HomeSettings settings = new HomeSettings(new InMemoryPrefStore());
        checkOrder(settings, HomeSection.values());
        check(settings.getVisibleSections().size() == HomeSection.values().length,
                "all sections must be visible by default");
        for (HomeSection section : HomeSection.values()) {
            check(settings.isSectionVisible(section), "default section hidden: " + section);
        }
    }

    private static void testHideSection() {
        HomeSettings settings = new HomeSettings(new InMemoryPrefStore());
        settings.setSectionVisible(HomeSection.NEW_EPISODES, false);
        check(!settings.isSectionVisible(HomeSection.NEW_EPISODES), "section was not hidden");
        check(!settings.getVisibleSections().contains(HomeSection.NEW_EPISODES),
                "hidden section remains in visible list");
        checkOrder(settings, HomeSection.values());
        settings.setSectionVisible(HomeSection.NEW_EPISODES, true);
        check(settings.isSectionVisible(HomeSection.NEW_EPISODES), "section was not shown again");
    }

    private static void testReorderSections() {
        HomeSettings settings = new HomeSettings(new InMemoryPrefStore());
        settings.moveSection(HomeSection.RECENT_WATCHED, 0);
        checkOrder(settings, HomeSection.RECENT_WATCHED, HomeSection.CONTINUE_WATCHING,
                HomeSection.NEW_EPISODES, HomeSection.LIBRARY, HomeSection.RECOMMENDATIONS);
        settings.moveSection(HomeSection.CONTINUE_WATCHING, 4);
        checkOrder(settings, HomeSection.RECENT_WATCHED, HomeSection.NEW_EPISODES,
                HomeSection.LIBRARY, HomeSection.RECOMMENDATIONS, HomeSection.CONTINUE_WATCHING);
        settings.reorder(Arrays.asList(HomeSection.LIBRARY, HomeSection.RECOMMENDATIONS,
                HomeSection.CONTINUE_WATCHING, HomeSection.RECENT_WATCHED, HomeSection.NEW_EPISODES));
        checkOrder(settings, HomeSection.LIBRARY, HomeSection.RECOMMENDATIONS,
                HomeSection.CONTINUE_WATCHING, HomeSection.RECENT_WATCHED, HomeSection.NEW_EPISODES);
    }

    private static void testPersistenceAfterRestart() {
        InMemoryPrefStore store = new InMemoryPrefStore();
        HomeSettings settings = new HomeSettings(store);
        settings.setSectionVisible(HomeSection.NEW_EPISODES, false);
        settings.moveSection(HomeSection.RECENT_WATCHED, 0);

        HomeSettings loaded = HomeSettings.load(store);
        checkOrder(loaded, HomeSection.RECENT_WATCHED, HomeSection.CONTINUE_WATCHING,
                HomeSection.NEW_EPISODES, HomeSection.LIBRARY, HomeSection.RECOMMENDATIONS);
        check(!loaded.isSectionVisible(HomeSection.NEW_EPISODES),
                "hidden state was not restored after restart");
        check(!loaded.getVisibleSections().contains(HomeSection.NEW_EPISODES),
                "visible projection was not restored after restart");
    }

    private static void testResetAndCorruptData() {
        InMemoryPrefStore store = new InMemoryPrefStore();
        HomeSettings settings = new HomeSettings(store);
        settings.setSectionVisible(HomeSection.LIBRARY, false);
        settings.moveSection(HomeSection.RECENT_WATCHED, 0);
        settings.reset();
        checkOrder(settings, HomeSection.values());
        check(settings.isSectionVisible(HomeSection.LIBRARY), "reset did not restore visibility");

        store.edit().putString(HomeSettings.STORAGE_KEY, "not-a-valid-value").commit();
        HomeSettings corrupt = new HomeSettings(store);
        checkOrder(corrupt, HomeSection.values());
        check(corrupt.getVisibleSections().size() == HomeSection.values().length,
                "corrupt data did not fall back to defaults");
    }

    private static void testInvalidOperations() {
        final HomeSettings settings = new HomeSettings(new InMemoryPrefStore());
        expectFailure(new Action() {
            @Override public void run() { settings.moveSection(HomeSection.LIBRARY, 99); }
        }, "out-of-range move must fail");
        expectFailure(new Action() {
            @Override public void run() {
                settings.reorder(Arrays.asList(HomeSection.LIBRARY, HomeSection.LIBRARY));
            }
        }, "duplicate reorder must fail");
        expectFailure(new Action() {
            @Override public void run() { settings.setSectionVisible(null, true); }
        }, "null section must fail");
        checkOrder(settings, HomeSection.values());
    }

    private static void testFailedVisibilityCommit() {
        final InMemoryPrefStore store = new InMemoryPrefStore();
        final HomeSettings settings = new HomeSettings(store);
        store.setFailNextCommits(1);
        expectFailure(new Action() {
            @Override public void run() { settings.setSectionVisible(HomeSection.NEW_EPISODES, false); }
        }, "failed visibility commit must throw");
        check(settings.isSectionVisible(HomeSection.NEW_EPISODES),
                "failed visibility changed in-memory state");
        check(new HomeSettings(store).isSectionVisible(HomeSection.NEW_EPISODES),
                "failed visibility changed disk state");

        settings.setSectionVisible(HomeSection.NEW_EPISODES, false);
        check(!settings.isSectionVisible(HomeSection.NEW_EPISODES), "visibility retry failed");
        check(!new HomeSettings(store).isSectionVisible(HomeSection.NEW_EPISODES),
                "visibility retry was not persisted");
    }

    private static void testFailedMoveCommit() {
        final InMemoryPrefStore store = new InMemoryPrefStore();
        final HomeSettings settings = new HomeSettings(store);
        store.setFailNextCommits(1);
        expectFailure(new Action() {
            @Override public void run() { settings.moveSection(HomeSection.RECENT_WATCHED, 0); }
        }, "failed move commit must throw");
        checkOrder(settings, HomeSection.values());
        checkOrder(new HomeSettings(store), HomeSection.values());

        settings.moveSection(HomeSection.RECENT_WATCHED, 0);
        checkOrder(settings, HomeSection.RECENT_WATCHED, HomeSection.CONTINUE_WATCHING,
                HomeSection.NEW_EPISODES, HomeSection.LIBRARY, HomeSection.RECOMMENDATIONS);
        checkOrder(new HomeSettings(store), HomeSection.RECENT_WATCHED,
                HomeSection.CONTINUE_WATCHING, HomeSection.NEW_EPISODES,
                HomeSection.LIBRARY, HomeSection.RECOMMENDATIONS);
    }

    private static void testFailedReorderCommit() {
        final InMemoryPrefStore store = new InMemoryPrefStore();
        final HomeSettings settings = new HomeSettings(store);
        final List<HomeSection> newOrder = Arrays.asList(HomeSection.LIBRARY,
                HomeSection.RECOMMENDATIONS, HomeSection.CONTINUE_WATCHING,
                HomeSection.RECENT_WATCHED, HomeSection.NEW_EPISODES);
        store.setFailNextCommits(1);
        expectFailure(new Action() {
            @Override public void run() { settings.reorder(newOrder); }
        }, "failed reorder commit must throw");
        checkOrder(settings, HomeSection.values());
        checkOrder(new HomeSettings(store), HomeSection.values());

        settings.reorder(newOrder);
        checkOrder(settings, HomeSection.LIBRARY, HomeSection.RECOMMENDATIONS,
                HomeSection.CONTINUE_WATCHING, HomeSection.RECENT_WATCHED, HomeSection.NEW_EPISODES);
        checkOrder(new HomeSettings(store), HomeSection.LIBRARY, HomeSection.RECOMMENDATIONS,
                HomeSection.CONTINUE_WATCHING, HomeSection.RECENT_WATCHED, HomeSection.NEW_EPISODES);
    }

    private static void testFailedResetCommit() {
        final InMemoryPrefStore store = new InMemoryPrefStore();
        final HomeSettings settings = new HomeSettings(store);
        settings.setSectionVisible(HomeSection.LIBRARY, false);
        settings.moveSection(HomeSection.RECENT_WATCHED, 0);
        store.setFailNextCommits(1);
        expectFailure(new Action() {
            @Override public void run() { settings.reset(); }
        }, "failed reset commit must throw");
        checkOrder(settings, HomeSection.RECENT_WATCHED, HomeSection.CONTINUE_WATCHING,
                HomeSection.NEW_EPISODES, HomeSection.LIBRARY, HomeSection.RECOMMENDATIONS);
        check(!settings.isSectionVisible(HomeSection.LIBRARY),
                "failed reset changed in-memory visibility");
        HomeSettings beforeRetry = new HomeSettings(store);
        checkOrder(beforeRetry, HomeSection.RECENT_WATCHED, HomeSection.CONTINUE_WATCHING,
                HomeSection.NEW_EPISODES, HomeSection.LIBRARY, HomeSection.RECOMMENDATIONS);
        check(!beforeRetry.isSectionVisible(HomeSection.LIBRARY),
                "failed reset changed disk visibility");

        settings.reset();
        checkOrder(settings, HomeSection.values());
        check(settings.isSectionVisible(HomeSection.LIBRARY), "reset retry did not restore visibility");
        HomeSettings afterRetry = new HomeSettings(store);
        checkOrder(afterRetry, HomeSection.values());
        check(afterRetry.isSectionVisible(HomeSection.LIBRARY),
                "reset retry was not persisted");
    }
}
