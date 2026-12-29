package com.myanimeworld.app.library;

import com.myanimeworld.app.Models;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plain-JVM tests for smart library organization (Stage V.3). */
public final class LibraryOrganizationTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testSortWithinCollection();
        testGroupByStatus();
        testGroupByGenre();
        testQuickFilters();
        testDisplayModes();
        testPinnedCollections();
        testSortAliasRegression();
        testStatusLabelRegression();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static Models.LibraryEntry entry(String title, String url, String status, long added,
                                             long activity, int watched, int total, int rating) {
        Models.LibraryEntry e = new Models.LibraryEntry();
        e.url = url;
        e.title = title;
        e.watchStatus = status;
        e.addedTs = added;
        e.updatedTs = activity;
        e.watchedCount = watched;
        e.totalEpisodesKnown = total;
        e.rating = rating;
        return e;
    }

    private static List<LibraryQuery.Row> rows(Models.LibraryEntry... entries) {
        return LibraryQuery.fromEntries(new ArrayList<Models.LibraryEntry>(Arrays.asList(entries)));
    }

    private static String titles(List<LibraryQuery.Row> rows) {
        StringBuilder out = new StringBuilder();
        for (LibraryQuery.Row row : rows) {
            if (out.length() > 0) out.append(',');
            out.append(row.displayTitle);
        }
        return out.toString();
    }

    private static String collectionNames(List<LibraryCollection> collections) {
        StringBuilder out = new StringBuilder();
        for (LibraryCollection collection : collections) {
            if (out.length() > 0) out.append(',');
            out.append(collection.name);
        }
        return out.toString();
    }

    private static Set<String> set(String... ids) {
        return new LinkedHashSet<String>(Arrays.asList(ids));
    }

    private static void testSortWithinCollection() {
        Models.LibraryEntry beta = entry("beta", "/pages/beta/", Models.WatchStatus.WATCHING, 20, 100, 1, 10, 5);
        Models.LibraryEntry alpha = entry("Alpha", "/pages/alpha/", Models.WatchStatus.PLANNED, 10, 300, 5, 10, 9);
        Models.LibraryEntry gamma = entry("Gamma", "/pages/gamma/", Models.WatchStatus.COMPLETED, 30, 200, 0, 10, 0);
        List<Models.LibraryEntry> input = new ArrayList<Models.LibraryEntry>(Arrays.asList(beta, alpha, gamma));
        List<LibraryQuery.Row> rows = LibraryQuery.fromEntries(input);

        check("sort: title ascending", "Alpha,beta,Gamma".equals(
                titles(LibraryOrganization.sortRows(rows, LibraryOrganization.SORT_TITLE))));
        check("sort: added descending", "Gamma,beta,Alpha".equals(
                titles(LibraryOrganization.sortRows(rows, LibraryOrganization.SORT_ADDED))));
        check("sort: activity descending", "Alpha,Gamma,beta".equals(
                titles(LibraryOrganization.sortRows(rows, LibraryOrganization.SORT_ACTIVITY))));
        check("sort: rating descending", "Alpha,beta,Gamma".equals(
                titles(LibraryOrganization.sortRows(rows, LibraryOrganization.SORT_RATING))));
        check("sort: progress descending", "Alpha,beta,Gamma".equals(
                titles(LibraryOrganization.sortRows(rows, LibraryOrganization.SORT_PROGRESS))));
        check("sort: watch status order", "beta,Alpha,Gamma".equals(
                titles(LibraryOrganization.sortRows(rows, LibraryOrganization.SORT_STATUS))));
        check("sort: unknown key falls back to activity", "Alpha,Gamma,beta".equals(
                titles(LibraryOrganization.sortRows(rows, "bogus"))));
        check("sort: empty key falls back to activity", "Alpha,Gamma,beta".equals(
                titles(LibraryOrganization.sortRows(rows, ""))));
        check("sort: input list not modified", input.get(0) == beta && input.get(1) == alpha
                && input.get(2) == gamma && rows.size() == 3);
        check("sort: null input is empty", LibraryOrganization.sortRows(null, "title").isEmpty());

        Models.LibraryEntry sameZ = entry("Same", "/z", Models.WatchStatus.WATCHING, 1, 1, 0, 1, 0);
        Models.LibraryEntry sameA = entry("Same", "/a", Models.WatchStatus.WATCHING, 1, 1, 0, 1, 0);
        List<LibraryQuery.Row> tied = rows(sameZ, sameA);
        List<LibraryQuery.Row> sorted = LibraryOrganization.sortRows(tied, LibraryOrganization.SORT_TITLE);
        check("sort: deterministic tie-break by url", "/a".equals(sorted.get(0).entry.url)
                && "/z".equals(sorted.get(1).entry.url));
    }

    private static void testGroupByStatus() {
        Models.LibraryEntry w2 = entry("W-two", "/w2", Models.WatchStatus.WATCHING, 1, 1, 0, 1, 0);
        Models.LibraryEntry w1 = entry("W-one", "/w1", Models.WatchStatus.WATCHING, 1, 1, 0, 1, 0);
        Models.LibraryEntry p1 = entry("P-one", "/p1", Models.WatchStatus.PLANNED, 1, 1, 0, 1, 0);
        Models.LibraryEntry c1 = entry("C-one", "/c1", Models.WatchStatus.COMPLETED, 1, 1, 0, 1, 0);
        Models.LibraryEntry h1 = entry("H-one", "/h1", Models.WatchStatus.ON_HOLD, 1, 1, 0, 1, 0);
        Models.LibraryEntry n1 = entry("N-one", "/n1", Models.WatchStatus.NONE, 1, 1, 0, 1, 0);
        Models.LibraryEntry u1 = entry("U-one", "/u1", "weird", 1, 1, 0, 1, 0);
        List<LibraryQuery.Row> rows = rows(w2, w1, p1, c1, h1, n1, u1);

        List<LibraryOrganization.Group> groups = LibraryOrganization.groupByStatus(rows, null);
        check("group status: dropped omitted, six groups present", groups.size() == 6);
        check("group status: deterministic values() order", groups.size() == 6
                && "watching".equals(groups.get(0).key) && "planned".equals(groups.get(1).key)
                && "completed".equals(groups.get(2).key) && "on_hold".equals(groups.get(3).key)
                && "".equals(groups.get(4).key) && "weird".equals(groups.get(5).key));
        check("group status: labels", groups.size() == 6
                && "Смотрю".equals(groups.get(0).label) && "Запланировано".equals(groups.get(1).label)
                && "Просмотрено".equals(groups.get(2).label) && "Отложено".equals(groups.get(3).label)
                && "Без статуса".equals(groups.get(4).label));
        check("group status: unknown status sorts after known ones",
                groups.size() == 6 && "weird".equals(groups.get(5).key));
        check("group status: input order preserved inside group", groups.size() == 6
                && "W-two,W-one".equals(titles(groups.get(0).rows)));

        List<LibraryOrganization.Group> sortedGroups = LibraryOrganization.groupByStatus(rows,
                LibraryOrganization.SORT_TITLE);
        check("group status: sort applies inside groups", sortedGroups.size() == 6
                && "W-one,W-two".equals(titles(sortedGroups.get(0).rows)));

        List<LibraryOrganization.Group> none = LibraryOrganization.groupRows(rows,
                LibraryOrganization.GROUP_NONE, null, null);
        check("group: none gives a single group with all rows", none.size() == 1
                && LibraryOrganization.GROUP_NONE.equals(none.get(0).key) && none.get(0).rows.size() == 7);

        boolean thrown = false;
        try {
            LibraryOrganization.groupRows(rows, "bogus", null, null);
        } catch (IllegalArgumentException expected) {
            thrown = true;
        }
        check("group: unknown groupBy rejected", thrown);
    }

    private static void testGroupByGenre() {
        Models.LibraryEntry e2 = entry("E-two", "/pages/e2/", Models.WatchStatus.WATCHING, 1, 1, 0, 1, 0);
        Models.LibraryEntry e1 = entry("E-one", "/pages/e1/", Models.WatchStatus.WATCHING, 1, 1, 0, 1, 0);
        Models.LibraryEntry e3 = entry("E-three", "/pages/e3/", Models.WatchStatus.WATCHING, 1, 1, 0, 1, 0);
        Models.LibraryEntry e4 = entry("E-four", "/pages/e4/", Models.WatchStatus.WATCHING, 1, 1, 0, 1, 0);
        List<LibraryQuery.Row> rows = rows(e2, e1, e3, e4);

        check("genre: legacy title key format", "legacy:animakima|/pages/e1/".equals(
                LibraryOrganization.titleKey(rows.get(1))));
        Models.LibraryEntry sourced = entry("S", "/pages/s/", Models.WatchStatus.WATCHING, 1, 1, 0, 1, 0);
        sourced.source = "animego";
        check("genre: legacy title key keeps source", "legacy:animego|/pages/s/".equals(
                LibraryOrganization.titleKey(LibraryQuery.fromEntries(
                        new ArrayList<Models.LibraryEntry>(Arrays.asList(sourced))).get(0))));
        LibraryQuery.Row canonicalRow = rows.get(1);
        canonicalRow.titleId = "abc123";
        check("genre: canonical title key", "canonical:abc123".equals(
                LibraryOrganization.titleKey(canonicalRow)));
        canonicalRow.titleId = "";

        Map<String, List<String>> genres = new HashMap<String, List<String>>();
        genres.put("legacy:animakima|/pages/e1/", Arrays.asList("Шонен", " Приключения ", "шонен"));
        genres.put("legacy:animakima|/pages/e2/", Arrays.asList("Шонен"));
        genres.put("legacy:animakima|/pages/e4/", Arrays.asList("", "  "));

        List<LibraryOrganization.Group> groups = LibraryOrganization.groupByGenre(rows, genres, null);
        check("group genre: three groups (two genres + other)", groups.size() == 3);
        check("group genre: groups sorted by label, other last", groups.size() == 3
                && "Приключения".equals(groups.get(0).label) && "Шонен".equals(groups.get(1).label)
                && LibraryOrganization.GROUP_OTHER_KEY.equals(groups.get(2).key)
                && LibraryOrganization.GROUP_OTHER_LABEL.equals(groups.get(2).label));
        check("group genre: multi-genre row appears in each genre group", groups.size() == 3
                && "E-one".equals(titles(groups.get(0).rows)) && "E-two,E-one".equals(titles(groups.get(1).rows)));
        check("group genre: case-insensitive dedupe keeps first display form", groups.size() == 3
                && "Шонен".equals(groups.get(1).label));
        check("group genre: unknown or blank genres fall into other", groups.size() == 3
                && "E-three,E-four".equals(titles(groups.get(2).rows)));

        List<LibraryOrganization.Group> sortedGroups = LibraryOrganization.groupByGenre(rows, genres,
                LibraryOrganization.SORT_TITLE);
        check("group genre: sort applies inside groups", sortedGroups.size() == 3
                && "E-one,E-two".equals(titles(sortedGroups.get(1).rows)));

        List<LibraryOrganization.Group> noMap = LibraryOrganization.groupByGenre(rows, null, null);
        check("group genre: missing map sends everything to other", noMap.size() == 1
                && LibraryOrganization.GROUP_OTHER_KEY.equals(noMap.get(0).key)
                && noMap.get(0).rows.size() == 4);
    }

    private static void testQuickFilters() {
        Models.LibraryEntry f1 = entry("F-watch", "/f1", Models.WatchStatus.WATCHING, 1, 1, 3, 10, 0);
        Models.LibraryEntry f2 = entry("F-plan", "/f2", Models.WatchStatus.PLANNED, 1, 1, 0, 10, 0);
        Models.LibraryEntry f3 = entry("F-done", "/f3", Models.WatchStatus.COMPLETED, 1, 1, 10, 10, 8);
        Models.LibraryEntry f4 = entry("F-none", "/f4", Models.WatchStatus.NONE, 1, 1, 0, 10, 0);
        List<Models.LibraryEntry> input = new ArrayList<Models.LibraryEntry>(Arrays.asList(f1, f2, f3, f4));
        List<LibraryQuery.Row> rows = LibraryQuery.fromEntries(input);

        check("filter: null and all keep every row", LibraryOrganization.quickFilter(rows, null).size() == 4
                && LibraryOrganization.quickFilter(rows, "all").size() == 4
                && LibraryOrganization.quickFilter(rows, "*").size() == 4
                && LibraryOrganization.quickFilter(rows, "").size() == 4);
        check("filter: status values", "F-watch".equals(titles(LibraryOrganization.quickFilter(rows, "watching")))
                && "F-plan".equals(titles(LibraryOrganization.quickFilter(rows, "planned")))
                && "F-done".equals(titles(LibraryOrganization.quickFilter(rows, "completed")))
                && LibraryOrganization.quickFilter(rows, "on_hold").isEmpty()
                && LibraryOrganization.quickFilter(rows, "dropped").isEmpty());
        check("filter: none keeps rows without status", "F-none".equals(titles(
                LibraryOrganization.quickFilter(rows, LibraryOrganization.FILTER_NO_STATUS))));
        check("filter: has_progress", "F-watch,F-done".equals(titles(LibraryOrganization.quickFilter(rows,
                LibraryOrganization.FILTER_HAS_PROGRESS))));
        check("filter: no_progress", "F-plan,F-none".equals(titles(LibraryOrganization.quickFilter(rows,
                LibraryOrganization.FILTER_NO_PROGRESS))));
        check("filter: rated", "F-done".equals(titles(LibraryOrganization.quickFilter(rows,
                LibraryOrganization.FILTER_RATED))));
        check("filter: unknown filter matches nothing", LibraryOrganization.quickFilter(rows, "bogus").isEmpty());
        check("filter: input order preserved", "F-watch,F-plan,F-done,F-none".equals(titles(
                LibraryOrganization.quickFilter(rows, "all"))));
        check("filter: input list not modified", input.size() == 4 && input.get(0) == f1 && rows.size() == 4);

        check("organize: filter then sort", "F-done,F-none,F-plan,F-watch".equals(titles(
                LibraryOrganization.organize(rows, null, LibraryOrganization.SORT_TITLE))));
        check("organize: status filter with sort", "F-done".equals(titles(LibraryOrganization.organize(rows,
                "completed", LibraryOrganization.SORT_TITLE))));
    }

    private static void testDisplayModes() {
        Models.LibraryEntry a = entry("Alpha", "/a", Models.WatchStatus.WATCHING, 1, 1, 5, 10, 8);
        Models.LibraryEntry b = entry("Beta", "/b", Models.WatchStatus.PLANNED, 1, 1, 0, 10, 0);
        List<LibraryQuery.Row> rows = rows(a, b);
        LibraryQuery.Row rowA = rows.get(0);
        LibraryQuery.Row rowB = rows.get(1);

        check("display: compact shows title and progress", "Alpha (50%)".equals(
                LibraryOrganization.displayText(rowA, LibraryOrganization.MODE_COMPACT)));
        check("display: compact without progress is title only", "Beta".equals(
                LibraryOrganization.displayText(rowB, LibraryOrganization.MODE_COMPACT)));
        check("display: expanded shows status, progress and rating", ("Alpha — Смотрю, 50%, оценка 8").equals(
                LibraryOrganization.displayText(rowA, LibraryOrganization.MODE_EXPANDED)));
        check("display: expanded without progress and rating", "Beta — Запланировано".equals(
                LibraryOrganization.displayText(rowB, LibraryOrganization.MODE_EXPANDED)));
        check("display: expanded with genres", ("Alpha — Смотрю, 50%, оценка 8, жанры: Шонен, Драма").equals(
                LibraryOrganization.displayText(rowA, LibraryOrganization.MODE_EXPANDED,
                        Arrays.asList("Шонен", "Драма"))));
        check("display: unknown mode falls back to compact", "Alpha (50%)".equals(
                LibraryOrganization.displayText(rowA, "wide")));
        check("display: null mode falls back to compact", "Alpha (50%)".equals(
                LibraryOrganization.displayText(rowA, null)));
        check("display: null row gives empty text", "".equals(
                LibraryOrganization.displayText(null, LibraryOrganization.MODE_EXPANDED)));
    }

    private static void testPinnedCollections() {
        LibraryCollection c1 = new LibraryCollection("id-1", "Beta", 100);
        LibraryCollection c2 = new LibraryCollection("id-2", "alpha", 100);
        LibraryCollection c3 = new LibraryCollection("id-3", "Gamma", 100);
        List<LibraryCollection> input = new ArrayList<LibraryCollection>(Arrays.asList(c1, c2, c3));

        check("pin: pinned collection first, sections sorted by name",
                "alpha,Beta,Gamma".equals(collectionNames(LibraryOrganization.sortCollections(input, set("id-2")))));
        check("pin: two pinned sorted by name before the rest",
                "Beta,Gamma,alpha".equals(collectionNames(LibraryOrganization.sortCollections(input, set("id-1", "id-3")))));
        check("pin: no pins sorts everything by name",
                "alpha,Beta,Gamma".equals(collectionNames(LibraryOrganization.sortCollections(input, set()))));
        check("pin: null pins sorts everything by name",
                "alpha,Beta,Gamma".equals(collectionNames(LibraryOrganization.sortCollections(input, null))));
        check("pin: input list not modified", input.get(0) == c1 && input.get(1) == c2 && input.get(2) == c3);
        check("pin: null input is empty", LibraryOrganization.sortCollections(null, set("id-1")).isEmpty());

        Set<String> toggled = LibraryOrganization.togglePin(null, "id-1");
        check("pin: toggle on empty set", toggled.size() == 1 && toggled.contains("id-1"));
        Set<String> base = set("id-1");
        Set<String> off = LibraryOrganization.togglePin(base, "id-1");
        check("pin: toggle removes existing id", off.isEmpty());
        Set<String> on = LibraryOrganization.togglePin(base, "id-2");
        check("pin: toggle adds new id", on.size() == 2 && on.contains("id-1") && on.contains("id-2"));
        check("pin: toggle does not modify the input set", base.size() == 1 && base.contains("id-1"));
        check("pin: empty id leaves set unchanged", LibraryOrganization.togglePin(base, "").size() == 1
                && LibraryOrganization.togglePin(base, null).size() == 1);
    }

    private static void testSortAliasRegression() {
        Models.LibraryEntry a = entry("A", "/a", Models.WatchStatus.WATCHING, 10, 300, 0, 1, 0);
        Models.LibraryEntry b = entry("B", "/b", Models.WatchStatus.WATCHING, 30, 100, 0, 1, 0);
        Models.LibraryEntry c = entry("C", "/c", Models.WatchStatus.WATCHING, 20, 200, 0, 1, 0);
        List<LibraryQuery.Row> input = rows(a, b, c);

        for (String alias : Arrays.asList("dateAdded", "addedTs")) {
            String actual = titles(LibraryOrganization.sortRows(input, alias));
            check("regression: " + alias + " sorts by added", "B,C,A".equals(actual));
            check("regression: " + alias + " matches LibraryQuery",
                    actual.equals(titles(LibraryQuery.sort(input, alias))));
        }
    }

    private static void testStatusLabelRegression() {
        Models.LibraryEntry empty = entry("Empty", "/empty", Models.WatchStatus.NONE, 1, 1, 0, 1, 0);
        Models.LibraryEntry unknown = entry("Unknown", "/unknown", "weird", 1, 1, 0, 1, 0);
        List<LibraryQuery.Row> input = rows(empty, unknown);
        List<LibraryOrganization.Group> groups = LibraryOrganization.groupByStatus(input, null);

        check("regression: empty and unknown statuses have distinct labels", groups.size() == 2
                && "Без статуса".equals(groups.get(0).label)
                && "Неизвестный статус".equals(groups.get(1).label));
        check("regression: expanded display distinguishes unknown status",
                "Unknown — Неизвестный статус".equals(LibraryOrganization.displayText(
                        input.get(1), LibraryOrganization.MODE_EXPANDED)));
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
