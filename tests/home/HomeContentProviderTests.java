package com.myanimeworld.app.home;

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
import com.myanimeworld.app.models.TitleUserState;
import com.myanimeworld.app.models.UserStateCodec;
import com.myanimeworld.app.progress.CanonicalProgress;
import com.myanimeworld.app.progress.UnifiedProgressService;
import com.myanimeworld.app.storage.InMemoryPrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Plain-JVM tests for deterministic, network-free home aggregation. */
public final class HomeContentProviderTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testEmptyLibrary();
        testLibraryStatuses();
        testContinueWatchingExcludesCompleted();
        testPerSourceOnlyProgress();
        testStaleLegacyUsesPerSourceActivity();
        testNewEpisodesAndPlaybackOptions();
        testRecentWatchedWithoutDuplicates();
        testNewEpisodesBaseline();
        testCorruptedSnapshotIsReported();
        testBulkReadIsTitleScoped();
        testPlaceholderExcludedFromNewEpisodes();
        testAmbiguousSidIsNotGuessed();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static final class Fixture {
        InMemoryPrefStore store;
        StorageManager storage;
        UnifiedProgressService progress;
        final List<AnimeTitle> titles = new ArrayList<AnimeTitle>();
        final List<SourceTitleSnapshot> snapshots = new ArrayList<SourceTitleSnapshot>();
    }

    private static final class TitleFixture {
        AnimeTitle title;
        AnimeSeason season;
        String sourceA;
        String sourceB;

        AnimeEpisode episode(int number) {
            return season.episodes.get(number - 1);
        }
        String sidA(int number) { return "a-" + number; }
        String sidB(int number) { return "b-" + number; }
    }

    private static Fixture fixture() throws Exception {
        Fixture f = new Fixture();
        f.store = new InMemoryPrefStore();
        f.storage = new StorageManager(f.store);
        f.progress = new UnifiedProgressService(f.storage);
        commit(f);
        return f;
    }

    private static TitleFixture addTitle(Fixture f, String key, String status,
                                         int episodeCount, boolean alternative) {
        String url = "/pages/" + key + "/";
        String titleId = ModelIds.legacyTitleId("animakima", url);
        AnimeTitle title = new AnimeTitle(titleId, "Title " + key);
        title.userState.inLibrary = true;
        title.userState.watchStatus = status == null ? Models.WatchStatus.NONE : status;
        title.userState.addedTs = 10;
        title.userState.updatedTs = 10;
        String seasonId = ModelIds.seasonId(titleId, "1");
        AnimeSeason season = new AnimeSeason(seasonId, titleId, SeasonKind.SEASON, "1");
        season.number = 1;
        title.seasons.add(season);

        String sourceA = ModelIds.sourceEntryId(titleId, "animakima", "");
        AnimeSourceEntry a = new AnimeSourceEntry(sourceA, titleId, seasonId,
                "animakima", "", url);
        a.sourceKey = key + "-a";
        String sourceB = ModelIds.sourceEntryId(titleId, "animego", "");
        AnimeSourceEntry b = null;
        if (alternative) {
            b = new AnimeSourceEntry(sourceB, titleId, seasonId, "animego", "",
                    "/pages/" + key + "-alt/");
            b.sourceKey = key + "-b";
            title.sourceEntries.add(b);
        }
        title.sourceEntries.add(a);

        for (int n = 1; n <= episodeCount; n++) {
            a.episodeSids.add("a-" + n);
            if (b != null) b.episodeSids.add("b-" + n);
            AnimeEpisode episode = new AnimeEpisode(ModelIds.episodeId(seasonId, n), seasonId, n);
            episode.label = "Серия " + n;
            AnimeEpisodeRef ar = new AnimeEpisodeRef(sourceA, "a-" + n, true);
            ar.label = episode.label;
            ar.sourceIndex = n - 1;
            episode.sourceRefs.add(ar);
            if (b != null) {
                AnimeEpisodeRef br = new AnimeEpisodeRef(sourceB, "b-" + n, true);
                br.label = episode.label;
                br.sourceIndex = n - 1;
                episode.sourceRefs.add(br);
            }
            season.episodes.add(episode);
        }
        f.snapshots.add(snapshot(title, a, episodeCount, "a"));
        if (b != null) f.snapshots.add(snapshot(title, b, episodeCount, "b"));

        TitleFixture out = new TitleFixture();
        out.title = title;
        out.season = season;
        out.sourceA = sourceA;
        out.sourceB = sourceB;
        f.titles.add(title);
        return out;
    }

    private static SourceTitleSnapshot snapshot(AnimeTitle title, AnimeSourceEntry entry,
                                                 int episodeCount, String suffix) {
        SourceTitleSnapshot snapshot = new SourceTitleSnapshot();
        snapshot.source = entry.source;
        snapshot.sourceKey = entry.sourceKey;
        snapshot.sectionKey = entry.sectionKey;
        snapshot.originalUrl = entry.url;
        snapshot.canonicalUrl = entry.url;
        snapshot.title = title.canonicalTitle;
        for (int n = 1; n <= episodeCount; n++) {
            String sid = suffix + "-" + n;
            snapshot.episodes.add(new SourceTitleSnapshot.EpisodeInfo(sid, "Серия " + n, n - 1));
        }
        snapshot.players.add(new SourceTitleSnapshot.PlayerInfo("main", "Main",
                "https://player.example/" + entry.sourceKey, "", "", false));
        return snapshot;
    }

    private static void commit(Fixture f) throws Exception {
        JSONArray titles = new JSONArray();
        JSONArray titleStates = new JSONArray();
        for (AnimeTitle title : f.titles) {
            titles.put(TitleCodec.encode(title));
            titleStates.put(UserStateCodec.encodeTitleUserState(title.userState));
        }
        JSONObject titlesJson = new JSONObject().put("schema", 1)
                .put("titles", titles).put("aliasMap", new JSONObject());
        JSONObject progress = f.storage.readProgress();
        if (progress == null) progress = new JSONObject();
        progress.put("schema", 1);
        progress.put("titleStates", titleStates);
        if (!progress.has("episodeStates")) progress.put("episodeStates", new JSONArray());
        if (!progress.has("canonicalProgress")) progress.put("canonicalProgress", new JSONArray());
        if (!f.storage.commitMigration(titlesJson, progress, new JSONObject())) {
            throw new Exception("fixture commit failed");
        }
    }

    private static void setLast(TitleFixture fixture, int episode, long ts, long pos, long dur) {
        fixture.title.userState.lastEpisodeId = fixture.episode(episode).id;
        fixture.title.userState.lastWatchTs = ts;
        fixture.title.userState.lastPositionMs = pos;
        fixture.title.userState.lastDurationMs = dur;
        fixture.title.userState.updatedTs = ts;
    }

    private static void write(Fixture f, TitleFixture fixture, int episodeNumber, boolean alternative,
                              boolean watched, long pos, long dur, long ts) throws Exception {
        AnimeEpisode episode = fixture.episode(episodeNumber);
        String sourceEntryId = alternative ? fixture.sourceB : fixture.sourceA;
        String sid = alternative ? fixture.sidB(episodeNumber) : fixture.sidA(episodeNumber);
        EpisodeUserState state = new EpisodeUserState(episode.id, sourceEntryId, sid);
        state.watched = watched;
        state.positionMs = pos;
        state.durationMs = dur;
        state.updatedTs = ts;
        f.progress.writeSourceProgress(fixture.title, state);
    }

    private static void testEmptyLibrary() throws Exception {
        Fixture f = fixture();
        HomeContent content = new HomeContentProvider(f.store, f.snapshots).provide();
        check("home empty -> all sections empty", content.continueWatching.isEmpty()
                && content.newEpisodes.isEmpty() && content.recentWatched.isEmpty());
        check("home empty -> zero summary", content.libraryTotal == 0
                && content.statusCount(Models.WatchStatus.NONE) == 0
                && content.librarySummary.size() == Models.WatchStatus.values().length);
    }

    private static void testLibraryStatuses() throws Exception {
        Fixture f = fixture();
        String[] statuses = {Models.WatchStatus.WATCHING, Models.WatchStatus.PLANNED,
                Models.WatchStatus.COMPLETED, Models.WatchStatus.ON_HOLD,
                Models.WatchStatus.DROPPED, Models.WatchStatus.NONE};
        for (int i = 0; i < statuses.length; i++) addTitle(f, "status" + i, statuses[i], 1, false);
        commit(f);
        HomeContent content = new HomeContentProvider(f.store, f.snapshots).provide();
        boolean counts = content.libraryTotal == statuses.length;
        for (String status : statuses) counts = counts && content.statusCount(status) == 1;
        check("home statuses -> summary counts every status", counts);
    }

    private static void testContinueWatchingExcludesCompleted() throws Exception {
        Fixture f = fixture();
        TitleFixture watching = addTitle(f, "watching", Models.WatchStatus.WATCHING, 2, true);
        TitleFixture completed = addTitle(f, "completed", Models.WatchStatus.COMPLETED, 1, false);
        TitleFixture finished = addTitle(f, "finished", Models.WatchStatus.WATCHING, 1, false);
        setLast(watching, 2, 200, 5000, 10000);
        setLast(completed, 1, 300, 1000, 2000);
        setLast(finished, 1, 400, 1000, 2000);
        commit(f);
        write(f, watching, 1, false, true, 1000, 2000, 100);
        write(f, watching, 2, false, false, 5000, 10000, 200);
        write(f, completed, 1, false, false, 1000, 2000, 300);
        write(f, finished, 1, false, true, 1000, 2000, 400);

        HomeContent content = new HomeContentProvider(f.store, f.snapshots).provide();
        check("home continue -> only unfinished title", content.continueWatching.size() == 1
                && watching.title.id.equals(content.continueWatching.get(0).titleId));
        HomeContent.Item item = content.continueWatching.get(0);
        check("home continue -> canonical last episode", watching.episode(2).id.equals(item.episodeId)
                && item.progressKnown && !item.watched);
        check("home continue -> source position retained", item.positionMs == 5000
                && item.durationMs == 10000);
        check("home continue -> resolver options available", item.availablePlaybackCount() == 2);
    }

    private static void testPerSourceOnlyProgress() throws Exception {
        Fixture f = fixture();
        TitleFixture title = addTitle(f, "sourceOnly", Models.WatchStatus.WATCHING, 2, false);
        // Deliberately no legacy lastEpisodeId/lastWatchTs/lastPosition projection.
        commit(f);
        write(f, title, 1, false, false, 5000, 10000, 100);

        HomeContent content = new HomeContentProvider(f.store, f.snapshots).provide();
        check("home per-source only -> continue row exists", content.continueWatching.size() == 1);
        HomeContent.Item continuing = content.continueWatching.get(0);
        check("home per-source only -> continue episode and position", title.episode(1).id.equals(continuing.episodeId)
                && continuing.positionMs == 5000 && continuing.durationMs == 10000
                && continuing.timestampMs == 100);
        check("home per-source only -> continue title not duplicated in recent",
                content.recentWatched.isEmpty());
        check("home per-source only -> active episode excluded from new", content.newEpisodes.size() == 1
                && content.newEpisodes.get(0).episodeNumber == 2);
    }

    private static void testStaleLegacyUsesPerSourceActivity() throws Exception {
        Fixture f = fixture();
        TitleFixture title = addTitle(f, "stale", Models.WatchStatus.WATCHING, 2, true);
        setLast(title, 1, 100, 1000, 2000);
        commit(f);
        write(f, title, 1, false, false, 1000, 2000, 100);
        write(f, title, 2, false, false, 7000, 14000, 200);

        HomeContentProvider provider = new HomeContentProvider(f.store, f.snapshots);
        HomeContent content = provider.provide();
        check("home stale legacy -> continue uses newest different episode",
                content.continueWatching.size() == 1
                        && title.episode(2).id.equals(content.continueWatching.get(0).episodeId)
                        && content.continueWatching.get(0).positionMs == 7000
                        && content.continueWatching.get(0).durationMs == 14000
                        && content.continueWatching.get(0).timestampMs == 200);
        check("home stale legacy -> recent excludes in-progress title",
                content.recentWatched.isEmpty());

        write(f, title, 2, false, false, 9000, 18000, 300);
        HomeContent updated = provider.provide();
        check("home stale legacy -> continue uses newer same-episode position",
                updated.continueWatching.size() == 1
                        && updated.continueWatching.get(0).positionMs == 9000
                        && updated.continueWatching.get(0).durationMs == 18000
                        && updated.continueWatching.get(0).timestampMs == 300);
        check("home stale legacy -> recent stays empty for in-progress title",
                updated.recentWatched.isEmpty());
    }

    private static void testNewEpisodesAndPlaybackOptions() throws Exception {
        Fixture f = fixture();
        TitleFixture title = addTitle(f, "new", Models.WatchStatus.WATCHING, 3, true);
        setLast(title, 1, 100, 1000, 2000);
        commit(f);
        write(f, title, 1, false, true, 1000, 2000, 100);

        HomeContent content = new HomeContentProvider(f.store, f.snapshots).provide();
        check("home new -> watched episode excluded", content.newEpisodes.size() == 2
                && content.newEpisodes.get(0).episodeNumber == 2
                && content.newEpisodes.get(1).episodeNumber == 3);
        boolean options = true;
        boolean cleanRows = true;
        for (HomeContent.Item item : content.newEpisodes) {
            options = options && item.availablePlaybackCount() == 2;
            cleanRows = cleanRows && item.positionMs == 0 && item.durationMs == 0
                    && item.timestampMs == 0 && item.sid.isEmpty();
        }
        check("home new -> cached resolver options", options);
        check("home new -> no legacy progress leaked into new rows", cleanRows);
    }

    private static void testRecentWatchedWithoutDuplicates() throws Exception {
        Fixture f = fixture();
        TitleFixture title = addTitle(f, "recent", Models.WatchStatus.WATCHING, 2, true);
        TitleFixture done = addTitle(f, "done", Models.WatchStatus.WATCHING, 1, true);
        setLast(title, 2, 600, 9000, 18000);
        setLast(done, 1, 700, 0, 0);
        commit(f);
        write(f, title, 1, false, true, 1000, 2000, 100);
        write(f, title, 2, false, false, 7000, 14000, 500);
        write(f, title, 2, true, false, 9000, 18000, 600);
        write(f, done, 1, false, true, 1000, 2000, 650);
        write(f, done, 1, true, true, 1000, 2000, 700);

        HomeContentProvider provider = new HomeContentProvider(f.store, f.snapshots);
        HomeContent content = provider.provide();
        check("home progress split -> in-progress title goes to continue",
                content.continueWatching.size() == 1
                        && title.title.id.equals(content.continueWatching.get(0).titleId));
        check("home progress split -> recent holds only completed title, one row per canonical title",
                content.recentWatched.size() == 1
                        && done.title.id.equals(content.recentWatched.get(0).titleId));
        check("home progress split -> watched title not in continue", content.continueWatching.size() == 1);
        HomeContent.Item item = content.recentWatched.get(0);
        check("home progress split -> recent completed item marked watched", item.watched);
        check("home progress split -> resolver options retained", item.availablePlaybackCount() == 2);
        HomeContent again = provider.provide();
        check("home progress split -> deterministic repeat", again.recentWatched.size() == 1
                && again.recentWatched.get(0).episodeId.equals(item.episodeId)
                && again.continueWatching.size() == 1);
    }

    private static void testNewEpisodesBaseline() throws Exception {
        Fixture f = fixture();
        TitleFixture title = addTitle(f, "baseline", Models.WatchStatus.WATCHING, 4, true);
        addTitle(f, "planned", Models.WatchStatus.PLANNED, 2, false);
        addTitle(f, "done", Models.WatchStatus.COMPLETED, 2, false);
        setLast(title, 1, 100, 1000, 2000);
        commit(f);
        write(f, title, 1, false, true, 1000, 2000, 100);
        write(f, title, 2, false, false, 2000, 4000, 200);
        JSONObject progress = f.storage.readProgress();
        CanonicalProgress stale = new CanonicalProgress(title.episode(3).id);
        stale.lastWatchedTs = 300;
        progress.getJSONArray("canonicalProgress").put(stale.toJson());
        if (!f.storage.commitProgress(progress)) throw new Exception("stale progress seed failed");

        HomeContent content = new HomeContentProvider(f.store, f.snapshots).provide();
        check("home new baseline -> only never-active episode", content.newEpisodes.size() == 1
                && content.newEpisodes.get(0).episodeNumber == 4
                && title.title.id.equals(content.newEpisodes.get(0).titleId));
        HomeContent.Item item = content.newEpisodes.get(0);
        check("home new baseline -> clean row fields", item.positionMs == 0 && item.durationMs == 0
                && item.timestampMs == 0 && item.sid.isEmpty());
    }

    private static void testCorruptedSnapshotIsReported() throws Exception {
        Fixture f = fixture();
        addTitle(f, "corrupt", Models.WatchStatus.WATCHING, 1, false);
        commit(f);
        f.store.putRaw(StorageManager.KEY_TITLES, "garbage{{{");
        HomeContent content = new HomeContentProvider(f.store, f.snapshots).provide();
        check("home corrupt snapshot -> explicit warning", !content.warnings.isEmpty()
                && content.warnings.contains("home snapshot unavailable"));
        check("home corrupt snapshot -> not silently empty library", content.libraryTotal == 0
                && content.continueWatching.isEmpty() && content.recentWatched.isEmpty());
    }

    private static void testBulkReadIsTitleScoped() throws Exception {
        Fixture f = fixture();
        TitleFixture a = addTitle(f, "bulkA", Models.WatchStatus.WATCHING, 1, false);
        TitleFixture b = addTitle(f, "bulkB", Models.WatchStatus.WATCHING, 1, false);
        commit(f);
        write(f, a, 1, false, true, 1000, 2000, 100);
        write(f, b, 1, false, false, 1000, 2000, 200);
        Map<String, Map<String, CanonicalProgress>> all =
                f.progress.readAll(f.titles, f.storage.readProgress());
        check("home bulk read -> title A is scoped", all.get(a.title.id).containsKey(a.episode(1).id)
                && !all.get(a.title.id).containsKey(b.episode(1).id));
        check("home bulk read -> title B is scoped", all.get(b.title.id).containsKey(b.episode(1).id)
                && !all.get(b.title.id).containsKey(a.episode(1).id));
    }

    private static void testPlaceholderExcludedFromNewEpisodes() throws Exception {
        Fixture f = fixture();
        TitleFixture title = addTitle(f, "placeholder", Models.WatchStatus.WATCHING, 1, false);
        AnimeEpisode placeholder = new AnimeEpisode(
                ModelIds.episodeIdBySid(title.season.id, "placeholder-sid"), title.season.id, 0);
        placeholder.label = "";
        placeholder.sourceRefs.add(new AnimeEpisodeRef(title.sourceA, "placeholder-sid", false));
        title.season.episodes.add(placeholder);
        setLast(title, 1, 100, 1000, 2000);
        commit(f);
        write(f, title, 1, false, true, 1000, 2000, 100);

        HomeContent content = new HomeContentProvider(f.store, f.snapshots).provide();
        check("home placeholder -> unconfirmed placeholder not in new episodes",
                content.newEpisodes.isEmpty());
        check("home placeholder -> confirmed completed title stays excluded",
                content.continueWatching.isEmpty());
        boolean placeholderVisible = false;
        for (HomeContent.Item item : content.newEpisodes) {
            placeholderVisible = placeholderVisible || placeholder.id.equals(item.episodeId)
                    || (item.episodeNumber == 0 && item.episodeLabel.isEmpty());
        }
        check("home placeholder -> no empty technical row", !placeholderVisible);
    }

    private static void testAmbiguousSidIsNotGuessed() throws Exception {
        Fixture f = fixture();
        TitleFixture title = addTitle(f, "ambiguous", Models.WatchStatus.WATCHING, 2, true);
        title.episode(1).sourceRefs.get(0).sourceEpisodeSid = "shared";
        title.episode(2).sourceRefs.get(1).sourceEpisodeSid = "shared";
        setLast(title, 1, 200, 1000, 2000);
        commit(f);

        EpisodeUserState a = new EpisodeUserState(title.episode(1).id, title.sourceA, "shared");
        a.positionMs = 1000;
        a.durationMs = 2000;
        a.updatedTs = 100;
        f.progress.writeSourceProgress(title.title, a);
        EpisodeUserState b = new EpisodeUserState(title.episode(2).id, title.sourceB, "shared");
        b.positionMs = 3000;
        b.durationMs = 4000;
        b.updatedTs = 200;
        f.progress.writeSourceProgress(title.title, b);

        HomeContent content = new HomeContentProvider(f.store, f.snapshots).provide();
        check("home ambiguous sid -> legacy row retained in continue", content.continueWatching.size() == 1
                && title.title.id.equals(content.continueWatching.get(0).titleId));
        HomeContent.Item item = content.continueWatching.get(0);
        check("home ambiguous sid -> no canonical episode guessed",
                item.episodeId.isEmpty() && item.playbackOptions.isEmpty());
        check("home ambiguous sid -> not duplicated in recent", content.recentWatched.isEmpty());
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
