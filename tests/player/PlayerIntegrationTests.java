package com.myanimeworld.app.player;

import com.myanimeworld.app.Models;
import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSeason;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.models.SeasonKind;
import com.myanimeworld.app.models.TitleCodec;
import com.myanimeworld.app.models.UserStateCodec;
import com.myanimeworld.app.progress.UnifiedProgressService;
import com.myanimeworld.app.storage.InMemoryPrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Plain-JVM integration tests for the PlayerActivity canonical source-switch contract. */
public final class PlayerIntegrationTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testPlayerSwitchAndPerSourcePosition();
        testMissingTargetPositionDoesNotCopy();
        testUnavailableOptionsExposeReasons();
        testExistingPlayerReturnSwitch();
        testWatchedInitializationUsesOnlySourceState();
        testLegacyIndexUsesSid();
        testInactiveStorageFallsBack();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static final class Fixture {
        InMemoryPrefStore store;
        StorageManager storage;
        UnifiedProgressService progress;
        AnimeTitle title;
        AnimeEpisode episode;
        AnimeSourceEntry a;
        AnimeSourceEntry b;
        List<SourceTitleSnapshot> snapshots;
    }

    private static Fixture fixture() throws Exception {
        String url = "/pages/a/";
        String titleId = ModelIds.legacyTitleId("animakima", url);
        AnimeTitle title = new AnimeTitle(titleId, "Player Integration");
        String seasonId = ModelIds.seasonId(titleId, "1");
        AnimeSeason season = new AnimeSeason(seasonId, titleId, SeasonKind.SEASON, "1");
        title.seasons.add(season);
        AnimeSourceEntry a = new AnimeSourceEntry(
                ModelIds.sourceEntryId(titleId, "animakima", ""), titleId, seasonId,
                "animakima", "", url);
        a.sourceKey = "a";
        a.episodeSids.add("a-1");
        AnimeSourceEntry b = new AnimeSourceEntry(
                ModelIds.sourceEntryId(titleId, "animego", ""), titleId, seasonId,
                "animego", "", "/pages/b/");
        b.sourceKey = "b";
        b.episodeSids.add("b-1");
        title.sourceEntries.add(a);
        title.sourceEntries.add(b);
        AnimeEpisode episode = new AnimeEpisode(ModelIds.episodeId(seasonId, 1), seasonId, 1);
        episode.label = "Серия 1";
        AnimeEpisodeRef ar = new AnimeEpisodeRef(a.id, "a-1", true);
        ar.label = "Серия 1"; ar.sourceIndex = 0;
        AnimeEpisodeRef br = new AnimeEpisodeRef(b.id, "b-1", true);
        br.label = "Серия 1"; br.sourceIndex = 0;
        episode.sourceRefs.add(ar);
        episode.sourceRefs.add(br);
        season.episodes.add(episode);

        Fixture f = new Fixture();
        f.store = new InMemoryPrefStore();
        f.storage = new StorageManager(f.store);
        f.title = title;
        f.episode = episode;
        f.a = a;
        f.b = b;
        JSONObject titles = new JSONObject().put("schema", 1)
                .put("titles", new JSONArray().put(TitleCodec.encode(title)))
                .put("aliasMap", new JSONObject());
        JSONObject progress = new JSONObject().put("schema", 1)
                .put("titleStates", new JSONArray().put(
                        UserStateCodec.encodeTitleUserState(title.userState)))
                .put("episodeStates", new JSONArray())
                .put("canonicalProgress", new JSONArray());
        if (!f.storage.commitMigration(titles, progress, new JSONObject())) {
            throw new Exception("fixture migration failed");
        }
        f.progress = new UnifiedProgressService(f.storage);
        f.snapshots = new ArrayList<SourceTitleSnapshot>(Arrays.asList(
                snapshot(a, Arrays.asList(ep("a-1", "Серия 1", 0)),
                        Arrays.asList(player("main", "https://player.a/1"))),
                snapshot(b, Arrays.asList(ep("b-1", "Серия 1", 0)),
                        Arrays.asList(player("main", "https://player.b/1")))
        ));
        return f;
    }

    private static PlayerIntegration.Context context(Fixture f, String url, String source,
                                                      String sid) {
        AnimeTitle loaded = PlayerIntegration.loadTitle(f.store, url, source);
        if (loaded == null) throw new IllegalStateException("canonical title not loaded");
        AnimeSourceEntry entry = PlayerIntegration.findSourceEntry(loaded, url, source, "1");
        if (entry == null) throw new IllegalStateException("source entry not resolved");
        AnimeEpisode episode = PlayerIntegration.findEpisode(loaded, entry, sid);
        if (episode == null) throw new IllegalStateException("canonical episode not resolved");
        PlayerIntegration.Context context = new PlayerIntegration.Context();
        context.title = loaded;
        context.episode = episode;
        context.fromEntry = entry;
        context.fromSid = sid;
        context.snapshots = f.snapshots;
        context.timestampMs = 1000;
        return context;
    }

    private static void testPlayerSwitchAndPerSourcePosition() throws Exception {
        Fixture f = fixture();
        seed(f, f.a, "a-1", 1000, 10000, false, 100);
        seed(f, f.b, "b-1", 5000, 20000, false, 200);
        PlayerIntegration.Context context = context(f, "/pages/a/", "animakima", "a-1");
        List<PlaybackOption> options = PlayerIntegration.options(context);
        PlaybackOption target = option(options, f.b.id);
        check("player integration -> options resolved", options.size() == 2 && target != null);
        SourceSwitchResult result = PlayerIntegration.switchSource(
                new SourceSwitchService(f.store), context, target);
        check("player integration -> switch succeeds", result.success);
        check("player integration -> canonical episode retained",
                context.episode.id.equals(result.canonicalEpisodeId));
        check("player integration -> target position restored",
                result.positionRestored && result.positionMs == 5000 && result.durationMs == 20000);
        check("player integration -> source position not copied",
                readState(f, f.a.id, "a-1").positionMs == 1000
                        && readState(f, f.b.id, "b-1").positionMs == 5000);
        check("player integration -> target player preserved",
                "main".equals(result.playerKey) && "https://player.b/1".equals(result.playerUrl));
        check("player integration -> confirmed target binding",
                "b-1".equals(result.toBindingSid) && result.toState != null
                        && "b-1".equals(result.toState.sid));
    }

    private static void testMissingTargetPositionDoesNotCopy() throws Exception {
        Fixture f = fixture();
        seed(f, f.a, "a-1", 1000, 10000, false, 100);
        PlayerIntegration.Context context = context(f, "/pages/a/", "animakima", "a-1");
        PlaybackOption target = option(PlayerIntegration.options(context), f.b.id);
        SourceSwitchResult result = PlayerIntegration.switchSource(
                new SourceSwitchService(f.store), context, target);
        check("player integration -> missing target position still switches", result.success);
        check("player integration -> missing position is explicit",
                !result.positionRestored && result.positionMs == 0 && result.durationMs == 0);
        check("player integration -> no position copied from source",
                readState(f, f.a.id, "a-1").positionMs == 1000
                        && readState(f, f.b.id, "b-1").positionMs == 0);
    }

    private static void testUnavailableOptionsExposeReasons() throws Exception {
        Fixture f = fixture();
        // Disable the confirmed index hint so this fixture tests a genuinely missing episode.
        f.episode.findRef(f.b.id).sourceIndex = -1;
        JSONObject titles = f.storage.readTitles();
        titles.getJSONArray("titles").put(0, TitleCodec.encode(f.title));
        f.storage.store().edit().putString(StorageManager.KEY_TITLES, titles.toString()).commit();
        seed(f, f.a, "a-1", 1000, 10000, false, 100);
        f.snapshots.set(1, snapshot(f.b, Arrays.asList(ep("b-other", "Другая серия", 0)),
                Arrays.asList(player("main", "https://player.b/other"))));
        PlayerIntegration.Context context = context(f, "/pages/a/", "animakima", "a-1");
        PlaybackOption target = option(PlayerIntegration.options(context), f.b.id);
        check("player integration -> unavailable option is shown", target != null && !target.available);
        check("player integration -> missing episode reason",
                PlaybackOptionResolver.REASON_EPISODE_NOT_FOUND.equals(target.reason));
        String before = f.storage.readProgress().toString();
        SourceSwitchResult result = PlayerIntegration.switchSource(
                new SourceSwitchService(f.store), context, target);
        check("player integration -> unavailable switch fails with reason", !result.success
                && PlaybackOptionResolver.REASON_EPISODE_NOT_FOUND.equals(result.error));
        check("player integration -> unavailable switch does not write progress",
                before.equals(f.storage.readProgress().toString()));
        f.snapshots.remove(1);
        PlaybackOption uncached = option(PlayerIntegration.options(context), f.b.id);
        check("player integration -> uncached source reason",
                uncached != null && PlaybackOptionResolver.REASON_SNAPSHOT_NOT_CACHED.equals(uncached.reason));
    }

    private static void testExistingPlayerReturnSwitch() throws Exception {
        Fixture f = fixture();
        seed(f, f.a, "a-1", 1000, 10000, false, 100);
        seed(f, f.b, "b-1", 5000, 20000, false, 200);
        PlayerIntegration.Context forward = context(f, "/pages/a/", "animakima", "a-1");
        SourceSwitchResult first = PlayerIntegration.switchSource(new SourceSwitchService(f.store),
                forward, option(PlayerIntegration.options(forward), f.b.id));
        check("player regression -> forward switch succeeds", first.success);
        PlayerIntegration.Context back = context(f, "/pages/b/", "animego", "b-1");
        SourceSwitchResult second = PlayerIntegration.switchSource(new SourceSwitchService(f.store),
                back, option(PlayerIntegration.options(back), f.a.id));
        check("player regression -> return switch succeeds", second.success);
        check("player regression -> original player URL retained",
                "https://player.a/1".equals(second.playerUrl) && "main".equals(second.playerKey));
        check("player regression -> no duplicate source states", f.storage.readEpisodeStates().size() == 2);
        check("player regression -> positions remain per-source",
                readState(f, f.a.id, "a-1").positionMs == 1000
                        && readState(f, f.b.id, "b-1").positionMs == 5000);
    }

    private static void testWatchedInitializationUsesOnlySourceState() throws Exception {
        Fixture f = fixture();
        seed(f, f.b, "b-1", 5000, 20000, true, 200);
        check("audit watched -> other source is watched while current state is missing",
                f.progress.readAggregated(f.title, f.episode.id).watched);
        boolean initial = PlayerIntegration.watchedFromSourceStates(
                f.storage.readEpisodeStates(), f.a.id, "a-1");
        check("audit watched -> missing current state stays false", !initial);

        EpisodeUserState current = new EpisodeUserState(f.episode.id, f.a.id, "a-1");
        current.positionMs = 1000;
        current.durationMs = 10000;
        current.updatedTs = 300;
        current.watched = initial;
        f.progress.writeSourceProgress(f.title, current);
        check("audit watched -> UI write does not mark current source watched",
                !readState(f, f.a.id, "a-1").watched);
        check("audit watched -> disagreement becomes an explicit conflict",
                f.progress.readAggregated(f.title, f.episode.id).conflict);

        EpisodeUserState existing = readState(f, f.a.id, "a-1");
        existing.watched = true;
        f.progress.writeSourceProgress(f.title, existing);
        check("audit watched -> existing per-source watched is preserved",
                PlayerIntegration.watchedFromSourceStates(
                        f.storage.readEpisodeStates(), f.a.id, "a-1"));
    }

    private static void testLegacyIndexUsesSid() {
        Models.TitleInfo info = new Models.TitleInfo();
        info.episodeList.add(new Models.Episode("legacy-1", "1"));
        info.episodeList.add(new Models.Episode("legacy-target", "target"));
        PlaybackOption option = new PlaybackOption();
        option.sid = "legacy-target";
        option.sourceIndex = 99;
        check("audit index -> sid lookup ignores sourceIndex",
                PlayerIntegration.legacyEpisodeIndex(info, option.sid) == 1);
        check("audit index -> unloaded target list uses -1",
                PlayerIntegration.legacyEpisodeIndex(null, option.sid) == -1);
    }

    private static void testInactiveStorageFallsBack() {
        InMemoryPrefStore empty = new InMemoryPrefStore();
        check("player regression -> inactive storage does not fabricate canonical title",
                PlayerIntegration.loadTitle(empty, "/pages/a/", "animakima") == null);
    }

    private static void seed(Fixture f, AnimeSourceEntry entry, String sid,
                             long position, long duration, boolean watched, long ts) throws Exception {
        EpisodeUserState state = new EpisodeUserState(f.episode.id, entry.id, sid);
        state.positionMs = position;
        state.durationMs = duration;
        state.watched = watched;
        state.updatedTs = ts;
        f.progress.writeSourceProgress(f.title, state);
    }

    private static EpisodeUserState readState(Fixture f, String sourceEntryId, String sid)
            throws Exception {
        for (EpisodeUserState state : f.storage.readEpisodeStates()) {
            if (sourceEntryId.equals(state.sourceEntryId) && sid.equals(state.sid)) return state;
        }
        return null;
    }

    private static PlaybackOption option(List<PlaybackOption> options, String sourceEntryId) {
        for (PlaybackOption option : options) {
            if (sourceEntryId.equals(option.sourceEntryId)) return option;
        }
        return null;
    }

    private static SourceTitleSnapshot snapshot(AnimeSourceEntry entry,
            List<SourceTitleSnapshot.EpisodeInfo> episodes,
            List<SourceTitleSnapshot.PlayerInfo> players) {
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
        return new SourceTitleSnapshot.PlayerInfo(key, key, url, "", "", false);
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
