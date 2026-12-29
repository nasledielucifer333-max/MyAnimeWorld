package com.myanimeworld.app.progress;

import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSeason;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.models.SeasonKind;
import com.myanimeworld.app.models.UserStateCodec;
import com.myanimeworld.app.storage.InMemoryPrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** Stage II.2 unified progress tests using in-memory COMMITTED storage. */
public final class UnifiedProgressTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testWriteAndAggregate();
        testConfirmedOnlyAndPositions();
        testResyncAndConflictPreservation();
        testBindingCodecAndUnmappedWrite();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static final class Fixture {
        AnimeTitle title;
        String episodeId;
    }

    private static Fixture fixture() {
        String titleId = ModelIds.legacyTitleId("animakima", "/pages/a/");
        AnimeTitle title = new AnimeTitle(titleId, "T");
        AnimeSeason season = new AnimeSeason(ModelIds.seasonId(titleId, "1"), titleId,
                SeasonKind.SEASON, "1");
        season.number = 1;
        title.seasons.add(season);
        AnimeSourceEntry a = new AnimeSourceEntry("seA", titleId, season.id, "animakima", "", "/pages/a/");
        AnimeSourceEntry b = new AnimeSourceEntry("seB", titleId, season.id, "animego", "", "/pages/b/");
        title.sourceEntries.add(a);
        title.sourceEntries.add(b);
        String episodeId = ModelIds.episodeId(season.id, 1);
        AnimeEpisode episode = new AnimeEpisode(episodeId, season.id, 1);
        episode.label = "Серия 1";
        episode.sourceRefs.add(new AnimeEpisodeRef("seA", "501", true));
        episode.sourceRefs.add(new AnimeEpisodeRef("seB", "555", true));
        season.episodes.add(episode);
        Fixture f = new Fixture();
        f.title = title;
        f.episodeId = episodeId;
        return f;
    }

    private static InMemoryPrefStore newStore() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        StorageManager sm = new StorageManager(store);
        JSONObject titles = new JSONObject().put("schema", 1)
                .put("titles", new JSONArray()).put("aliasMap", new JSONObject());
        JSONObject progress = new JSONObject().put("schema", 1)
                .put("titleStates", new JSONArray()).put("episodeStates", new JSONArray());
        if (!sm.commitMigration(titles, progress, new JSONObject())) throw new Exception("commit failed");
        return store;
    }

    private static EpisodeUserState state(String episodeId, String sourceEntryId, String sid,
                                          long pos, long dur, boolean watched, long ts) {
        EpisodeUserState state = new EpisodeUserState(episodeId, sourceEntryId, sid);
        state.positionMs = pos;
        state.durationMs = dur;
        state.watched = watched;
        state.updatedTs = ts;
        return state;
    }

    private static void seedStates(InMemoryPrefStore store, EpisodeUserState... states) throws Exception {
        StorageManager sm = new StorageManager(store);
        JSONObject progress = sm.readProgress();
        JSONArray array = new JSONArray();
        for (EpisodeUserState state : states) array.put(UserStateCodec.encodeEpisodeUserState(state));
        progress.put("episodeStates", array);
        if (!sm.commitProgress(progress)) throw new Exception("seed states failed");
    }

    private static void seedCanonical(InMemoryPrefStore store, CanonicalProgress... progressItems) throws Exception {
        StorageManager sm = new StorageManager(store);
        JSONObject progress = sm.readProgress();
        JSONArray array = new JSONArray();
        for (CanonicalProgress item : progressItems) array.put(item.toJson());
        progress.put("canonicalProgress", array);
        if (!sm.commitProgress(progress)) throw new Exception("seed canonical failed");
    }

    private static CanonicalProgress canonical(InMemoryPrefStore store, String episodeId) throws Exception {
        JSONObject root = new StorageManager(store).readProgress();
        JSONArray array = root.optJSONArray("canonicalProgress");
        if (array == null) return null;
        for (int i = 0; i < array.length(); i++) {
            CanonicalProgress item = CanonicalProgress.fromJson(array.getJSONObject(i));
            if (episodeId.equals(item.episodeId)) return item;
        }
        return null;
    }

    private static int canonicalCount(InMemoryPrefStore store) throws Exception {
        JSONArray array = new StorageManager(store).readProgress().optJSONArray("canonicalProgress");
        return array == null ? 0 : array.length();
    }

    private static EpisodeUserState findState(InMemoryPrefStore store, String sourceEntryId, String sid)
            throws Exception {
        List<EpisodeUserState> states = new StorageManager(store).readEpisodeStates();
        for (EpisodeUserState state : states) {
            if (sourceEntryId.equals(state.sourceEntryId) && sid.equals(state.sid)) return state;
        }
        return null;
    }

    private static void testWriteAndAggregate() throws Exception {
        Fixture f = fixture();
        InMemoryPrefStore store = newStore();
        UnifiedProgressService service = new UnifiedProgressService(store);

        UnifiedProgressService.WriteResult first = service.writeSourceProgress(f.title,
                state(f.episodeId, "seA", "501", 1000, 100000, true, 100));
        check("write: confirmed source accepted", !first.unmapped);
        check("write: canonical watched updated", first.canonical.watched);
        check("write: canonical lastWatchedTs", first.canonical.lastWatchedTs == 100);
        check("write: per-source state stored", new StorageManager(store).readEpisodeStates().size() == 1);
        check("write: canonical entry stored", canonicalCount(store) == 1);

        UnifiedProgressService.WriteResult second = service.writeSourceProgress(f.title,
                state(f.episodeId, "seB", "555", 5000, 200000, false, 200));
        check("aggregate: watched OR across sources", second.canonical.watched);
        check("aggregate: unwatched source ts does not advance lastWatchedTs", second.canonical.lastWatchedTs == 100);
        check("aggregate: watched disagreement is explicit conflict", second.canonical.conflict
                && second.canonical.conflictFields.contains("watched"));
        check("aggregate: both source snapshots in conflict", second.canonical.conflictStates.size() == 2);
        check("positions: per-source values independent", findState(store, "seA", "501").positionMs == 1000
                && findState(store, "seB", "555").positionMs == 5000);
        JSONObject canonicalJson = canonical(store, f.episodeId).toJson().getJSONObject("state");
        check("positions: no canonical position/duration fields", !canonicalJson.has("positionMs")
                && !canonicalJson.has("durationMs"));

        service.writeSourceProgress(f.title, state(f.episodeId, "seB", "555", 5000, 200000, true, 300));
        check("aggregate: newer watched ts", canonical(store, f.episodeId).lastWatchedTs == 300);
        check("aggregate: no duplicate source states", new StorageManager(store).readEpisodeStates().size() == 2);
        UnifiedProgressService.WriteResult repeat = service.writeSourceProgress(f.title,
                state(f.episodeId, "seB", "555", 5000, 200000, true, 300));
        check("re-sync: identical write is no-op", !repeat.changed);
        check("re-sync: still one canonical entry", canonicalCount(store) == 1);
    }

    private static void testConfirmedOnlyAndPositions() throws Exception {
        Fixture f = fixture();
        InMemoryPrefStore store = newStore();
        seedStates(store,
                state(f.episodeId, "seA", "501", 1000, 100000, false, 100),
                state(f.episodeId, "seB", "555", 5000, 200000, true, 200),
                state(f.episodeId, "seC", "999", 9000, 100000, true, 300));
        UnifiedProgressService service = new UnifiedProgressService(store);
        String before = new StorageManager(store).readProgress().toString();
        CanonicalProgress read = service.readAggregated(f.title, f.episodeId);
        check("read: watched OR only confirmed mappings", read.watched);
        check("read: lastWatchedTs from watched confirmed state", read.lastWatchedTs == 200);
        check("read: unconfirmed state not in conflict snapshots", read.conflictStates.size() == 2);
        check("read: does not write storage", before.equals(new StorageManager(store).readProgress().toString()));

        UnifiedProgressService.SyncResult sync = service.synchronize(f.title);
        check("sync: unconfirmed state reported", sync.unmappedStates.size() == 1);
        check("sync: unconfirmed state preserved", new StorageManager(store).readEpisodeStates().size() == 3);
        check("sync: positions remain per-source", findState(store, "seA", "501").positionMs == 1000
                && findState(store, "seB", "555").positionMs == 5000
                && findState(store, "seC", "999").positionMs == 9000);

        InMemoryPrefStore unconfirmedOnly = newStore();
        seedStates(unconfirmedOnly,
                state(f.episodeId, "seA", "501", 1000, 100000, false, 100),
                state(f.episodeId, "seC", "999", 9000, 100000, true, 300));
        UnifiedProgressService other = new UnifiedProgressService(unconfirmedOnly);
        check("unconfirmed watched cannot set canonical watched",
                !other.readAggregated(f.title, f.episodeId).watched);
        UnifiedProgressService.WriteResult unconfirmedWrite = other.writeSourceProgress(f.title,
                state(f.episodeId, "seD", "1000", 7000, 100000, true, 400));
        check("unconfirmed write is unmapped but saved", unconfirmedWrite.unmapped && unconfirmedWrite.changed);
        check("unconfirmed write preserves per-source state", new StorageManager(unconfirmedOnly)
                .readEpisodeStates().size() == 3);
        check("unconfirmed write cannot set canonical watched",
                !canonical(unconfirmedOnly, f.episodeId).watched);
    }

    private static void testResyncAndConflictPreservation() throws Exception {
        Fixture f = fixture();
        InMemoryPrefStore store = newStore();
        seedStates(store,
                state(f.episodeId, "seA", "501", 1000, 100000, false, 100),
                state(f.episodeId, "seA", "501", 2000, 100000, true, 200));
        UnifiedProgressService service = new UnifiedProgressService(store);
        UnifiedProgressService.SyncResult first = service.synchronize(f.title);
        check("dedupe: same binding merged", new StorageManager(store).readEpisodeStates().size() == 1);
        check("dedupe: newest position retained", findState(store, "seA", "501").positionMs == 2000);
        check("dedupe: watched OR retained", findState(store, "seA", "501").watched);
        check("dedupe: one canonical entry", canonicalCount(store) == 1);
        UnifiedProgressService.SyncResult second = service.synchronize(f.title);
        check("re-sync: second run no change", !second.changed);
        check("re-sync: no duplicate states", new StorageManager(store).readEpisodeStates().size() == 1);
        check("re-sync: no duplicate canonical entries", canonicalCount(store) == 1);

        InMemoryPrefStore conflictStore = newStore();
        seedStates(conflictStore, state(f.episodeId, "seA", "501", 1000, 100000, true, 100));
        CanonicalProgress old = new CanonicalProgress(f.episodeId);
        old.watched = false;
        old.lastWatchedTs = 50;
        seedCanonical(conflictStore, old);
        UnifiedProgressService conflictService = new UnifiedProgressService(conflictStore);
        conflictService.synchronize(f.title);
        CanonicalProgress conflict = canonical(conflictStore, f.episodeId);
        check("conflict: canonical mismatch is explicit", conflict.conflict);
        check("conflict: previous canonical watched preserved", conflict.hasPreviousCanonicalState
                && !conflict.previousWatched && conflict.previousLastWatchedTs == 50);
        check("conflict: aggregate watched remains OR", conflict.watched);
        int conflictSnapshots = conflict.conflictStates.size();
        UnifiedProgressService.SyncResult conflictAgain = conflictService.synchronize(f.title);
        check("conflict: re-sync does not duplicate snapshots", canonical(conflictStore, f.episodeId)
                .conflictStates.size() == conflictSnapshots);
        check("conflict: re-sync is no-op", !conflictAgain.changed);
    }

    private static void testBindingCodecAndUnmappedWrite() throws Exception {
        Fixture f = fixture();
        InMemoryPrefStore store = newStore();
        seedStates(store, state("other-episode", "seA", "501", 1000, 100000, true, 100));
        UnifiedProgressService service = new UnifiedProgressService(store);
        UnifiedProgressService.SyncResult sync = service.synchronize(f.title);
        CanonicalProgress conflict = canonical(store, f.episodeId);
        check("binding conflict: explicit field", conflict.conflictFields.contains("binding"));
        check("binding conflict: original episodeId not rewritten",
                "other-episode".equals(findState(store, "seA", "501").episodeId));
        check("binding conflict: result records conflict", !sync.conflicts.isEmpty());

        int before = new StorageManager(store).readEpisodeStates().size();
        UnifiedProgressService.WriteResult unmapped = service.writeSourceProgress(f.title,
                state(f.episodeId, "seC", "999", 5000, 100000, true, 200));
        check("unmapped write: flagged and saved", unmapped.unmapped && unmapped.changed);
        check("unmapped write: per-source state preserved",
                new StorageManager(store).readEpisodeStates().size() == before + 1);

        UnifiedProgressService.WriteResult mismatched = service.writeSourceProgress(f.title,
                state("other-episode-2", "seB", "555", 6000, 100000, true, 500));
        check("mismatched write: conflict flagged", mismatched.unmapped && mismatched.conflict);
        check("mismatched write: original episodeId preserved",
                "other-episode-2".equals(findState(store, "seB", "555").episodeId));
        check("mismatched write: binding conflict recorded",
                canonical(store, f.episodeId).conflictFields.contains("binding"));

        CanonicalProgress original = new CanonicalProgress(f.episodeId);
        original.watched = true;
        original.lastWatchedTs = 100;
        original.conflict = true;
        original.conflictFields.add("watched");
        original.conflictStates.add(state(f.episodeId, "seA", "501", 1000, 100000, true, 100));
        CanonicalProgress decoded = CanonicalProgress.fromJson(original.toJson());
        check("codec: canonical progress roundtrip", decoded.episodeId.equals(f.episodeId)
                && decoded.watched && decoded.lastWatchedTs == 100 && decoded.conflict
                && decoded.conflictStates.size() == 1);
        boolean rejected = false;
        try {
            new CanonicalProgress().toJson();
        } catch (Exception expected) {
            rejected = true;
        }
        check("codec: empty episodeId rejected", rejected);

        InMemoryPrefStore commitFailure = newStore();
        UnifiedProgressService failing = new UnifiedProgressService(commitFailure);
        commitFailure.setFailNextCommits(1);
        boolean commitRejected = false;
        try {
            failing.writeSourceProgress(f.title,
                    state(f.episodeId, "seA", "501", 1000, 100000, true, 100));
        } catch (Exception expected) {
            commitRejected = true;
        }
        check("atomicity: commit failure reported", commitRejected);
        check("atomicity: no per-source partial state", new StorageManager(commitFailure)
                .readEpisodeStates().isEmpty());
        check("atomicity: no canonical partial state", canonicalCount(commitFailure) == 0);
    }

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }
}
