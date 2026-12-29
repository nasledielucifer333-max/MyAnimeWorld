package com.myanimeworld.app.search;

import com.myanimeworld.app.SearchScreen;
import com.myanimeworld.app.Source;
import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.Models;
import com.myanimeworld.app.models.SeasonKind;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plain-JVM contract tests for the Stage VII.3 search screen controller. */
public final class SearchUITests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        testStatesAndPartialErrors();
        testSnapshotRowsAndSourceLabels();
        testDataDerivedFilters();
        testSortingModes();
        testLibraryDuplicateProtection();
        testUnifiedResultRanking();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static SourceTitleSnapshot snapshot(String source, String title, String url) {
        SourceTitleSnapshot out = new SourceTitleSnapshot();
        out.source = source;
        out.sourceKey = title;
        out.title = title;
        out.originalUrl = url;
        out.canonicalUrl = url;
        return out;
    }

    private static SourceTitleSnapshot full(String source, String title, Integer year,
                                            String kind, String status) {
        SourceTitleSnapshot out = snapshot(source, title, "https://example/" + source + "/" + title);
        out.year = year;
        out.kind = kind;
        out.status = status;
        out.seasonKey = "1";
        out.episodesAvailable = 3;
        out.episodesTotal = 12;
        return out;
    }

    private static List<SourceTitleSnapshot> snapshots(SourceTitleSnapshot... values) {
        return new ArrayList<SourceTitleSnapshot>(Arrays.asList(values));
    }

    private static List<SearchScreen.Row> rows(SearchScreen.Row... values) {
        return new ArrayList<SearchScreen.Row>(Arrays.asList(values));
    }

    private static void testStatesAndPartialErrors() {
        SearchScreen.Controller controller = new SearchScreen.Controller();
        check("initial state is idle", controller.state() == SearchScreen.UiState.IDLE);
        controller.setLoading("наруто");
        check("loading state is explicit", controller.state() == SearchScreen.UiState.LOADING
                && controller.query().equals("наруто"));
        controller.setError("наруто", "network down");
        check("total failure is error state", controller.state() == SearchScreen.UiState.ERROR
                && controller.errorMessage().equals("network down"));

        UnifiedSearch.SearchResult empty = new UnifiedSearch.SearchResult(
                "empty", "empty", null, null, null, "", null);
        controller.setResult(empty);
        check("successful empty result is empty state", controller.state() == SearchScreen.UiState.EMPTY);

        SourceTitleSnapshot good = snapshot("good", "Good", "https://good/1");
        List<UnifiedSearch.SourceError> errors = new ArrayList<UnifiedSearch.SourceError>();
        errors.add(new UnifiedSearch.SourceError("bad", new Exception("boom")));
        UnifiedSearch.SearchResult partial = new UnifiedSearch.SearchResult(
                "good", "good", snapshots(good), null, errors, "", null);
        controller.setResult(partial);
        check("partial result retains content and error details", controller.state()
                == SearchScreen.UiState.CONTENT && controller.isPartial()
                && controller.sourceErrors().size() == 1);

        UnifiedSearch.SearchResult failed = new UnifiedSearch.SearchResult(
                "bad", "bad", null, null, errors, "", null);
        controller.setResult(failed);
        check("all sources failed produces error state", controller.state()
                == SearchScreen.UiState.ERROR && !controller.isPartial());
    }

    private static void testSnapshotRowsAndSourceLabels() {
        SourceTitleSnapshot value = full("animakima", "Наруто", 2002, SeasonKind.SEASON, "Full");
        SearchScreen.Row row = new SearchScreen.Row(value, null, null);
        check("source label is retained", row.sourceLabel.equals(Source.label("animakima")));
        check("snapshot becomes anime card model", row.anime.title.equals("Наруто")
                && row.anime.source.equals("animakima") && row.anime.year == 2002
                && row.anime.episodes.equals("3 из 12"));
        check("canonical url is used", row.anime.url.equals(value.canonicalUrl));
        check("missing gateway is explicit", !row.libraryAvailable
                && new SearchScreen.Controller().toggleLibrary(row)
                == SearchScreen.LibraryResult.UNAVAILABLE);
    }

    private static void testDataDerivedFilters() {
        SearchScreen.Row naruto = new SearchScreen.Row(
                full("animakima", "Наруто", 2002, SeasonKind.SEASON, "Full"), null, null);
        naruto.genres.add("Action");
        SearchScreen.Row film = new SearchScreen.Row(
                full("anilibria", "Фильм", 2020, SeasonKind.FILM, "Ongoing"), null, null);
        film.genres.add("Drama");
        SearchScreen.Row unknown = new SearchScreen.Row(
                full("anilibria", "Без метаданных", null, SeasonKind.UNKNOWN, ""), null, null);
        SearchScreen.Controller controller = new SearchScreen.Controller();
        controller.setRows(rows(naruto, film, unknown));

        SearchScreen.FilterOptions options = controller.filterOptions();
        check("filter options come from loaded data", options.sources.size() == 2
                && options.types.size() == 2 && options.genres.size() == 2
                && options.statuses.size() == 2 && options.years.size() == 2);
        check("empty metadata does not create a genre option", !options.genres.contains(""));

        SearchScreen.FilterState filters = controller.filters();
        filters.sources.add("animakima");
        controller.setFilters(filters);
        check("source filter selects only matching rows", controller.rows().size() == 1
                && controller.rows().get(0) == naruto);

        filters = controller.filters();
        filters.sources.clear();
        filters.types.add(SeasonKind.FILM);
        controller.setFilters(filters);
        check("type filter excludes unknown kind", controller.rows().size() == 1
                && controller.rows().get(0) == film);

        filters = controller.filters();
        filters.types.clear();
        filters.genres.add("Drama");
        controller.setFilters(filters);
        check("genre filter uses row metadata", controller.rows().size() == 1
                && controller.rows().get(0) == film);

        filters = controller.filters();
        filters.genres.clear();
        filters.yearFrom = 2010;
        controller.setFilters(filters);
        check("year filter excludes missing year", controller.rows().size() == 1
                && controller.rows().get(0) == film);

        filters = controller.filters();
        filters.yearFrom = 0;
        filters.status = "Full";
        controller.setFilters(filters);
        check("status filter is case insensitive", controller.rows().size() == 1
                && controller.rows().get(0) == naruto);

        filters = controller.filters();
        filters.status = "";
        filters.sources.add("missing");
        controller.setFilters(filters);
        check("filtered empty result remains representable", controller.rows().isEmpty());
    }

    private static void testSortingModes() {
        SearchScreen.Row weak = new SearchScreen.Row(
                full("a", "Я", 2001, SeasonKind.SEASON, ""), null, null);
        weak.relevanceScore = 0.2;
        SearchScreen.Row exact = new SearchScreen.Row(
                full("b", "А", 2020, SeasonKind.SEASON, ""), null, null);
        exact.relevanceScore = 0.9;
        SearchScreen.Row middle = new SearchScreen.Row(
                full("c", "М", 2010, SeasonKind.SEASON, ""), null, null);
        middle.relevanceScore = 0.5;
        SearchScreen.Controller controller = new SearchScreen.Controller();
        controller.setRows(rows(weak, exact, middle));

        check("relevance sort is default", controller.rows().get(0) == exact
                && controller.rows().get(1) == middle && controller.rows().get(2) == weak);
        SearchScreen.FilterState filters = controller.filters();
        filters.sort = SearchScreen.SortMode.YEAR;
        controller.setFilters(filters);
        check("year sort puts newer titles first and unknown last", controller.rows().get(0) == exact
                && controller.rows().get(1) == middle && controller.rows().get(2) == weak);
        filters = controller.filters();
        filters.sort = SearchScreen.SortMode.TITLE;
        controller.setFilters(filters);
        check("title sort uses normalized title", controller.rows().get(0) == exact
                && controller.rows().get(1) == middle && controller.rows().get(2) == weak);
    }

    private static final class FakeLibrary implements SearchScreen.LibraryGateway {
        final Set<String> urls = new HashSet<String>();
        int addCalls = 0;
        boolean fail;

        @Override public boolean isInLibrary(Models.Anime anime) {
            return anime != null && urls.contains(anime.url);
        }

        @Override public boolean addToLibrary(Models.Anime anime) {
            addCalls++;
            if (fail) return false;
            if (anime == null || anime.url == null) return false;
            urls.add(anime.url);
            return true;
        }
    }

    private static void testLibraryDuplicateProtection() {
        FakeLibrary library = new FakeLibrary();
        SourceTitleSnapshot value = snapshot("a", "Title", "https://a/title");
        SearchScreen.Row first = new SearchScreen.Row(value, null, library);
        SearchScreen.Row duplicate = new SearchScreen.Row(value, null, library);
        SearchScreen.Controller controller = new SearchScreen.Controller(library);
        controller.setRows(rows(first, duplicate));

        check("first library action adds", controller.toggleLibrary(first)
                == SearchScreen.LibraryResult.ADDED && library.addCalls == 1);
        check("duplicate rows share library state", first.inLibrary && duplicate.inLibrary);
        check("second action never toggles/removes", controller.toggleLibrary(first)
                == SearchScreen.LibraryResult.ALREADY_PRESENT && library.addCalls == 1
                && library.urls.size() == 1);

        library.fail = true;
        SearchScreen.Row other = new SearchScreen.Row(
                snapshot("a", "Other", "https://a/other"), null, library);
        check("failed library write is reported", controller.toggleLibrary(other)
                == SearchScreen.LibraryResult.ERROR);
        SearchScreen.Controller noGateway = new SearchScreen.Controller();
        check("missing library gateway is unavailable", noGateway.toggleLibrary(
                new SearchScreen.Row(value, null, null)) == SearchScreen.LibraryResult.UNAVAILABLE);
        SourceTitleSnapshot noUrl = snapshot("a", "No URL", "");
        int callsBeforeMissingUrl = library.addCalls;
        check("missing url cannot create a library entry", controller.toggleLibrary(
                new SearchScreen.Row(noUrl, null, library)) == SearchScreen.LibraryResult.UNAVAILABLE
                && library.addCalls == callsBeforeMissingUrl);
    }

    private static void testUnifiedResultRanking() {
        SourceTitleSnapshot weak = snapshot("a", "Наруто 2", "https://a/2");
        SourceTitleSnapshot exact = snapshot("b", "Наруто", "https://b/1");
        UnifiedSearch.SearchResult result = new UnifiedSearch.SearchResult(
                "наруто", "наруто", snapshots(weak, exact), null, null, "", null);
        SearchScreen.Controller controller = new SearchScreen.Controller();
        controller.setResult(result);
        check("controller consumes ranker rather than source order", controller.rows().size() == 2
                && controller.rows().get(0).snapshot == exact
                && controller.rows().get(0).relevanceLevel == SearchRanker.Level.EXACT
                && controller.rows().get(1).relevanceLevel == SearchRanker.Level.WEAK);
        check("source identity survives ranking", controller.rows().get(0).sourceLabel
                .equals("b"));

        SourceTitleSnapshot origin = snapshot("a", "Наруто", "https://a/1");
        Map<SourceTitleSnapshot, List<SourceTitleSnapshot>> origins =
                new IdentityHashMap<SourceTitleSnapshot, List<SourceTitleSnapshot>>();
        origins.put(exact, snapshots(exact, origin));
        UnifiedSearch.SearchResult merged = new UnifiedSearch.SearchResult(
                "наруто", "наруто", snapshots(exact), null, null, "", origins);
        controller.setResult(merged);
        check("merged result keeps every source label", controller.rows().get(0).sourceIds.size() == 2
                && controller.rows().get(0).sourceLabel.contains("a")
                && controller.rows().get(0).sourceLabel.contains("b"));
        SearchScreen.FilterState mergedFilters = controller.filters();
        mergedFilters.sources.add("a");
        controller.setFilters(mergedFilters);
        check("source filter matches merged origins", controller.rows().size() == 1);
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
