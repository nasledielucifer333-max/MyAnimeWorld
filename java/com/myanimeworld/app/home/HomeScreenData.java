package com.myanimeworld.app.home;

import com.myanimeworld.app.Models;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure-Java contract shared by the Android home screen and its UI tests. */
public final class HomeScreenData {
    public final List<HomeContent.Item> continueWatching = new ArrayList<HomeContent.Item>();
    public final List<HomeContent.Item> newEpisodes = new ArrayList<HomeContent.Item>();
    public final List<HomeContent.Item> recentWatched = new ArrayList<HomeContent.Item>();
    public final Map<String, Integer> librarySummary = new LinkedHashMap<String, Integer>();
    public final List<Recommendation> recommendations = new ArrayList<Recommendation>();
    public final List<String> warnings = new ArrayList<String>();
    public int libraryTotal = 0;
    public final boolean legacyFallback;

    private HomeScreenData(HomeContent content, List<Recommendation> recommendations,
                           boolean legacyFallback) {
        this.legacyFallback = legacyFallback;
        HomeContent source = content == null ? new HomeContent() : content;
        continueWatching.addAll(source.continueWatching);
        newEpisodes.addAll(source.newEpisodes);
        recentWatched.addAll(source.recentWatched);
        librarySummary.putAll(source.librarySummary);
        libraryTotal = source.libraryTotal;
        warnings.addAll(source.warnings);
        if (recommendations != null) this.recommendations.addAll(recommendations);
    }

    /** Active canonical-model path: sections come from HomeContentProvider. */
    public static HomeScreenData fromProvider(HomeContent content, RecommendationEngine.Input input) {
        return new HomeScreenData(content, recommend(input), false);
    }

    /** Legacy path: retain stored library/history behavior until migration is active. */
    public static HomeScreenData fromLegacy(List<Models.LibraryEntry> library,
                                             List<Models.HistoryEntry> history,
                                             RecommendationEngine.Input input) {
        return new HomeScreenData(legacyContent(library, history), recommend(input), true);
    }

    private static List<Recommendation> recommend(RecommendationEngine.Input input) {
        return new RecommendationEngine(input == null ? new RecommendationEngine.Input() : input)
                .recommend();
    }

    public boolean hasPersonalContent() {
        return libraryTotal > 0 || !continueWatching.isEmpty() || !newEpisodes.isEmpty()
                || !recentWatched.isEmpty() || !recommendations.isEmpty();
    }

    public boolean hasWarnings() {
        for (String warning : warnings) {
            if (warning != null && !warning.isEmpty()) return true;
        }
        return false;
    }

    /** Warning-only data is an error state, never a normal empty state. */
    public boolean shouldShowEmptyState() {
        return !hasWarnings() && !hasPersonalContent();
    }

    public String warningMessage() {
        StringBuilder out = new StringBuilder();
        for (String warning : warnings) {
            if (warning == null || warning.isEmpty()) continue;
            if (out.length() > 0) out.append("; ");
            out.append(warning);
        }
        return out.toString();
    }

    /** Navigation target used by item cards; an empty URL is deliberately not clickable. */
    public static NavTarget target(HomeContent.Item item) {
        if (item == null) return new NavTarget("", "");
        return new NavTarget(value(item.url), value(item.title), value(item.poster), "", "", true);
    }

    /** Navigation target used by recommendation cards with release metadata hints. */
    public static NavTarget target(Recommendation recommendation) {
        if (recommendation == null || recommendation.anime == null) return new NavTarget("", "");
        Models.Anime anime = recommendation.anime;
        return new NavTarget(value(anime.url), value(anime.title), value(anime.poster),
                value(anime.status), value(anime.episodes), false);
    }

    public static final class NavTarget {
        public final String url;
        public final String title;
        public final String poster;
        public final String statusHint;
        public final String episodesHint;
        public final boolean useByUrl;

        NavTarget(String url, String title) {
            this(url, title, "", "", "", true);
        }

        NavTarget(String url, String title, String poster, String statusHint,
                  String episodesHint, boolean useByUrl) {
            this.url = url;
            this.title = title;
            this.poster = poster;
            this.statusHint = statusHint;
            this.episodesHint = episodesHint;
            this.useByUrl = useByUrl;
        }
    }

    private static HomeContent legacyContent(List<Models.LibraryEntry> library,
                                              List<Models.HistoryEntry> history) {
        HomeContent out = new HomeContent();
        List<Models.LibraryEntry> lib = library == null
                ? new ArrayList<Models.LibraryEntry>() : new ArrayList<Models.LibraryEntry>(library);
        for (Models.LibraryEntry entry : lib) {
            if (entry == null) continue;
            out.libraryTotal++;
            String status = value(entry.watchStatus);
            Integer count = out.librarySummary.get(status);
            out.librarySummary.put(status, Integer.valueOf((count == null ? 0 : count.intValue()) + 1));
        }
        sortSummary(out);

        Collections.sort(lib, new Comparator<Models.LibraryEntry>() {
            @Override public int compare(Models.LibraryEntry a, Models.LibraryEntry b) {
                if (a == null) return b == null ? 0 : 1;
                if (b == null) return -1;
                long ta = Math.max(a.updatedTs, a.lastWatchTs);
                long tb = Math.max(b.updatedTs, b.lastWatchTs);
                int byTime = Long.compare(tb, ta);
                if (byTime != 0) return byTime;
                return legacyKey(a).compareTo(legacyKey(b));
            }
        });
        Set<String> continueUrls = new HashSet<String>();
        for (Models.LibraryEntry entry : lib) {
            if (!legacyContinue(entry)) continue;
            out.continueWatching.add(legacyItem(entry));
            continueUrls.add(value(entry.url));
            if (out.continueWatching.size() >= 20) break;
        }

        List<Models.HistoryEntry> hist = history == null
                ? new ArrayList<Models.HistoryEntry>() : new ArrayList<Models.HistoryEntry>(history);
        Collections.sort(hist, new Comparator<Models.HistoryEntry>() {
            @Override public int compare(Models.HistoryEntry a, Models.HistoryEntry b) {
                if (a == null) return b == null ? 0 : 1;
                if (b == null) return -1;
                int byTime = Long.compare(b.ts, a.ts);
                if (byTime != 0) return byTime;
                return legacyKey(a).compareTo(legacyKey(b));
            }
        });
        Set<String> seen = new HashSet<String>();
        for (Models.HistoryEntry entry : hist) {
            if (entry == null || entry.url == null || entry.url.isEmpty()) continue;
            if (continueUrls.contains(entry.url)) continue;
            if (!seen.add(entry.url)) continue;
            out.recentWatched.add(legacyItem(entry));
            if (out.recentWatched.size() >= 20) break;
        }
        // Legacy storage has no canonical episode graph. Do not invent new-episode rows.
        return out;
    }

    private static boolean legacyContinue(Models.LibraryEntry entry) {
        if (entry == null || entry.url == null || entry.url.isEmpty()) return false;
        if (Models.WatchStatus.COMPLETED.equals(entry.watchStatus)) return false;
        // Unfinished progress only: a real playback position on a non-completed title.
        return entry.lastPosMs > 0;
    }

    private static HomeContent.Item legacyItem(Models.Anime source) {
        HomeContent.Item item = new HomeContent.Item();
        item.titleId = "legacy|" + value(source.source) + "|" + value(source.url);
        item.title = value(source.title);
        item.url = value(source.url);
        item.poster = value(source.poster);
        item.source = value(source.source);
        if (source instanceof Models.LibraryEntry) {
            Models.LibraryEntry entry = (Models.LibraryEntry) source;
            item.watchStatus = value(entry.watchStatus);
            item.sid = value(entry.lastSid);
            item.episodeLabel = value(entry.lastEpLabel);
            item.episodeNumber = entry.lastEpIndex >= 0 ? entry.lastEpIndex + 1 : 0;
            item.positionMs = entry.lastPosMs;
            item.durationMs = entry.lastDurMs;
            item.timestampMs = entry.lastWatchTs;
            item.progressKnown = entry.lastPosMs > 0 || entry.lastDurMs > 0
                    || !item.sid.isEmpty() || !item.episodeLabel.isEmpty();
        } else if (source instanceof Models.HistoryEntry) {
            Models.HistoryEntry entry = (Models.HistoryEntry) source;
            item.sid = value(entry.sid);
            item.episodeLabel = value(entry.epLabel);
            item.episodeNumber = entry.epIndex >= 0 ? entry.epIndex + 1 : 0;
            item.positionMs = entry.posMs;
            item.durationMs = entry.durMs;
            item.timestampMs = entry.ts;
            item.progressKnown = entry.posMs > 0 || entry.durMs > 0
                    || !item.sid.isEmpty() || !item.episodeLabel.isEmpty();
        }
        return item;
    }

    private static String legacyKey(Models.Anime anime) {
        if (anime == null) return "";
        return value(anime.url) + "|" + value(anime.title) + "|" + value(anime.source);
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

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
