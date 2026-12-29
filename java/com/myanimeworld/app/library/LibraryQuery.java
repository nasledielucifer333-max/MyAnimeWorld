package com.myanimeworld.app.library;

import com.myanimeworld.app.Models;
import com.myanimeworld.app.StoreFacade;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSeason;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.progress.CanonicalProgress;
import com.myanimeworld.app.progress.UnifiedProgressService;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Deterministic, network-free library querying (Stage V.1).
 *
 * The Android screen normally supplies rows from {@link #fromSnapshot}, which
 * reuses StoreFacade's canonical projection and UnifiedProgressService's
 * aggregation. {@link #fromEntries} is the legacy fallback. This class never
 * writes storage, merges titles, or transfers per-source positions.
 */
public final class LibraryQuery {
    private LibraryQuery() {}

    public static final String SORT_TITLE = "title";
    public static final String SORT_ADDED = "added";
    public static final String SORT_ACTIVITY = "activity";
    public static final String SORT_UPDATED = "updated";
    public static final String SORT_RATING = "rating";
    public static final String SORT_PROGRESS = "progress";
    public static final String ALL_STATUSES = "*";

    /** A UI-ready library row. The original entry remains available for existing Store actions. */
    public static final class Row {
        public Models.LibraryEntry entry;
        public AnimeTitle title;
        public String titleId = "";
        public String displayTitle = "";
        public String searchText = "";
        public int watchedCount = 0;
        public int totalEpisodes = 0;
        public int progressPercent = 0;
        public boolean hasProgress = false;
        public boolean conflict = false;
        public long activityTs = 0;
        public String lastEpisodeId = "";
        public String lastEpisodeLabel = "";
        public String nextEpisodeId = "";
        public String nextEpisodeLabel = "";
        public PlaybackTarget playback;

        private Row(Models.LibraryEntry entry) {
            this.entry = entry;
            if (entry == null) return;
            displayTitle = value(entry.title);
            searchText = displayTitle;
            watchedCount = Math.max(0, entry.watchedCount);
            totalEpisodes = totalEpisodes(entry);
            progressPercent = percent(watchedCount, totalEpisodes);
            hasProgress = hasProgress(entry);
            activityTs = entry.lastWatchTs > 0 ? entry.lastWatchTs : entry.updatedTs;
            lastEpisodeLabel = value(entry.lastEpLabel);
            if (lastEpisodeLabel.isEmpty() && entry.lastEpIndex >= 0) {
                lastEpisodeLabel = "Серия " + (entry.lastEpIndex + 1);
            }
            nextEpisodeLabel = legacyNextLabel(entry);
            playback = legacyPlayback(entry);
        }
    }

    /** Source-specific playback coordinates; index is never a canonical episode index. */
    public static final class PlaybackTarget {
        public String url = "";
        public String sid = "";
        public int index = -1;
        public String label = "";
        public String title = "";
        public boolean available = false;
    }

    /** Legacy/list input without a canonical snapshot. */
    public static List<Row> fromEntries(List<Models.LibraryEntry> entries) {
        List<Row> out = new ArrayList<Row>();
        if (entries == null) return out;
        for (Models.LibraryEntry entry : entries) {
            if (entry != null) out.add(new Row(entry));
        }
        return out;
    }

    /** Rows for the main library: implicit favorites/history entries have no explicit status. */
    public static List<Row> explicitStatusOnly(List<Row> input) {
        List<Row> out = new ArrayList<Row>();
        if (input != null) for (Row row : input) {
            if (row == null || row.entry == null) continue;
            String status = row.entry.watchStatus;
            if (status == null || status.isEmpty() || Models.WatchStatus.NONE.equals(status)) continue;
            out.add(row);
        }
        return out;
    }

    /**
     * Build rows from one stable StoreFacade snapshot. Canonical watched counts
     * remain the StoreFacade projection; canonical episode structure supplies
     * total count, labels and safe next/resume targets.
     */
    public static List<Row> fromSnapshot(StoreFacade.HomeSnapshot snapshot,
                                         UnifiedProgressService progress) throws Exception {
        List<Row> out = new ArrayList<Row>();
        if (snapshot == null) return out;
        Map<String, Map<String, CanonicalProgress>> bulk =
                new LinkedHashMap<String, Map<String, CanonicalProgress>>();
        if (progress != null && snapshot.titles != null && !snapshot.titles.isEmpty()) {
            Map<String, Map<String, CanonicalProgress>> loaded =
                    progress.readAll(snapshot.titles, snapshot.progressJson);
            if (loaded != null) bulk.putAll(loaded);
        }
        Map<String, TitleData> data = new LinkedHashMap<String, TitleData>();
        if (snapshot.titles != null) {
            for (AnimeTitle title : snapshot.titles) {
                if (title == null) continue;
                data.put(title.id, new TitleData(title, bulk.get(title.id)));
            }
        }
        if (snapshot.library == null) return out;
        for (Models.LibraryEntry entry : snapshot.library) {
            if (entry == null) continue;
            Row row = new Row(entry);
            AnimeTitle title = findTitle(snapshot, entry);
            if (title != null) enrich(row, title, data.get(title.id), snapshot.episodeStates);
            out.add(row);
        }
        return out;
    }

    /** Filter and sort rows without changing the input list or any stored data. */
    public static List<Row> apply(List<Row> input, String query, String status, String sort) {
        String q = value(query).trim().toLowerCase(Locale.ROOT);
        List<Row> out = new ArrayList<Row>();
        if (input != null) {
            for (Row row : input) {
                if (row == null || row.entry == null) continue;
                if (!q.isEmpty() && !value(row.searchText).toLowerCase(Locale.ROOT).contains(q)) continue;
                if (!matchesStatus(row.entry.watchStatus, status)) continue;
                out.add(row);
            }
        }
        Collections.sort(out, comparator(sort));
        return out;
    }

    /** Convenience entry-list API for callers that do not need canonical row metadata. */
    public static List<Models.LibraryEntry> query(List<Models.LibraryEntry> entries,
                                                   String query, String status, String sort) {
        List<Row> rows = apply(fromEntries(entries), query, status, sort);
        List<Models.LibraryEntry> out = new ArrayList<Models.LibraryEntry>();
        for (Row row : rows) out.add(row.entry);
        return out;
    }

    public static List<Row> filterByStatus(List<Row> input, String status) {
        return apply(input, "", status, SORT_ACTIVITY);
    }

    public static List<Row> sort(List<Row> input, String sort) {
        return apply(input, "", null, sort);
    }

    private static boolean matchesStatus(String actual, String requested) {
        if (requested == null || ALL_STATUSES.equals(requested) || "all".equals(requested)) return true;
        return value(actual).equals(value(requested));
    }

    private static Comparator<Row> comparator(String sort) {
        final String mode = normalizeSort(sort);
        return new Comparator<Row>() {
            @Override public int compare(Row a, Row b) {
                if (a == b) return 0;
                if (a == null) return 1;
                if (b == null) return -1;
                int by;
                if (SORT_TITLE.equals(mode)) {
                    by = titleKey(a).compareToIgnoreCase(titleKey(b));
                    if (by != 0) return by;
                } else if (SORT_ADDED.equals(mode)) {
                    by = Long.compare(b.entry.addedTs, a.entry.addedTs);
                    if (by != 0) return by;
                } else if (SORT_RATING.equals(mode)) {
                    by = Integer.compare(b.entry.rating, a.entry.rating);
                    if (by != 0) return by;
                } else if (SORT_PROGRESS.equals(mode)) {
                    by = Integer.compare(b.progressPercent, a.progressPercent);
                    if (by != 0) return by;
                    by = Integer.compare(b.watchedCount, a.watchedCount);
                    if (by != 0) return by;
                } else {
                    by = Long.compare(b.activityTs, a.activityTs);
                    if (by != 0) return by;
                }
                by = titleKey(a).compareToIgnoreCase(titleKey(b));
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
        String s = value(sort);
        if (SORT_TITLE.equals(s) || SORT_ADDED.equals(s) || SORT_RATING.equals(s)
                || SORT_PROGRESS.equals(s)) return s;
        if (SORT_ACTIVITY.equals(s) || SORT_UPDATED.equals(s) || s.isEmpty()) return SORT_ACTIVITY;
        if ("name".equals(s)) return SORT_TITLE;
        if ("dateAdded".equals(s) || "addedTs".equals(s)) return SORT_ADDED;
        return SORT_ACTIVITY;
    }

    private static String titleKey(Row row) {
        return value(row.displayTitle);
    }

    private static void enrich(Row row, AnimeTitle title, TitleData data,
                               List<EpisodeUserState> episodeStates) {
        row.title = title;
        row.titleId = value(title.id);
        if (row.displayTitle.isEmpty()) row.displayTitle = value(title.canonicalTitle);
        row.searchText = searchText(row.entry, title);
        if (data == null) data = new TitleData(title, null);
        row.totalEpisodes = data.visibleEpisodes.size() > 0
                ? data.visibleEpisodes.size() : totalEpisodes(row.entry);
        int canonicalWatched = canonicalWatched(data);
        // StoreFacade already includes unique canonical and unmatched legacy watched states.
        // Use its count when present; canonical count is only a fallback for older projections.
        row.watchedCount = row.entry.watchedCount > 0
                ? row.entry.watchedCount : canonicalWatched;
        row.progressPercent = percent(row.watchedCount, row.totalEpisodes);
        row.conflict = title.userState != null && title.userState.conflict;
        for (AnimeEpisode episode : data.visibleEpisodes) {
            CanonicalProgress p = data.progress.get(episode.id);
            if (p != null && p.conflict) row.conflict = true;
        }

        Activity latest = latestActivity(data, episodeStates, row.entry);
        row.activityTs = row.entry.lastWatchTs > 0 ? row.entry.lastWatchTs : row.entry.updatedTs;
        if (latest != null) {
            // Confirmed per-source activity is authoritative over a stale legacy projection.
            row.activityTs = latest.ts;
            row.lastEpisodeId = latest.episode.id;
            row.lastEpisodeLabel = displayLabel(latest.episode, latest.ref);
            if (row.lastEpisodeLabel.isEmpty()) row.lastEpisodeLabel = value(row.entry.lastEpLabel);
            row.playback = targetForActivity(data, latest, row.entry);
        } else {
            if (title.userState != null && !value(title.userState.lastEpisodeId).isEmpty()) {
                row.lastEpisodeId = value(title.userState.lastEpisodeId);
                AnimeEpisode episode = findById(data, row.lastEpisodeId);
                if (episode != null && row.lastEpisodeLabel.isEmpty()) {
                    row.lastEpisodeLabel = displayLabel(episode, null);
                }
            }
            row.playback = initialPlayback(data, row.entry);
        }
        if (row.lastEpisodeLabel.isEmpty()) row.lastEpisodeLabel = value(row.entry.lastEpLabel);
        row.hasProgress = row.hasProgress || row.watchedCount > 0 || latest != null
                || row.entry.lastWatchTs > 0 || row.entry.lastPosMs > 0
                || row.entry.lastDurMs > 0 || !value(row.entry.lastSid).isEmpty();
        Next next = nextEpisode(data, latest);
        row.nextEpisodeId = next == null ? "" : next.episode.id;
        row.nextEpisodeLabel = next == null ? "" : displayLabel(next.episode, next.ref);
        if (next != null && next.conflict) row.conflict = true;
    }

    private static String searchText(Models.LibraryEntry entry, AnimeTitle title) {
        StringBuilder out = new StringBuilder();
        appendSearch(out, entry.title);
        appendSearch(out, title.canonicalTitle);
        if (title.altNames != null) for (String alias : title.altNames) appendSearch(out, alias);
        return out.toString();
    }

    private static void appendSearch(StringBuilder out, String value) {
        String v = value(value);
        if (v.isEmpty()) return;
        if (out.length() > 0) out.append('\n');
        out.append(v);
    }

    private static int canonicalWatched(TitleData data) {
        int count = 0;
        for (AnimeEpisode episode : data.visibleEpisodes) {
            CanonicalProgress p = data.progress.get(episode.id);
            boolean watched = p != null ? p.watched
                    : data.progress.isEmpty() && data.title.userState != null
                    && data.title.userState.watchedEpisodeIds.contains(episode.id);
            if (watched) count++;
        }
        return count;
    }

    private static Activity latestActivity(TitleData data, List<EpisodeUserState> states,
                                           Models.LibraryEntry entry) {
        Activity best = null;
        boolean sourceActivity = hasSourceActivity(data, states);
        for (int i = 0; i < data.visibleEpisodes.size(); i++) {
            AnimeEpisode episode = data.visibleEpisodes.get(i);
            EpisodeUserState latestState = null;
            if (states != null) for (EpisodeUserState state : states) {
                if (state == null || !data.sources.containsKey(state.sourceEntryId)
                        || !isActivity(state)) continue;
                AnimeEpisode mapped = findCanonicalUnambiguous(data.title,
                        state.sourceEntryId, state.sid);
                if (mapped == null || !mapped.id.equals(episode.id)) continue;
                if (!value(state.episodeId).isEmpty() && !episode.id.equals(state.episodeId)) continue;
                if (latestState == null || compareState(state, latestState) > 0) latestState = state;
            }
            long ts = latestState == null ? 0 : latestState.updatedTs;
            CanonicalProgress progress = data.progress.get(episode.id);
            if (progress != null) ts = Math.max(ts, progress.lastWatchedTs);
            if (!sourceActivity && data.title.userState != null
                    && episode.id.equals(value(data.title.userState.lastEpisodeId))) {
                ts = Math.max(ts, data.title.userState.lastWatchTs);
            }
            if (ts <= 0) continue;
            Activity candidate = new Activity(episode, latestState, i, ts);
            if (latestState != null) {
                candidate.sourceEntry = data.sources.get(latestState.sourceEntryId);
                candidate.ref = findRef(episode, latestState.sourceEntryId, latestState.sid);
            } else if (!value(entry.lastSid).isEmpty()) {
                candidate.ref = findRefForEntry(data, episode, entry);
                if (candidate.ref != null) candidate.sourceEntry = data.sources.get(candidate.ref.sourceEntryId);
            }
            if (best == null || compareActivity(candidate, best) > 0) best = candidate;
        }
        return best;
    }

    private static boolean hasSourceActivity(TitleData data, List<EpisodeUserState> states) {
        if (states == null) return false;
        for (EpisodeUserState state : states) {
            if (state == null || !data.sources.containsKey(state.sourceEntryId) || !isActivity(state)) continue;
            AnimeEpisode mapped = findCanonicalUnambiguous(data.title, state.sourceEntryId, state.sid);
            if (mapped != null && (value(state.episodeId).isEmpty() || mapped.id.equals(state.episodeId))) {
                return true;
            }
        }
        return false;
    }

    private static int compareState(EpisodeUserState a, EpisodeUserState b) {
        int byTime = Long.compare(a.updatedTs, b.updatedTs);
        if (byTime != 0) return byTime;
        int bySource = value(a.sourceEntryId).compareTo(value(b.sourceEntryId));
        if (bySource != 0) return bySource;
        return value(a.sid).compareTo(value(b.sid));
    }

    private static int compareActivity(Activity a, Activity b) {
        int byTime = Long.compare(a.ts, b.ts);
        if (byTime != 0) return byTime;
        // Lower canonical position wins an exact timestamp tie, deterministically.
        int byOrder = Integer.compare(b.order, a.order);
        if (byOrder != 0) return byOrder;
        int bySource = value(a.sourceId).compareTo(value(b.sourceId));
        if (bySource != 0) return bySource;
        return value(a.sid).compareTo(value(b.sid));
    }

    private static Next nextEpisode(TitleData data, Activity latest) {
        int start = 0;
        if (latest != null) {
            start = isResolvedWatched(data, latest.episode) ? latest.order + 1 : latest.order;
        }
        for (int i = Math.max(0, start); i < data.visibleEpisodes.size(); i++) {
            AnimeEpisode episode = data.visibleEpisodes.get(i);
            CanonicalProgress p = data.progress.get(episode.id);
            if (p != null && p.conflict) return new Next(episode, firstRef(episode), true);
            if (!isResolvedWatched(data, episode)) return new Next(episode, firstRef(episode), false);
        }
        return null;
    }

    private static boolean isResolvedWatched(TitleData data, AnimeEpisode episode) {
        CanonicalProgress p = data.progress.get(episode.id);
        if (p != null) return p.watched && !p.conflict;
        return data.progress.isEmpty() && data.title.userState != null
                && data.title.userState.watchedEpisodeIds.contains(episode.id);
    }

    private static PlaybackTarget targetForActivity(TitleData data, Activity activity,
                                                     Models.LibraryEntry entry) {
        AnimeSourceEntry source = activity.sourceEntry;
        AnimeEpisodeRef ref = activity.ref;
        if ((source == null || ref == null) && !value(entry.lastSid).isEmpty()) {
            ref = findRefForEntry(data, activity.episode, entry);
            if (ref != null) source = data.sources.get(ref.sourceEntryId);
        }
        if (source == null || ref == null || value(source.url).isEmpty()) return null;
        if (value(ref.sourceEpisodeSid).isEmpty() && ref.sourceIndex < 0) return null;
        PlaybackTarget out = new PlaybackTarget();
        out.url = value(source.url);
        out.sid = value(ref.sourceEpisodeSid);
        // PlayerActivity resolves the source index by sid; never pass sourceIndex with a sid.
        out.index = value(ref.sourceEpisodeSid).isEmpty() ? ref.sourceIndex : -1;
        out.label = !value(ref.label).isEmpty() ? value(ref.label) : displayLabel(activity.episode, ref);
        out.title = value(entry.title);
        out.available = true;
        return out;
    }

    private static PlaybackTarget initialPlayback(TitleData data, Models.LibraryEntry entry) {
        if (data.visibleEpisodes.isEmpty()) {
            AnimeSourceEntry selected = null;
            for (AnimeSourceEntry source : data.title.sourceEntries) {
                if (source == null || value(source.url).isEmpty()) continue;
                if (value(entry.url).equals(value(source.url))
                        && (value(entry.source).isEmpty() || value(entry.source).equals(value(source.source)))) {
                    selected = source;
                    break;
                }
            }
            if (selected == null) for (AnimeSourceEntry source : data.title.sourceEntries) {
                if (source == null || value(source.url).isEmpty()) continue;
                if (selected != null) return null; // do not guess between sources
                selected = source;
            }
            if (selected == null) return null;
            PlaybackTarget out = new PlaybackTarget();
            out.url = value(selected.url);
            out.title = value(entry.title);
            out.available = true;
            return out;
        }
        AnimeEpisode first = data.visibleEpisodes.get(0);
        AnimeEpisodeRef selected = null;
        AnimeSourceEntry selectedSource = null;
        for (AnimeEpisodeRef ref : first.sourceRefs) {
            if (ref == null || !ref.confirmed) continue;
            if (selected != null) return null; // do not guess between sources
            selected = ref;
            selectedSource = data.sources.get(ref.sourceEntryId);
        }
        if (selected == null || selectedSource == null || value(selectedSource.url).isEmpty()) return null;
        if (value(selected.sourceEpisodeSid).isEmpty() && selected.sourceIndex < 0) return null;
        PlaybackTarget out = new PlaybackTarget();
        out.url = value(selectedSource.url);
        out.sid = value(selected.sourceEpisodeSid);
        out.index = value(selected.sourceEpisodeSid).isEmpty() ? selected.sourceIndex : -1;
        out.label = displayLabel(first, selected);
        out.title = value(entry.title);
        out.available = true;
        return out;
    }

    private static PlaybackTarget legacyPlayback(Models.LibraryEntry entry) {
        if (entry == null || value(entry.url).isEmpty()) return null;
        PlaybackTarget out = new PlaybackTarget();
        out.url = value(entry.url);
        out.title = value(entry.title);
        out.label = value(entry.lastEpLabel);
        if (!value(entry.lastSid).isEmpty()) {
            out.sid = value(entry.lastSid);
            // PlayerActivity resolves the source index by sid; never pass a canonical index here.
            out.index = -1;
        } else {
            out.index = entry.lastEpIndex;
        }
        out.available = true;
        return out;
    }

    private static AnimeTitle findTitle(StoreFacade.HomeSnapshot snapshot,
                                        Models.LibraryEntry entry) {
        AnimeTitle direct = snapshot.findTitle(entry);
        if (direct != null) return direct;
        AnimeTitle found = null;
        if (snapshot.titles == null) return null;
        for (AnimeTitle title : snapshot.titles) {
            if (title == null) continue;
            for (AnimeSourceEntry source : title.sourceEntries) {
                if (source == null || !value(entry.url).equals(value(source.url))) continue;
                if (!value(entry.source).isEmpty() && !value(entry.source).equals(value(source.source))) continue;
                if (found != null && found != title) return null;
                found = title;
            }
        }
        return found;
    }

    private static AnimeEpisode findCanonicalUnambiguous(AnimeTitle title,
                                                          String sourceEntryId, String sid) {
        AnimeEpisode found = null;
        for (AnimeSeason season : title.seasons) {
            if (season == null) continue;
            for (AnimeEpisode episode : season.episodes) {
                if (episode == null) continue;
                for (AnimeEpisodeRef ref : episode.sourceRefs) {
                    if (ref == null || !ref.confirmed
                            || !value(sourceEntryId).equals(value(ref.sourceEntryId))
                            || !value(sid).equals(value(ref.sourceEpisodeSid))) continue;
                    if (found != null && !found.id.equals(episode.id)) return null;
                    found = episode;
                }
            }
        }
        return found;
    }

    private static AnimeEpisodeRef findRef(AnimeEpisode episode, String sourceEntryId, String sid) {
        if (episode == null) return null;
        AnimeEpisodeRef found = null;
        for (AnimeEpisodeRef ref : episode.sourceRefs) {
            if (ref == null || !ref.confirmed
                    || !value(sourceEntryId).equals(value(ref.sourceEntryId))
                    || !value(sid).equals(value(ref.sourceEpisodeSid))) continue;
            if (found != null) return null;
            found = ref;
        }
        return found;
    }

    private static AnimeEpisodeRef findRefForEntry(TitleData data, AnimeEpisode episode,
                                                    Models.LibraryEntry entry) {
        if (episode == null || value(entry.lastSid).isEmpty()) return null;
        AnimeEpisodeRef found = null;
        for (AnimeEpisodeRef ref : episode.sourceRefs) {
            if (ref == null || !ref.confirmed || !entry.lastSid.equals(value(ref.sourceEpisodeSid))) continue;
            AnimeSourceEntry source = data.sources.get(ref.sourceEntryId);
            if (source == null) continue;
            if (!value(entry.source).isEmpty() && !value(entry.source).equals(value(source.source))) continue;
            if (!value(entry.url).isEmpty() && !value(source.url).isEmpty()
                    && !value(entry.url).equals(value(source.url))) continue;
            if (found != null) return null;
            found = ref;
        }
        return found;
    }

    private static AnimeEpisodeRef firstRef(AnimeEpisode episode) {
        if (episode == null) return null;
        for (AnimeEpisodeRef ref : episode.sourceRefs) if (ref != null && ref.confirmed) return ref;
        return null;
    }

    private static AnimeEpisode findById(TitleData data, String id) {
        for (AnimeEpisode episode : data.visibleEpisodes) if (id.equals(episode.id)) return episode;
        return null;
    }

    private static boolean isActivity(EpisodeUserState state) {
        return state.watched || state.positionMs > 0 || state.durationMs > 0 || state.updatedTs > 0;
    }

    private static boolean hasConfirmedRef(AnimeEpisode episode) {
        if (episode == null || episode.sourceRefs == null) return false;
        for (AnimeEpisodeRef ref : episode.sourceRefs) if (ref != null && ref.confirmed) return true;
        return false;
    }

    private static boolean isVisible(AnimeEpisode episode) {
        return episode != null && (episode.number > 0 || !value(episode.label).isEmpty()
                || hasConfirmedRef(episode));
    }

    private static String displayLabel(AnimeEpisode episode, AnimeEpisodeRef ref) {
        if (episode == null) return ref == null ? "" : value(ref.label);
        if (!value(episode.label).isEmpty()) return value(episode.label);
        if (ref != null && !value(ref.label).isEmpty()) return value(ref.label);
        return episode.number > 0 ? "Серия " + episode.number : "";
    }

    private static int totalEpisodes(Models.LibraryEntry entry) {
        int total = entry.totalEpisodesKnown;
        return total > 0 ? total : entry.totalEpisodes();
    }

    private static int percent(int watched, int total) {
        if (total <= 0) return 0;
        return Math.max(0, Math.min(100, (int) Math.round(100.0 * Math.min(watched, total) / total)));
    }

    private static boolean hasProgress(Models.LibraryEntry entry) {
        return entry.watchedCount > 0 || entry.lastWatchTs > 0 || entry.lastPosMs > 0
                || entry.lastDurMs > 0 || entry.lastEpIndex >= 0
                || !value(entry.lastSid).isEmpty() || !entry.watchedSids.isEmpty()
                || !entry.watchedIdx.isEmpty();
    }

    private static String legacyNextLabel(Models.LibraryEntry entry) {
        int total = totalEpisodes(entry);
        if (total <= 0) return "";
        int next = entry.lastEpIndex >= 0 ? entry.lastEpIndex + 1 : 0;
        if (next >= total) return "";
        if (entry.watchedIdx.contains(Integer.valueOf(next))) return "";
        return "Серия " + (next + 1);
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private static final class TitleData {
        final AnimeTitle title;
        final List<AnimeEpisode> visibleEpisodes = new ArrayList<AnimeEpisode>();
        final Map<String, AnimeSourceEntry> sources = new LinkedHashMap<String, AnimeSourceEntry>();
        final Map<String, CanonicalProgress> progress = new LinkedHashMap<String, CanonicalProgress>();

        TitleData(AnimeTitle title, Map<String, CanonicalProgress> progress) {
            this.title = title;
            if (progress != null) this.progress.putAll(progress);
            if (title.sourceEntries != null) for (AnimeSourceEntry source : title.sourceEntries) {
                if (source != null) sources.put(source.id, source);
            }
            if (title.seasons != null) for (AnimeSeason season : title.seasons) {
                if (season == null || season.episodes == null) continue;
                for (AnimeEpisode episode : season.episodes) if (isVisible(episode)) {
                    visibleEpisodes.add(episode);
                }
            }
        }
    }

    private static final class Activity {
        final AnimeEpisode episode;
        final EpisodeUserState state;
        final int order;
        final long ts;
        AnimeSourceEntry sourceEntry;
        AnimeEpisodeRef ref;

        Activity(AnimeEpisode episode, EpisodeUserState state, int order, long ts) {
            this.episode = episode;
            this.state = state;
            this.order = order;
            this.ts = ts;
            this.sourceId = state == null ? "" : state.sourceEntryId;
            this.sid = state == null ? "" : state.sid;
        }
        final String sourceId;
        final String sid;
    }

    private static final class Next {
        final AnimeEpisode episode;
        final AnimeEpisodeRef ref;
        final boolean conflict;

        Next(AnimeEpisode episode, AnimeEpisodeRef ref, boolean conflict) {
            this.episode = episode;
            this.ref = ref;
            this.conflict = conflict;
        }
    }
}
