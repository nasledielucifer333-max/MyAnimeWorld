package com.myanimeworld.app.search;

import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.models.SeasonKind;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Plain-JVM tests for relevance ranking; no result merging is performed. */
public final class SearchRankerTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        testTitleSignalsAndRelevanceOrder();
        testMetadataSignalsAndConflicts();
        testWeakNoDataAndMetadataOnlyQueries();
        testNoMergingAndDeterministicTies();
        testUnifiedSearchRankingRetainsSource();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static SourceTitleSnapshot snapshot(String title) {
        SourceTitleSnapshot out = new SourceTitleSnapshot();
        out.source = "source";
        out.sourceKey = title;
        out.title = title;
        out.originalUrl = "https://example/" + title;
        out.canonicalUrl = out.originalUrl;
        return out;
    }

    private static SourceTitleSnapshot full(String title, Integer year, String kind,
                                            Integer season) {
        SourceTitleSnapshot out = snapshot(title);
        out.year = year;
        out.kind = kind;
        out.seasonNumber = season;
        out.seasonKey = season == null ? "" : String.valueOf(season);
        return out;
    }

    private static List<SourceTitleSnapshot> list(SourceTitleSnapshot... values) {
        return new ArrayList<SourceTitleSnapshot>(Arrays.asList(values));
    }

    private static void testTitleSignalsAndRelevanceOrder() {
        SourceTitleSnapshot weak = snapshot("Наруто 2");
        SourceTitleSnapshot alternative = snapshot("Другое");
        alternative.altNames.add("Наруто");
        SourceTitleSnapshot transliteration = snapshot("Naruto");
        SourceTitleSnapshot exact = snapshot("Наруто");
        List<SourceTitleSnapshot> input = list(weak, alternative, transliteration, exact);

        List<SearchRanker.RankedResult> ranked = SearchRanker.rank("наруто", input);
        check("exact original title is first", ranked.get(0).snapshot == exact
                && ranked.get(0).level == SearchRanker.Level.EXACT);
        check("alternative title is probable", ranked.get(1).snapshot == alternative
                && ranked.get(1).level == SearchRanker.Level.PROBABLE);
        check("transliteration/language variant is probable", ranked.get(2).snapshot == transliteration
                && ranked.get(2).level == SearchRanker.Level.PROBABLE
                && ranked.get(2).reasons.toString().contains("transliteration"));
        check("fuzzy title is weak", ranked.get(3).snapshot == weak
                && ranked.get(3).level == SearchRanker.Level.WEAK);
        check("ranking does not mutate input order", input.get(0) == weak && input.get(3) == exact);

        List<SearchRanker.RankedResult> latinQuery = SearchRanker.rank("Naruto", list(exact));
        check("Latin query matches Cyrillic title through transliteration",
                latinQuery.get(0).level == SearchRanker.Level.PROBABLE
                        && latinQuery.get(0).reasons.toString().contains("transliteration"));
        check("alternative title explanation is retained",
                ranked.get(1).reasons.toString().contains("alternative/original"));
    }

    private static void testMetadataSignalsAndConflicts() {
        SourceTitleSnapshot exact = full("Наруто", 2002, SeasonKind.SEASON, 1);
        SourceTitleSnapshot wrongYear = full("Наруто", 2003, SeasonKind.SEASON, 1);
        SourceTitleSnapshot wrongKind = full("Наруто", 2002, SeasonKind.FILM, 1);
        SourceTitleSnapshot wrongSeason = full("Наруто", 2002, SeasonKind.SEASON, 2);
        SourceTitleSnapshot unknown = full("Наруто", null, SeasonKind.UNKNOWN, null);
        List<SourceTitleSnapshot> input = list(wrongYear, wrongKind, wrongSeason, unknown, exact);

        List<SearchRanker.RankedResult> ranked = SearchRanker.rank(
                "наруто 2002 сезон 1 тв", input);
        check("year kind and season increase exact relevance", ranked.get(0).snapshot == exact
                && ranked.get(0).level == SearchRanker.Level.EXACT && ranked.get(0).score >= 0.90);
        check("year conflict lowers relevance", find(ranked, wrongYear).level == SearchRanker.Level.WEAK);
        check("film versus season conflict lowers relevance",
                find(ranked, wrongKind).level == SearchRanker.Level.WEAK);
        check("season conflict lowers relevance",
                find(ranked, wrongSeason).level == SearchRanker.Level.WEAK);
        check("unknown metadata is not treated as contradiction",
                find(ranked, unknown).level == SearchRanker.Level.EXACT);
    }

    private static void testWeakNoDataAndMetadataOnlyQueries() {
        SourceTitleSnapshot fuzzy = snapshot("Наруто 2");
        SourceTitleSnapshot unrelated = snapshot("Совсем другое");
        SourceTitleSnapshot noTitle = full("", 2002, SeasonKind.SEASON, 1);
        List<SearchRanker.RankedResult> ranked = SearchRanker.rank(
                "наруто", list(fuzzy, unrelated, noTitle, null));
        check("fuzzy match has WEAK level", find(ranked, fuzzy).level == SearchRanker.Level.WEAK);
        check("unrelated title has NO_DATA level",
                find(ranked, unrelated).level == SearchRanker.Level.NO_DATA);
        check("snapshot without title data has NO_DATA level",
                find(ranked, noTitle).level == SearchRanker.Level.NO_DATA);
        check("null snapshot is handled as NO_DATA", ranked.get(ranked.size() - 1).snapshot == null
                && ranked.get(ranked.size() - 1).level == SearchRanker.Level.NO_DATA);

        SourceTitleSnapshot yearMatch = full("Наруто", 2002, SeasonKind.SEASON, 1);
        SourceTitleSnapshot yearMismatch = full("Наруто", 2003, SeasonKind.SEASON, 1);
        List<SearchRanker.RankedResult> metadata = SearchRanker.rank(
                "2002", list(yearMatch, yearMismatch));
        check("metadata-only query can produce WEAK match", find(metadata, yearMatch).level
                == SearchRanker.Level.WEAK);
        check("metadata-only conflict has NO_DATA level", find(metadata, yearMismatch).level
                == SearchRanker.Level.NO_DATA);

        SourceTitleSnapshot film = full("Any", 2020, SeasonKind.FILM, null);
        SourceTitleSnapshot season = full("Any", 2020, SeasonKind.SEASON, 1);
        List<SearchRanker.RankedResult> kindOnly = SearchRanker.rank("фильм 2020", list(film, season));
        check("kind/year metadata-only match is weak", find(kindOnly, film).level
                == SearchRanker.Level.WEAK);
        check("kind conflict is not promoted", find(kindOnly, season).level
                == SearchRanker.Level.NO_DATA);
    }

    private static void testNoMergingAndDeterministicTies() {
        SourceTitleSnapshot film = full("Название", 2020, SeasonKind.FILM, null);
        SourceTitleSnapshot season = full("Название", 2020, SeasonKind.SEASON, 1);
        SourceTitleSnapshot ova = full("Название", 2020, SeasonKind.OVA, null);
        List<SourceTitleSnapshot> input = list(season, ova, film);
        List<SearchRanker.RankedResult> ranked = SearchRanker.rank("название фильм", input);
        check("ranker never merges film season or OVA", ranked.size() == 3 && input.size() == 3);
        check("requested kind ranks first without deleting conflicts", ranked.get(0).snapshot == film
                && ranked.get(0).level == SearchRanker.Level.EXACT);
        check("season and OVA conflicts remain separate weak rows",
                find(ranked, season).level == SearchRanker.Level.WEAK
                        && find(ranked, ova).level == SearchRanker.Level.WEAK);

        SourceTitleSnapshot first = snapshot("Same");
        SourceTitleSnapshot second = snapshot("Same");
        List<SearchRanker.RankedResult> ties = SearchRanker.rank("same", list(first, second));
        check("equal relevance preserves deterministic input order", ties.get(0).snapshot == first
                && ties.get(1).snapshot == second && ties.get(0).originalIndex == 0
                && ties.get(1).originalIndex == 1);
    }

    private static void testUnifiedSearchRankingRetainsSource() {
        SourceTitleSnapshot weak = snapshot("Наруто 2");
        SourceTitleSnapshot exact = snapshot("Наруто");
        UnifiedSearch.SearchResult source = new UnifiedSearch.SearchResult(
                "наруто", "наруто", list(weak, exact), null, null, "", null);
        SearchRanker.Ranking ranking = SearchRanker.rank(source);
        check("UnifiedSearch ranking retains original result object", ranking.source == source);
        check("UnifiedSearch ranking sorts snapshots by relevance", ranking.results.get(0) == exact
                && ranking.results.get(1) == weak);
        check("ranking items expose levels", ranking.items.get(0).level == SearchRanker.Level.EXACT
                && ranking.items.get(1).level == SearchRanker.Level.WEAK);
    }

    private static SearchRanker.RankedResult find(List<SearchRanker.RankedResult> rows,
                                                   SourceTitleSnapshot snapshot) {
        for (SearchRanker.RankedResult row : rows) if (row.snapshot == snapshot) return row;
        throw new AssertionError("snapshot not found");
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
