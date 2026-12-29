package com.myanimeworld.app.home;

import com.myanimeworld.app.FeatureFlags;
import com.myanimeworld.app.Models;
import com.myanimeworld.app.StoreFacade;
import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.episode.CanonicalEpisodeService;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSeason;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.player.PlaybackOption;
import com.myanimeworld.app.player.PlaybackOptionResolver;
import com.myanimeworld.app.progress.CanonicalProgress;
import com.myanimeworld.app.progress.UnifiedProgressService;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.storage.StorageManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Read-only, deterministic aggregation for the personal home page (Stage IV.1). */
public final class HomeContentProvider {
    private final PrefStore store;
    private final UnifiedProgressService progress;
    private final List<SourceTitleSnapshot> snapshots;

    /* Set only inside synchronized provide(); never shared between invocations. */
    private StoreFacade.HomeSnapshot snapshot;
    private Map<String, Map<String, CanonicalProgress>> bulkProgress =
            new LinkedHashMap<String, Map<String, CanonicalProgress>>();

    public HomeContentProvider(PrefStore store, List<SourceTitleSnapshot> snapshots) {
        this(store, new UnifiedProgressService(store), snapshots);
    }

    public HomeContentProvider(PrefStore store, UnifiedProgressService progress,
                               List<SourceTitleSnapshot> snapshots) {
        if (store == null) throw new IllegalArgumentException("store is required");
        if (progress == null) throw new IllegalArgumentException("progress service is required");
        this.store = store;
        this.progress = progress;
        this.snapshots = snapshots == null
                ? new ArrayList<SourceTitleSnapshot>() : new ArrayList<SourceTitleSnapshot>(snapshots);
    }

    /** Build all four sections from one stable, read-only storage snapshot. */
    public synchronized HomeContent provide() {
        return provideInternal(null);
    }

    /** Build sections from a snapshot shared with other home consumers. */
    public synchronized HomeContent provide(StoreFacade.HomeSnapshot supplied) {
        return provideInternal(supplied);
    }

    private HomeContent provideInternal(StoreFacade.HomeSnapshot supplied) {
        HomeContent out = new HomeContent();
        snapshot = null;
        bulkProgress = new LinkedHashMap<String, Map<String, CanonicalProgress>>();
        if (!isActive()) return out;
        snapshot = supplied == null ? StoreFacade.homeFrom(store) : supplied;
        if (snapshot == null) {
            out.warnings.add("home snapshot unavailable");
            return out;
        }
        try {
            summarize(snapshot.library, out);
            Map<String, TitleData> titles = loadTitles(out);
            buildContinueWatching(snapshot.library, titles, out);
            buildNewEpisodes(snapshot.library, titles, out);
            buildRecentWatched(snapshot.history, titles, out);
        } catch (Exception e) {
            out.warnings.add("home aggregation failed");
        } finally {
            snapshot = null;
            bulkProgress = new LinkedHashMap<String, Map<String, CanonicalProgress>>();
        }
        return out;
    }

    public HomeContent load() {
        return provide();
    }

    private boolean isActive() {
        try {
            StorageManager sm = new StorageManager(store);
            return sm.isActive() && FeatureFlags.isEnabled(store,
                    FeatureFlags.NEW_MODEL, FeatureFlags.NEW_MODEL_DEFAULT);
        } catch (Exception e) {
            return false;
        }
    }

    private static final class TitleData {
        final AnimeTitle title;
        final List<AnimeEpisode> episodes = new ArrayList<AnimeEpisode>();
        final Map<String, CanonicalProgress> canonical = new LinkedHashMap<String, CanonicalProgress>();
        final Set<String> activeEpisodeIds = new LinkedHashSet<String>();
        SourceActivity latestActivity;
        boolean progressLoaded = false;

        TitleData(AnimeTitle title) {
            this.title = title;
            for (AnimeSeason season : title.seasons) {
                if (season == null) continue;
                for (AnimeEpisode episode : season.episodes) {
                    if (episode != null) episodes.add(episode);
                }
            }
        }
    }

    private static final class SourceActivity {
        final EpisodeUserState state;
        final AnimeEpisode episode;
        final AnimeSourceEntry sourceEntry;

        SourceActivity(EpisodeUserState state, AnimeEpisode episode, AnimeSourceEntry sourceEntry) {
            this.state = state;
            this.episode = episode;
            this.sourceEntry = sourceEntry;
        }
    }

    private Map<String, TitleData> loadTitles(HomeContent out) throws Exception {
        Map<String, TitleData> result = new LinkedHashMap<String, TitleData>();
        if (!snapshot.titles.isEmpty()) {
            bulkProgress = progress.readAll(snapshot.titles, snapshot.progressJson);
        }
        Map<String, String> entryToTitle = new LinkedHashMap<String, String>();
        for (AnimeTitle title : snapshot.titles) {
            TitleData data = newTitleData(title);
            result.put(title.id, data);
            for (AnimeSourceEntry entry : title.sourceEntries) {
                if (entry != null) entryToTitle.put(entry.id, title.id);
            }
        }
        for (EpisodeUserState state : snapshot.episodeStates) {
            if (state == null) continue;
            TitleData data = result.get(entryToTitle.get(state.sourceEntryId));
            if (data == null) continue;
            AnimeEpisode canonical = CanonicalEpisodeService.findCanonical(
                    data.title, state.sourceEntryId, state.sid);
            if (canonical == null || !isActivity(state)
                    || (!state.episodeId.isEmpty() && !canonical.id.equals(state.episodeId))) continue;
            data.activeEpisodeIds.add(canonical.id);
            // A sid shared by different canonical episodes is not a safe activity key.
            if (isAmbiguousSid(data.title, state.sid)) continue;
            SourceActivity candidate = new SourceActivity(state, canonical,
                    data.title.findSourceEntryById(state.sourceEntryId));
            if (data.latestActivity == null || compareActivity(candidate, data.latestActivity) > 0) {
                data.latestActivity = candidate;
            }
        }
        return result;
    }

    private TitleData newTitleData(AnimeTitle title) {
        TitleData data = new TitleData(title);
        Map<String, CanonicalProgress> values = bulkProgress.get(title.id);
        if (values != null) {
            data.canonical.putAll(values);
            data.progressLoaded = true;
            for (AnimeEpisode episode : data.episodes) {
                if (!data.canonical.containsKey(episode.id)) {
                    data.canonical.put(episode.id, new CanonicalProgress(episode.id));
                }
            }
        }
        return data;
    }

    private TitleData titleData(Models.Anime anime, Map<String, TitleData> cache) {
        if (snapshot == null || anime == null || anime.url == null || anime.url.isEmpty()) return null;
        AnimeTitle title = snapshot.findTitle(anime);
        if (title == null) return null;
        TitleData existing = cache.get(title.id);
        if (existing != null) return existing;
        TitleData data = newTitleData(title);
        cache.put(title.id, data);
        return data;
    }

    private CanonicalProgress canonicalFor(TitleData data, AnimeEpisode episode, HomeContent out) {
        if (data.canonical.containsKey(episode.id)) return data.canonical.get(episode.id);
        if (data.progressLoaded) {
            CanonicalProgress empty = new CanonicalProgress(episode.id);
            data.canonical.put(episode.id, empty);
            return empty;
        }
        out.warnings.add("canonical progress unavailable for " + episode.id);
        return null;
    }

    private void summarize(List<Models.LibraryEntry> library, HomeContent out) {
        out.libraryTotal = 0;
        for (Models.LibraryEntry entry : library) {
            if (entry == null) continue;
            out.libraryTotal++;
            String status = value(entry.watchStatus);
            Integer count = out.librarySummary.get(status);
            out.librarySummary.put(status, Integer.valueOf((count == null ? 0 : count.intValue()) + 1));
        }
        sortSummary(out);
    }

    private static void sortSummary(HomeContent out) {
        List<String> unknown = new ArrayList<String>();
        for (String status : out.librarySummary.keySet()) {
            boolean known = false;
            for (String candidate : Models.WatchStatus.values()) {
                if (candidate.equals(status)) { known = true; break; }
            }
            if (!known) unknown.add(status);
        }
        Collections.sort(unknown);
        Map<String, Integer> sorted = new LinkedHashMap<String, Integer>();
        for (String status : Models.WatchStatus.values()) {
            sorted.put(status, out.librarySummary.get(status));
        }
        for (String status : unknown) sorted.put(status, out.librarySummary.get(status));
        out.librarySummary.clear();
        out.librarySummary.putAll(sorted);
    }

    private void buildContinueWatching(List<Models.LibraryEntry> library,
                                       Map<String, TitleData> titles, HomeContent out) {
        Map<String, HomeContent.Item> unique = new LinkedHashMap<String, HomeContent.Item>();
        for (Models.LibraryEntry entry : library) {
            if (entry == null || Models.WatchStatus.COMPLETED.equals(entry.watchStatus)) continue;
            TitleData data = titleData(entry, titles);
            if (data == null || isFullyWatched(data) || !hasProgress(entry, data)) continue;
            HomeContent.Item item = itemFor(entry, data, null, out, true);
            // Continue watching means real, unfinished progress only:
            // a paused position (posMs > 0) on a not-yet-watched episode.
            if (item == null || item.watched || item.positionMs <= 0) continue;
            HomeContent.Item previous = unique.get(data.title.id);
            if (previous == null || NEWEST_FIRST.compare(item, previous) < 0) {
                unique.put(data.title.id, item);
            }
        }
        out.continueWatching.addAll(unique.values());
        Collections.sort(out.continueWatching, NEWEST_FIRST);
    }

    private void buildNewEpisodes(List<Models.LibraryEntry> library,
                                  Map<String, TitleData> titles, HomeContent out) {
        Map<String, HomeContent.Item> unique = new LinkedHashMap<String, HomeContent.Item>();
        for (Models.LibraryEntry entry : library) {
            // Planned/completed/on-hold/dropped titles are not an active new-episode feed.
            if (entry == null || !Models.WatchStatus.WATCHING.equals(entry.watchStatus)) continue;
            TitleData data = titleData(entry, titles);
            if (data == null) continue;
            for (AnimeEpisode episode : data.episodes) {
                CanonicalProgress state = data.canonical.get(episode.id);
                // New means known, never watched, no watched conflict and no source activity.
                if (!hasConfirmedRef(episode) || state == null || state.watched || state.conflict
                        || state.lastWatchedTs > 0 || data.activeEpisodeIds.contains(episode.id)) continue;
                HomeContent.Item item = itemFor(entry, data, episode, out, false);
                HomeContent.Item previous = unique.get(episode.id);
                if (previous == null || tieKey(item).compareTo(tieKey(previous)) < 0) {
                    unique.put(episode.id, item);
                }
            }
        }
        out.newEpisodes.addAll(unique.values());
        Collections.sort(out.newEpisodes, NEW_EPISODES_FIRST);
    }

    private void buildRecentWatched(List<Models.HistoryEntry> history,
                                    Map<String, TitleData> titles, HomeContent out) {
        Map<String, HomeContent.Item> unique = new LinkedHashMap<String, HomeContent.Item>();
        Set<String> continueTitleIds = new LinkedHashSet<String>();
        Set<String> continueUrls = new LinkedHashSet<String>();
        for (HomeContent.Item item : out.continueWatching) {
            if (!value(item.titleId).isEmpty()) continueTitleIds.add(item.titleId);
            if (!value(item.url).isEmpty()) continueUrls.add(item.url);
        }
        // Per-source activity is authoritative even when legacy history is empty/stale.
        for (TitleData data : titles.values()) {
            if (data.latestActivity == null) continue;
            if (continueTitleIds.contains(data.title.id)) continue;
            HomeContent.Item item = itemFor(animeForTitle(data), data, null, out, true);
            if (item.watchStatus.isEmpty() && data.title.userState != null) {
                item.watchStatus = value(data.title.userState.watchStatus);
            }
            if (inContinue(item, continueTitleIds, continueUrls)) continue;
            HomeContent.Item previous = unique.get(data.title.id);
            if (previous == null || NEWEST_FIRST.compare(item, previous) < 0) {
                unique.put(data.title.id, item);
            }
        }
        for (Models.HistoryEntry entry : history) {
            if (entry == null) continue;
            TitleData data = titleData(entry, titles);
            if (data == null) {
                out.warnings.add("home title unavailable for " + value(entry.url));
                continue;
            }
            if (data.latestActivity != null) continue;
            if (continueTitleIds.contains(data.title.id)) continue;
            HomeContent.Item item = itemFor(entry, data, null, out, true);
            if (inContinue(item, continueTitleIds, continueUrls)) continue;
            HomeContent.Item previous = unique.get(data.title.id);
            if (previous == null || NEWEST_FIRST.compare(item, previous) < 0) {
                unique.put(data.title.id, item);
            }
        }
        out.recentWatched.addAll(unique.values());
        Collections.sort(out.recentWatched, NEWEST_FIRST);
    }

    /** Overlap rule: a title shown in "Continue watching" never repeats in "Recently watched". */
    private static boolean inContinue(HomeContent.Item item, Set<String> titleIds, Set<String> urls) {
        if (item == null) return false;
        if (!value(item.titleId).isEmpty() && titleIds.contains(item.titleId)) return true;
        return !value(item.url).isEmpty() && urls.contains(item.url);
    }

    private static Models.Anime animeForTitle(TitleData data) {
        Models.Anime anime = new Models.Anime();
        anime.title = value(data.title.canonicalTitle);
        anime.poster = value(data.title.poster);
        anime.year = data.title.year;
        for (AnimeSourceEntry entry : data.title.sourceEntries) {
            if (entry == null) continue;
            anime.url = value(entry.url);
            anime.source = value(entry.source);
            break;
        }
        return anime;
    }

    private boolean isFullyWatched(TitleData data) {
        int total = 0;
        int watched = 0;
        for (AnimeEpisode episode : data.episodes) {
            if (!hasConfirmedRef(episode)) continue;
            total++;
            CanonicalProgress state = data.canonical.get(episode.id);
            if (state == null || state.conflict) return false;
            if (state.watched) watched++;
        }
        return total > 0 && watched == total;
    }

    private static boolean hasConfirmedRef(AnimeEpisode episode) {
        if (episode.sourceRefs == null) return false;
        for (AnimeEpisodeRef ref : episode.sourceRefs) {
            if (ref != null && ref.confirmed) return true;
        }
        return false;
    }

    private static boolean isActivity(EpisodeUserState state) {
        return state.watched || state.positionMs > 0 || state.durationMs > 0 || state.updatedTs > 0;
    }

    private static boolean isAmbiguousSid(AnimeTitle title, String sid) {
        AnimeEpisode found = null;
        for (AnimeSourceEntry entry : title.sourceEntries) {
            if (entry == null) continue;
            AnimeEpisode candidate = CanonicalEpisodeService.findCanonical(title, entry.id, sid);
            if (candidate == null) continue;
            if (found != null && !found.id.equals(candidate.id)) return true;
            found = candidate;
        }
        return false;
    }

    /** Ascending deterministic order; the greatest activity is the latest one. */
    private static int compareActivity(SourceActivity a, SourceActivity b) {
        int byTime = Long.compare(a.state.updatedTs, b.state.updatedTs);
        if (byTime != 0) return byTime;
        int byEpisode = value(a.episode.id).compareTo(value(b.episode.id));
        if (byEpisode != 0) return byEpisode;
        int bySource = value(a.state.sourceEntryId).compareTo(value(b.state.sourceEntryId));
        if (bySource != 0) return bySource;
        int bySid = value(a.state.sid).compareTo(value(b.state.sid));
        if (bySid != 0) return bySid;
        int byPosition = Long.compare(a.state.positionMs, b.state.positionMs);
        if (byPosition != 0) return byPosition;
        int byDuration = Long.compare(a.state.durationMs, b.state.durationMs);
        if (byDuration != 0) return byDuration;
        return Boolean.compare(a.state.watched, b.state.watched);
    }

    private boolean hasProgress(Models.LibraryEntry entry, TitleData data) {
        if (data.latestActivity != null) return true;
        if (entry.lastWatchTs > 0 || entry.lastPosMs > 0 || !value(entry.lastSid).isEmpty()) return true;
        for (AnimeEpisode episode : data.episodes) {
            CanonicalProgress state = data.canonical.get(episode.id);
            if (state != null && (state.watched || state.lastWatchedTs > 0)) return true;
        }
        return false;
    }

    private HomeContent.Item itemFor(Models.Anime source, TitleData data, AnimeEpisode requested,
                                     HomeContent out, boolean legacyFallback) {
        HomeContent.Item item = new HomeContent.Item();
        item.title = value(source.title);
        item.url = value(source.url);
        item.poster = value(source.poster);
        item.source = value(source.source);
        item.sid = sidOf(source);
        if (source instanceof Models.LibraryEntry) {
            Models.LibraryEntry entry = (Models.LibraryEntry) source;
            item.watchStatus = value(entry.watchStatus);
            item.positionMs = entry.lastPosMs;
            item.durationMs = entry.lastDurMs;
            item.timestampMs = entry.lastWatchTs;
        } else if (source instanceof Models.HistoryEntry) {
            Models.HistoryEntry entry = (Models.HistoryEntry) source;
            item.positionMs = entry.posMs;
            item.durationMs = entry.durMs;
            item.timestampMs = entry.ts;
        }
        if (data == null) {
            item.titleId = "legacy|" + item.source + "|" + item.url;
            if (legacyFallback) applyLegacyEpisode(item, source);
            return item;
        }

        SourceActivity activity = requested == null ? data.latestActivity : null;
        if (activity != null) {
            item.sid = value(activity.state.sid);
            item.positionMs = activity.state.positionMs;
            item.durationMs = activity.state.durationMs;
            item.timestampMs = activity.state.updatedTs;
            if (activity.sourceEntry != null) {
                item.source = value(activity.sourceEntry.source);
                item.url = value(activity.sourceEntry.url);
            }
        }
        if (requested != null) {
            item.sid = "";
            item.positionMs = 0;
            item.durationMs = 0;
            item.timestampMs = 0;
        }
        item.titleId = data.title.id;
        if (item.title.isEmpty()) item.title = value(data.title.canonicalTitle);
        if (item.poster.isEmpty()) item.poster = value(data.title.poster);
        AnimeEpisode episode = requested != null ? requested
                : activity != null ? activity.episode : resolveEpisode(data.title, source);
        if (episode != null) {
            item.seasonId = value(episode.seasonId);
            item.episodeId = value(episode.id);
            item.episodeLabel = value(episode.label);
            item.episodeNumber = episode.number;
            CanonicalProgress state = canonicalFor(data, episode, out);
            if (state != null) {
                item.progressKnown = true;
                item.watched = state.watched;
                item.conflict = state.conflict;
                item.conflictFields.addAll(state.conflictFields);
                if (requested == null && activity == null) {
                    item.timestampMs = Math.max(item.timestampMs, state.lastWatchedTs);
                }
            }
            for (PlaybackOption option : PlaybackOptionResolver.resolve(data.title, episode, snapshots)) {
                if (option != null) item.playbackOptions.add(option);
            }
        }
        if (legacyFallback && activity == null) applyLegacyEpisode(item, source);
        return item;
    }

    private static void applyLegacyEpisode(HomeContent.Item item, Models.Anime source) {
        if (source instanceof Models.LibraryEntry) {
            Models.LibraryEntry entry = (Models.LibraryEntry) source;
            if (item.episodeLabel.isEmpty()) item.episodeLabel = value(entry.lastEpLabel);
            if (item.episodeNumber <= 0 && entry.lastEpIndex >= 0) item.episodeNumber = entry.lastEpIndex + 1;
        } else if (source instanceof Models.HistoryEntry) {
            Models.HistoryEntry entry = (Models.HistoryEntry) source;
            if (item.episodeLabel.isEmpty()) item.episodeLabel = value(entry.epLabel);
            if (item.episodeNumber <= 0 && entry.epIndex >= 0) item.episodeNumber = entry.epIndex + 1;
        }
    }

    private static AnimeEpisode resolveEpisode(AnimeTitle title, Models.Anime source) {
        String sid = sidOf(source);
        if (!sid.isEmpty()) return findCanonicalBySid(title, sid);
        int index = indexOf(source);
        return index < 0 ? null : episodeAt(title, index);
    }

    private static AnimeEpisode findCanonicalBySid(AnimeTitle title, String sid) {
        AnimeEpisode found = null;
        for (AnimeSourceEntry entry : title.sourceEntries) {
            if (entry == null) continue;
            AnimeEpisode candidate = CanonicalEpisodeService.findCanonical(title, entry.id, sid);
            if (candidate == null) continue;
            if (found != null && !found.id.equals(candidate.id)) return null;
            found = candidate;
        }
        return found;
    }

    private static AnimeEpisode episodeAt(AnimeTitle title, int index) {
        int current = 0;
        for (AnimeSeason season : title.seasons) {
            if (season == null) continue;
            for (AnimeEpisode episode : season.episodes) {
                if (episode != null && current++ == index) return episode;
            }
        }
        return null;
    }

    private static String sidOf(Models.Anime source) {
        if (source instanceof Models.LibraryEntry) return value(((Models.LibraryEntry) source).lastSid);
        if (source instanceof Models.HistoryEntry) return value(((Models.HistoryEntry) source).sid);
        return "";
    }

    private static int indexOf(Models.Anime source) {
        if (source instanceof Models.LibraryEntry) return ((Models.LibraryEntry) source).lastEpIndex;
        if (source instanceof Models.HistoryEntry) return ((Models.HistoryEntry) source).epIndex;
        return -1;
    }

    private static final Comparator<HomeContent.Item> NEWEST_FIRST = new Comparator<HomeContent.Item>() {
        @Override public int compare(HomeContent.Item a, HomeContent.Item b) {
            int byTime = Long.compare(b.timestampMs, a.timestampMs);
            return byTime != 0 ? byTime : tieKey(a).compareTo(tieKey(b));
        }
    };

    private static final Comparator<HomeContent.Item> NEW_EPISODES_FIRST = new Comparator<HomeContent.Item>() {
        @Override public int compare(HomeContent.Item a, HomeContent.Item b) {
            int byTitle = value(a.titleId).compareTo(value(b.titleId));
            if (byTitle != 0) return byTitle;
            int bySeason = value(a.seasonId).compareTo(value(b.seasonId));
            if (bySeason != 0) return bySeason;
            if (a.episodeNumber <= 0 && b.episodeNumber > 0) return 1;
            if (a.episodeNumber > 0 && b.episodeNumber <= 0) return -1;
            int byNumber = Integer.compare(a.episodeNumber, b.episodeNumber);
            if (byNumber != 0) return byNumber;
            return value(a.episodeId).compareTo(value(b.episodeId));
        }
    };

    private static String tieKey(HomeContent.Item item) {
        return value(item.titleId) + "|" + value(item.url) + "|" + value(item.source) + "|"
                + value(item.sid) + "|" + value(item.episodeId);
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
