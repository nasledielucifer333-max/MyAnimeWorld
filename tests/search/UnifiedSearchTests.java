package com.myanimeworld.app.search;

import com.myanimeworld.app.adapter.AdapterException;
import com.myanimeworld.app.adapter.PlayerRef;
import com.myanimeworld.app.adapter.SourceAdapter;
import com.myanimeworld.app.adapter.SourceCapabilities;
import com.myanimeworld.app.adapter.SourceRegistry;
import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.models.SeasonKind;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Plain-JVM regression tests for the Stage VII.1 unified search core. */
public final class UnifiedSearchTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testNormalizationAndEmptyQuery();
        testParallelExecutionAndStableOrder();
        testIndependentSourceErrors();
        testExactAndCrossSourceDeduplication();
        testConflictingTitlesRemainSeparate();
        testUnsupportedSourcesAndDefensiveCopies();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static class FakeAdapter implements SourceAdapter {
        final String id;
        boolean supportsSearch = true;
        boolean nullCapabilities;
        boolean runtimeFailure;
        String failure;
        String query = "";
        int calls = 0;
        List<SourceTitleSnapshot> rows = new ArrayList<SourceTitleSnapshot>();

        FakeAdapter(String id) {
            this.id = id;
        }

        @Override public String sourceId() {
            return id;
        }

        @Override public SourceCapabilities capabilities() {
            if (nullCapabilities) return null;
            return new SourceCapabilities(id, supportsSearch, true, true, false, false, false, false);
        }

        @Override public List<SourceTitleSnapshot> search(String query) throws AdapterException {
            this.query = query;
            calls++;
            if (runtimeFailure) throw new IllegalStateException("runtime-" + id);
            if (failure != null) throw new AdapterException(failure);
            return rows;
        }

        @Override public List<SourceTitleSnapshot> loadTitle(String url) {
            return new ArrayList<SourceTitleSnapshot>();
        }

        @Override public List<SourceTitleSnapshot> catalog(String section, int page) {
            return new ArrayList<SourceTitleSnapshot>();
        }

        @Override public PlayerRef player(String ref, String sid) {
            return new PlayerRef();
        }

        @Override public String downloadLink(String ref, String sid) throws AdapterException {
            throw new AdapterException("unsupported");
        }
    }

    /** Both calls must enter before either can finish; first finishes after second. */
    private static final class ParallelAdapter extends FakeAdapter {
        private final CountDownLatch entered;
        private final CountDownLatch secondDone;
        private final boolean waitForSecond;

        ParallelAdapter(String id, CountDownLatch entered, CountDownLatch secondDone,
                        boolean waitForSecond) {
            super(id);
            this.entered = entered;
            this.secondDone = secondDone;
            this.waitForSecond = waitForSecond;
        }

        @Override public List<SourceTitleSnapshot> search(String query) throws AdapterException {
            this.query = query;
            calls++;
            entered.countDown();
            try {
                if (!entered.await(2, TimeUnit.SECONDS)) {
                    throw new AdapterException("requests were not parallel");
                }
                if (waitForSecond) {
                    if (!secondDone.await(2, TimeUnit.SECONDS)) {
                        throw new AdapterException("second request did not finish");
                    }
                } else {
                    secondDone.countDown();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AdapterException("interrupted", e);
            }
            return rows;
        }
    }

    private static SourceTitleSnapshot snapshot(String source, String key, String title, String url) {
        SourceTitleSnapshot out = new SourceTitleSnapshot();
        out.source = source;
        out.sourceKey = key;
        out.title = title;
        out.originalUrl = url;
        out.canonicalUrl = url;
        return out;
    }

    private static SourceTitleSnapshot full(String source, String key, String title,
                                            String url, int year) {
        SourceTitleSnapshot out = snapshot(source, key, title, url);
        out.year = year;
        out.kind = SeasonKind.SEASON;
        out.seasonKey = "1";
        out.seasonNumber = 1;
        out.poster = "https://img.example/poster.jpg";
        out.complete = true;
        out.episodes.add(new SourceTitleSnapshot.EpisodeInfo("501", "Серия 1", 0));
        return out;
    }

    private static List<SourceAdapter> adapters(SourceAdapter... values) {
        return new ArrayList<SourceAdapter>(Arrays.asList(values));
    }

    private static void testNormalizationAndEmptyQuery() throws Exception {
        FakeAdapter adapter = new FakeAdapter("a");
        UnifiedSearch search = new UnifiedSearch(adapters(adapter));
        UnifiedSearch.SearchResult result = search.search("  ＮＡＲＵＴＯ!!!  ");
        check("NFKC lowercase punctuation normalization", result.normalizedQuery.equals("naruto"));
        check("normalized query is sent to adapter", adapter.query.equals("naruto"));
        check("raw query is retained", result.query.equals("  ＮＡＲＵＴＯ!!!  "));
        check("ё normalization", UnifiedSearch.normalizeQuery("  Ёлка   тест!!! ").equals("елка тест"));
        check("query length is bounded", UnifiedSearch.normalizeQuery(repeat('x', 120)).length() == 80);

        FakeAdapter emptyAdapter = new FakeAdapter("empty");
        UnifiedSearch.SearchResult empty = new UnifiedSearch(adapters(emptyAdapter)).search(" \n\t ");
        check("empty normalized query is rejected", empty.error.equals(UnifiedSearch.EMPTY_QUERY));
        check("empty query does not call adapters", emptyAdapter.calls == 0 && empty.results.isEmpty());
    }

    private static void testParallelExecutionAndStableOrder() throws Exception {
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch secondDone = new CountDownLatch(1);
        ParallelAdapter first = new ParallelAdapter("first", entered, secondDone, true);
        ParallelAdapter second = new ParallelAdapter("second", entered, secondDone, false);
        first.rows.add(snapshot("first", "1", "First", "https://first/1"));
        second.rows.add(snapshot("second", "2", "Second", "https://second/2"));
        SourceRegistry registry = new SourceRegistry();
        registry.register(first);
        registry.register(second);

        UnifiedSearch.SearchResult result = new UnifiedSearch(registry).search("test");
        check("independent requests execute in parallel", result.errors.isEmpty()
                && first.calls == 1 && second.calls == 1);
        check("result order follows adapters not completion order", result.results.size() == 2
                && result.results.get(0).source.equals("first")
                && result.results.get(1).source.equals("second"));
    }

    private static void testIndependentSourceErrors() throws Exception {
        FakeAdapter bad = new FakeAdapter("bad");
        bad.failure = "boom";
        FakeAdapter badRuntime = new FakeAdapter("bad-runtime");
        badRuntime.runtimeFailure = true;
        FakeAdapter good = new FakeAdapter("good");
        good.rows.add(snapshot("good", "1", "Good", "https://good/1"));

        UnifiedSearch.SearchResult result = new UnifiedSearch(adapters(bad, badRuntime, good)).search("test");
        check("checked and runtime source failures are isolated", result.errors.size() == 2);
        check("error identifies source and message", result.errors.get(0).sourceId.equals("bad")
                && result.errors.get(0).message.contains("boom"));
        check("successful source still returns results", result.results.size() == 1
                && result.results.get(0).source.equals("good"));
        check("per-source outcomes are preserved", result.sources.get(0).error != null
                && result.sources.get(1).error != null && result.sources.get(2).isSuccess());
    }

    private static void testExactAndCrossSourceDeduplication() throws Exception {
        FakeAdapter sameSource = new FakeAdapter("a");
        sameSource.rows.add(snapshot("a", "stable", "Title", "https://a/1"));
        sameSource.rows.add(snapshot("a", "stable", "Title duplicate", "https://a/1"));
        UnifiedSearch.SearchResult exact = new UnifiedSearch(adapters(sameSource)).search("test");
        check("same-source stable id deduplicates", exact.results.size() == 1);
        check("merged origins retain both records", exact.origins(exact.results.get(0)).size() == 2);

        FakeAdapter left = new FakeAdapter("left");
        FakeAdapter right = new FakeAdapter("right");
        left.rows.add(full("left", "left-key", "Same Title", "https://left/title", 2020));
        right.rows.add(full("right", "right-key", "Same Title", "https://right/title", 2020));
        UnifiedSearch.SearchResult merged = new UnifiedSearch(adapters(left, right)).search("test");
        check("reliable cross-source duplicate is merged", merged.results.size() == 1);
        check("all source origins survive merge", merged.origins(merged.results.get(0)).size() == 2
                && merged.sourceIds(merged.results.get(0)).contains("left")
                && merged.sourceIds(merged.results.get(0)).contains("right"));
        check("raw per-source records are retained", merged.sources.get(0).results.size() == 1
                && merged.sources.get(1).results.size() == 1);
    }

    private static void testConflictingTitlesRemainSeparate() throws Exception {
        FakeAdapter left = new FakeAdapter("left");
        FakeAdapter right = new FakeAdapter("right");
        left.rows.add(full("left", "left-key", "Same Title", "https://left/title", 2020));
        right.rows.add(full("right", "right-key", "Same Title", "https://right/title", 2022));
        UnifiedSearch.SearchResult result = new UnifiedSearch(adapters(left, right)).search("test");
        check("same title with conflicting years is not merged", result.results.size() == 2);
    }

    private static void testUnsupportedSourcesAndDefensiveCopies() throws Exception {
        FakeAdapter unsupported = new FakeAdapter("off");
        unsupported.supportsSearch = false;
        FakeAdapter nullCapabilities = new FakeAdapter("null");
        nullCapabilities.nullCapabilities = true;
        UnifiedSearch.SearchResult skipped = new UnifiedSearch(
                adapters(unsupported, nullCapabilities)).search("test");
        check("unsupported sources are not called", unsupported.calls == 0 && nullCapabilities.calls == 0);
        check("unsupported outcomes are explicit and not failures", skipped.sources.size() == 2
                && !skipped.sources.get(0).supported && !skipped.sources.get(1).supported
                && skipped.errors.isEmpty());

        SourceTitleSnapshot shared = snapshot("", "shared", "Shared", "https://shared/1");
        FakeAdapter first = new FakeAdapter("first");
        FakeAdapter second = new FakeAdapter("second");
        first.rows.add(shared);
        second.rows.add(shared);
        UnifiedSearch.SearchResult copies = new UnifiedSearch(adapters(first, second)).search("test");
        check("source metadata is authoritative on result copies", copies.sources.get(0).results.get(0).source.equals("first")
                && copies.sources.get(1).results.get(0).source.equals("second"));
        check("adapter input snapshot is not mutated", shared.source.isEmpty());
    }

    private static String repeat(char value, int count) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < count; i++) out.append(value);
        return out.toString();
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
