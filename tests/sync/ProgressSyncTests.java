package com.myanimeworld.app.sync;

import com.myanimeworld.app.FeatureFlags;
import com.myanimeworld.app.MockSharedPreferences;
import com.myanimeworld.app.Models;
import com.myanimeworld.app.Store;
import com.myanimeworld.app.StoreFacade;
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
import com.myanimeworld.app.storage.InMemoryPrefStore;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.List;

/** Deterministic Stage II.3 synchronization tests; no network or live sources. */
public final class ProgressSyncTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testPlayerSwitchAndPerSourcePositions();
        testWatchedConflictAndIdempotence();
        testStartupAndInactiveStructure();
        testFacadeWritePreservesCanonicalProgress();
        testBackupPreservesCanonicalProgress();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static final class Fixture {
        MockSharedPreferences prefs;
        StorageManager sm;
        AnimeTitle title;
        String episodeId;
        String titleId;
        String seasonId;
        String sourceA;
        String sourceB;
    }

    private static Fixture fixture() throws Exception {
        Fixture f = new Fixture();
        f.prefs = new MockSharedPreferences();
        f.prefs.putRaw("library_migrated_v1", Boolean.TRUE);
        f.sm = new StorageManager(new SharedPreferencesPrefStore(f.prefs));
        f.titleId = ModelIds.legacyTitleId("animakima", "/pages/a/");
        f.title = new AnimeTitle(f.titleId, "T");
        f.title.userState = new TitleUserState(f.titleId);
        f.title.userState.inLibrary = true;
        f.title.userState.watchStatus = Models.WatchStatus.WATCHING;
        f.seasonId = ModelIds.seasonId(f.titleId, "1");
        AnimeSeason season = new AnimeSeason(f.seasonId, f.titleId, SeasonKind.SEASON, "1");
        season.number = 1;
        f.title.seasons.add(season);
        f.sourceA = ModelIds.sourceEntryId(f.titleId, "animakima", "");
        f.sourceB = ModelIds.sourceEntryId(f.titleId, "animego", "");
        AnimeSourceEntry a = new AnimeSourceEntry(f.sourceA, f.titleId, f.seasonId,
                "animakima", "", "/pages/a/");
        AnimeSourceEntry b = new AnimeSourceEntry(f.sourceB, f.titleId, f.seasonId,
                "animego", "", "/pages/b/");
        a.episodeSids.add("501");
        b.episodeSids.add("555");
        f.title.sourceEntries.add(a);
        f.title.sourceEntries.add(b);
        f.episodeId = ModelIds.episodeId(f.seasonId, 1);
        AnimeEpisode episode = new AnimeEpisode(f.episodeId, f.seasonId, 1);
        episode.label = "Серия 1";
        episode.sourceRefs.add(new AnimeEpisodeRef(f.sourceA, "501", true));
        episode.sourceRefs.add(new AnimeEpisodeRef(f.sourceB, "555", true));
        season.episodes.add(episode);

        JSONObject titles = new JSONObject().put("schema", 1)
                .put("titles", new JSONArray().put(TitleCodec.encode(f.title)))
                .put("aliasMap", new JSONObject());
        JSONObject progress = new JSONObject().put("schema", 1)
                .put("titleStates", new JSONArray().put(UserStateCodec.encodeTitleUserState(f.title.userState)))
                .put("episodeStates", new JSONArray())
                .put("canonicalProgress", new JSONArray());
        if (!f.sm.commitMigration(titles, progress, new JSONObject())) throw new Exception("commit fixture failed");
        return f;
    }

    private static SharedPreferencesPrefStore store(Fixture f) {
        return new SharedPreferencesPrefStore(f.prefs);
    }

    private static Models.Anime anime(Fixture f, boolean alternative) {
        Models.Anime a = new Models.Anime();
        a.url = alternative ? "/pages/b/" : "/pages/a/";
        a.title = "T";
        a.source = alternative ? "animego" : "animakima";
        a.season = "1";
        return a;
    }

    private static EpisodeUserState state(Fixture f, String sourceEntryId, String sid,
                                          long pos, long dur, boolean watched, long ts) {
        EpisodeUserState state = new EpisodeUserState(f.episodeId, sourceEntryId, sid);
        state.positionMs = pos;
        state.durationMs = dur;
        state.watched = watched;
        state.updatedTs = ts;
        return state;
    }

    private static void seed(Fixture f, EpisodeUserState... states) throws Exception {
        JSONObject progress = f.sm.readProgress();
        JSONArray array = new JSONArray();
        for (EpisodeUserState state : states) array.put(UserStateCodec.encodeEpisodeUserState(state));
        progress.put("episodeStates", array);
        if (!f.sm.commitProgress(progress)) throw new Exception("seed failed");
    }

    private static EpisodeUserState findState(Fixture f, String sourceEntryId, String sid) throws Exception {
        for (EpisodeUserState state : f.sm.readEpisodeStates()) {
            if (sourceEntryId.equals(state.sourceEntryId) && sid.equals(state.sid)) return state;
        }
        return null;
    }

    private static CanonicalProgress canonical(Fixture f) throws Exception {
        JSONArray array = f.sm.readProgress().optJSONArray("canonicalProgress");
        if (array == null) return null;
        for (int i = 0; i < array.length(); i++) {
            CanonicalProgress progress = CanonicalProgress.fromJson(array.getJSONObject(i));
            if (f.episodeId.equals(progress.episodeId)) return progress;
        }
        return null;
    }

    private static int canonicalCount(Fixture f) throws Exception {
        JSONArray array = f.sm.readProgress().optJSONArray("canonicalProgress");
        return array == null ? 0 : array.length();
    }

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static void testPlayerSwitchAndPerSourcePositions() throws Exception {
        Fixture f = fixture();
        seed(f, state(f, f.sourceA, "501", 1000, 100000, true, 100));
        ProgressSynchronizer.PlayerResult result = ProgressSynchronizer.syncPlayer(
                store(f), anime(f, true), "555");
        check("switch: confirmed player mapping resolved", result.found && !result.unmapped);
        check("switch: watched visible through canonical aggregate", result.canonical != null && result.canonical.watched);
        check("switch: canonical episode id retained", f.episodeId.equals(result.episodeId));
        List<Models.LibraryEntry> library = StoreFacade.library(f.prefs);
        check("switch: alternative source sees watched projection", library.size() == 1
                && library.get(0).watchedSids.contains("555"));
        check("switch: no position is invented for missing source", findState(f, f.sourceB, "555") == null);

        seed(f,
                state(f, f.sourceA, "501", 1000, 100000, true, 100),
                state(f, f.sourceB, "555", 5000, 200000, true, 200));
        result = ProgressSynchronizer.syncPlayer(store(f), anime(f, true), "555");
        EpisodeUserState a = findState(f, f.sourceA, "501");
        EpisodeUserState b = findState(f, f.sourceB, "555");
        check("positions: A position remains per-source", a.positionMs == 1000 && a.durationMs == 100000);
        check("positions: B position remains per-source", b.positionMs == 5000 && b.durationMs == 200000);
        check("positions: canonical JSON has no position/duration",
                !canonical(f).toJson().toString().contains("positionMs")
                        && !canonical(f).toJson().toString().contains("durationMs"));
        check("switch: repeated sync has one canonical entry", canonicalCount(f) == 1);
        check("switch: repeated sync has no duplicate bindings", f.sm.readEpisodeStates().size() == 2);
    }

    private static void testWatchedConflictAndIdempotence() throws Exception {
        Fixture f = fixture();
        seed(f,
                state(f, f.sourceA, "501", 1000, 100000, true, 100),
                state(f, f.sourceB, "555", 5000, 200000, false, 200));
        ProgressSynchronizer.syncPlayer(store(f), anime(f, true), "555");
        CanonicalProgress conflict = canonical(f);
        check("conflict: watched disagreement is explicit", conflict.conflict
                && conflict.conflictFields.contains("watched"));
        check("conflict: both source snapshots preserved", conflict.conflictStates.size() == 2);
        check("conflict: source watched values are not silently overwritten",
                findState(f, f.sourceA, "501").watched && !findState(f, f.sourceB, "555").watched);
        List<Models.LibraryEntry> library = StoreFacade.library(f.prefs);
        check("conflict: no silent watched winner projected to B", library.size() == 1
                && !library.get(0).watchedSids.contains("555"));
        int snapshots = conflict.conflictStates.size();
        ProgressSynchronizer.Result again = ProgressSynchronizer.start(store(f));
        check("conflict: repeated startup sync is a no-op", again.success && !again.changed);
        check("conflict: repeated sync does not duplicate snapshots",
                canonical(f).conflictStates.size() == snapshots);
        check("conflict: repeated sync does not duplicate canonical entries", canonicalCount(f) == 1);
    }

    private static void testStartupAndInactiveStructure() throws Exception {
        Fixture f = fixture();
        seed(f, state(f, f.sourceA, "501", 1000, 100000, true, 100));
        ProgressSynchronizer.Result first = ProgressSynchronizer.start(store(f));
        check("startup: committed titles synchronized", first.success && first.titlesSynchronized == 1);
        check("startup: canonical watched created", canonical(f) != null && canonical(f).watched);
        ProgressSynchronizer.Result second = ProgressSynchronizer.start(store(f));
        check("startup: repeated start is idempotent", second.success && !second.changed);
        check("startup: no duplicate canonical entries", canonicalCount(f) == 1);
        check("startup: no duplicate source states", f.sm.readEpisodeStates().size() == 1);

        InMemoryPrefStore inactive = new InMemoryPrefStore();
        ProgressSynchronizer.Result skipped = ProgressSynchronizer.start(inactive);
        check("startup: inactive structure is skipped safely", skipped.skipped && skipped.success);
        check("startup: inactive structure is not written", inactive.getString(StorageManager.KEY_PROGRESS, null) == null);

        Fixture disabled = fixture();
        seed(disabled, state(disabled, disabled.sourceA, "501", 1000, 100000, true, 100));
        FeatureFlags.setEnabled(store(disabled), FeatureFlags.NEW_MODEL, false);
        String before = disabled.sm.readProgress().toString();
        ProgressSynchronizer.Result flagSkipped = ProgressSynchronizer.start(store(disabled));
        check("startup: disabled feature flag is respected", flagSkipped.skipped);
        check("startup: disabled flag does not write progress", before.equals(disabled.sm.readProgress().toString()));
    }

    private static void testFacadeWritePreservesCanonicalProgress() throws Exception {
        Fixture f = fixture();
        seed(f, state(f, f.sourceA, "501", 1000, 100000, true, 100));
        ProgressSynchronizer.start(store(f));
        Models.Anime b = anime(f, true);
        StoreFacade.recordWatch(f.prefs, b, "555", "Серия 1", 0);
        StoreFacade.markEpisodeWatched(f.prefs, b, "555", 0, true);
        StoreFacade.recordPosition(f.prefs, b.url, 7000, 200000);
        check("facade: canonicalProgress survives legacy writes", canonical(f) != null && canonical(f).watched);
        EpisodeUserState bState = findState(f, f.sourceB, "555");
        check("facade: legacy write uses confirmed canonical episode id", bState != null
                && f.episodeId.equals(bState.episodeId));
        check("facade: alternative position remains independent", bState.positionMs == 7000
                && bState.durationMs == 200000 && findState(f, f.sourceA, "501").positionMs == 1000);
        JSONObject titles = f.sm.readTitles();
        check("facade: alternative URL does not duplicate title", titles.getJSONArray("titles").length() == 1);
        AnimeTitle decoded = TitleCodec.decode(titles.getJSONArray("titles").getJSONObject(0));
        check("facade: alternative URL reuses existing source entry", decoded.sourceEntries.size() == 2);
    }

    private static void testBackupPreservesCanonicalProgress() throws Exception {
        Fixture f = fixture();
        seed(f, state(f, f.sourceA, "501", 1000, 100000, true, 100));
        ProgressSynchronizer.start(store(f));
        Field field = Store.class.getDeclaredField("prefs");
        field.setAccessible(true);
        field.set(null, f.prefs);
        JSONObject backup = StoreFacade.exportBackupV2(f.prefs);
        check("backup: canonical progress exported", backup.getJSONObject("progress")
                .getJSONArray("canonicalProgress").length() == 1);
        MockSharedPreferences target = new MockSharedPreferences();
        StoreFacade.importBackup(target, backup.toString());
        StorageManager targetSm = new StorageManager(new SharedPreferencesPrefStore(target));
        JSONArray canonical = targetSm.readProgress().optJSONArray("canonicalProgress");
        check("backup: canonical progress survives v2 roundtrip", canonical != null && canonical.length() == 1);
    }
}
