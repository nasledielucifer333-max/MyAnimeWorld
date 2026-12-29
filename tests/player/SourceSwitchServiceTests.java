package com.myanimeworld.app.player;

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

/** Pure-JVM Stage III.2 tests with COMMITTED in-memory storage. */
public final class SourceSwitchServiceTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testCanonicalEpisodeAndPerSourcePosition();
        testMissingTargetPositionDoesNotCopy();
        testMissingEpisodeInAlternativeSource();
        testWatchedStateThroughConfirmedMappings();
        testNoDuplicateHistory();
        testConfirmedFallbackKeepsBinding();
        testLegacyProjectionPreservesRawRefs();
        testRollbackOnHistoryCommitFailure();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static final class Fixture {
        AnimeTitle title;
        AnimeEpisode episode;
        AnimeSourceEntry a;
        AnimeSourceEntry b;
        InMemoryPrefStore store;
        StorageManager storage;
        UnifiedProgressService progress;
        SourceSwitchService service;
        List<SourceTitleSnapshot> snapshots;
    }

    private static Fixture fixture() throws Exception {
        String titleId = ModelIds.legacyTitleId("animakima", "/pages/switch/");
        AnimeTitle title = new AnimeTitle(titleId, "Switch");
        String seasonId = ModelIds.seasonId(titleId, "1");
        AnimeSeason season = new AnimeSeason(seasonId, titleId, SeasonKind.SEASON, "1");
        title.seasons.add(season);
        AnimeSourceEntry a = new AnimeSourceEntry(
                ModelIds.sourceEntryId(titleId, "animakima", ""), titleId, seasonId,
                "animakima", "", "/pages/a/");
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
        episode.sourceRefs.add(new AnimeEpisodeRef(a.id, "a-1", true));
        episode.sourceRefs.add(new AnimeEpisodeRef(b.id, "b-1", true));
        season.episodes.add(episode);

        Fixture f = new Fixture();
        f.title = title;
        f.episode = episode;
        f.a = a;
        f.b = b;
        f.store = new InMemoryPrefStore();
        f.storage = new StorageManager(f.store);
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
        f.service = new SourceSwitchService(f.progress, f.storage);
        f.snapshots = new ArrayList<SourceTitleSnapshot>(Arrays.asList(
                snapshot(a, Arrays.asList(ep("a-1", "Серия 1", 0)),
                        Arrays.asList(player("main", "https://player.a/1"))),
                snapshot(b, Arrays.asList(ep("b-1", "Серия 1", 0)),
                        Arrays.asList(player("main", "https://player.b/1")))
        ));
        return f;
    }

    private static void testCanonicalEpisodeAndPerSourcePosition() throws Exception {
        Fixture f = fixture();
        seed(f, f.a, "a-1", 1000, 10000, false, 100);
        seed(f, f.b, "b-1", 5000, 20000, false, 200);
        SourceSwitchService.Request request = request(f);
        SourceSwitchResult result = f.service.switchSource(request);
        check("switch -> success", result.success);
        check("switch -> canonical episode preserved",
                f.episode.id.equals(result.canonicalEpisodeId));
        check("switch -> target canonical binding", f.episode.id.equals(result.toState.episodeId));
        check("switch -> target position restored", result.positionRestored);
        check("switch -> target position is its own", result.positionMs == 5000
                && result.durationMs == 20000);
        check("switch -> source position not copied", readState(f, f.a.id, "a-1").positionMs == 1000
                && readState(f, f.b.id, "b-1").positionMs == 5000);
        check("switch -> source states remain separate", result.sourceStates.size() == 2);
        check("switch -> history uses canonical id",
                f.episode.id.equals(result.titleUserState.lastEpisodeId));
        check("switch -> one history key", result.historyEpisodeIds.size() == 1);
    }

    private static void testMissingTargetPositionDoesNotCopy() throws Exception {
        Fixture f = fixture();
        seed(f, f.a, "a-1", 1000, 10000, false, 100);
        SourceSwitchResult result = f.service.switchSource(request(f));
        check("missing target position -> switch still succeeds", result.success);
        check("missing target position -> not restored", !result.positionRestored);
        check("missing target position -> warning", SourceSwitchService.WARNING_NO_TARGET_POSITION.equals(
                result.positionWarning));
        check("missing target position -> zero, not source position", result.positionMs == 0
                && result.durationMs == 0);
        check("missing target position -> source unchanged", readState(f, f.a.id, "a-1").positionMs == 1000);
        check("missing target position -> target state created with canonical id",
                f.episode.id.equals(result.toState.episodeId)
                        && result.toState.positionMs == 0 && result.toState.durationMs == 0);
    }

    private static void testMissingEpisodeInAlternativeSource() throws Exception {
        Fixture f = fixture();
        seed(f, f.a, "a-1", 1000, 10000, false, 100);
        f.snapshots.set(1, snapshot(f.b, Arrays.asList(ep("b-other", "Другая серия", 0)),
                Arrays.asList(player("main", "https://player.b/other"))));
        String before = f.storage.readProgress().toString();
        String oldLastEpisode = f.title.userState.lastEpisodeId;
        SourceSwitchResult result = f.service.switchSource(request(f));
        check("missing alternative episode -> switch fails", !result.success);
        check("missing alternative episode -> explicit reason",
                PlaybackOptionResolver.REASON_EPISODE_NOT_FOUND.equals(result.error));
        check("missing alternative episode -> no new source state",
                f.storage.readEpisodeStates().size() == 1);
        check("missing alternative episode -> progress unchanged", before.equals(
                f.storage.readProgress().toString()));
        check("missing alternative episode -> history unchanged",
                oldLastEpisode.equals(f.title.userState.lastEpisodeId)
                        && result.historyEpisodeIds.isEmpty());
    }

    private static void testWatchedStateThroughConfirmedMappings() throws Exception {
        Fixture f = fixture();
        seed(f, f.a, "a-1", 1000, 10000, true, 100);
        seed(f, f.b, "b-1", 5000, 20000, false, 200);
        SourceSwitchService.Request first = request(f);
        SourceSwitchResult conflict = f.service.switchSource(first);
        check("watched -> aggregate OR is visible", conflict.success && conflict.watched);
        check("watched -> disagreement is explicit conflict", conflict.watchedConflict);
        check("watched -> positions remain independent", readState(f, f.a.id, "a-1").positionMs == 1000
                && readState(f, f.b.id, "b-1").positionMs == 5000);

        SourceSwitchService.Request confirm = request(f);
        confirm.watched = Boolean.TRUE;
        confirm.timestampMs = 400;
        SourceSwitchResult synced = f.service.switchSource(confirm);
        check("watched -> confirmed target write synchronizes", synced.success && synced.watched);
        check("watched -> conflict preserved for manual resolution", synced.watchedConflict);
        check("watched -> target state updated", readState(f, f.b.id, "b-1").watched);
        check("watched -> aggregate agrees", f.progress.readAggregated(f.title, f.episode.id).watched);
        f.progress.resolveWatchedConflict(f.title, f.episode.id, true);
        check("watched -> manual resolution clears conflict",
                !f.progress.readAggregated(f.title, f.episode.id).conflict);
    }

    private static void testNoDuplicateHistory() throws Exception {
        Fixture f = fixture();
        seed(f, f.a, "a-1", 1000, 10000, false, 100);
        seed(f, f.b, "b-1", 5000, 20000, false, 200);
        duplicateProjection(f);
        SourceSwitchResult first = f.service.switchSource(request(f));
        SourceSwitchService.Request back = request(f);
        back.fromSourceEntryId = f.b.id;
        back.toSourceEntryId = f.a.id;
        back.timestampMs = 400;
        SourceSwitchResult second = f.service.switchTo(back);
        check("history -> first switch succeeds", first.success);
        check("history -> second switch succeeds", second.success);
        check("history -> each result has one canonical key",
                first.historyEpisodeIds.size() == 1 && second.historyEpisodeIds.size() == 1);
        check("history -> one titleState for title", titleStateCount(f) == 1);
        check("history -> one title record", titleCount(f) == 1);
        check("history -> no duplicate per-source states", f.storage.readEpisodeStates().size() == 2);
        check("history -> one canonical progress entry", canonicalCount(f) == 1);
        check("history -> canonical last episode", f.episode.id.equals(f.title.userState.lastEpisodeId));
    }

    private static void testRollbackOnHistoryCommitFailure() throws Exception {
        Fixture f = fixture();
        seed(f, f.a, "a-1", 1000, 10000, false, 100);
        seed(f, f.b, "b-1", 5000, 20000, false, 200);
        String beforeProgress = f.storage.readProgress().toString();
        String beforeTitles = f.storage.readTitles().toString();
        String oldLastEpisode = f.title.userState.lastEpisodeId;
        f.store.setFailNextCommits(1);
        SourceSwitchResult result = f.service.switchSource(request(f));
        check("rollback -> switch reports failure", !result.success);
        check("rollback -> explicit progress error", SourceSwitchService.ERROR_PROGRESS.equals(result.error));
        check("rollback -> progress restored", beforeProgress.equals(f.storage.readProgress().toString()));
        check("rollback -> titles restored", beforeTitles.equals(f.storage.readTitles().toString()));
        check("rollback -> in-memory history restored",
                oldLastEpisode.equals(f.title.userState.lastEpisodeId)
                        && result.historyEpisodeIds.isEmpty());
    }

    private static void testConfirmedFallbackKeepsBinding() throws Exception {
        Fixture f = fixture();
        AnimeEpisodeRef targetRef = f.episode.findRef(f.b.id);
        targetRef.sourceEpisodeSid = "b-old";
        targetRef.label = "Old label";
        targetRef.confirmed = true;
        targetRef.sourceIndex = 0;
        replaceStoredTitle(f);
        seed(f, f.a, "a-1", 1000, 10000, false, 100);
        seed(f, f.b, "b-old", 5000, 20000, false, 200);
        f.snapshots.set(1, snapshot(f.b,
                Arrays.asList(ep("b-new", "New label", 0)),
                Arrays.asList(player("main", "https://player.b/new"))));

        SourceSwitchResult result = f.service.switchSource(request(f));
        check("fallback -> switch succeeds", result.success);
        check("fallback -> current snapshot sid retained", "b-new".equals(result.toSid));
        check("fallback -> confirmed binding retained", "b-old".equals(result.toBindingSid));
        check("fallback -> target state uses confirmed binding",
                result.toState != null && "b-old".equals(result.toState.sid));
        check("fallback -> target position restored from same binding",
                result.positionRestored && result.positionMs == 5000 && result.durationMs == 20000);
        check("fallback -> no new snapshot-sid state", readState(f, f.b.id, "b-new") == null);
        check("fallback -> confirmed ref unchanged",
                targetRef.confirmed && targetRef.sourceIndex == 0
                        && "b-old".equals(targetRef.sourceEpisodeSid));
    }

    private static void testLegacyProjectionPreservesRawRefs() throws Exception {
        Fixture f = fixture();
        AnimeEpisodeRef targetRef = f.episode.findRef(f.b.id);
        targetRef.sourceIndex = 4;
        replaceStoredTitle(f);

        JSONObject titles = f.storage.readTitles();
        JSONArray storedRefs = storedRefs(titles);
        for (int i = 0; i < storedRefs.length(); i++) {
            JSONObject ref = storedRefs.getJSONObject(i);
            ref.remove("confirmed");
            ref.remove("sourceIndex");
        }
        String rawBefore = storedRefs.toString();
        f.storage.store().edit().putString(StorageManager.KEY_TITLES, titles.toString()).commit();
        seed(f, f.a, "a-1", 1000, 10000, false, 100);
        seed(f, f.b, "b-1", 5000, 20000, false, 200);

        SourceSwitchResult result = f.service.switchSource(request(f));
        check("legacy projection -> switch succeeds", result.success);
        JSONArray storedAfter = storedRefs(f.storage.readTitles());
        check("legacy projection -> raw refs are unchanged", rawBefore.equals(storedAfter.toString()));
        JSONObject legacyRef = storedAfter.getJSONObject(1);
        check("legacy projection -> no synthetic confirmation defaults",
                !legacyRef.has("confirmed") && !legacyRef.has("sourceIndex"));
        check("legacy projection -> in-memory confirmed ref is not reset",
                targetRef.confirmed && targetRef.sourceIndex == 4);
        JSONObject storedTitle = f.storage.readTitles().getJSONArray("titles").getJSONObject(0)
                .getJSONObject("title");
        check("legacy projection -> history userState was updated",
                f.episode.id.equals(storedTitle.getJSONObject("userState")
                        .optString("lastEpisodeId", "")));
    }

    // ---------------------------------------------------------- fixtures/helpers

    private static void replaceStoredTitle(Fixture f) throws Exception {
        JSONObject titles = f.storage.readTitles();
        titles.getJSONArray("titles").put(0, TitleCodec.encode(f.title));
        if (!f.storage.store().edit().putString(StorageManager.KEY_TITLES, titles.toString()).commit()) {
            throw new Exception("title fixture commit failed");
        }
    }

    private static JSONArray storedRefs(JSONObject titles) throws Exception {
        return titles.getJSONArray("titles").getJSONObject(0).getJSONObject("title")
                .getJSONArray("seasons").getJSONObject(0).getJSONArray("episodes")
                .getJSONObject(0).getJSONArray("sourceRefs");
    }

    private static void duplicateProjection(Fixture f) throws Exception {
        JSONObject progress = f.storage.readProgress();
        JSONArray states = progress.getJSONArray("titleStates");
        if (states.length() > 0) states.put(states.getJSONObject(0));
        f.storage.commitProgress(progress);
        JSONObject titles = f.storage.readTitles();
        JSONArray titleArray = titles.getJSONArray("titles");
        if (titleArray.length() > 0) titleArray.put(titleArray.getJSONObject(0));
        f.storage.store().edit().putString(StorageManager.KEY_TITLES, titles.toString()).commit();
    }

    private static SourceSwitchService.Request request(Fixture f) {
        SourceSwitchService.Request request = new SourceSwitchService.Request();
        request.title = f.title;
        request.episode = f.episode;
        request.snapshots = f.snapshots;
        request.fromSourceEntryId = f.a.id;
        request.toSourceEntryId = f.b.id;
        request.timestampMs = 300;
        return request;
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

    private static int titleStateCount(Fixture f) throws Exception {
        JSONArray states = f.storage.readProgress().optJSONArray("titleStates");
        int count = 0;
        if (states != null) for (int i = 0; i < states.length(); i++) {
            JSONObject body = states.getJSONObject(i).optJSONObject("state");
            if (body != null && f.title.id.equals(body.optString("titleId", ""))) count++;
        }
        return count;
    }

    private static int titleCount(Fixture f) throws Exception {
        JSONArray titles = f.storage.readTitles().optJSONArray("titles");
        int count = 0;
        if (titles != null) for (int i = 0; i < titles.length(); i++) {
            JSONObject body = titles.getJSONObject(i).optJSONObject("title");
            if (body != null && f.title.id.equals(body.optString("id", ""))) count++;
        }
        return count;
    }

    private static int canonicalCount(Fixture f) throws Exception {
        JSONArray values = f.storage.readProgress().optJSONArray("canonicalProgress");
        return values == null ? 0 : values.length();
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
