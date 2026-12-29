package com.myanimeworld.app.home;

import com.myanimeworld.app.Models;

import java.util.List;

/** Plain-JVM tests for the deterministic, network-free recommendation engine. */
public final class RecommendationEngineTests {
    private static int passed = 0;
    private static int failed = 0;

    private interface Case { void run() throws Exception; }

    public static void main(String[] args) throws Exception {
        run("empty input", new Case() { public void run() { testEmptyInput(); } });
        run("genre recommendation and reason", new Case() { public void run() { testGenreRecommendation(); } });
        run("rating and favorite influence", new Case() { public void run() { testRatingAndFavorite(); } });
        run("library statuses influence", new Case() { public void run() { testLibraryStatuses(); } });
        run("watched count and completed profile", new Case() { public void run() { testWatchCountProfile(); } });
        run("completed excluded", new Case() { public void run() { testCompletedExcluded(); } });
        run("completed favorite excluded", new Case() { public void run() { testCompletedFavoriteExcluded(); } });
        run("dropped excluded", new Case() { public void run() { testDroppedExcluded(); } });
        run("duplicate candidate tie-break", new Case() { public void run() { testDuplicateCandidateTieBreak(); } });
        run("metadata display-name tie-break", new Case() { public void run() { testMetadataDisplayNameTieBreak(); } });
        run("duplicate genres deduped", new Case() { public void run() { testDuplicateGenresDeduped(); } });
        run("conflicts are not guessed", new Case() { public void run() { testConflicts(); } });
        run("neutral popular fallback", new Case() { public void run() { testNeutralFallback(); } });
        run("site rating is not personal relevance", new Case() { public void run() { testSiteRatingNotPersonal(); } });
        run("missing metadata is not fabricated", new Case() { public void run() { testMissingMetadata(); } });
        run("deterministic input order", new Case() { public void run() { testDeterminism(); } });
        run("limit and duplicate suppression", new Case() { public void run() { testLimitAndDuplicates(); } });
        run("null entries and invalid limit", new Case() { public void run() { testNulls(); } });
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

    private static void checkSameRecommendations(List<Recommendation> first,
                                                  List<Recommendation> second, String message) {
        check(first.size() == second.size(), message + ": size");
        for (int i = 0; i < first.size(); i++) {
            Recommendation a = first.get(i);
            Recommendation b = second.get(i);
            check(a.title().equals(b.title()), message + ": title");
            check(a.url().equals(b.url()), message + ": url");
            check(Double.compare(a.score, b.score) == 0, message + ": score");
            check(a.reason.equals(b.reason), message + ": reason");
            check(a.reasonCode.equals(b.reasonCode), message + ": reason code");
            check(a.neutral == b.neutral, message + ": neutral");
            check(a.matchedGenres.equals(b.matchedGenres), message + ": genres");
        }
    }

    private static Models.TitleInfo title(String key, String genreSlug, String genreName) {
        Models.TitleInfo title = new Models.TitleInfo();
        title.url = "/pages/" + key + "/";
        title.title = key;
        title.source = "animakima";
        title.year = 2020;
        if (genreSlug != null) title.genres.add(new Models.Genre(genreSlug, genreName));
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

    private static Models.HistoryEntry history(Models.Anime source, long ts) {
        Models.HistoryEntry entry = new Models.HistoryEntry();
        entry.url = source.url;
        entry.title = source.title;
        entry.source = source.source;
        entry.aid = source.aid;
        entry.year = source.year;
        entry.ts = ts;
        return entry;
    }

    private static RecommendationEngine.Input input() {
        return new RecommendationEngine.Input();
    }

    private static void testEmptyInput() {
        RecommendationEngine engine = new RecommendationEngine(input());
        check(engine.recommend().isEmpty(), "empty input must return no rows");
        check(engine.recommend(0).isEmpty(), "zero limit must return no rows");
        check(engine.recommend(-2).isEmpty(), "negative limit must return no rows");
    }

    private static void testGenreRecommendation() {
        RecommendationEngine.Input in = input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo action = title("action", "action", "Экшен");
        Models.TitleInfo comedy = title("comedy", "comedy", "Комедия");
        in.titleMetadata.add(seed);
        in.titleMetadata.add(action);
        in.titleMetadata.add(comedy);
        in.candidates.add(action);
        in.candidates.add(comedy);
        in.library.add(library(seed, Models.WatchStatus.COMPLETED, 9));

        List<Recommendation> result = new RecommendationEngine(in).recommend();
        check(result.size() == 1, "only the matching genre should be recommended");
        Recommendation row = result.get(0);
        check(row.title().equals("action"), "wrong genre candidate");
        check(!row.neutral, "genre match must not be marked neutral");
        check(Recommendation.GENRE_MATCH.equals(row.reasonCode), "wrong reason code");
        check(row.reason.contains("Жанры"), "reason must explain genre match");
        check(row.matchedGenres.contains("Экшен"), "matched genre name is missing");
    }

    private static void testRatingAndFavorite() {
        RecommendationEngine.Input in = input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo preferred = title("preferred", "action", "Экшен");
        Models.TitleInfo other = title("other", "action", "Экшен");
        in.titleMetadata.add(seed);
        in.titleMetadata.add(preferred);
        in.titleMetadata.add(other);
        in.candidates.add(other);
        in.candidates.add(preferred);
        in.library.add(library(seed, Models.WatchStatus.WATCHING, 9));
        in.library.add(library(preferred, Models.WatchStatus.WATCHING, 8));
        in.favorites.add(preferred);

        List<Recommendation> result = new RecommendationEngine(in).recommend(2);
        check(result.size() == 2, "both matching candidates should be returned");
        check(result.get(0).title().equals("preferred"), "favorite/rating signals must raise score");
        check(result.get(0).score > result.get(1).score, "personal signals must affect score");
        check(result.get(0).reason.contains("избранное"), "favorite reason is missing");
        check(result.get(0).reason.contains("оценка 8"), "rating reason is missing");
    }

    private static void testLibraryStatuses() {
        RecommendationEngine.Input in = input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo watching = title("watching", "action", "Экшен");
        Models.TitleInfo planned = title("planned", "action", "Экшен");
        in.titleMetadata.add(seed);
        in.titleMetadata.add(watching);
        in.titleMetadata.add(planned);
        in.candidates.add(planned);
        in.candidates.add(watching);
        in.library.add(library(seed, Models.WatchStatus.PLANNED, 0));
        in.library.add(library(watching, Models.WatchStatus.WATCHING, 0));
        in.library.add(library(planned, Models.WatchStatus.PLANNED, 0));

        List<Recommendation> result = new RecommendationEngine(in).recommend(2);
        check(result.size() == 2, "planned-only library data must still build a genre profile");
        check(result.get(0).title().equals("watching"), "watching status should outrank planned");
    }

    private static void testWatchCountProfile() {
        RecommendationEngine.Input in = input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo candidate = title("candidate", "action", "Экшен");
        in.titleMetadata.add(seed);
        in.titleMetadata.add(candidate);
        in.candidates.add(candidate);
        Models.LibraryEntry entry = library(seed, Models.WatchStatus.COMPLETED, 0);
        entry.watchedCount = 3;
        entry.updatedTs = 50;
        in.library.add(entry);

        List<Recommendation> result = new RecommendationEngine(in).recommend();
        check(result.size() == 1, "watched count and completed status must contribute to genres");
        check(result.get(0).title().equals("candidate"), "wrong watched-count recommendation");
    }

    private static void testCompletedExcluded() {
        RecommendationEngine.Input in = input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo completed = title("completed", "action", "Экшен");
        Models.TitleInfo active = title("active", "action", "Экшен");
        completed.status = "Full";
        in.titleMetadata.add(seed);
        in.titleMetadata.add(completed);
        in.titleMetadata.add(active);
        in.candidates.add(completed);
        in.candidates.add(active);
        in.library.add(library(seed, Models.WatchStatus.COMPLETED, 9));
        in.library.add(library(completed, Models.WatchStatus.COMPLETED, 9));
        in.popular.add(completed);

        List<Recommendation> result = new RecommendationEngine(in).recommend();
        for (Recommendation row : result) {
            check(!row.title().equals("completed"), "completed title must be excluded");
        }
        check(result.size() == 1 && result.get(0).title().equals("active"),
                "only the active matching title should remain");
    }

    private static void testCompletedFavoriteExcluded() {
        RecommendationEngine.Input in = input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo completed = title("completed", "action", "Экшен");
        completed.status = "Full";
        in.titleMetadata.add(seed);
        in.titleMetadata.add(completed);
        in.candidates.add(completed);
        in.library.add(library(seed, Models.WatchStatus.COMPLETED, 9));
        in.library.add(library(completed, Models.WatchStatus.COMPLETED, 9));
        in.favorites.add(completed);
        Models.Anime popularCompleted = anime("completed");
        popularCompleted.status = "Full";
        popularCompleted.siteRating = 9;
        in.popular.add(popularCompleted);

        List<Recommendation> result = new RecommendationEngine(in).recommend();
        check(result.isEmpty(), "favorite/high rating must not exempt completed titles");
    }

    private static void testDuplicateCandidateTieBreak() {
        List<Recommendation> actionFirst = new RecommendationEngine(
                duplicateCandidateInput(true)).recommend(5);
        List<Recommendation> comedyFirst = new RecommendationEngine(
                duplicateCandidateInput(false)).recommend(5);
        checkSameRecommendations(actionFirst, comedyFirst,
                "duplicate candidates must not depend on input order");
        check(actionFirst.size() == 1, "the deterministic duplicate representative should remain");
        check(actionFirst.get(0).matchedGenres.equals(java.util.Collections.singletonList("Экшен")),
                "duplicate candidate genres must be deterministic");
    }

    private static RecommendationEngine.Input duplicateCandidateInput(boolean actionFirst) {
        RecommendationEngine.Input in = input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo action = title("dup", "action", "Экшен");
        Models.TitleInfo comedy = title("dup", "comedy", "Комедия");
        in.titleMetadata.add(seed);
        if (actionFirst) {
            in.candidates.add(action);
            in.candidates.add(comedy);
        } else {
            in.candidates.add(comedy);
            in.candidates.add(action);
        }
        in.library.add(library(seed, Models.WatchStatus.COMPLETED, 9));
        return in;
    }

    private static void testMetadataDisplayNameTieBreak() {
        List<Recommendation> alfaFirst = new RecommendationEngine(
                metadataNameInput(true)).recommend(1);
        List<Recommendation> zebraFirst = new RecommendationEngine(
                metadataNameInput(false)).recommend(1);
        checkSameRecommendations(alfaFirst, zebraFirst,
                "metadata display names must not depend on input order");
        check(alfaFirst.size() == 1, "metadata fixture should produce one row");
        check(alfaFirst.get(0).reason.contains("Альфа"),
                "the full metadata tie-break should select a stable display name");
    }

    private static RecommendationEngine.Input metadataNameInput(boolean alfaFirst) {
        RecommendationEngine.Input in = input();
        Models.TitleInfo first = title("seed", "action", alfaFirst ? "Альфа" : "Зебра");
        Models.TitleInfo second = title("seed", "action", alfaFirst ? "Зебра" : "Альфа");
        Models.TitleInfo candidate = title("candidate", "action", "Экшен");
        in.titleMetadata.add(first);
        in.titleMetadata.add(second);
        in.titleMetadata.add(candidate);
        in.candidates.add(candidate);
        in.library.add(library(anime("seed"), Models.WatchStatus.COMPLETED, 0));
        return in;
    }

    private static void testDroppedExcluded() {
        RecommendationEngine.Input in = input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo dropped = title("dropped", "action", "Экшен");
        Models.TitleInfo active = title("active", "action", "Экшен");
        in.titleMetadata.add(seed);
        in.titleMetadata.add(dropped);
        in.titleMetadata.add(active);
        in.candidates.add(dropped);
        in.candidates.add(active);
        in.library.add(library(seed, Models.WatchStatus.COMPLETED, 9));
        in.library.add(library(dropped, Models.WatchStatus.DROPPED, 9));
        in.favorites.add(dropped);
        Models.Anime popularDropped = anime("dropped");
        popularDropped.siteRating = 8;
        in.popular.add(popularDropped);

        List<Recommendation> result = new RecommendationEngine(in).recommend();
        check(result.size() == 1 && result.get(0).title().equals("active"),
                "favorite/high rating must not exempt dropped titles");
        for (Recommendation row : result) {
            check(!row.title().equals("dropped"), "dropped title must be excluded from both paths");
        }
    }

    private static void testDuplicateGenresDeduped() {
        List<Recommendation> single = new RecommendationEngine(genreInput(false)).recommend(1);
        List<Recommendation> duplicate = new RecommendationEngine(genreInput(true)).recommend(1);
        checkSameRecommendations(single, duplicate,
                "duplicate genre entries must not change score or explanation");
        check(single.size() == 1, "genre fixture should produce one row");
        check(single.get(0).matchedGenres.size() == 1,
                "a logical genre must appear only once");
        check(Double.compare(single.get(0).score, duplicate.get(0).score) == 0,
                "duplicate genres must not double-count score");
    }

    private static RecommendationEngine.Input genreInput(boolean duplicate) {
        RecommendationEngine.Input in = input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo candidate = title("candidate", "action", "Экшен");
        if (duplicate) {
            seed.genres.add(new Models.Genre("action", "Экшен"));
            candidate.genres.add(new Models.Genre("action", "Экшен"));
        }
        in.titleMetadata.add(seed);
        in.titleMetadata.add(candidate);
        in.candidates.add(candidate);
        in.library.add(library(seed, Models.WatchStatus.COMPLETED, 0));
        return in;
    }

    private static void testConflicts() {
        RecommendationEngine.Input in = input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo conflict = title("conflict", "action", "Экшен");
        Models.TitleInfo valid = title("valid", "action", "Экшен");
        in.titleMetadata.add(seed);
        in.titleMetadata.add(conflict);
        in.titleMetadata.add(valid);
        in.candidates.add(conflict);
        in.candidates.add(valid);
        in.library.add(library(seed, Models.WatchStatus.COMPLETED, 9));
        in.library.add(library(conflict, Models.WatchStatus.WATCHING, 8));
        in.library.add(library(conflict, Models.WatchStatus.COMPLETED, 9));
        in.library.add(library(valid, Models.WatchStatus.WATCHING, 8));

        List<Recommendation> result = new RecommendationEngine(in).recommend();
        for (Recommendation row : result) check(!row.title().equals("conflict"),
                "conflicting candidate must not be silently resolved");
        check(result.size() == 1 && result.get(0).title().equals("valid"),
                "valid candidate should survive conflict filtering");
    }

    private static void testNeutralFallback() {
        RecommendationEngine.Input in = input();
        Models.Anime low = anime("low");
        low.siteRating = 4;
        Models.Anime high = anime("high");
        high.siteRating = 9;
        in.popular.add(low);
        in.popular.add(high);

        List<Recommendation> result = new RecommendationEngine(in).recommend(2);
        check(result.size() == 2, "popular fallback should fill available slots");
        check(result.get(0).title().equals("high"), "popular rows must sort by site rating");
        for (Recommendation row : result) {
            check(row.neutral, "fallback rows must be marked neutral");
            check(Recommendation.NEUTRAL_POPULAR.equals(row.reasonCode), "wrong fallback reason code");
            check(row.reason.equals("Нейтральная популярная подборка"), "wrong fallback caption");
            check(row.matchedGenres.isEmpty(), "neutral rows must not claim genre matches");
        }
    }

    private static void testSiteRatingNotPersonal() {
        RecommendationEngine.Input in = input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo popular = title("popular", "action", "Экшен");
        Models.TitleInfo lessPopular = title("less", "action", "Экшен");
        popular.siteRating = 10;
        lessPopular.siteRating = 1;
        in.titleMetadata.add(seed);
        in.titleMetadata.add(popular);
        in.titleMetadata.add(lessPopular);
        in.candidates.add(popular);
        in.candidates.add(lessPopular);
        in.library.add(library(seed, Models.WatchStatus.COMPLETED, 9));

        List<Recommendation> result = new RecommendationEngine(in).recommend(2);
        check(result.size() == 2, "both genre matches should be returned");
        check(Double.compare(result.get(0).score, result.get(1).score) == 0,
                "site rating must not change personal score");
    }

    private static void testMissingMetadata() {
        RecommendationEngine.Input in = input();
        Models.Anime seed = anime("seed");
        Models.TitleInfo candidate = title("candidate", "action", "Экшен");
        in.titleMetadata.add(candidate);
        in.candidates.add(candidate);
        in.library.add(library(seed, Models.WatchStatus.COMPLETED, 9));

        List<Recommendation> result = new RecommendationEngine(in).recommend();
        check(result.isEmpty(), "missing seed metadata must not invent a genre profile");
    }

    private static void testDeterminism() {
        RecommendationEngine.Input first = input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo action = title("action", "action", "Экшен");
        Models.TitleInfo comedy = title("comedy", "comedy", "Комедия");
        first.titleMetadata.add(seed);
        first.titleMetadata.add(action);
        first.titleMetadata.add(comedy);
        first.candidates.add(action);
        first.candidates.add(comedy);
        first.library.add(library(seed, Models.WatchStatus.COMPLETED, 9));
        first.history.add(history(action, 100));
        first.favorites.add(action);
        Models.Anime popular = anime("popular");
        popular.siteRating = 7;
        first.popular.add(popular);

        RecommendationEngine.Input second = input();
        second.titleMetadata.add(comedy);
        second.titleMetadata.add(action);
        second.titleMetadata.add(seed);
        second.candidates.add(comedy);
        second.candidates.add(action);
        second.library.add(library(seed, Models.WatchStatus.COMPLETED, 9));
        second.history.add(history(action, 100));
        second.favorites.add(action);
        second.popular.add(popular);

        List<Recommendation> a = new RecommendationEngine(first).recommend(5);
        List<Recommendation> b = new RecommendationEngine(second).recommend(5);
        check(a.size() == b.size(), "deterministic result size differs");
        for (int i = 0; i < a.size(); i++) {
            Recommendation x = a.get(i);
            Recommendation y = b.get(i);
            check(x.title().equals(y.title()), "deterministic title order differs");
            check(Double.compare(x.score, y.score) == 0, "deterministic score differs");
            check(x.reason.equals(y.reason), "deterministic reason differs");
            check(x.neutral == y.neutral, "deterministic neutral flag differs");
            check(x.matchedGenres.equals(y.matchedGenres), "deterministic genres differ");
        }
    }

    private static void testLimitAndDuplicates() {
        RecommendationEngine.Input in = input();
        Models.TitleInfo seed = title("seed", "action", "Экшен");
        Models.TitleInfo action = title("action", "action", "Экшен");
        in.titleMetadata.add(seed);
        in.titleMetadata.add(action);
        in.candidates.add(action);
        in.candidates.add(action);
        in.library.add(library(seed, Models.WatchStatus.COMPLETED, 9));
        in.popular.add(action);
        in.popular.add(action);

        List<Recommendation> result = new RecommendationEngine(in).recommend(5);
        check(result.size() == 1, "duplicate candidate/popular rows must be suppressed");
        check(result.get(0).title().equals("action"), "wrong remaining row");
        check(new RecommendationEngine(in).recommend(1).size() == 1, "limit must be respected");
    }

    private static void testNulls() {
        RecommendationEngine.Input in = input();
        in.titleMetadata.add(null);
        in.candidates.add(null);
        in.library.add(null);
        in.history.add(null);
        in.favorites.add(null);
        in.popular.add(null);
        Models.TitleInfo candidate = title("candidate", null, null);
        candidate.genres.add(null);
        in.candidates.add(candidate);
        List<Recommendation> result = new RecommendationEngine(in).recommend();
        check(result.isEmpty(), "null and genre-less data must be ignored");
    }
}
