package com.myanimeworld.app.home;

import com.myanimeworld.app.Models;

import java.util.List;

/** Plain-JVM contract tests for the home-screen section and navigation model. */
public final class HomeScreenUITests {
    private static int passed = 0;
    private static int failed = 0;

    private interface Case { void run() throws Exception; }

    public static void main(String[] args) throws Exception {
        run("all provider sections", new Case() { public void run() { testAllSections(); } });
        run("empty states", new Case() { public void run() { testEmptyStates(); } });
        run("navigation targets", new Case() { public void run() { testNavigationTargets(); } });
        run("TitleScreen arguments", new Case() { public void run() { testTitleScreenArguments(); } });
        run("legacy regression", new Case() { public void run() { testLegacyRegression(); } });
        run("warning-only state", new Case() { public void run() { testProviderWarnings(); } });
        run("missing metadata", new Case() { public void run() { testMissingMetadata(); } });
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

    private static Models.TitleInfo title(String key, String slug, String name) {
        Models.TitleInfo title = new Models.TitleInfo();
        title.url = "/pages/" + key + "/";
        title.title = key;
        title.source = "animakima";
        title.year = 2020;
        if (slug != null) title.genres.add(new Models.Genre(slug, name));
        return title;
    }

    private static Models.Anime anime(String key) {
        Models.Anime anime = new Models.Anime();
        anime.url = "/pages/" + key + "/";
        anime.title = key;
        anime.source = "animakima";
        anime.year = 2020;
        return anime;
    }

    private static Models.LibraryEntry library(Models.Anime source, String status, int rating) {
        Models.LibraryEntry entry = new Models.LibraryEntry();
        entry.url = source.url;
        entry.title = source.title;
        entry.source = source.source;
        entry.aid = source.aid;
        entry.year = source.year;
        entry.status = source.status;
        entry.watchStatus = status;
        entry.rating = rating;
        return entry;
    }

    private static Models.HistoryEntry history(String key, long ts) {
        Models.HistoryEntry entry = new Models.HistoryEntry();
        entry.url = "/pages/" + key + "/";
        entry.title = key;
        entry.source = "animakima";
        entry.ts = ts;
        return entry;
    }

    private static HomeContent.Item item(String key) {
        HomeContent.Item item = new HomeContent.Item();
        item.titleId = "title|" + key;
        item.title = key;
        item.url = "/pages/" + key + "/";
        item.poster = "/poster/" + key;
        item.source = "animakima";
        item.episodeLabel = "Серия 1";
        return item;
    }

    private static RecommendationEngine.Input recommendationInput() {
        RecommendationEngine.Input in = new RecommendationEngine.Input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo candidate = title("candidate", "action", "Экшен");
        in.titleMetadata.add(seed);
        in.titleMetadata.add(candidate);
        in.candidates.add(candidate);
        in.library.add(library(seed, Models.WatchStatus.COMPLETED, 9));
        return in;
    }

    private static void testAllSections() {
        HomeContent content = new HomeContent();
        content.libraryTotal = 3;
        content.librarySummary.put(Models.WatchStatus.WATCHING, 1);
        content.librarySummary.put(Models.WatchStatus.COMPLETED, 2);
        content.continueWatching.add(item("continue"));
        content.newEpisodes.add(item("new"));
        content.recentWatched.add(item("recent"));
        content.warnings.add("warning");

        HomeScreenData data = HomeScreenData.fromProvider(content, recommendationInput());
        check(!data.legacyFallback, "provider path must not be marked legacy");
        check(data.continueWatching.size() == 1, "continue section missing");
        check(data.newEpisodes.size() == 1, "new episodes section missing");
        check(data.recentWatched.size() == 1, "recent section missing");
        check(data.libraryTotal == 3 && data.librarySummary.get(Models.WatchStatus.WATCHING) == 1,
                "library summary missing");
        check(data.recommendations.size() == 1, "RecommendationEngine result missing");
        check(data.recommendations.get(0).reason.contains("Жанры"), "recommendation reason missing");
        check(data.warnings.size() == 1, "provider warnings must be preserved");
        check(data.hasPersonalContent(), "populated home must not be empty");
    }

    private static void testEmptyStates() {
        HomeScreenData provider = HomeScreenData.fromProvider(new HomeContent(),
                new RecommendationEngine.Input());
        check(provider.continueWatching.isEmpty() && provider.newEpisodes.isEmpty()
                        && provider.recentWatched.isEmpty() && provider.recommendations.isEmpty(),
                "empty provider sections must stay empty");
        check(!provider.hasPersonalContent(), "empty provider must show the empty state");
        check(provider.shouldShowEmptyState(), "empty provider empty-state contract missing");

        HomeScreenData legacy = HomeScreenData.fromLegacy(null, null, new RecommendationEngine.Input());
        check(legacy.legacyFallback, "legacy path marker missing");
        check(!legacy.hasPersonalContent(), "empty legacy storage must show the empty state");
        check(legacy.shouldShowEmptyState(), "empty legacy empty-state contract missing");
        check(legacy.newEpisodes.isEmpty(), "legacy mode must not invent canonical new episodes");
    }

    private static void testNavigationTargets() {
        HomeContent.Item item = item("title");
        HomeScreenData.NavTarget itemTarget = HomeScreenData.target(item);
        check(itemTarget.url.equals("/pages/title/") && itemTarget.title.equals("title"),
                "item navigation target is wrong");

        Models.Anime anime = anime("recommendation");
        Recommendation recommendation = new Recommendation(anime, 1, "Жанры: Экшен",
                Recommendation.GENRE_MATCH, false, java.util.Collections.<String>emptyList());
        HomeScreenData.NavTarget recTarget = HomeScreenData.target(recommendation);
        check(recTarget.url.equals("/pages/recommendation/")
                        && recTarget.title.equals("recommendation"),
                "recommendation navigation target is wrong");
        check(HomeScreenData.target((HomeContent.Item) null).url.isEmpty(),
                "null item must not produce a clickable target");
        item.url = "";
        check(HomeScreenData.target(item).url.isEmpty(), "empty URL must not be clickable");
    }

    private static void testTitleScreenArguments() {
        HomeContent.Item item = item("title");
        item.watchStatus = Models.WatchStatus.WATCHING;
        item.episodeLabel = "Серия 1";
        HomeScreenData.NavTarget itemTarget = HomeScreenData.target(item);
        check(itemTarget.useByUrl, "personal item must use openTitleByUrl");
        check(itemTarget.statusHint.isEmpty() && itemTarget.episodesHint.isEmpty(),
                "user watch status/episode label must not become release hints");

        Models.Anime anime = anime("recommendation");
        anime.poster = "/poster/release";
        anime.status = "Ongoing";
        anime.episodes = "12 из 12";
        Recommendation recommendation = new Recommendation(anime, 1, "Жанры: Экшен",
                Recommendation.GENRE_MATCH, false, java.util.Collections.<String>emptyList());
        HomeScreenData.NavTarget recTarget = HomeScreenData.target(recommendation);
        check(!recTarget.useByUrl, "recommendation must use release metadata hints");
        check(recTarget.poster.equals("/poster/release"), "recommendation poster hint missing");
        check(recTarget.statusHint.equals("Ongoing"), "release status hint is wrong");
        check(recTarget.episodesHint.equals("12 из 12"), "release episodes hint is wrong");
    }

    private static void testLegacyRegression() {
        Models.LibraryEntry watching = library(anime("watching"), Models.WatchStatus.WATCHING, 0);
        watching.lastWatchTs = 100;
        watching.lastPosMs = 1000;
        watching.lastEpLabel = "Серия 1";
        Models.LibraryEntry completed = library(anime("completed"), Models.WatchStatus.COMPLETED, 9);
        completed.lastWatchTs = 200;
        Models.LibraryEntry planned = library(anime("planned"), Models.WatchStatus.PLANNED, 0);
        planned.lastWatchTs = 300;
        Models.LibraryEntry dropped = library(anime("dropped"), Models.WatchStatus.DROPPED, 0);
        dropped.lastWatchTs = 400;

        List<Models.LibraryEntry> library = new java.util.ArrayList<Models.LibraryEntry>();
        library.add(watching);
        library.add(completed);
        library.add(planned);
        library.add(dropped);
        List<Models.HistoryEntry> history = new java.util.ArrayList<Models.HistoryEntry>();
        history.add(history("watching", 100));
        history.add(history("watching", 200));
        history.add(history("other", 150));

        HomeScreenData data = HomeScreenData.fromLegacy(library, history,
                new RecommendationEngine.Input());
        check(data.legacyFallback, "legacy regression path not selected");
        check(data.continueWatching.size() == 1
                        && data.continueWatching.get(0).url.equals("/pages/watching/"),
                "legacy continue filtering regressed");
        check(data.recentWatched.size() == 1
                        && data.recentWatched.get(0).url.equals("/pages/other/"),
                "legacy recent must exclude titles already in continue watching");
        check(data.recentWatched.get(0).timestampMs == 150,
                "legacy history ordering regressed");
        check(data.libraryTotal == 4 && data.librarySummary.get(Models.WatchStatus.COMPLETED) == 1,
                "legacy library summary regressed");
        check(data.newEpisodes.isEmpty(), "legacy mode must not fabricate new episodes");
    }

    private static void testProviderWarnings() {
        HomeContent content = new HomeContent();
        content.warnings.add("home snapshot unavailable");
        HomeScreenData data = HomeScreenData.fromProvider(content, new RecommendationEngine.Input());
        check(data.warnings.size() == 1 && data.warnings.get(0).equals("home snapshot unavailable"),
                "provider warning was lost");
        check(data.hasWarnings(), "warning-only data must enter warning state");
        check(!data.shouldShowEmptyState(), "warning-only data must not show normal empty state");
        check(data.warningMessage().contains("home snapshot unavailable"),
                "warning message must be available to the UI");
    }

    private static void testMissingMetadata() {
        RecommendationEngine.Input in = new RecommendationEngine.Input();
        Models.TitleInfo candidate = title("candidate", "action", "Экшен");
        in.candidates.add(candidate);
        HomeScreenData data = HomeScreenData.fromProvider(new HomeContent(), in);
        check(data.recommendations.isEmpty(), "missing metadata must not invent recommendations");
        check(!data.hasPersonalContent(), "metadata-free empty home must remain empty");
    }
}
