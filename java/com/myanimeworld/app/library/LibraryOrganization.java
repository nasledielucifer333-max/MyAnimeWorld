package com.myanimeworld.app.library;

import com.myanimeworld.app.Models;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic, network-free smart organization of library collections (Stage V.3).
 *
 * Pure logic on top of {@link LibraryQuery.Row} and {@link LibraryCollection}:
 * sorting inside a collection, quick filters, grouping by watch status or by
 * reliably supplied genres, compact/expanded display text and pinned-first
 * collection ordering. Never writes storage and never mutates input lists or
 * sets; every returned list or set is a new instance.
 */
public final class LibraryOrganization {
    private LibraryOrganization() {}

    /** Sort keys; overlapping values match {@link LibraryQuery}. */
    public static final String SORT_TITLE = "title";
    public static final String SORT_ADDED = "added";
    public static final String SORT_ACTIVITY = "activity";
    public static final String SORT_RATING = "rating";
    public static final String SORT_PROGRESS = "progress";
    public static final String SORT_STATUS = "status";

    /** Quick filters; {@link Models.WatchStatus} values are also valid filters. */
    public static final String FILTER_ALL = "all";
    public static final String FILTER_NO_STATUS = "none";
    public static final String FILTER_HAS_PROGRESS = "has_progress";
    public static final String FILTER_NO_PROGRESS = "no_progress";
    public static final String FILTER_RATED = "rated";

    /** Grouping keys. */
    public static final String GROUP_NONE = "none";
    public static final String GROUP_STATUS = "status";
    public static final String GROUP_GENRE = "genre";
    /** Fallback group key for rows without reliably known genres. */
    public static final String GROUP_OTHER_KEY = "other";
    public static final String GROUP_OTHER_LABEL = "Без жанра";

    /** Display modes for {@link #displayText}. */
    public static final String MODE_COMPACT = "compact";
    public static final String MODE_EXPANDED = "expanded";

    /** One named group of rows; groups have a deterministic order. */
    public static final class Group {
        public final String key;
        public final String label;
        public final List<LibraryQuery.Row> rows = new ArrayList<LibraryQuery.Row>();

        Group(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    /** V.2 title key of a row: canonical when the row has a canonical title id, else legacy. */
    public static String titleKey(LibraryQuery.Row row) {
        if (row == null) return "";
        if (!value(row.titleId).isEmpty()) return "canonical:" + row.titleId;
        Models.LibraryEntry entry = row.entry;
        if (entry == null || value(entry.url).isEmpty()) return "";
        String source = value(entry.source);
        if (source.isEmpty()) source = "animakima";
        return "legacy:" + source + "|" + entry.url;
    }

    /**
     * Quick filter over rows; input order is preserved and the input list is not
     * modified. Null, empty, "all" or "*" keeps every row. An unknown filter
     * matches nothing (same predictability rule as LibraryQuery status filters).
     */
    public static List<LibraryQuery.Row> quickFilter(List<LibraryQuery.Row> input, String filter) {
        List<LibraryQuery.Row> out = new ArrayList<LibraryQuery.Row>();
        String f = value(filter).trim().toLowerCase(Locale.ROOT);
        boolean all = f.isEmpty() || FILTER_ALL.equals(f) || "*".equals(f);
        for (LibraryQuery.Row row : rows(input)) {
            if (all || matchesFilter(row, f)) out.add(row);
        }
        return out;
    }

    private static boolean matchesFilter(LibraryQuery.Row row, String filter) {
        Models.LibraryEntry entry = row.entry;
        if (FILTER_NO_STATUS.equals(filter)) return value(entry.watchStatus).isEmpty();
        if (FILTER_HAS_PROGRESS.equals(filter)) return row.hasProgress;
        if (FILTER_NO_PROGRESS.equals(filter)) return !row.hasProgress;
        if (FILTER_RATED.equals(filter)) return entry.rating > 0;
        for (String status : Models.WatchStatus.values()) {
            if (!status.isEmpty() && status.equals(filter)) {
                return value(entry.watchStatus).equals(status);
            }
        }
        return false;
    }

    /**
     * Sort rows inside a collection without modifying the input. Unknown, empty
     * or legacy sort keys fall back to activity order, like LibraryQuery.
     */
    public static List<LibraryQuery.Row> sortRows(List<LibraryQuery.Row> input, String sort) {
        List<LibraryQuery.Row> out = rows(input);
        Collections.sort(out, comparator(normalizeSort(sort)));
        return out;
    }

    /** Quick filter followed by sorting inside a collection. */
    public static List<LibraryQuery.Row> organize(List<LibraryQuery.Row> input, String filter, String sort) {
        return sortRows(quickFilter(input, filter), sort);
    }

    /**
     * Groups rows by watch status or by genres.
     *
     * Genre grouping uses only the caller-supplied {@code genresByTitleKey} map
     * (V.2 title key to genre names): rows whose key is missing or has no usable
     * genres fall into the {@link #GROUP_OTHER_KEY} group, which is always last.
     * A row with several genres appears in each of its genre groups; genre names
     * are deduplicated case-insensitively, keeping the first display form.
     *
     * Group order: status groups follow {@link Models.WatchStatus#values()} order
     * (unknown statuses after known ones), genre groups are sorted by label
     * case-insensitively. Empty groups are omitted. Rows inside a group are
     * sorted by {@code sort} when it is non-empty, otherwise input order is
     * preserved. Unknown groupBy values throw IllegalArgumentException.
     */
    public static List<Group> groupRows(List<LibraryQuery.Row> input, String groupBy,
                                        Map<String, List<String>> genresByTitleKey, String sort) {
        String g = value(groupBy).trim().toLowerCase(Locale.ROOT);
        boolean keepOrder = value(sort).trim().isEmpty();
        List<Group> groups = new ArrayList<Group>();
        if (g.isEmpty() || GROUP_NONE.equals(g)) {
            Group single = new Group(GROUP_NONE, "");
            single.rows.addAll(rows(input));
            groups.add(finish(single, keepOrder, sort));
            return groups;
        }
        if (GROUP_STATUS.equals(g)) {
            Map<String, Group> byStatus = new LinkedHashMap<String, Group>();
            for (LibraryQuery.Row row : rows(input)) {
                String status = value(row.entry.watchStatus);
                Group group = byStatus.get(status);
                if (group == null) {
                    group = new Group(status, statusLabel(status));
                    byStatus.put(status, group);
                }
                group.rows.add(row);
            }
            List<String> keys = new ArrayList<String>(byStatus.keySet());
            Collections.sort(keys, statusGroupComparator());
            for (String key : keys) groups.add(finish(byStatus.get(key), keepOrder, sort));
            return groups;
        }
        if (GROUP_GENRE.equals(g)) {
            Map<String, Group> byGenre = new LinkedHashMap<String, Group>();
            Group other = new Group(GROUP_OTHER_KEY, GROUP_OTHER_LABEL);
            for (LibraryQuery.Row row : rows(input)) {
                List<String> genres = normalizeGenres(
                        genresByTitleKey == null ? null : genresByTitleKey.get(titleKey(row)));
                if (genres.isEmpty()) {
                    other.rows.add(row);
                    continue;
                }
                for (String genre : genres) {
                    String genreKey = genre.toLowerCase(Locale.ROOT);
                    Group group = byGenre.get(genreKey);
                    if (group == null) {
                        group = new Group(genreKey, genre);
                        byGenre.put(genreKey, group);
                    }
                    group.rows.add(row);
                }
            }
            List<Group> genreGroups = new ArrayList<Group>(byGenre.values());
            Collections.sort(genreGroups, new Comparator<Group>() {
                @Override public int compare(Group a, Group b) {
                    int by = a.label.compareToIgnoreCase(b.label);
                    return by != 0 ? by : a.key.compareTo(b.key);
                }
            });
            for (Group group : genreGroups) groups.add(finish(group, keepOrder, sort));
            if (!other.rows.isEmpty()) groups.add(finish(other, keepOrder, sort));
            return groups;
        }
        throw new IllegalArgumentException("unknown groupBy: " + groupBy);
    }

    public static List<Group> groupByStatus(List<LibraryQuery.Row> input, String sort) {
        return groupRows(input, GROUP_STATUS, null, sort);
    }

    public static List<Group> groupByGenre(List<LibraryQuery.Row> input,
                                           Map<String, List<String>> genresByTitleKey, String sort) {
        return groupRows(input, GROUP_GENRE, genresByTitleKey, sort);
    }

    /**
     * One-line display text. Compact mode shows the title and, when present, the
     * progress percent. Expanded mode additionally shows the watch status label,
     * progress, user rating and optionally genres. Any mode other than
     * {@link #MODE_EXPANDED} is treated as compact; a null row gives an empty text.
     */
    public static String displayText(LibraryQuery.Row row, String mode) {
        return displayText(row, mode, null);
    }

    public static String displayText(LibraryQuery.Row row, String mode, List<String> genres) {
        if (row == null || row.entry == null) return "";
        StringBuilder out = new StringBuilder(value(row.displayTitle));
        if (!MODE_EXPANDED.equals(value(mode))) {
            if (row.hasProgress) out.append(" (").append(row.progressPercent).append("%)");
            return out.toString();
        }
        out.append(" — ").append(statusLabel(row.entry.watchStatus));
        if (row.hasProgress) out.append(", ").append(row.progressPercent).append('%');
        if (row.entry.rating > 0) out.append(", оценка ").append(row.entry.rating);
        List<String> names = normalizeGenres(genres);
        if (!names.isEmpty()) {
            out.append(", жанры: ");
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) out.append(", ");
                out.append(names.get(i));
            }
        }
        return out.toString();
    }

    /**
     * Pinned-first ordering of collections: pinned collections come first, both
     * sections are sorted by name case-insensitively (ties by id). The input list
     * is not modified. Pin persistence is outside this class (CollectionManager).
     */
    public static List<LibraryCollection> sortCollections(List<LibraryCollection> input,
                                                          Set<String> pinnedIds) {
        List<LibraryCollection> pinned = new ArrayList<LibraryCollection>();
        List<LibraryCollection> rest = new ArrayList<LibraryCollection>();
        if (input != null) {
            for (LibraryCollection collection : input) {
                if (collection == null) continue;
                if (pinnedIds != null && pinnedIds.contains(collection.id)) pinned.add(collection);
                else rest.add(collection);
            }
        }
        Collections.sort(pinned, collectionByName());
        Collections.sort(rest, collectionByName());
        pinned.addAll(rest);
        return pinned;
    }

    /**
     * Returns a new pinned-id set with the collection id toggled; the input set is
     * not modified. A null or empty id leaves the set unchanged.
     */
    public static Set<String> togglePin(Set<String> pinnedIds, String collectionId) {
        Set<String> out = new LinkedHashSet<String>();
        if (pinnedIds != null) out.addAll(pinnedIds);
        String id = value(collectionId);
        if (!id.isEmpty() && !out.remove(id)) out.add(id);
        return out;
    }

    private static Group finish(Group group, boolean keepOrder, String sort) {
        if (!keepOrder && group.rows.size() > 1) {
            Collections.sort(group.rows, comparator(normalizeSort(sort)));
        }
        return group;
    }

    private static List<LibraryQuery.Row> rows(List<LibraryQuery.Row> input) {
        List<LibraryQuery.Row> out = new ArrayList<LibraryQuery.Row>();
        if (input != null) {
            for (LibraryQuery.Row row : input) {
                if (row != null && row.entry != null) out.add(row);
            }
        }
        return out;
    }

    private static Comparator<LibraryQuery.Row> comparator(final String sort) {
        return new Comparator<LibraryQuery.Row>() {
            @Override public int compare(LibraryQuery.Row a, LibraryQuery.Row b) {
                if (a == b) return 0;
                if (a == null) return 1;
                if (b == null) return -1;
                int by;
                if (SORT_TITLE.equals(sort)) {
                    by = titleOf(a).compareToIgnoreCase(titleOf(b));
                    if (by != 0) return by;
                } else if (SORT_ADDED.equals(sort)) {
                    by = Long.compare(b.entry.addedTs, a.entry.addedTs);
                    if (by != 0) return by;
                } else if (SORT_RATING.equals(sort)) {
                    by = Integer.compare(b.entry.rating, a.entry.rating);
                    if (by != 0) return by;
                } else if (SORT_PROGRESS.equals(sort)) {
                    by = Integer.compare(b.progressPercent, a.progressPercent);
                    if (by != 0) return by;
                    by = Integer.compare(b.watchedCount, a.watchedCount);
                    if (by != 0) return by;
                } else if (SORT_STATUS.equals(sort)) {
                    by = Integer.compare(statusIndex(a.entry.watchStatus), statusIndex(b.entry.watchStatus));
                    if (by != 0) return by;
                } else {
                    by = Long.compare(b.activityTs, a.activityTs);
                    if (by != 0) return by;
                }
                by = titleOf(a).compareToIgnoreCase(titleOf(b));
                if (by != 0) return by;
                by = value(a.titleId).compareTo(value(b.titleId));
                if (by != 0) return by;
                by = value(a.entry.url).compareTo(value(b.entry.url));
                if (by != 0) return by;
                return value(a.entry.source).compareTo(value(b.entry.source));
            }
        };
    }

    private static String normalizeSort(String sort) {
        String s = value(sort).trim();
        if (SORT_TITLE.equals(s) || SORT_ADDED.equals(s) || SORT_RATING.equals(s)
                || SORT_PROGRESS.equals(s) || SORT_STATUS.equals(s)) return s;
        if (SORT_ACTIVITY.equals(s) || s.isEmpty()) return SORT_ACTIVITY;
        if ("name".equals(s)) return SORT_TITLE;
        if ("dateAdded".equals(s) || "addedTs".equals(s)) return SORT_ADDED;
        return SORT_ACTIVITY;
    }

    private static int statusIndex(String status) {
        String[] values = Models.WatchStatus.values();
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(value(status))) return i;
        }
        return values.length;
    }

    private static String statusLabel(String status) {
        String s = value(status);
        if (s.isEmpty()) return Models.WatchStatus.label(s);
        for (String known : Models.WatchStatus.values()) {
            if (known.equals(s)) return Models.WatchStatus.label(s);
        }
        return "Неизвестный статус";
    }

    private static Comparator<String> statusGroupComparator() {
        return new Comparator<String>() {
            @Override public int compare(String a, String b) {
                int by = Integer.compare(statusIndex(a), statusIndex(b));
                if (by != 0) return by;
                return a.compareToIgnoreCase(b);
            }
        };
    }

    private static List<String> normalizeGenres(List<String> genres) {
        List<String> out = new ArrayList<String>();
        if (genres == null) return out;
        Set<String> seen = new LinkedHashSet<String>();
        for (String genre : genres) {
            String name = value(genre).trim();
            if (name.isEmpty()) continue;
            if (seen.add(name.toLowerCase(Locale.ROOT))) out.add(name);
        }
        return out;
    }

    private static Comparator<LibraryCollection> collectionByName() {
        return new Comparator<LibraryCollection>() {
            @Override public int compare(LibraryCollection a, LibraryCollection b) {
                int by = value(a.name).compareToIgnoreCase(value(b.name));
                if (by != 0) return by;
                return value(a.id).compareTo(value(b.id));
            }
        };
    }

    private static String titleOf(LibraryQuery.Row row) {
        return value(row.displayTitle);
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
