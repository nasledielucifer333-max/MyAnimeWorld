package com.myanimeworld.app.search;

import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.matching.MatchProfile;
import com.myanimeworld.app.models.SeasonKind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Relevance ranking for already retrieved search snapshots.
 *
 * <p>This class never merges, removes or rewrites results. MatchingService remains
 * the only component allowed to make merge decisions. The ranker only computes
 * explainable relevance signals and returns a new sorted list.</p>
 */
public final class SearchRanker {
    public enum Level { EXACT, PROBABLE, WEAK, NO_DATA }

    /** One result with its relevance explanation. */
    public static final class RankedResult {
        public final SourceTitleSnapshot snapshot;
        public final double score;
        public final Level level;
        public final List<String> reasons;
        public final int originalIndex;

        RankedResult(SourceTitleSnapshot snapshot, double score, Level level,
                     List<String> reasons, int originalIndex) {
            this.snapshot = snapshot;
            this.score = score;
            this.level = level;
            this.reasons = reasons == null
                    ? new ArrayList<String>() : new ArrayList<String>(reasons);
            this.originalIndex = originalIndex;
        }
    }

    /** Ranking of a UnifiedSearch result, retaining its original errors and raw sources. */
    public static final class Ranking {
        public final UnifiedSearch.SearchResult source;
        public final List<RankedResult> items;
        public final List<SourceTitleSnapshot> results;

        Ranking(UnifiedSearch.SearchResult source, List<RankedResult> items) {
            this.source = source;
            this.items = items == null
                    ? new ArrayList<RankedResult>() : new ArrayList<RankedResult>(items);
            this.results = new ArrayList<SourceTitleSnapshot>();
            for (RankedResult item : this.items) results.add(item.snapshot);
        }
    }

    public SearchRanker() {}

    /** Rank snapshots without changing the input list or any snapshot. */
    public static List<RankedResult> rank(String query, List<SourceTitleSnapshot> input) {
        QueryInfo queryInfo = QueryInfo.parse(query);
        List<RankedResult> out = new ArrayList<RankedResult>();
        if (input != null) {
            for (int i = 0; i < input.size(); i++) {
                out.add(score(queryInfo, input.get(i), i));
            }
        }
        Collections.sort(out, new Comparator<RankedResult>() {
            @Override public int compare(RankedResult left, RankedResult right) {
                int byScore = Double.compare(right.score, left.score);
                if (byScore != 0) return byScore;
                // EXACT has ordinal 0 and therefore wins a score tie.
                int byLevel = Integer.compare(left.level.ordinal(), right.level.ordinal());
                if (byLevel != 0) return byLevel;
                return Integer.compare(left.originalIndex, right.originalIndex);
            }
        });
        return out;
    }

    /** Rank a UnifiedSearch result while retaining its source/error/origin information. */
    public static Ranking rank(UnifiedSearch.SearchResult result) {
        if (result == null) return new Ranking(null, new ArrayList<RankedResult>());
        String query = result.normalizedQuery.isEmpty() ? result.query : result.normalizedQuery;
        return new Ranking(result, rank(query, result.results));
    }

    /** Convenience API for callers that only need sorted snapshots. */
    public static List<SourceTitleSnapshot> rankResults(String query,
                                                         List<SourceTitleSnapshot> input) {
        List<RankedResult> ranked = rank(query, input);
        List<SourceTitleSnapshot> out = new ArrayList<SourceTitleSnapshot>();
        for (RankedResult item : ranked) out.add(item.snapshot);
        return out;
    }

    public static String normalizeQuery(String query) {
        return UnifiedSearch.normalizeQuery(query);
    }

    private static RankedResult score(QueryInfo query, SourceTitleSnapshot snapshot, int index) {
        if (snapshot == null) {
            return new RankedResult(null, 0, Level.NO_DATA,
                    reasons("no snapshot data"), index);
        }

        boolean hasTitleData = hasTitleData(snapshot);
        TitleMatch title = query.title.isEmpty()
                ? new TitleMatch() : titleMatch(query.title, snapshot);
        double score = title.score;
        List<String> reasons = new ArrayList<String>();
        if (title.reason != null) reasons.add(title.reason);

        boolean conflict = query.conflict;
        boolean metadataMatch = false;
        if (query.year != null && snapshot.year != null) {
            if (query.year.equals(snapshot.year)) {
                score += 0.10;
                metadataMatch = true;
                reasons.add("year match");
            } else {
                conflict = true;
                reasons.add("year conflict");
            }
        } else if (query.year != null) {
            reasons.add("year unknown");
        }

        if (query.kind != null && knownKind(snapshot)) {
            if (query.kind.equals(value(snapshot.kind))) {
                score += 0.05;
                metadataMatch = true;
                reasons.add("kind match");
            } else {
                conflict = true;
                reasons.add("kind conflict");
            }
        } else if (query.kind != null) {
            reasons.add("kind unknown");
        }

        if (query.season != null && knownSeason(snapshot)) {
            if (seasonEquals(snapshot, query.season)) {
                score += 0.10;
                metadataMatch = true;
                reasons.add("season match");
            } else {
                conflict = true;
                reasons.add("season conflict");
            }
        } else if (query.season != null) {
            reasons.add("season unknown");
        }

        if (conflict) {
            score = Math.min(score, 0.34);
            reasons.add("metadata conflict prevents exact relevance");
        }
        score = Math.min(1.0, Math.round(score * 100.0) / 100.0);

        // A query containing only metadata can produce a weak metadata match,
        // but never invent a title match. A snapshot without any title data is NO_DATA.
        if (!hasTitleData) {
            reasons.add("no title data");
            return new RankedResult(snapshot, 0, Level.NO_DATA, reasons, index);
        }
        if (query.title.isEmpty()) {
            if (!query.hasMetadataRequest()) {
                reasons.add("no title query");
                return new RankedResult(snapshot, 0, Level.NO_DATA, reasons, index);
            }
            if (conflict || !metadataMatch) {
                reasons.add("no relevant metadata");
                return new RankedResult(snapshot, 0, Level.NO_DATA, reasons, index);
            }
            return new RankedResult(snapshot, score, Level.WEAK, reasons, index);
        }
        if (title.score <= 0) {
            reasons.add("no relevant title match");
            return new RankedResult(snapshot, 0, Level.NO_DATA, reasons, index);
        }
        if (conflict) {
            return new RankedResult(snapshot, score, Level.WEAK, reasons, index);
        }
        if (title.primaryExact && score >= 0.65) {
            return new RankedResult(snapshot, score, Level.EXACT, reasons, index);
        }
        if (score >= 0.50) {
            return new RankedResult(snapshot, score, Level.PROBABLE, reasons, index);
        }
        if (score > 0) {
            return new RankedResult(snapshot, score, Level.WEAK, reasons, index);
        }
        return new RankedResult(snapshot, 0, Level.NO_DATA, reasons, index);
    }

    private static TitleMatch titleMatch(String query, SourceTitleSnapshot snapshot) {
        TitleMatch best = new TitleMatch();
        consider(query, snapshot.title, true, best);
        if (snapshot.altNames != null) {
            for (String alternative : snapshot.altNames) consider(query, alternative, false, best);
        }
        return best;
    }

    private static void consider(String query, String rawCandidate, boolean primary,
                                 TitleMatch best) {
        String candidate = MatchProfile.normalize(rawCandidate);
        if (candidate.isEmpty()) return;
        String queryTransliteration = MatchProfile.transliterate(query);
        String candidateTransliteration = MatchProfile.transliterate(candidate);
        double candidateScore;
        String reason;
        boolean primaryExact = false;

        if (query.equals(candidate)) {
            candidateScore = primary ? 0.70 : 0.60;
            reason = primary ? "exact original title" : "exact alternative/original title";
            primaryExact = primary;
        } else if (query.equals(candidateTransliteration)
                || queryTransliteration.equals(candidate)
                || queryTransliteration.equals(candidateTransliteration)) {
            candidateScore = primary ? 0.58 : 0.55;
            reason = "transliteration/language variant";
        } else {
            double ratio = Math.max(
                    Math.max(MatchProfile.levenshteinRatio(query, candidate),
                            MatchProfile.levenshteinRatio(query, candidateTransliteration)),
                    Math.max(MatchProfile.levenshteinRatio(queryTransliteration, candidate),
                            MatchProfile.levenshteinRatio(queryTransliteration,
                                    candidateTransliteration)));
            if (ratio < 0.50) return;
            candidateScore = 0.10 + 0.25 * ratio;
            reason = "fuzzy title/language variant";
        }
        if (candidateScore > best.score) {
            best.score = candidateScore;
            best.reason = reason;
            best.primaryExact = primaryExact;
        }
    }

    private static boolean hasTitleData(SourceTitleSnapshot snapshot) {
        if (!MatchProfile.normalize(snapshot.title).isEmpty()) return true;
        if (snapshot.altNames != null) {
            for (String alternative : snapshot.altNames) {
                if (!MatchProfile.normalize(alternative).isEmpty()) return true;
            }
        }
        return false;
    }

    private static boolean knownKind(SourceTitleSnapshot snapshot) {
        String kind = value(snapshot.kind);
        return !kind.isEmpty() && !SeasonKind.UNKNOWN.equals(kind) && SeasonKind.isValid(kind);
    }

    private static boolean knownSeason(SourceTitleSnapshot snapshot) {
        return snapshot.seasonNumber != null || !MatchProfile.normalize(snapshot.seasonKey).isEmpty();
    }

    private static boolean seasonEquals(SourceTitleSnapshot snapshot, int requested) {
        if (snapshot.seasonNumber != null) return snapshot.seasonNumber.intValue() == requested;
        String key = MatchProfile.normalize(snapshot.seasonKey);
        String number = String.valueOf(requested);
        return key.equals(number) || key.endsWith(" " + number);
    }

    private static List<String> reasons(String... values) {
        List<String> out = new ArrayList<String>();
        for (String value : values) if (value != null) out.add(value);
        return out;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private static final class TitleMatch {
        double score;
        boolean primaryExact;
        String reason;
    }

    /** Parsed query signals; unknown metadata is never invented. */
    private static final class QueryInfo {
        final String normalized;
        final String title;
        final Integer year;
        final String kind;
        final Integer season;
        final boolean conflict;

        QueryInfo(String normalized, String title, Integer year, String kind,
                  Integer season, boolean conflict) {
            this.normalized = normalized;
            this.title = title;
            this.year = year;
            this.kind = kind;
            this.season = season;
            this.conflict = conflict;
        }

        boolean hasMetadataRequest() {
            return year != null || kind != null || season != null;
        }

        static QueryInfo parse(String raw) {
            String normalized = UnifiedSearch.normalizeQuery(raw);
            List<String> tokens = new ArrayList<String>();
            if (!normalized.isEmpty()) {
                for (String token : normalized.split(" ")) if (!token.isEmpty()) tokens.add(token);
            }
            Integer year = null;
            Integer season = null;
            String kind = null;
            int i = 0;
            while (i < tokens.size()) {
                String token = tokens.get(i);
                if (isYear(token)) {
                    if (year == null) year = Integer.valueOf(token);
                    tokens.remove(i);
                    continue;
                }
                if ((isSeasonKeyword(token) || token.equals("s")) && i + 1 < tokens.size()
                        && isSeasonNumber(tokens.get(i + 1))) {
                    if (season == null) season = Integer.valueOf(tokens.get(i + 1));
                    tokens.remove(i);
                    tokens.remove(i);
                    continue;
                }
                if (isSeasonNumber(token) && i + 1 < tokens.size()
                        && isSeasonKeyword(tokens.get(i + 1))) {
                    if (season == null) season = Integer.valueOf(token);
                    tokens.remove(i);
                    tokens.remove(i);
                    continue;
                }
                if (token.matches("s\\d{1,2}") || token.matches("season\\d{1,2}")) {
                    String number = token.startsWith("season")
                            ? token.substring("season".length()) : token.substring(1);
                    if (isSeasonNumber(number)) {
                        if (season == null) season = Integer.valueOf(number);
                        tokens.remove(i);
                        continue;
                    }
                }
                String parsedKind = kindFromToken(token);
                if (parsedKind != null) {
                    if (kind == null) kind = parsedKind;
                    tokens.remove(i);
                    continue;
                }
                i++;
            }
            if (season != null && kind == null) kind = SeasonKind.SEASON;
            boolean conflict = season != null && kind != null && !SeasonKind.SEASON.equals(kind);
            StringBuilder title = new StringBuilder();
            for (String token : tokens) {
                if (title.length() > 0) title.append(' ');
                title.append(token);
            }
            return new QueryInfo(normalized, title.toString(), year, kind, season, conflict);
        }

        private static boolean isYear(String token) {
            return token.matches("(19|20)\\d{2}");
        }

        private static boolean isSeasonNumber(String token) {
            if (!token.matches("\\d{1,2}")) return false;
            try {
                int value = Integer.parseInt(token);
                return value > 0 && value <= 99;
            } catch (NumberFormatException e) {
                return false;
            }
        }

        private static boolean isSeasonKeyword(String token) {
            return token.equals("сезон") || token.equals("season");
        }

        private static String kindFromToken(String token) {
            if (token.equals("фильм") || token.equals("film") || token.equals("movie")) {
                return SeasonKind.FILM;
            }
            if (token.equals("ова") || token.equals("ova") || token.equals("она")
                    || token.equals("ona")) return SeasonKind.OVA;
            if (token.equals("спец") || token.equals("special")) return SeasonKind.SPECIAL;
            if (token.equals("сериал") || token.equals("serial") || token.equals("tv")
                    || token.equals("тв") || token.equals("season")) return SeasonKind.SEASON;
            return null;
        }
    }
}
