package com.myanimeworld.app.player;

import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.episode.CanonicalEpisodeService;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSeason;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.SeasonKind;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.models.TitleCodec;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Deterministic pure-Java tests for Stage III.1; no live sites or data writes. */
public final class PlaybackOptionResolverTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testEpisodeAvailableInAllSources();
        testEpisodeAvailableOnlyInSomeSources();
        testEpisodeAbsentInEverySource();
        testDifferentNumbering();
        testConfirmedVersusUnconfirmedMappings();
        testPlaceholderRefsFromBuildAreUnconfirmed();
        testCodecPreservesConfirmation();
        testUnconfirmedIndexHintIsIgnored();
        testLabelAndExplicitIndexFallbacks();
        testCacheAndPlayerFailures();
        testDeterminismAndInvalidInput();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testEpisodeAvailableInAllSources() {
        AnimeTitle title = title("all");
        AnimeEpisode episode = episode(title, 2, "Серия 2");
        AnimeSourceEntry a = entry(title, "a", "animakima", "key-a");
        AnimeSourceEntry b = entry(title, "b", "animego", "key-b");
        ref(episode, a, "a-2", "Серия 2", "a-1");
        ref(episode, b, "b-2", "Серия 2", "b-1");
        SourceTitleSnapshot sa = snapshot(a,
                Arrays.asList(ep("a-1", "Серия 1", 0), ep("a-2", "Серия 2", 1)),
                Arrays.asList(player("main", "https://player.a/2")));
        SourceTitleSnapshot sb = snapshot(b,
                Arrays.asList(ep("b-1", "Серия 1", 0), ep("b-2", "Серия 2", 1)),
                Arrays.asList(player("main", "https://player.b/2")));

        List<PlaybackOption> options = PlaybackOptionResolver.resolve(title, episode,
                Arrays.asList(sb, sa));
        check("all sources -> two options", options.size() == 2);
        PlaybackOption oa = option(options, "a");
        PlaybackOption ob = option(options, "b");
        check("all sources -> A available", oa != null && oa.available);
        check("all sources -> B available", ob != null && ob.available);
        check("all sources -> source preserved", oa.source.equals("animakima") && ob.source.equals("animego"));
        check("all sources -> sourceEntryId preserved", oa.sourceEntryId.equals("a") && ob.sourceEntryId.equals("b"));
        check("all sources -> sid preserved", oa.sid.equals("a-2") && ob.sid.equals("b-2"));
        check("all sources -> label preserved", oa.label.equals("Серия 2") && ob.label.equals("Серия 2"));
        check("all sources -> player URL", oa.playerUrl.equals("https://player.a/2")
                && ob.playerUrl.equals("https://player.b/2"));
        check("all sources -> player key", oa.playerKey.equals("main") && ob.playerKey.equals("main"));
        check("all sources -> source index", oa.sourceIndex == 1 && ob.sourceIndex == 1);
        check("all sources -> empty reason", oa.reason.isEmpty() && ob.reason.isEmpty());
        check("all sources -> episodeFound", oa.episodeFound && ob.episodeFound);
    }

    private static void testEpisodeAvailableOnlyInSomeSources() {
        AnimeTitle title = title("some");
        AnimeEpisode episode = episode(title, 2, "Серия 2");
        AnimeSourceEntry a = entry(title, "a", "animakima", "key-a");
        AnimeSourceEntry b = entry(title, "b", "animego", "key-b");
        ref(episode, a, "a-2", "Серия 2", "a-1", "a-2");
        ref(episode, b, "b-2", "Серия 2", "b-1");
        SourceTitleSnapshot sa = snapshot(a, Arrays.asList(ep("a-2", "Серия 2", 1)),
                Arrays.asList(player("main", "https://player.a/2")));
        SourceTitleSnapshot sb = snapshot(b, Arrays.asList(ep("b-1", "Серия 1", 0)),
                Arrays.asList(player("main", "https://player.b/1")));

        List<PlaybackOption> options = PlaybackOptionResolver.resolve(title, episode, Arrays.asList(sa, sb));
        PlaybackOption oa = option(options, "a");
        PlaybackOption ob = option(options, "b");
        check("some sources -> A available", oa != null && oa.available);
        check("some sources -> B unavailable", ob != null && !ob.available);
        check("some sources -> B reason", ob.reason.equals(PlaybackOptionResolver.REASON_EPISODE_NOT_FOUND));
        check("some sources -> B keeps confirmed sid", ob.sid.equals("b-2"));
        check("some sources -> B has no player URL", ob.playerUrl.isEmpty());
    }

    private static void testEpisodeAbsentInEverySource() {
        AnimeTitle title = title("none");
        AnimeEpisode episode = episode(title, 9, "Серия 9");
        AnimeSourceEntry a = entry(title, "a", "animakima", "key-a");
        AnimeSourceEntry b = entry(title, "b", "animefox", "key-b");
        ref(episode, a, "a-9", "Серия 9", "a-1");
        ref(episode, b, "b-9", "Серия 9", "b-1");
        SourceTitleSnapshot sa = snapshot(a, Arrays.asList(ep("a-1", "Серия 1", 0)),
                Arrays.asList(player("main", "https://player.a/1")));
        SourceTitleSnapshot sb = snapshot(b, Arrays.asList(ep("b-1", "Серия 1", 0)),
                Arrays.asList(player("main", "https://player.b/1")));

        List<PlaybackOption> options = PlaybackOptionResolver.resolve(title, episode, Arrays.asList(sa, sb));
        check("absent everywhere -> one option per source", options.size() == 2);
        check("absent everywhere -> A false", !option(options, "a").available);
        check("absent everywhere -> B false", !option(options, "b").available);
        check("absent everywhere -> reasons", option(options, "a").reason.equals(
                PlaybackOptionResolver.REASON_EPISODE_NOT_FOUND)
                && option(options, "b").reason.equals(PlaybackOptionResolver.REASON_EPISODE_NOT_FOUND));
        check("absent everywhere -> no episodeFound", !option(options, "a").episodeFound
                && !option(options, "b").episodeFound);
    }

    private static void testDifferentNumbering() {
        AnimeTitle title = title("numbering");
        AnimeEpisode episode = episode(title, 2, "The Beginning");
        AnimeSourceEntry a = entry(title, "a", "animakima", "key-a");
        AnimeSourceEntry b = entry(title, "b", "animego", "key-b");
        ref(episode, a, "a-1", "The Beginning", "a-1");
        ref(episode, b, "b-5", "The Beginning", "b-1", "b-5");
        SourceTitleSnapshot sa = snapshot(a, Arrays.asList(ep("a-1", "The Beginning", 0)),
                Arrays.asList(player("main", "https://player.a/1")));
        SourceTitleSnapshot sb = snapshot(b, Arrays.asList(
                ep("b-1", "One", 0), ep("b-2", "Two", 1), ep("b-3", "Three", 2),
                ep("b-4", "Four", 3), ep("b-5", "The Beginning", 4)),
                Arrays.asList(player("main", "https://player.b/5")));

        List<PlaybackOption> options = PlaybackOptionResolver.resolve(title, episode, Arrays.asList(sa, sb));
        check("different numbering -> A available", option(options, "a").available);
        check("different numbering -> B available", option(options, "b").available);
        check("different numbering -> B uses own index", option(options, "b").sourceIndex == 4);
        check("different numbering -> B sid is not canonical number", option(options, "b").sid.equals("b-5"));

        // Canonical number 2 must not select B's index 1 when the confirmed
        // source binding and label do not identify that episode.
        AnimeSourceEntry c = entry(title, "c", "animefox", "key-c");
        AnimeEpisodeRef old = new AnimeEpisodeRef("c", "c-old", true);
        old.label = "The Beginning";
        episode.sourceRefs.add(old);
        SourceTitleSnapshot sc = snapshot(c, Arrays.asList(
                ep("c-1", "One", 0), ep("c-2", "Different", 1)),
                Arrays.asList(player("main", "https://player.c/2")));
        List<PlaybackOption> withC = PlaybackOptionResolver.resolve(title, episode, Arrays.asList(sa, sb, sc));
        check("different numbering -> no blind canonical index", !option(withC, "c").available);
        check("different numbering -> no blind index reason", option(withC, "c").reason.equals(
                PlaybackOptionResolver.REASON_EPISODE_NOT_FOUND));

        // An explicit source-specific 0-based index resolves different labels
        // without comparing source sids across sources.
        AnimeSourceEntry d = entry(title, "d", "animego", "key-d");
        AnimeEpisodeRef dref = new AnimeEpisodeRef("d", "d-old", true);
        dref.label = "Canonical label";
        dref.sourceIndex = 4;
        episode.sourceRefs.add(dref);
        SourceTitleSnapshot sd = snapshot(d, Arrays.asList(
                ep("d-1", "One", 0), ep("d-2", "Two", 1), ep("d-3", "Three", 2),
                ep("d-4", "Four", 3), ep("d-5", "Source label", 4)),
                Arrays.asList(player("main", "https://player.d/5")));
        List<PlaybackOption> withHint = PlaybackOptionResolver.resolve(title, episode,
                Arrays.asList(sd));
        check("confirmed source index -> available", option(withHint, "d").available);
        check("confirmed source index -> source sid", option(withHint, "d").sid.equals("d-5"));
        check("confirmed source index -> source label", option(withHint, "d").label.equals("Source label"));
    }

    private static void testConfirmedVersusUnconfirmedMappings() {
        AnimeTitle title = title("confirmed");
        AnimeEpisode episode = episode(title, 2, "Серия 2");
        AnimeSourceEntry a = entry(title, "a", "animakima", "key-a");
        AnimeSourceEntry c = entry(title, "c", "animego", "key-c");
        ref(episode, a, "a-2", "Серия 2", "a-2");
        SourceTitleSnapshot sa = snapshot(a, Arrays.asList(ep("a-2", "Серия 2", 1)),
                Arrays.asList(player("main", "https://player.a/2")));
        SourceTitleSnapshot sc = snapshot(c, Arrays.asList(ep("c-2", "Серия 2", 1)),
                Arrays.asList(player("main", "https://player.c/2")));

        List<PlaybackOption> before = PlaybackOptionResolver.resolve(title, episode, Arrays.asList(sa, sc));
        check("unconfirmed -> A available", option(before, "a").available);
        check("unconfirmed -> C false despite matching label/index", !option(before, "c").available);
        check("unconfirmed -> explicit reason", option(before, "c").reason.equals(
                PlaybackOptionResolver.REASON_UNCONFIRMED_MAPPING));

        CanonicalEpisodeService.confirmMapping(title, episode.id, "c", "c-2", "Серия 2");
        List<PlaybackOption> after = PlaybackOptionResolver.resolve(title, episode, Arrays.asList(sa, sc));
        check("confirmed mapping -> C available", option(after, "c").available);
        check("confirmed mapping -> no duplicate ref", episode.findRef("c") != null
                && episode.sourceRefs.size() == 2);
    }

    private static void testPlaceholderRefsFromBuildAreUnconfirmed() {
        AnimeTitle title = title("placeholder");
        AnimeSeason season = new AnimeSeason("season-" + title.id, title.id, SeasonKind.SEASON, "1");
        title.seasons.add(season);
        AnimeSourceEntry entry = entry(title, "a", "animakima", "key-a");
        entry.episodeSids.add("sid-1");

        List<AnimeEpisode> built = CanonicalEpisodeService.buildCanonicalEpisodes(title);
        check("build placeholder -> one episode", built.size() == 1);
        AnimeEpisode placeholder = built.get(0);
        check("build placeholder -> one ref", placeholder.sourceRefs.size() == 1);
        check("build placeholder -> ref is unconfirmed", !placeholder.sourceRefs.get(0).confirmed);
        check("build placeholder -> confirmed lookup empty",
                CanonicalEpisodeService.findCanonical(title, "a", "sid-1") == null);
        check("build placeholder -> any lookup finds it",
                CanonicalEpisodeService.findCanonicalAny(title, "a", "sid-1") == placeholder);

        SourceTitleSnapshot snapshot = snapshot(entry, Arrays.asList(ep("sid-1", "Серия 1", 0)),
                Arrays.asList(player("main", "https://player.a/1")));
        List<PlaybackOption> before = PlaybackOptionResolver.resolve(title, placeholder,
                Arrays.asList(snapshot));
        check("build placeholder -> unavailable", !option(before, "a").available);
        check("build placeholder -> UNCONFIRMED_MAPPING", option(before, "a").reason.equals(
                PlaybackOptionResolver.REASON_UNCONFIRMED_MAPPING));
        check("build placeholder -> sid retained", option(before, "a").sid.equals("sid-1"));

        CanonicalEpisodeService.confirmMapping(title, placeholder.id, entry.id, "sid-1", "Серия 1");
        check("confirm placeholder -> ref confirmed", placeholder.sourceRefs.get(0).confirmed);
        List<PlaybackOption> after = PlaybackOptionResolver.resolve(title, placeholder,
                Arrays.asList(snapshot));
        check("confirm placeholder -> available", option(after, "a").available);

        int episodeCount = season.episodes.size();
        int refCount = placeholder.sourceRefs.size();
        CanonicalEpisodeService.buildCanonicalEpisodes(title);
        check("build after confirmation -> no duplicate episode", season.episodes.size() == episodeCount);
        check("build after confirmation -> no duplicate ref", placeholder.sourceRefs.size() == refCount);
    }

    private static void testCodecPreservesConfirmation() throws Exception {
        String titleId = ModelIds.legacyTitleId("animakima", "/pages/codec-confirmation/");
        AnimeTitle title = new AnimeTitle(titleId, "Codec");
        String seasonId = ModelIds.seasonId(titleId, "1");
        AnimeSeason season = new AnimeSeason(seasonId, titleId, SeasonKind.SEASON, "1");
        title.seasons.add(season);
        AnimeSourceEntry entry = new AnimeSourceEntry(
                ModelIds.sourceEntryId(titleId, "animakima", ""), titleId, seasonId,
                "animakima", "", "/pages/codec-confirmation/");
        entry.sourceKey = "100";
        title.sourceEntries.add(entry);
        entry.episodeSids.add("sid-1");
        AnimeEpisode placeholder = CanonicalEpisodeService.buildCanonicalEpisodes(title).get(0);
        placeholder.sourceRefs.get(0).sourceIndex = 3;

        AnimeTitle decoded = TitleCodec.decode(TitleCodec.encode(title));
        AnimeEpisodeRef decodedRef = decoded.seasons.get(0).episodes.get(0).sourceRefs.get(0);
        check("codec placeholder -> unconfirmed preserved", !decodedRef.confirmed);
        check("codec placeholder -> sourceIndex preserved", decodedRef.sourceIndex == 3);

        JSONObject legacyRoot = TitleCodec.encode(title);
        JSONObject legacyRefJson = legacyRoot.getJSONObject("title")
                .getJSONArray("seasons").getJSONObject(0)
                .getJSONArray("episodes").getJSONObject(0)
                .getJSONArray("sourceRefs").getJSONObject(0);
        legacyRefJson.remove("confirmed");
        legacyRefJson.remove("sourceIndex");
        AnimeTitle legacy = TitleCodec.decode(legacyRoot);
        AnimeEpisode legacyEpisode = legacy.seasons.get(0).episodes.get(0);
        AnimeEpisodeRef legacyRef = legacyEpisode.sourceRefs.get(0);
        check("legacy JSON -> confirmed defaults false", !legacyRef.confirmed);
        check("legacy JSON -> sourceIndex defaults -1", legacyRef.sourceIndex == -1);
        SourceTitleSnapshot legacySnapshot = snapshot(entry,
                Arrays.asList(ep("sid-1", "Серия 1", 0)),
                Arrays.asList(player("main", "https://player.a/1")));
        List<PlaybackOption> legacyOptions = PlaybackOptionResolver.resolve(legacy, legacyEpisode,
                Arrays.asList(legacySnapshot));
        check("legacy JSON -> resolver unavailable", !option(legacyOptions, entry.id).available);
        check("legacy JSON -> UNCONFIRMED_MAPPING", option(legacyOptions, entry.id).reason.equals(
                PlaybackOptionResolver.REASON_UNCONFIRMED_MAPPING));

        CanonicalEpisodeService.confirmMapping(title, placeholder.id, entry.id, "sid-1", "Серия 1", 3);
        decoded = TitleCodec.decode(TitleCodec.encode(title));
        decodedRef = decoded.seasons.get(0).episodes.get(0).sourceRefs.get(0);
        check("codec confirmed -> confirmed preserved", decodedRef.confirmed);
        check("codec confirmed -> sourceIndex preserved", decodedRef.sourceIndex == 3);
    }

    private static void testUnconfirmedIndexHintIsIgnored() {
        check("new ref defaults unconfirmed", !new AnimeEpisodeRef("x", "y").confirmed);
        AnimeTitle title = title("index-confirmation");
        AnimeEpisode episode = episode(title, 1, "Canonical");
        AnimeSourceEntry entry = entry(title, "a", "animakima", "key-a");
        AnimeEpisodeRef ref = new AnimeEpisodeRef("a", "old-sid", false);
        ref.label = "Canonical";
        ref.sourceIndex = 0;
        episode.sourceRefs.add(ref);
        SourceTitleSnapshot snapshot = snapshot(entry, Arrays.asList(ep("new-sid", "Other", 0)),
                Arrays.asList(player("main", "https://player.a/new")));

        List<PlaybackOption> unconfirmed = PlaybackOptionResolver.resolve(title, episode,
                Arrays.asList(snapshot));
        check("unconfirmed index -> unavailable", !option(unconfirmed, "a").available);
        check("unconfirmed index -> UNCONFIRMED_MAPPING", option(unconfirmed, "a").reason.equals(
                PlaybackOptionResolver.REASON_UNCONFIRMED_MAPPING));

        CanonicalEpisodeService.confirmMapping(title, episode.id, "a", "old-sid", "Canonical");
        check("confirm without index -> confirmed ref", ref.confirmed);
        check("confirm without index -> unknown index", ref.sourceIndex == -1);
        List<PlaybackOption> noIndex = PlaybackOptionResolver.resolve(title, episode,
                Arrays.asList(snapshot));
        check("confirmed mapping without index -> no index guess", !option(noIndex, "a").available);
        check("confirmed mapping without index -> not found", option(noIndex, "a").reason.equals(
                PlaybackOptionResolver.REASON_EPISODE_NOT_FOUND));

        CanonicalEpisodeService.confirmMapping(title, episode.id, "a", "old-sid", "Canonical", 0);
        check("confirm with index -> source index stored", ref.sourceIndex == 0);
        List<PlaybackOption> confirmed = PlaybackOptionResolver.resolve(title, episode,
                Arrays.asList(snapshot));
        check("confirmed index -> available", option(confirmed, "a").available);
        check("confirmed index -> selected source sid", option(confirmed, "a").sid.equals("new-sid"));
        check("confirmed index -> selected source index", option(confirmed, "a").sourceIndex == 0);
        CanonicalEpisodeService.confirmMapping(title, episode.id, "a", "old-sid", "Canonical");
        check("confirm without index clears stale confirmed index", ref.sourceIndex == -1);
    }

    private static void testLabelAndExplicitIndexFallbacks() {
        AnimeTitle title = title("labels");
        AnimeEpisode episode = episode(title, 2, "  Серия   2 ");
        AnimeSourceEntry a = entry(title, "a", "animakima", "key-a");
        AnimeEpisodeRef ref = new AnimeEpisodeRef("a", "old-sid", true);
        ref.label = "Серия 2";
        episode.sourceRefs.add(ref);
        SourceTitleSnapshot sa = snapshot(a, Arrays.asList(ep("new-sid", "  серия 2 ", 3)),
                Arrays.asList(player("main", "https://player.a/new")));
        List<PlaybackOption> labelOptions = PlaybackOptionResolver.resolve(title, episode, Arrays.asList(sa));
        check("label fallback -> available", option(labelOptions, "a").available);
        check("label fallback -> current sid", option(labelOptions, "a").sid.equals("new-sid"));
        check("label fallback -> current index", option(labelOptions, "a").sourceIndex == 3);

        SourceTitleSnapshot ambiguous = snapshot(a, Arrays.asList(
                ep("new-sid-1", "Серия 2", 1), ep("new-sid-2", "Серия 2", 3)),
                Arrays.asList(player("main", "https://player.a/ambiguous")));
        List<PlaybackOption> ambiguousOptions = PlaybackOptionResolver.resolve(title, episode,
                Arrays.asList(ambiguous));
        check("ambiguous label -> unavailable", !option(ambiguousOptions, "a").available);
        check("ambiguous label -> reason", option(ambiguousOptions, "a").reason.equals(
                PlaybackOptionResolver.REASON_AMBIGUOUS_EPISODE));

        SourceTitleSnapshot indexOnly = snapshot(a, Arrays.asList(ep("other-sid", "Другая серия", 3)),
                Arrays.asList(player("main", "https://player.a/other")));
        ref.sourceIndex = 99;
        List<PlaybackOption> badIndex = PlaybackOptionResolver.resolve(title, episode,
                Arrays.asList(indexOnly));
        check("invalid confirmed index -> unavailable", !option(badIndex, "a").available);
        check("invalid confirmed index -> reason", option(badIndex, "a").reason.equals(
                PlaybackOptionResolver.REASON_INVALID_SOURCE_INDEX));
        ref.sourceIndex = -1;
        List<PlaybackOption> noIndex = PlaybackOptionResolver.resolve(title, episode,
                Arrays.asList(indexOnly));
        check("confirmed ref without index -> no index guess", !option(noIndex, "a").available);
        check("confirmed ref without index -> not found", option(noIndex, "a").reason.equals(
                PlaybackOptionResolver.REASON_EPISODE_NOT_FOUND));
    }

    private static void testCacheAndPlayerFailures() {
        AnimeTitle title = title("cache");
        AnimeEpisode episode = episode(title, 1, "Серия 1");
        AnimeSourceEntry a = entry(title, "a", "animakima", "key-a");
        ref(episode, a, "a-1", "Серия 1", "a-1");
        check("missing snapshot -> unavailable", !PlaybackOptionResolver.resolve(title, episode,
                new ArrayList<SourceTitleSnapshot>()).get(0).available);
        check("missing snapshot -> reason", PlaybackOptionResolver.resolve(title, episode,
                new ArrayList<SourceTitleSnapshot>()).get(0).reason.equals(
                        PlaybackOptionResolver.REASON_SNAPSHOT_NOT_CACHED));

        SourceTitleSnapshot stale = snapshot(a, Arrays.asList(ep("a-1", "Серия 1", 0)),
                Arrays.asList(player("main", "https://player.a/1")));
        stale.stale = true;
        check("stale snapshot -> reason", PlaybackOptionResolver.resolve(title, episode,
                Arrays.asList(stale)).get(0).reason.equals(PlaybackOptionResolver.REASON_STALE_SNAPSHOT));

        SourceTitleSnapshot noPlayers = snapshot(a, Arrays.asList(ep("a-1", "Серия 1", 0)),
                new ArrayList<SourceTitleSnapshot.PlayerInfo>());
        List<PlaybackOption> noPlayerOptions = PlaybackOptionResolver.resolve(title, episode, Arrays.asList(noPlayers));
        check("episode without player -> unavailable", !noPlayerOptions.get(0).available);
        check("episode without player -> reason", noPlayerOptions.get(0).reason.equals(
                PlaybackOptionResolver.REASON_NO_CACHED_PLAYER));
        check("episode without player -> episodeFound preserved", noPlayerOptions.get(0).episodeFound);

        SourceTitleSnapshot broken = snapshot(a, Arrays.asList(ep("a-1", "Серия 1", 0)),
                Arrays.asList(player("broken", "https://player.a/broken", true),
                        player("main", "https://player.a/1", false)));
        List<PlaybackOption> playerOptions = PlaybackOptionResolver.resolve(title, episode, Arrays.asList(broken));
        check("multiple players -> one option per player", playerOptions.size() == 2);
        check("broken player -> unavailable", !playerOptions.get(0).available);
        check("broken player -> reason", playerOptions.get(0).reason.equals(
                PlaybackOptionResolver.REASON_PLAYER_BROKEN));
        check("working player -> available", playerOptions.get(1).available);

        SourceTitleSnapshot other = snapshot(a, Arrays.asList(ep("a-1", "Серия 1", 0)),
                Arrays.asList(player("main", "https://player.a/1")));
        other.canonicalUrl = "https://source.example/ambiguous-alias";
        List<PlaybackOption> ambiguous = PlaybackOptionResolver.resolve(title, episode,
                Arrays.asList(snapshot(a, Arrays.asList(ep("a-1", "Серия 1", 0)),
                        Arrays.asList(player("main", "https://player.a/1"))), other));
        check("ambiguous snapshot -> unavailable", !ambiguous.get(0).available);
        check("ambiguous snapshot -> reason", ambiguous.get(0).reason.equals(
                PlaybackOptionResolver.REASON_AMBIGUOUS_SNAPSHOT));
    }

    private static void testDeterminismAndInvalidInput() {
        AnimeTitle title = title("stable");
        AnimeEpisode episode = episode(title, 1, "Серия 1");
        AnimeSourceEntry a = entry(title, "a", "animakima", "key-a");
        ref(episode, a, "a-1", "Серия 1", "a-1");
        SourceTitleSnapshot snapshot = snapshot(a, Arrays.asList(ep("a-1", "Серия 1", 0)),
                Arrays.asList(player("main", "https://player.a/1")));
        List<PlaybackOption> first = PlaybackOptionResolver.resolve(title, episode, Arrays.asList(snapshot));
        List<PlaybackOption> second = PlaybackOptionResolver.resolve(title, episode, Arrays.asList(snapshot));
        check("repeat -> same size", first.size() == second.size());
        check("repeat -> same availability", first.get(0).available == second.get(0).available);
        check("repeat -> same sid", first.get(0).sid.equals(second.get(0).sid));
        check("repeat -> same reason", first.get(0).reason.equals(second.get(0).reason));
        check("null title -> empty", PlaybackOptionResolver.resolve(null, episode,
                Arrays.asList(snapshot)).isEmpty());
        check("null episode -> empty", PlaybackOptionResolver.resolve(title, null,
                Arrays.asList(snapshot)).isEmpty());
        check("null snapshots -> unavailable", !PlaybackOptionResolver.resolve(title, episode, null).get(0).available);
    }

    // ---------------------------------------------------------- fixtures

    private static AnimeTitle title(String id) {
        return new AnimeTitle("title-" + id, "Title " + id);
    }

    private static AnimeEpisode episode(AnimeTitle title, int number, String label) {
        AnimeSeason season = new AnimeSeason("season-" + title.id, title.id, SeasonKind.SEASON, "1");
        AnimeEpisode episode = new AnimeEpisode("episode-" + title.id + "-" + number, season.id, number);
        episode.label = label;
        season.episodes.add(episode);
        title.seasons.add(season);
        return episode;
    }

    private static AnimeSourceEntry entry(AnimeTitle title, String id, String source, String sourceKey) {
        AnimeSourceEntry entry = new AnimeSourceEntry(id, title.id, "season-" + title.id,
                source, "", "https://source.example/" + id);
        entry.sourceKey = sourceKey;
        title.sourceEntries.add(entry);
        return entry;
    }

    private static void ref(AnimeEpisode episode, AnimeSourceEntry entry, String sid, String label,
                            String... episodeSids) {
        AnimeEpisodeRef ref = new AnimeEpisodeRef(entry.id, sid, true);
        ref.label = label;
        episode.sourceRefs.add(ref);
        for (String sourceSid : episodeSids) {
            if (!entry.episodeSids.contains(sourceSid)) entry.episodeSids.add(sourceSid);
        }
    }

    private static SourceTitleSnapshot snapshot(AnimeSourceEntry entry,
            List<SourceTitleSnapshot.EpisodeInfo> episodes, List<SourceTitleSnapshot.PlayerInfo> players) {
        SourceTitleSnapshot snapshot = new SourceTitleSnapshot();
        snapshot.source = entry.source;
        snapshot.sourceKey = entry.sourceKey;
        snapshot.sectionKey = entry.sectionKey;
        snapshot.originalUrl = entry.url;
        snapshot.canonicalUrl = entry.url;
        snapshot.episodes.addAll(episodes);
        snapshot.players.addAll(players);
        return snapshot;
    }

    private static SourceTitleSnapshot.EpisodeInfo ep(String sid, String label, int index) {
        return new SourceTitleSnapshot.EpisodeInfo(sid, label, index);
    }

    private static SourceTitleSnapshot.PlayerInfo player(String key, String url) {
        return player(key, url, false);
    }

    private static SourceTitleSnapshot.PlayerInfo player(String key, String url, boolean broken) {
        return new SourceTitleSnapshot.PlayerInfo(key, key, url, "", "", broken);
    }

    private static PlaybackOption option(List<PlaybackOption> options, String sourceEntryId) {
        for (PlaybackOption option : options) {
            if (sourceEntryId.equals(option.sourceEntryId)) return option;
        }
        return null;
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
