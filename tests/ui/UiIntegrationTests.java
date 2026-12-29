package com.myanimeworld.app.ui;

import com.myanimeworld.app.MockSharedPreferences;
import com.myanimeworld.app.Models;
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
import com.myanimeworld.app.progress.UnifiedProgressService;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;
import com.myanimeworld.app.storage.StorageManager;
import com.myanimeworld.app.sync.ProgressSynchronizer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** Plain-JVM integration tests for the facade APIs used by Library/Title/History UI. */
public final class UiIntegrationTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testLibraryAndTitleCanonicalProjection();
        testHistoryUsesCanonicalWatchedAndSourcePosition();
        testConflictDialogResolution();
        testUnwatchedConflictResolution();
        testConflictResolutionAtomicFailure();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static final class Fixture {
        MockSharedPreferences prefs;
        StorageManager sm;
        AnimeTitle title;
        String titleId;
        String seasonId;
        String episode1;
        String episode2;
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
        a.episodeSids.add("501"); a.episodeSids.add("502");
        b.episodeSids.add("555"); b.episodeSids.add("556");
        f.title.sourceEntries.add(a); f.title.sourceEntries.add(b);
        f.episode1 = ModelIds.episodeId(f.seasonId, 1);
        f.episode2 = ModelIds.episodeId(f.seasonId, 2);
        season.episodes.add(episode(f.seasonId, f.episode1, 1, f.sourceA, "501", f.sourceB, "555"));
        season.episodes.add(episode(f.seasonId, f.episode2, 2, f.sourceA, "502", f.sourceB, "556"));
        JSONObject titles = new JSONObject().put("schema", 1)
                .put("titles", new JSONArray().put(TitleCodec.encode(f.title)))
                .put("aliasMap", new JSONObject());
        JSONObject progress = new JSONObject().put("schema", 1)
                .put("titleStates", new JSONArray().put(UserStateCodec.encodeTitleUserState(f.title.userState)))
                .put("episodeStates", new JSONArray()).put("canonicalProgress", new JSONArray());
        if (!f.sm.commitMigration(titles, progress, new JSONObject())) throw new Exception("fixture commit failed");
        return f;
    }

    private static AnimeEpisode episode(String seasonId, String id, int number, String sourceA, String sidA,
                                        String sourceB, String sidB) {
        AnimeEpisode episode = new AnimeEpisode(id, seasonId, number);
        episode.label = "Серия " + number;
        episode.sourceRefs.add(new AnimeEpisodeRef(sourceA, sidA, true));
        episode.sourceRefs.add(new AnimeEpisodeRef(sourceB, sidB, true));
        return episode;
    }

    private static SharedPreferencesPrefStore store(Fixture f) {
        return new SharedPreferencesPrefStore(f.prefs);
    }

    private static Models.Anime animeB() {
        Models.Anime a = new Models.Anime();
        a.url = "/pages/b/"; a.title = "T"; a.source = "animego"; a.season = "1";
        return a;
    }

    private static EpisodeUserState state(Fixture f, String episodeId, String sourceEntryId,
                                          String sid, long pos, long dur, boolean watched, long ts) {
        EpisodeUserState state = new EpisodeUserState(episodeId, sourceEntryId, sid);
        state.positionMs = pos; state.durationMs = dur; state.watched = watched; state.updatedTs = ts;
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

    private static CanonicalProgress canonical(Fixture f, String episodeId) throws Exception {
        JSONArray array = f.sm.readProgress().optJSONArray("canonicalProgress");
        if (array == null) return null;
        for (int i = 0; i < array.length(); i++) {
            CanonicalProgress progress = CanonicalProgress.fromJson(array.getJSONObject(i));
            if (episodeId.equals(progress.episodeId)) return progress;
        }
        return null;
    }

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static void testLibraryAndTitleCanonicalProjection() throws Exception {
        Fixture f = fixture();
        seed(f,
                state(f, f.episode1, f.sourceA, "501", 1000, 100000, true, 100),
                state(f, f.episode1, f.sourceB, "555", 5000, 200000, true, 200),
                state(f, f.episode2, f.sourceA, "502", 2000, 100000, true, 300));
        ProgressSynchronizer.start(store(f));
        List<Models.LibraryEntry> library = StoreFacade.library(f.prefs);
        check("library: one canonical title", library.size() == 1);
        check("library: watched count is unique canonical episodes", library.get(0).watchedCount == 2);
        check("library: all confirmed source sids are projected",
                library.get(0).watchedSids.contains("501") && library.get(0).watchedSids.contains("555")
                        && library.get(0).watchedSids.contains("502") && library.get(0).watchedSids.contains("556"));
        check("title: watched visible on alternative source episode",
                StoreFacade.isEpisodeWatched(f.prefs, "/pages/b/", "555", 0));
        check("title: watched visible without a source-B state",
                StoreFacade.isEpisodeWatched(f.prefs, "/pages/b/", "556", 1));
        check("history: canonical index fallback works without sid",
                StoreFacade.isEpisodeWatched(f.prefs, "/pages/a/", "", 0));
        check("library: no duplicate canonical progress entries", canonical(f, f.episode1) != null
                && canonical(f, f.episode2) != null);
    }

    private static void testHistoryUsesCanonicalWatchedAndSourcePosition() throws Exception {
        Fixture f = fixture();
        seed(f, state(f, f.episode1, f.sourceA, "501", 1000, 100000, true, 100));
        ProgressSynchronizer.start(store(f));
        StoreFacade.recordWatch(f.prefs, animeB(), "555", "Серия 1", 0);
        StoreFacade.recordPosition(f.prefs, "/pages/b/", 7000, 200000);
        List<Models.HistoryEntry> history = StoreFacade.history(f.prefs);
        check("history: one canonical title row", history.size() == 1);
        Models.HistoryEntry row = history.get(0);
        check("history: latest source sid retained", "555".equals(row.sid));
        check("history: position remains source-B position", row.posMs == 7000 && row.durMs == 200000);
        check("history: watched comes from canonical projection",
                StoreFacade.isEpisodeWatched(f.prefs, row.url, row.sid, row.epIndex));
    }

    private static void testConflictDialogResolution() throws Exception {
        Fixture f = fixture();
        seed(f,
                state(f, f.episode1, f.sourceA, "501", 1000, 100000, true, 100),
                state(f, f.episode1, f.sourceB, "555", 5000, 200000, false, 200));
        ProgressSynchronizer.start(store(f));
        StoreFacade.ConflictInfo conflict = StoreFacade.conflictForUrl(f.prefs, "/pages/b/");
        check("dialog: conflict info is available", conflict != null
                && f.titleId.equals(conflict.titleId) && f.episode1.equals(conflict.episodeId));
        check("dialog: both candidates are preserved", conflict.progress.conflictStates.size() == 2);
        UnifiedProgressService.SyncResult resolved = ProgressSynchronizer.resolveWatchedConflict(
                store(f), conflict.titleId, conflict.episodeId, true);
        check("dialog: explicit watched resolution commits", resolved.changed);
        check("dialog: conflict cleared", !canonical(f, f.episode1).conflict
                && !canonical(f, f.episode1).conflictFields.contains("watched"));
        check("dialog: original snapshots retained", canonical(f, f.episode1).conflictStates.size() == 2);
        check("dialog: positions remain per-source", findState(f, f.sourceA, "501").positionMs == 1000
                && findState(f, f.sourceB, "555").positionMs == 5000);
        check("dialog: watched visible on both sources after resolution",
                StoreFacade.isEpisodeWatched(f.prefs, "/pages/a/", "501", 0)
                        && StoreFacade.isEpisodeWatched(f.prefs, "/pages/b/", "555", 0));
        check("dialog: conflict no longer offered", StoreFacade.conflictForUrl(f.prefs, "/pages/b/") == null);
        boolean rejected = false;
        try {
            ProgressSynchronizer.resolveWatchedConflict(store(f), conflict.titleId, conflict.episodeId, false);
        } catch (Exception expected) {
            rejected = true;
        }
        check("dialog: repeated resolution is rejected", rejected);
    }

    private static void testUnwatchedConflictResolution() throws Exception {
        Fixture f = fixture();
        seed(f,
                state(f, f.episode1, f.sourceA, "501", 1000, 100000, true, 100),
                state(f, f.episode1, f.sourceB, "555", 5000, 200000, false, 200));
        ProgressSynchronizer.start(store(f));
        StoreFacade.ConflictInfo conflict = StoreFacade.conflictForUrl(f.prefs, "/pages/b/");
        ProgressSynchronizer.resolveWatchedConflict(store(f), conflict.titleId, conflict.episodeId, false);
        check("unwatched dialog: canonical watched cleared", !canonical(f, f.episode1).watched);
        check("unwatched dialog: conflict cleared", !canonical(f, f.episode1).conflict);
        check("unwatched dialog: both source states cleared",
                !findState(f, f.sourceA, "501").watched && !findState(f, f.sourceB, "555").watched);
        check("unwatched dialog: positions preserved",
                findState(f, f.sourceA, "501").positionMs == 1000
                        && findState(f, f.sourceB, "555").positionMs == 5000);
        check("unwatched dialog: watched projection cleared on both sources",
                !StoreFacade.isEpisodeWatched(f.prefs, "/pages/a/", "501", 0)
                        && !StoreFacade.isEpisodeWatched(f.prefs, "/pages/b/", "555", 0));
    }

    private static void testConflictResolutionAtomicFailure() throws Exception {
        Fixture f = fixture();
        seed(f,
                state(f, f.episode1, f.sourceA, "501", 1000, 100000, true, 100),
                state(f, f.episode1, f.sourceB, "555", 5000, 200000, false, 200));
        ProgressSynchronizer.start(store(f));
        String before = f.sm.readProgress().toString();
        f.prefs.setFailNextCommits(1);
        boolean failed = false;
        try {
            ProgressSynchronizer.resolveWatchedConflict(store(f), f.titleId, f.episode1, true);
        } catch (Exception expected) {
            failed = true;
        }
        check("atomicity: resolution failure is reported", failed);
        check("atomicity: no partial source or canonical write", before.equals(f.sm.readProgress().toString()));
    }
}
