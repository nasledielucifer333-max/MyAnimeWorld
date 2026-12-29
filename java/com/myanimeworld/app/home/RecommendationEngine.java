package com.myanimeworld.app.home;

import com.myanimeworld.app.Models;
import com.myanimeworld.app.Source;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Deterministic, explainable personalization over cached input data.
 * No network, wall clock, randomness or external AI service is used.
 */
public final class RecommendationEngine {
    public static final int DEFAULT_LIMIT = 10;

    /** Cached inputs. titleMetadata supplies genres; candidates are personalized candidates. */
    public static final class Input {
        public final List<Models.TitleInfo> titleMetadata = new ArrayList<Models.TitleInfo>();
        public final List<Models.TitleInfo> candidates = new ArrayList<Models.TitleInfo>();
        public final List<Models.LibraryEntry> library = new ArrayList<Models.LibraryEntry>();
        public final List<Models.HistoryEntry> history = new ArrayList<Models.HistoryEntry>();
        public final List<Models.Anime> favorites = new ArrayList<Models.Anime>();
        public final List<Models.Anime> popular = new ArrayList<Models.Anime>();
    }

    private static final class UserSignals {
        boolean favorite;
        boolean inLibrary;
        boolean inHistory;
        int rating;
        String watchStatus = Models.WatchStatus.NONE;
        boolean ratingConflict;
        boolean statusConflict;
        long lastWatchTs;
        long updatedTs;
        int watchedCount;

        UserSignals() {}
        UserSignals(UserSignals other) {
            favorite = other.favorite;
            inLibrary = other.inLibrary;
            inHistory = other.inHistory;
            rating = other.rating;
            watchStatus = other.watchStatus;
            ratingConflict = other.ratingConflict;
            statusConflict = other.statusConflict;
            lastWatchTs = other.lastWatchTs;
            updatedTs = other.updatedTs;
            watchedCount = other.watchedCount;
        }

        void addLibrary(Models.LibraryEntry entry) {
            if (entry == null) return;
            inLibrary = true;
            mergeRating(entry.rating);
            mergeStatus(entry.watchStatus);
            lastWatchTs = Math.max(lastWatchTs, entry.lastWatchTs);
            updatedTs = Math.max(updatedTs, entry.updatedTs);
            watchedCount = Math.max(watchedCount, entry.watchedCount);
        }

        void addHistory(Models.HistoryEntry entry) {
            if (entry == null) return;
            inHistory = true;
            lastWatchTs = Math.max(lastWatchTs, entry.ts);
            updatedTs = Math.max(updatedTs, entry.ts);
        }

        void merge(UserSignals other) {
            if (other == null) return;
            favorite = favorite || other.favorite;
            inLibrary = inLibrary || other.inLibrary;
            inHistory = inHistory || other.inHistory;
            if (other.ratingConflict) ratingConflict = true;
            mergeRating(other.rating);
            if (other.statusConflict) statusConflict = true;
            mergeStatus(other.watchStatus);
            lastWatchTs = Math.max(lastWatchTs, other.lastWatchTs);
            updatedTs = Math.max(updatedTs, other.updatedTs);
            watchedCount = Math.max(watchedCount, other.watchedCount);
        }

        private void mergeRating(int value) {
            int rating = clampRating(value);
            if (rating <= 0) return;
            if (this.rating > 0 && this.rating != rating) ratingConflict = true;
            if (this.rating == 0) this.rating = rating;
            else this.rating = Math.max(this.rating, rating);
        }

        private void mergeStatus(String value) {
            String status = value(value);
            if (status.isEmpty()) return;
            if (!watchStatus.isEmpty() && !watchStatus.equals(status)) statusConflict = true;
            else watchStatus = status;
        }
    }

    private static final class ScoredCandidate {
        final Models.TitleInfo candidate;
        final double score;
        final List<String> matchedGenres;
        final String reason;
        final String reasonCode;

        ScoredCandidate(Models.TitleInfo candidate, double score, List<String> matchedGenres,
                        String reason, String reasonCode) {
            this.candidate = candidate;
            this.score = score;
            this.matchedGenres = matchedGenres;
            this.reason = reason;
            this.reasonCode = reasonCode;
        }
    }

    private final List<Models.TitleInfo> candidates;
    private final List<Models.Anime> popular;
    private final Map<String, Models.TitleInfo> metadataByKey =
            new LinkedHashMap<String, Models.TitleInfo>();
    private final Map<String, UserSignals> signalsByKey = new LinkedHashMap<String, UserSignals>();
    private final Map<String, Double> genreWeights = new TreeMap<String, Double>();
    private final Map<String, String> genreNames = new TreeMap<String, String>();

    public RecommendationEngine(Input input) {
        if (input == null) throw new IllegalArgumentException("input is required");
        candidates = copy(input.candidates);
        popular = copy(input.popular);
        indexMetadata(input.titleMetadata);
        indexLibrary(input.library);
        indexHistory(input.history);
        indexFavorites(input.favorites);
        buildGenreProfile(input);
    }

    public List<Recommendation> recommend() {
        return recommend(DEFAULT_LIMIT);
    }

    /** Return personalized rows first, then explicitly neutral popular rows to fill the limit. */
    public List<Recommendation> recommend(int limit) {
        List<Recommendation> out = new ArrayList<Recommendation>();
        if (limit <= 0) return out;
        List<ScoredCandidate> scored = scoreCandidates();
        Collections.sort(scored, SCORE_ORDER);
        Set<String> used = new HashSet<String>();
        for (ScoredCandidate item : scored) {
            if (out.size() >= limit) break;
            out.add(new Recommendation(item.candidate, item.score, item.reason, item.reasonCode,
                    false, item.matchedGenres));
            used.addAll(keysOf(item.candidate));
        }
        if (out.size() >= limit) return out;

        List<Models.Anime> neutral = new ArrayList<Models.Anime>();
        for (Models.Anime anime : popular) if (anime != null) neutral.add(anime);
        Collections.sort(neutral, POPULAR_ORDER);
        for (Models.Anime anime : neutral) {
            if (anime == null || !neutralEligible(anime)) continue;
            Set<String> keys = keysOf(anime);
            if (intersects(used, keys)) continue;
            out.add(new Recommendation(anime, Math.max(0, anime.siteRating),
                    "Нейтральная популярная подборка", Recommendation.NEUTRAL_POPULAR,
                    true, new ArrayList<String>()));
            used.addAll(keys);
            if (out.size() >= limit) break;
        }
        return out;
    }

    private List<ScoredCandidate> scoreCandidates() {
        List<ScoredCandidate> out = new ArrayList<ScoredCandidate>();
        Map<String, Models.TitleInfo> unique = new LinkedHashMap<String, Models.TitleInfo>();
        List<Models.TitleInfo> sorted = new ArrayList<Models.TitleInfo>();
        for (Models.TitleInfo candidate : candidates) if (candidate != null) sorted.add(candidate);
        Collections.sort(sorted, CANDIDATE_ORDER);
        for (Models.TitleInfo candidate : sorted) {
            if (candidate == null) continue;
            String key = primaryKey(candidate);
            if (!unique.containsKey(key)) unique.put(key, candidate);
        }
        for (Models.TitleInfo candidate : unique.values()) {
            UserSignals signals = signalsFor(candidate);
            if (signals.statusConflict) continue;
            List<String> matchedKeys = matchedGenreKeys(candidate);
            if (matchedKeys.isEmpty()) continue;
            double genreScore = 0;
            for (String genre : matchedKeys) genreScore += genreWeights.get(genre);
            boolean completed = isCompleted(candidate, signals);
            boolean dropped = isDropped(signals);
            if (completed || dropped) continue;

            double score = genreScore;
            if (signals.favorite) score += 2;
            if (!signals.ratingConflict) score += signals.rating * 0.25;
            if (Models.WatchStatus.WATCHING.equals(signals.watchStatus)) score += 1;
            else if (Models.WatchStatus.PLANNED.equals(signals.watchStatus)) score += 0.5;
            else if (Models.WatchStatus.ON_HOLD.equals(signals.watchStatus)) score += 0.25;
            if (signals.inHistory) score += 0.5;
            List<String> matchedNames = matchedGenreNames(matchedKeys);
            out.add(new ScoredCandidate(candidate, score, matchedNames,
                    personalReason(matchedNames, signals), Recommendation.GENRE_MATCH));
        }
        return out;
    }

    private void indexMetadata(List<Models.TitleInfo> input) {
        for (Models.TitleInfo title : copy(input)) {
            if (title == null) continue;
            for (String key : keysOf(title)) {
                Models.TitleInfo previous = metadataByKey.get(key);
                if (previous == null || metadataTieKey(title).compareTo(metadataTieKey(previous)) < 0) {
                    metadataByKey.put(key, title);
                }
            }
        }
    }

    private void indexLibrary(List<Models.LibraryEntry> input) {
        for (Models.LibraryEntry entry : copy(input)) {
            if (entry == null) continue;
            UserSignals signal = new UserSignals();
            signal.addLibrary(entry);
            indexSignals(entry, signal);
        }
    }

    private void indexHistory(List<Models.HistoryEntry> input) {
        for (Models.HistoryEntry entry : copy(input)) {
            if (entry == null) continue;
            UserSignals signal = new UserSignals();
            signal.addHistory(entry);
            indexSignals(entry, signal);
        }
    }

    private void indexFavorites(List<Models.Anime> input) {
        for (Models.Anime anime : copy(input)) {
            if (anime == null) continue;
            UserSignals signal = new UserSignals();
            signal.favorite = true;
            indexSignals(anime, signal);
        }
    }

    private void indexSignals(Models.Anime anime, UserSignals signal) {
        for (String key : keysOf(anime)) {
            UserSignals previous = signalsByKey.get(key);
            if (previous == null) signalsByKey.put(key, new UserSignals(signal));
            else previous.merge(signal);
        }
    }

    private void buildGenreProfile(Input input) {
        Set<String> processed = new HashSet<String>();
        for (Models.LibraryEntry entry : copy(input.library)) processProfileEntry(entry, processed);
        for (Models.HistoryEntry entry : copy(input.history)) processProfileEntry(entry, processed);
        for (Models.Anime entry : copy(input.favorites)) processProfileEntry(entry, processed);
    }

    private void processProfileEntry(Models.Anime anime, Set<String> processed) {
        if (anime == null) return;
        Set<String> keys = keysOf(anime);
        for (String key : keys) if (processed.contains(key)) return;
        processed.addAll(keys);
        UserSignals signals = signalsFor(anime);
        if (!hasProfileSignal(signals)) return;
        Models.TitleInfo metadata = metadataFor(anime);
        if (metadata == null) return;
        double weight = profileWeight(signals);
        if (weight <= 0) return;
        for (Models.Genre genre : genreObjects(metadata)) {
            String key = genreKey(genre);
            Double previous = genreWeights.get(key);
            genreWeights.put(key, Double.valueOf((previous == null ? 0 : previous.doubleValue()) + weight));
            String name = value(genre.name).trim();
            if (name.isEmpty()) name = key;
            String previousName = genreNames.get(key);
            if (previousName == null || name.compareTo(previousName) < 0) genreNames.put(key, name);
        }
    }

    private static boolean hasProfileSignal(UserSignals signals) {
        return signals.favorite || signals.inLibrary || signals.inHistory || signals.lastWatchTs > 0
                || signals.watchedCount > 0 || (!signals.ratingConflict && signals.rating > 0);
    }

    private static double profileWeight(UserSignals signals) {
        double weight = 0;
        if (!signals.ratingConflict && signals.rating > 0) weight += signals.rating;
        if (signals.favorite) weight += 3;
        if (signals.inHistory) weight += 2;
        if (signals.lastWatchTs > 0) weight += 1;
        if (signals.updatedTs > 0) weight += 0.25;
        if (signals.watchedCount > 0) weight += Math.min(5, signals.watchedCount) * 0.25;
        if (!signals.statusConflict) {
            if (Models.WatchStatus.WATCHING.equals(signals.watchStatus)) weight += 0.5;
            else if (Models.WatchStatus.PLANNED.equals(signals.watchStatus)
                    || Models.WatchStatus.ON_HOLD.equals(signals.watchStatus)) weight += 0.25;
            else if (Models.WatchStatus.COMPLETED.equals(signals.watchStatus)) weight += 0.5;
        }
        return weight;
    }

    private List<String> matchedGenreKeys(Models.TitleInfo candidate) {
        List<String> out = new ArrayList<String>();
        for (Models.Genre genre : genreObjects(candidate)) {
            String key = genreKey(genre);
            Double weight = genreWeights.get(key);
            if (weight != null && weight.doubleValue() > 0) out.add(key);
        }
        Collections.sort(out, new Comparator<String>() {
            @Override public int compare(String a, String b) {
                int byWeight = Double.compare(genreWeights.get(b), genreWeights.get(a));
                return byWeight != 0 ? byWeight : a.compareTo(b);
            }
        });
        return out;
    }

    private List<String> matchedGenreNames(List<String> keys) {
        List<String> out = new ArrayList<String>();
        for (String key : keys) {
            String name = genreNames.get(key);
            out.add(name == null || name.isEmpty() ? key : name);
        }
        return out;
    }

    private static String personalReason(List<String> names, UserSignals signals) {
        StringBuilder out = new StringBuilder("Жанры: ");
        int count = Math.min(3, names.size());
        for (int i = 0; i < count; i++) {
            if (i > 0) out.append(", ");
            out.append(names.get(i));
        }
        if (signals.favorite) out.append("; избранное");
        if (!signals.ratingConflict && signals.rating > 0) out.append("; оценка ").append(signals.rating);
        return out.toString();
    }

    private boolean neutralEligible(Models.Anime anime) {
        UserSignals signals = signalsFor(anime);
        if (signals.statusConflict) return false;
        return !isCompleted(anime, signals) && !isDropped(signals);
    }

    private static boolean isCompleted(Models.Anime anime, UserSignals signals) {
        if (Models.WatchStatus.COMPLETED.equals(signals.watchStatus)) return true;
        String status = normalize(anime.status);
        return status.equals("full") || status.equals("complete") || status.equals("completed")
                || status.equals("завершен") || status.equals("завершён");
    }

    private static boolean isDropped(UserSignals signals) {
        return Models.WatchStatus.DROPPED.equals(signals.watchStatus);
    }

    private Models.TitleInfo metadataFor(Models.Anime anime) {
        Models.TitleInfo found = null;
        for (String key : keysOf(anime)) {
            Models.TitleInfo candidate = metadataByKey.get(key);
            if (candidate != null && (found == null
                    || metadataTieKey(candidate).compareTo(metadataTieKey(found)) < 0)) found = candidate;
        }
        return found;
    }

    private UserSignals signalsFor(Models.Anime anime) {
        UserSignals found = null;
        for (String key : keysOf(anime)) {
            UserSignals candidate = signalsByKey.get(key);
            if (candidate == null) continue;
            if (found == null) found = new UserSignals(candidate);
            else found.merge(candidate);
        }
        return found == null ? new UserSignals() : found;
    }

    private static List<Models.Genre> genreObjects(Models.TitleInfo title) {
        Map<String, Models.Genre> unique = new TreeMap<String, Models.Genre>();
        if (title == null || title.genres == null) return new ArrayList<Models.Genre>();
        for (Models.Genre genre : title.genres) {
            if (genre == null) continue;
            String key = genreKey(genre);
            if (key.isEmpty()) continue;
            Models.Genre previous = unique.get(key);
            if (previous == null || genreTieKey(genre).compareTo(genreTieKey(previous)) < 0) {
                unique.put(key, genre);
            }
        }
        return new ArrayList<Models.Genre>(unique.values());
    }

    private static String genreTieKey(Models.Genre genre) {
        return genreKey(genre) + "|" + field(value(genre.name)) + "|" + field(value(genre.slug));
    }

    private static Set<String> genresOf(Models.TitleInfo title) {
        Set<String> out = new LinkedHashSet<String>();
        for (Models.Genre genre : genreObjects(title)) out.add(genreKey(genre));
        return out;
    }

    private static String genreKey(Models.Genre genre) {
        if (genre == null) return "";
        String slug = normalize(genre.slug);
        return slug.isEmpty() ? normalize(genre.name) : slug;
    }

    private static Set<String> keysOf(Models.Anime anime) {
        Set<String> out = new LinkedHashSet<String>();
        if (anime == null) return out;
        if (anime.url != null && !anime.url.isEmpty()) out.add(urlKey(anime));
        if (anime.aid > 0) out.add(aidKey(anime));
        if (out.isEmpty()) out.add(titleKey(anime));
        return out;
    }

    private static String primaryKey(Models.Anime anime) {
        if (anime.url != null && !anime.url.isEmpty()) return urlKey(anime);
        if (anime.aid > 0) return aidKey(anime);
        return titleKey(anime);
    }

    private static String urlKey(Models.Anime anime) {
        return sourceOf(anime) + "|url:" + value(anime.url);
    }

    private static String aidKey(Models.Anime anime) {
        return sourceOf(anime) + "|aid:" + anime.aid;
    }

    private static String titleKey(Models.Anime anime) {
        return sourceOf(anime) + "|title:" + normalize(anime.title) + "|year:" + anime.year;
    }

    private static String sourceOf(Models.Anime anime) {
        String source = value(anime.source);
        return source.isEmpty() ? Source.idForUrl(value(anime.url)) : source;
    }

    private static String metadataTieKey(Models.TitleInfo title) {
        return candidateTieKey(title)
                + field(value(title.altNames))
                + field(value(title.description))
                + field(value(title.fullPoster))
                + field(genresSignature(title))
                + field(metaSignature(title.meta))
                + field(episodeListSignature(title.episodeList))
                + field(playersSignature(title.players))
                + field(animeListSignature(title.seasonCards))
                + field(value(title.notice))
                + field(value(title.noticeUrl))
                + field(value(title.noticeSite));
    }

    private static String candidateTieKey(Models.Anime anime) {
        return field(primaryKey(anime))
                + field(value(anime.title))
                + field(normalize(anime.title))
                + field(value(anime.url))
                + field(value(anime.source))
                + field(sourceOf(anime))
                + field(String.valueOf(anime.aid))
                + field(String.valueOf(anime.year))
                + field(value(anime.status))
                + field(value(anime.poster))
                + field(value(anime.season))
                + field(value(anime.episodes))
                + field(value(anime.country))
                + field(value(anime.added))
                + field(String.valueOf(anime.siteRating));
    }

    private static String tieKey(Models.Anime anime) {
        return anime instanceof Models.TitleInfo
                ? metadataTieKey((Models.TitleInfo) anime) : candidateTieKey(anime);
    }

    private static String genresSignature(Models.TitleInfo title) {
        List<String> signatures = new ArrayList<String>();
        for (Models.Genre genre : genreObjects(title)) {
            signatures.add(field(genreKey(genre)) + field(value(genre.name))
                    + field(value(genre.slug)));
        }
        Collections.sort(signatures);
        return signatures.toString();
    }

    private static String metaSignature(Map<String, String> meta) {
        List<String> entries = new ArrayList<String>();
        if (meta != null) {
            for (Map.Entry<String, String> entry : meta.entrySet()) {
                entries.add(field(value(entry.getKey())) + field(value(entry.getValue())));
            }
        }
        Collections.sort(entries);
        return entries.toString();
    }

    private static String episodeListSignature(List<Models.Episode> episodes) {
        List<String> entries = new ArrayList<String>();
        if (episodes != null) {
            for (Models.Episode episode : episodes) {
                entries.add(episode == null ? field("<null>") : field("<value>")
                        + field(value(episode.sid)) + field(value(episode.label)));
            }
        }
        return entries.toString();
    }

    private static String playersSignature(List<Models.Player> players) {
        List<String> entries = new ArrayList<String>();
        if (players != null) {
            for (Models.Player player : players) {
                entries.add(player == null ? field("<null>") : field("<value>")
                        + field(value(player.key)) + field(value(player.name))
                        + field(value(player.url)) + field(value(player.provider))
                        + field(value(player.translation)) + field(String.valueOf(player.broken)));
            }
        }
        return entries.toString();
    }

    private static String animeListSignature(List<Models.Anime> anime) {
        List<String> entries = new ArrayList<String>();
        if (anime != null) {
            for (Models.Anime item : anime) {
                entries.add(item == null ? field("<null>") : field("<value>") + candidateTieKey(item));
            }
        }
        return entries.toString();
    }

    private static int clampRating(int rating) {
        return Math.max(0, Math.min(10, rating));
    }

    private static String normalize(String value) {
        return value(value).trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private static String field(String value) {
        String actual = value(value);
        return actual.length() + ":" + actual;
    }

    private static boolean intersects(Set<String> a, Set<String> b) {
        for (String key : a) if (b.contains(key)) return true;
        return false;
    }

    private static <T> List<T> copy(List<T> input) {
        return input == null ? new ArrayList<T>() : new ArrayList<T>(input);
    }

    private static final Comparator<Models.TitleInfo> CANDIDATE_ORDER =
            new Comparator<Models.TitleInfo>() {
                @Override public int compare(Models.TitleInfo a, Models.TitleInfo b) {
                    return metadataTieKey(a).compareTo(metadataTieKey(b));
                }
            };

    private static final Comparator<ScoredCandidate> SCORE_ORDER = new Comparator<ScoredCandidate>() {
        @Override public int compare(ScoredCandidate a, ScoredCandidate b) {
            int byScore = Double.compare(b.score, a.score);
            if (byScore != 0) return byScore;
            int byGenres = Integer.compare(b.matchedGenres.size(), a.matchedGenres.size());
            if (byGenres != 0) return byGenres;
            return metadataTieKey(a.candidate).compareTo(metadataTieKey(b.candidate));
        }
    };

    private static final Comparator<Models.Anime> POPULAR_ORDER = new Comparator<Models.Anime>() {
        @Override public int compare(Models.Anime a, Models.Anime b) {
            int byRating = Integer.compare(b.siteRating, a.siteRating);
            if (byRating != 0) return byRating;
            return tieKey(a).compareTo(tieKey(b));
        }
    };
}
