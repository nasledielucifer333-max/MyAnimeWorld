package com.myanimeworld.app.matching;

import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSeason;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.SeasonKind;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic episode-pair matcher (Stage II.1).
 *
 * The service only returns decisions; it never mutates episodes, refs, progress
 * or storage. Source sid is opaque and is never compared across different sources.
 * Automatic merge is allowed only for RELIABLE + AUTO without hard gates.
 */
public final class EpisodeMatcher {
    private EpisodeMatcher() {}

    /** Input side with source-specific numbering and season structure. */
    public static final class EpisodeSide {
        public boolean valid = true;
        public String episodeId = "";
        public String sourceEntryId = "";
        public String source = "";
        public String sourceKey = "";
        public String titleId = "";
        public String seasonId = "";
        public String seasonKey = "";
        public String seasonKind = SeasonKind.UNKNOWN;
        public String sectionKey = "";
        public String episodeLabel = "";
        public String sourceEpisodeSid = "";
        public Integer episodeNumber = null;       // null = unknown
        public boolean sourceNumberExplicit = false; // explicit source-specific number, not canonical fallback
        public Integer seasonNumber = null;        // null = unknown
        public int seasonEpisodeCount = 0;         // 0 = unknown
        public boolean seasonComplete = true;
        public boolean stale = false;
        public boolean userExcluded = false;
        public boolean hasUnresolvedConflict = false;
        public final List<AnimeEpisodeRef> sourceRefs = new ArrayList<AnimeEpisodeRef>();

        public static EpisodeSide from(AnimeEpisode episode, AnimeSeason season,
                                       AnimeSourceEntry source) {
            return from(episode, season, source, null, null);
        }

        /**
         * sourceNumber/sourceLabel are optional source-specific values. If omitted,
         * canonical episode number/label and matching source ref are used.
         */
        public static EpisodeSide from(AnimeEpisode episode, AnimeSeason season,
                                       AnimeSourceEntry source, Integer sourceNumber,
                                       String sourceLabel) {
            EpisodeSide side = new EpisodeSide();
            if (episode == null || season == null || source == null) {
                side.valid = false;
                return side;
            }
            side.episodeId = value(episode.id);
            side.sourceEntryId = value(source.id);
            side.source = value(source.source);
            side.sourceKey = value(source.sourceKey);
            side.titleId = !value(season.titleId).isEmpty() ? value(season.titleId) : value(source.titleId);
            side.seasonId = !value(season.id).isEmpty() ? value(season.id) : value(source.seasonId);
            side.seasonKey = value(season.seasonKey);
            side.seasonKind = SeasonKind.isValid(season.kind) ? season.kind : SeasonKind.UNKNOWN;
            side.sectionKey = value(source.sectionKey);
            side.seasonNumber = season.number > 0 ? Integer.valueOf(season.number) : null;
            side.episodeNumber = sourceNumber != null
                    ? (sourceNumber.intValue() > 0 ? sourceNumber : null)
                    : (episode.number > 0 ? Integer.valueOf(episode.number) : null);
            side.sourceNumberExplicit = sourceNumber != null && sourceNumber.intValue() > 0;
            side.episodeLabel = sourceLabel != null && !sourceLabel.isEmpty()
                    ? sourceLabel : value(episode.label);
            side.seasonEpisodeCount = season.episodes == null ? 0 : season.episodes.size();
            if (episode.sourceRefs != null) {
                for (AnimeEpisodeRef ref : episode.sourceRefs) {
                    if (ref != null && ref.confirmed) side.sourceRefs.add(ref);
                }
            }
            for (AnimeEpisodeRef ref : side.sourceRefs) {
                if (ref != null && side.sourceEntryId.equals(ref.sourceEntryId)) {
                    side.sourceEpisodeSid = value(ref.sourceEpisodeSid);
                    if (side.episodeLabel.isEmpty() && ref.label != null) side.episodeLabel = ref.label;
                    break;
                }
            }
            return side;
        }

        private static String value(String s) { return s == null ? "" : s; }
    }

    /** Convenience API for canonical model objects. */
    public static EpisodeMatchResult match(AnimeEpisode left, AnimeSeason leftSeason,
                                           AnimeSourceEntry leftSource, AnimeEpisode right,
                                           AnimeSeason rightSeason, AnimeSourceEntry rightSource) {
        return match(EpisodeSide.from(left, leftSeason, leftSource),
                EpisodeSide.from(right, rightSeason, rightSource));
    }

    /** Main deterministic entry point. */
    public static EpisodeMatchResult match(EpisodeSide left, EpisodeSide right) {
        EpisodeMatchResult result = new EpisodeMatchResult(left, right);
        if (left == null || right == null || !left.valid || !right.valid) {
            result.hardGates.add("invalid or incomplete input side");
            result.explanation.add("HARD GATES: invalid input; no match performed");
            return result;
        }

        List<String> gates = hardGates(left, right);
        if (!gates.isEmpty()) {
            result.hardGates.addAll(gates);
            result.explanation.add("HARD GATES (merge forbidden): " + gates);
            result.explanation.add("Original episodes and refs preserved; no merge performed.");
            return result;
        }

        if (alreadyMapped(left, right)) {
            result.level = Confidence.RELIABLE;
            result.decision = EpisodeMatchResult.Decision.ALREADY_MAPPED;
            result.alreadyMapped = true;
            result.score = 1.0;
            result.evidence.add("existing canonical episode or confirmed source ref");
            result.explanation.add("ALREADY_MAPPED: no duplicate mapping created");
            return result;
        }

        Score score = score(left, right);
        result.score = score.value;
        result.evidence.addAll(score.evidence);
        boolean reliable = score.value >= 0.75 && score.strongEvidence
                && !score.fuzzyLabel && bindingKnownForReliable(left) && bindingKnownForReliable(right)
                && metadataKnownForReliable(left) && metadataKnownForReliable(right);
        if (reliable) {
            result.level = Confidence.RELIABLE;
            result.decision = EpisodeMatchResult.Decision.AUTO;
        } else if (score.value >= 0.55) {
            result.level = Confidence.PROBABLE;
            result.decision = EpisodeMatchResult.Decision.PENDING;
        } else {
            result.level = Confidence.INSUFFICIENT;
            result.decision = EpisodeMatchResult.Decision.REJECTED;
        }

        result.explanation.add("score=" + String.format(java.util.Locale.US, "%.2f", score.value)
                + " -> " + result.level + " / " + result.decision);
        result.explanation.addAll(score.evidence);
        result.explanation.addAll(score.missing);
        result.explanation.addAll(score.notes);
        if (score.fuzzyLabel) result.explanation.add("fuzzy label: never automatic merge");
        if (score.differentNumber && score.exactLabel && !score.numberingDifferenceResolved) {
            result.explanation.add("different episode numbers require explicit source numbers and equal season structure for RELIABLE");
        }
        if (!bindingKnownForReliable(left) || !bindingKnownForReliable(right)) {
            result.explanation.add("missing source episode binding prevents RELIABLE");
        }
        if (!metadataKnownForReliable(left) || !metadataKnownForReliable(right)) {
            result.explanation.add("unknown kind/season metadata prevents RELIABLE");
        }
        return result;
    }

    // ---------------------------------------------------------- hard gates

    private static List<String> hardGates(EpisodeSide a, EpisodeSide b) {
        List<String> gates = new ArrayList<String>();
        if (!a.titleId.isEmpty() && !b.titleId.isEmpty() && !a.titleId.equals(b.titleId)) {
            gates.add("title conflict: " + a.titleId + " vs " + b.titleId);
        }
        if (!a.source.isEmpty() && a.source.equals(b.source) && !a.sourceKey.isEmpty() && !b.sourceKey.isEmpty()
                && !a.sourceKey.equals(b.sourceKey)) {
            gates.add("same source with different sourceKey");
        }
        if (!a.sourceEntryId.isEmpty() && a.sourceEntryId.equals(b.sourceEntryId)) {
            if (!a.episodeId.isEmpty() && !b.episodeId.isEmpty() && !a.episodeId.equals(b.episodeId)) {
                gates.add("same sourceEntry with different episode ids");
            }
            if (!a.sourceEpisodeSid.isEmpty() && !b.sourceEpisodeSid.isEmpty()
                    && !a.sourceEpisodeSid.equals(b.sourceEpisodeSid)) {
                gates.add("same sourceEntry with conflicting sid");
            }
        }
        if (knownKind(a) && knownKind(b) && !a.seasonKind.equals(b.seasonKind)) {
            gates.add("season kind conflict: " + a.seasonKind + " vs " + b.seasonKind);
        }
        if (knownSeason(a) && knownSeason(b) && !seasonEqual(a, b) && seasonIdentityMatters(a, b)) {
            gates.add("season conflict: " + a.seasonKey + "/" + a.seasonNumber
                    + " vs " + b.seasonKey + "/" + b.seasonNumber);
        }

        boolean exactLabel = exactLabel(a, b);
        if (knownNumber(a) && knownNumber(b) && !a.episodeNumber.equals(b.episodeNumber) && !exactLabel) {
            gates.add("episode number conflict without exact label");
        }
        if (a.seasonEpisodeCount > 0 && b.seasonEpisodeCount > 0 && knownNumber(a) && knownNumber(b)) {
            if (a.episodeNumber.intValue() > a.seasonEpisodeCount
                    || b.episodeNumber.intValue() > b.seasonEpisodeCount) {
                gates.add("episode outside known season structure");
            }
        }
        if (a.stale || b.stale) gates.add("stale snapshot");
        if (!a.seasonComplete || !b.seasonComplete) gates.add("incomplete season");
        if (a.userExcluded || b.userExcluded) gates.add("user exclude");
        if (a.hasUnresolvedConflict || b.hasUnresolvedConflict) gates.add("unresolved conflict");
        return gates;
    }

    private static boolean seasonIdentityMatters(EpisodeSide a, EpisodeSide b) {
        return SeasonKind.SEASON.equals(a.seasonKind) || SeasonKind.SEASON.equals(b.seasonKind)
                || !knownKind(a) || !knownKind(b);
    }

    // ---------------------------------------------------------- existing mapping

    private static boolean alreadyMapped(EpisodeSide a, EpisodeSide b) {
        if (!a.episodeId.isEmpty() && a.episodeId.equals(b.episodeId)) return true;
        return hasRef(a, b) || hasRef(b, a);
    }

    private static boolean hasRef(EpisodeSide from, EpisodeSide to) {
        if (to.sourceEntryId.isEmpty() || to.sourceEpisodeSid.isEmpty()) return false;
        for (AnimeEpisodeRef ref : from.sourceRefs) {
            if (ref != null && ref.confirmed && to.sourceEntryId.equals(ref.sourceEntryId)
                    && to.sourceEpisodeSid.equals(ref.sourceEpisodeSid)) return true;
        }
        return false;
    }

    // ---------------------------------------------------------- score

    private static final class Score {
        double value = 0;
        boolean exactLabel = false;
        boolean fuzzyLabel = false;
        boolean sameNumber = false;
        boolean differentNumber = false;
        boolean numberingDifferenceResolved = false;
        boolean strongEvidence = false;
        final List<String> evidence = new ArrayList<String>();
        final List<String> missing = new ArrayList<String>();
        final List<String> notes = new ArrayList<String>();
    }

    private static Score score(EpisodeSide a, EpisodeSide b) {
        Score s = new Score();
        double value = 0;
        String la = MatchProfile.normalize(a.episodeLabel);
        String lb = MatchProfile.normalize(b.episodeLabel);
        s.exactLabel = !la.isEmpty() && la.equals(lb);
        s.fuzzyLabel = !s.exactLabel && !la.isEmpty() && !lb.isEmpty()
                && MatchProfile.levenshteinRatio(la, lb) >= 0.8;
        if (s.exactLabel) {
            value += 0.35;
            s.evidence.add("exact normalized episode label +0.35");
        } else if (s.fuzzyLabel) {
            value += 0.10;
            s.evidence.add("fuzzy episode label +0.10 (weak)");
        } else {
            s.missing.add("episode label: no exact/fuzzy match");
        }

        s.sameNumber = knownNumber(a) && knownNumber(b) && a.episodeNumber.equals(b.episodeNumber);
        s.differentNumber = knownNumber(a) && knownNumber(b) && !a.episodeNumber.equals(b.episodeNumber);
        if (s.sameNumber) {
            value += 0.25;
            s.evidence.add("same known episode number +0.25");
        } else if (s.differentNumber) {
            s.notes.add("different source episode numbers: " + a.episodeNumber + " vs " + b.episodeNumber);
        } else {
            s.missing.add("episode number: unknown on one side");
        }

        if (knownSeason(a) && knownSeason(b) && seasonEqual(a, b)) {
            value += 0.15;
            s.evidence.add("same known season +0.15");
        } else {
            s.missing.add("season: unknown or different");
        }
        if (knownKind(a) && knownKind(b) && a.seasonKind.equals(b.seasonKind)) {
            value += 0.05;
            s.evidence.add("same known season kind +0.05");
        } else {
            s.missing.add("season kind: unknown or different");
        }

        boolean equalStructure = a.seasonEpisodeCount > 0 && b.seasonEpisodeCount > 0
                && a.seasonEpisodeCount == b.seasonEpisodeCount;
        if (equalStructure) {
            value += 0.10;
            s.evidence.add("equal known season episode count +0.10");
        } else if (a.seasonEpisodeCount > 0 && b.seasonEpisodeCount > 0) {
            s.notes.add("season episode counts differ; growth is not a hard gate by itself");
        } else {
            s.missing.add("season structure: count unknown on one side");
        }

        // Different numbering can be reliable only when exact label and equal
        // season structure independently resolve the numbering difference.
        if (s.differentNumber && s.exactLabel && equalStructure
                && a.sourceNumberExplicit && b.sourceNumberExplicit && !genericLabel(la, lb)) {
            value += 0.10;
            s.numberingDifferenceResolved = true;
            s.evidence.add("exact label + equal structure resolves numbering difference +0.10");
        }
        s.strongEvidence = s.exactLabel && (s.sameNumber || s.numberingDifferenceResolved);
        s.value = Math.min(1.0, Math.round(value * 100.0) / 100.0);
        return s;
    }

    // ---------------------------------------------------------- metadata helpers

    private static boolean knownKind(EpisodeSide side) {
        return side.seasonKind != null && !side.seasonKind.isEmpty()
                && !SeasonKind.UNKNOWN.equals(side.seasonKind) && SeasonKind.isValid(side.seasonKind);
    }

    private static boolean knownNumber(EpisodeSide side) {
        return side.episodeNumber != null && side.episodeNumber.intValue() > 0;
    }

    private static boolean knownSeason(EpisodeSide side) {
        return side.seasonNumber != null && side.seasonNumber.intValue() > 0
                || !MatchProfile.normalize(side.seasonKey).isEmpty();
    }

    private static boolean seasonEqual(EpisodeSide a, EpisodeSide b) {
        Integer na = a.seasonNumber != null ? a.seasonNumber : seasonNumberFromKey(a.seasonKey);
        Integer nb = b.seasonNumber != null ? b.seasonNumber : seasonNumberFromKey(b.seasonKey);
        if (na != null && nb != null) return na.equals(nb);
        String ka = MatchProfile.normalize(a.seasonKey);
        String kb = MatchProfile.normalize(b.seasonKey);
        return !ka.isEmpty() && !kb.isEmpty() && ka.equals(kb);
    }

    private static Integer seasonNumberFromKey(String key) {
        String normalized = MatchProfile.normalize(key);
        if (normalized.isEmpty()) return null;
        String digits = normalized.replaceAll("\\D+", " ").trim();
        if (digits.isEmpty()) return null;
        String[] parts = digits.split(" ");
        try {
            return Integer.valueOf(parts[parts.length - 1]);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean genericLabel(String a, String b) {
        return isGenericLabel(a) || isGenericLabel(b);
    }

    private static boolean isGenericLabel(String label) {
        String n = MatchProfile.normalize(label);
        if (n.matches("\\d+")) return true;
        String[] prefixes = {"серия ", "серии ", "эпизод ", "эпизода ", "episode ", "ep ", "series ", "#"};
        for (String prefix : prefixes) {
            if (n.startsWith(prefix) && n.substring(prefix.length()).matches("\\d+")) return true;
        }
        return n.equals("серия") || n.equals("episode") || n.equals("series");
    }

    private static boolean exactLabel(EpisodeSide a, EpisodeSide b) {
        String la = MatchProfile.normalize(a.episodeLabel);
        String lb = MatchProfile.normalize(b.episodeLabel);
        return !la.isEmpty() && la.equals(lb);
    }

    private static boolean bindingKnownForReliable(EpisodeSide side) {
        return !side.episodeId.isEmpty() && !side.sourceEntryId.isEmpty()
                && !side.sourceEpisodeSid.isEmpty();
    }

    private static boolean metadataKnownForReliable(EpisodeSide side) {
        if (!knownKind(side)) return false;
        if (SeasonKind.SEASON.equals(side.seasonKind) && !knownSeason(side)) return false;
        return true;
    }
}
