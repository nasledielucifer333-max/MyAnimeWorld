package com.myanimeworld.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.Arrays;

/** Plain-JVM regression tests for StatsScreen library filtering and metrics. */
public final class StatsScreenTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testAllLibraryMetricsUseExplicitEntries();
        testImplicitEntriesAndEmptyInputAreExcluded();
        testStatsUsesSharedMetricsPath();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testAllLibraryMetricsUseExplicitEntries() {
        StatsScreen.LibraryMetrics metrics = StatsScreen.computeLibraryMetrics(Arrays.asList(
                entry("watching", Models.WatchStatus.WATCHING, 5, 8),
                entry("planned", Models.WatchStatus.PLANNED, 2, 4),
                entry("completed", Models.WatchStatus.COMPLETED, 10, 10),
                entry("onHold", Models.WatchStatus.ON_HOLD, 1, 0),
                entry("dropped", Models.WatchStatus.DROPPED, 3, 6),
                entry("null-status", null, 100, 10),
                entry("empty-status", "", 100, 10),
                entry("none-status", Models.WatchStatus.NONE, 100, 10),
                null));
        check("stats: only explicit-status entries are counted", metrics.entries.size() == 5);
        check("stats: status metrics use filtered entries", metrics.watching == 1
                && metrics.planned == 1 && metrics.completed == 1 && metrics.onHold == 1
                && metrics.dropped == 1);
        check("stats: watched episodes use filtered entries", metrics.watchedEpisodes == 21);
        check("stats: rating count and sum use filtered entries", metrics.rated == 4
                && metrics.ratingSum == 28);
        check("stats: average rating is calculated from filtered values",
                metrics.rated > 0 && (double) metrics.ratingSum / metrics.rated == 7.0);
        boolean implicitPresent = false;
        for (Models.LibraryEntry entry : metrics.entries) {
            if ("null-status".equals(entry.title) || "empty-status".equals(entry.title)
                    || "none-status".equals(entry.title)) implicitPresent = true;
        }
        check("stats: implicit entries do not leak into chart source", !implicitPresent);
    }

    private static void testImplicitEntriesAndEmptyInputAreExcluded() {
        StatsScreen.LibraryMetrics nullInput = StatsScreen.computeLibraryMetrics(null);
        check("stats: null input produces empty metrics", nullInput.entries.isEmpty()
                && nullInput.watchedEpisodes == 0 && nullInput.rated == 0
                && nullInput.ratingSum == 0 && nullInput.watching == 0);
        StatsScreen.LibraryMetrics implicit = StatsScreen.computeLibraryMetrics(Arrays.asList(
                entry("null-status", null, 100, 10),
                entry("empty-status", "", 100, 10),
                entry("none-status", Models.WatchStatus.NONE, 100, 10)));
        check("stats: null/empty/NONE statuses are all excluded", implicit.entries.isEmpty()
                && implicit.watchedEpisodes == 0 && implicit.rated == 0
                && implicit.ratingSum == 0);
    }

    private static void testStatsUsesSharedMetricsPath() throws Exception {
        String source = read(new File("java/com/myanimeworld/app/StatsScreen.java"));
        check("stats: screen computes metrics through shared filtered helper",
                source.contains("computeLibraryMetrics(Store.library())")
                        && source.contains("List<Models.LibraryEntry> lib = metrics.entries;")
                        && source.contains("episodeRows(lib)"));
        check("stats: raw unfiltered library assignment is gone",
                !source.contains("List<Models.LibraryEntry> lib = Store.library();"));
    }

    private static Models.LibraryEntry entry(String title, String status, int watched, int rating) {
        Models.LibraryEntry entry = new Models.LibraryEntry();
        entry.title = title;
        entry.url = "/pages/" + title + "/";
        entry.watchStatus = status;
        entry.watchedCount = watched;
        entry.rating = rating;
        return entry;
    }

    private static String read(File file) throws Exception {
        FileInputStream in = new FileInputStream(file);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) >= 0) if (count > 0) out.write(buffer, 0, count);
            return new String(out.toByteArray(), "UTF-8");
        } finally {
            in.close();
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
