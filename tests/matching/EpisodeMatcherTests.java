package com.myanimeworld.app.matching;

import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSeason;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.models.SeasonKind;

/** Deterministic Stage II.1 episode matcher tests; no live sites and no data writes. */
public final class EpisodeMatcherTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        testReliableExactMatch();
        testDifferentNumbering();
        testGenericLabelDoesNotResolveNumbering();
        testNumberConflictAndFuzzyLabel();
        testInsufficientSignals();
        testHardGates();
        testSeasonStructureGrowth();
        testUnknownMetadataAndBinding();
        testAlreadyMappedAndReferences();
        testStabilityAndManualDecision();
        testInvalidInput();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static EpisodeMatcher.EpisodeSide side(String episodeId, String sourceEntryId,
            String source, String titleId, String seasonKey, Integer seasonNumber, String kind,
            Integer episodeNumber, String label, int seasonCount, String sid) {
        AnimeSeason season = new AnimeSeason(ModelIds.seasonId(titleId, seasonKey), titleId, kind, seasonKey);
        season.number = seasonNumber == null ? 0 : seasonNumber.intValue();
        for (int i = 1; i <= seasonCount; i++) {
            season.episodes.add(new AnimeEpisode(ModelIds.episodeId(season.id, i), season.id, i));
        }
        AnimeEpisode episode = new AnimeEpisode(episodeId, season.id,
                episodeNumber == null ? 0 : episodeNumber.intValue());
        episode.label = label == null ? "" : label;
        episode.sourceRefs.add(new AnimeEpisodeRef(sourceEntryId, sid, true));
        AnimeSourceEntry sourceEntry = new AnimeSourceEntry(sourceEntryId, titleId, season.id,
                source, "", "/pages/" + sourceEntryId + "/");
        sourceEntry.sourceKey = "key-" + sourceEntryId;
        sourceEntry.episodeSids.add(sid);
        return EpisodeMatcher.EpisodeSide.from(episode, season, sourceEntry, episodeNumber, label);
    }

    private static EpisodeMatcher.EpisodeSide basic(String episodeId, String sourceEntryId,
            String source, int number, String label) {
        return side(episodeId, sourceEntryId, source, "title", "1", 1, SeasonKind.SEASON,
                number, label, 12, "sid-" + sourceEntryId);
    }

    private static void testReliableExactMatch() {
        EpisodeMatcher.EpisodeSide a = basic("ep-a", "source-a", "animakima", 3, "The Beginning");
        EpisodeMatcher.EpisodeSide b = basic("ep-b", "source-b", "animego", 3, "The Beginning");
        EpisodeMatchResult r = EpisodeMatcher.match(a, b);
        check("exact episode -> RELIABLE", r.level == Confidence.RELIABLE);
        check("exact episode -> AUTO allowed", r.autoMergeAllowed());
        check("exact episode -> score >= 0.75", r.score >= 0.75);
        check("exact episode -> explanation", !r.explanation.isEmpty());
    }

    private static void testDifferentNumbering() {
        EpisodeMatcher.EpisodeSide a = basic("ep-a", "source-a", "animakima", 1, "The Beginning");
        EpisodeMatcher.EpisodeSide b = basic("ep-b", "source-b", "animego", 5, "The Beginning");
        EpisodeMatchResult r = EpisodeMatcher.match(a, b);
        check("different numbering + exact label/structure -> RELIABLE", r.level == Confidence.RELIABLE);
        check("different numbering -> AUTO allowed", r.autoMergeAllowed());
        check("different numbering -> evidence explains resolution", r.evidence.toString().contains("numbering difference"));

        a.sourceNumberExplicit = false;
        b.sourceNumberExplicit = false;
        EpisodeMatchResult canonicalFallback = EpisodeMatcher.match(a, b);
        check("canonical fallback cannot resolve different numbering automatically",
                canonicalFallback.level != Confidence.RELIABLE);
    }

    private static void testGenericLabelDoesNotResolveNumbering() {
        EpisodeMatcher.EpisodeSide a = basic("ep-a", "source-a", "animakima", 1, "Серия 1");
        EpisodeMatcher.EpisodeSide b = basic("ep-b", "source-b", "animego", 5, "Серия 1");
        EpisodeMatchResult r = EpisodeMatcher.match(a, b);
        check("generic label + different numbering not RELIABLE", r.level != Confidence.RELIABLE);
        check("generic label + different numbering requires confirmation", r.requiresUserConfirmation());
        check("generic label -> no AUTO", !r.autoMergeAllowed());
    }

    private static void testNumberConflictAndFuzzyLabel() {
        EpisodeMatcher.EpisodeSide a = basic("ep-a", "source-a", "animakima", 1, "The Beginning");
        EpisodeMatcher.EpisodeSide b = basic("ep-b", "source-b", "animego", 5, "Another Episode");
        EpisodeMatchResult conflict = EpisodeMatcher.match(a, b);
        check("different numbers and labels -> hard gate", !conflict.hardGates.isEmpty());
        check("different numbers and labels -> INSUFFICIENT", conflict.level == Confidence.INSUFFICIENT);

        EpisodeMatcher.EpisodeSide c = basic("ep-c", "source-c", "animakima", 3, "Серия 1");
        EpisodeMatcher.EpisodeSide d = basic("ep-d", "source-d", "animego", 3, "Серия 01");
        EpisodeMatchResult fuzzy = EpisodeMatcher.match(c, d);
        check("fuzzy label -> not RELIABLE", fuzzy.level != Confidence.RELIABLE);
        check("fuzzy label -> PROBABLE at most", fuzzy.level == Confidence.PROBABLE);
        check("fuzzy label -> confirmation required", fuzzy.requiresUserConfirmation());
    }

    private static void testInsufficientSignals() {
        EpisodeMatcher.EpisodeSide a = side("ep-a", "source-a", "animakima", "title", "", null,
                SeasonKind.UNKNOWN, null, "", 0, "sid-a");
        EpisodeMatcher.EpisodeSide b = side("ep-b", "source-b", "animego", "title", "", null,
                SeasonKind.UNKNOWN, null, "", 0, "sid-b");
        EpisodeMatchResult r = EpisodeMatcher.match(a, b);
        check("no signals -> INSUFFICIENT", r.level == Confidence.INSUFFICIENT);
        check("no signals -> no AUTO", !r.autoMergeAllowed());

        EpisodeMatcher.EpisodeSide c = basic("ep-c", "source-c", "animakima", 1, "Only label");
        EpisodeMatcher.EpisodeSide d = basic("ep-d", "source-d", "animego", 1, "Only label");
        d.seasonKind = SeasonKind.UNKNOWN;
        d.seasonNumber = null;
        d.seasonKey = "";
        EpisodeMatchResult labelOnly = EpisodeMatcher.match(c, d);
        check("label alone cannot be RELIABLE", labelOnly.level != Confidence.RELIABLE);
    }

    private static void testHardGates() {
        EpisodeMatcher.EpisodeSide a = basic("ep-a", "source-a", "animakima", 1, "The Beginning");
        EpisodeMatcher.EpisodeSide film = basic("ep-b", "source-b", "animego", 1, "The Beginning");
        film.seasonKind = SeasonKind.FILM;
        check("TV vs FILM hard gate", !EpisodeMatcher.match(a, film).hardGates.isEmpty());

        EpisodeMatcher.EpisodeSide season2 = basic("ep-c", "source-c", "animego", 1, "The Beginning");
        season2.seasonNumber = 2;
        season2.seasonKey = "2";
        check("different seasons hard gate", !EpisodeMatcher.match(a, season2).hardGates.isEmpty());

        EpisodeMatcher.EpisodeSide normalizedSeason = basic("ep-normalized", "source-normalized", "animego", 1, "The Beginning");
        normalizedSeason.seasonNumber = null;
        normalizedSeason.seasonKey = "01";
        check("numeric season keys normalize without hard gate", EpisodeMatcher.match(a, normalizedSeason).hardGates.isEmpty());

        EpisodeMatcher.EpisodeSide otherTitle = basic("ep-d", "source-d", "animego", 1, "The Beginning");
        otherTitle.titleId = "other-title";
        check("different titles hard gate", !EpisodeMatcher.match(a, otherTitle).hardGates.isEmpty());

        EpisodeMatcher.EpisodeSide sameSource = basic("ep-e", "source-a", "animakima", 2, "Another");
        check("same sourceEntry different episodes hard gate", !EpisodeMatcher.match(a, sameSource).hardGates.isEmpty());

        EpisodeMatcher.EpisodeSide outOfRange = side("ep-f", "source-f", "animego", "title", "1", 1,
                SeasonKind.SEASON, 20, "The Beginning", 12, "sid-f");
        check("episode outside structure hard gate", !EpisodeMatcher.match(a, outOfRange).hardGates.isEmpty());

        EpisodeMatcher.EpisodeSide stale = basic("ep-g", "source-g", "animego", 1, "The Beginning");
        stale.stale = true;
        check("stale snapshot hard gate", !EpisodeMatcher.match(a, stale).hardGates.isEmpty());
        EpisodeMatcher.EpisodeSide excluded = basic("ep-h", "source-h", "animego", 1, "The Beginning");
        excluded.userExcluded = true;
        check("user exclude hard gate", !EpisodeMatcher.match(a, excluded).hardGates.isEmpty());
    }

    private static void testSeasonStructureGrowth() {
        EpisodeMatcher.EpisodeSide a = side("ep-a", "source-a", "animakima", "title", "1", 1,
                SeasonKind.SEASON, 3, "The Beginning", 12, "sid-a");
        EpisodeMatcher.EpisodeSide b = side("ep-b", "source-b", "animego", "title", "1", 1,
                SeasonKind.SEASON, 3, "The Beginning", 15, "sid-b");
        EpisodeMatchResult r = EpisodeMatcher.match(a, b);
        check("season growth is not hard gate", r.hardGates.isEmpty());
        check("same number/label can still be RELIABLE with growth", r.level == Confidence.RELIABLE);

        EpisodeMatcher.EpisodeSide c = side("ep-c", "source-c", "animakima", "title", "1", 1,
                SeasonKind.SEASON, 1, "The Beginning", 12, "sid-c");
        EpisodeMatcher.EpisodeSide d = side("ep-d", "source-d", "animego", "title", "1", 1,
                SeasonKind.SEASON, 5, "The Beginning", 15, "sid-d");
        EpisodeMatchResult different = EpisodeMatcher.match(c, d);
        check("different numbering with unequal structure not RELIABLE", different.level != Confidence.RELIABLE);
    }

    private static void testUnknownMetadataAndBinding() {
        EpisodeMatcher.EpisodeSide a = basic("ep-a", "source-a", "animakima", 3, "The Beginning");
        EpisodeMatcher.EpisodeSide b = basic("ep-b", "source-b", "animego", 3, "The Beginning");
        b.seasonKind = SeasonKind.UNKNOWN;
        b.seasonNumber = null;
        b.seasonKey = "";
        EpisodeMatchResult unknown = EpisodeMatcher.match(a, b);
        check("unknown metadata not RELIABLE", unknown.level != Confidence.RELIABLE);
        check("unknown metadata may be PROBABLE", unknown.level == Confidence.PROBABLE);

        EpisodeMatcher.EpisodeSide c = basic("ep-c", "source-c", "animakima", 3, "The Beginning");
        EpisodeMatcher.EpisodeSide d = basic("ep-d", "source-d", "animego", 3, "The Beginning");
        d.sourceEpisodeSid = "";
        EpisodeMatchResult missingBinding = EpisodeMatcher.match(c, d);
        check("missing source binding not RELIABLE", missingBinding.level != Confidence.RELIABLE);
        check("missing source binding not AUTO", !missingBinding.autoMergeAllowed());

        EpisodeMatcher.EpisodeSide e = basic("ep-e", "source-e", "animakima", 3, "The Beginning");
        EpisodeMatcher.EpisodeSide f = basic("ep-f", "source-f", "animego", 3, "The Beginning");
        e.sourceEntryId = "";
        f.sourceEntryId = "";
        EpisodeMatchResult emptyIds = EpisodeMatcher.match(e, f);
        check("empty sourceEntry ids are not a same-source hard gate", emptyIds.hardGates.isEmpty());
    }

    private static void testAlreadyMappedAndReferences() {
        EpisodeMatcher.EpisodeSide a = basic("same-ep", "source-a", "animakima", 3, "The Beginning");
        EpisodeMatcher.EpisodeSide b = basic("same-ep", "source-b", "animego", 3, "The Beginning");
        EpisodeMatchResult same = EpisodeMatcher.match(a, b);
        check("same canonical episode -> ALREADY_MAPPED", same.decision == EpisodeMatchResult.Decision.ALREADY_MAPPED);
        check("already mapped does not AUTO duplicate", !same.autoMergeAllowed());

        EpisodeMatcher.EpisodeSide c = basic("ep-c", "source-c", "animakima", 3, "The Beginning");
        EpisodeMatcher.EpisodeSide d = basic("ep-d", "source-d", "animego", 3, "The Beginning");
        c.sourceRefs.add(new AnimeEpisodeRef(d.sourceEntryId, d.sourceEpisodeSid, true));
        EpisodeMatchResult ref = EpisodeMatcher.match(c, d);
        check("confirmed source ref -> ALREADY_MAPPED", ref.alreadyMapped);
        check("confirmed ref does not AUTO duplicate", !ref.autoMergeAllowed());
    }

    private static void testStabilityAndManualDecision() {
        EpisodeMatcher.EpisodeSide a = basic("ep-a", "source-a", "animakima", 3, "The Beginning");
        EpisodeMatcher.EpisodeSide b = basic("ep-b", "source-b", "animego", 3, "The Beginning");
        b.seasonKind = SeasonKind.UNKNOWN;
        EpisodeMatchResult first = EpisodeMatcher.match(a, b);
        EpisodeMatchResult second = EpisodeMatcher.match(a, b);
        check("repeat match stable level", first.level == second.level);
        check("repeat match stable score", first.score == second.score);
        check("repeat match stable decision", first.decision == second.decision);
        int refs = a.sourceRefs.size();
        EpisodeMatcher.match(a, b);
        check("match does not mutate source refs", a.sourceRefs.size() == refs);

        EpisodeMatchResult probable = first;
        probable.resolve(EpisodeMatchResult.Decision.CONFIRMED);
        check("manual confirmation preserved", probable.decision == EpisodeMatchResult.Decision.CONFIRMED);
        check("manual confirmation is not AUTO", !probable.autoMergeAllowed());
        EpisodeMatcher.EpisodeSide emptyA = side("empty-a", "empty-source-a", "animakima", "title", "", null,
                SeasonKind.UNKNOWN, null, "", 0, "sid-empty-a");
        EpisodeMatcher.EpisodeSide emptyB = side("empty-b", "empty-source-b", "animego", "title", "", null,
                SeasonKind.UNKNOWN, null, "", 0, "sid-empty-b");
        EpisodeMatchResult insufficient = EpisodeMatcher.match(emptyA, emptyB);
        insufficient.resolve(EpisodeMatchResult.Decision.CONFIRMED);
        check("INSUFFICIENT cannot be manually AUTO confirmed",
                insufficient.decision != EpisodeMatchResult.Decision.CONFIRMED);
    }

    private static void testInvalidInput() {
        EpisodeMatchResult r = EpisodeMatcher.match(null, null);
        check("null input -> INSUFFICIENT", r.level == Confidence.INSUFFICIENT);
        check("null input -> hard gate", !r.hardGates.isEmpty());
    }

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }
}
