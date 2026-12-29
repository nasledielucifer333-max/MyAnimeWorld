package com.myanimeworld.app.library;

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
import com.myanimeworld.app.progress.UnifiedProgressService;
import com.myanimeworld.app.storage.InMemoryPrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Plain-JVM tests for deterministic library querying and canonical row projection. */
public final class LibraryQueryTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testSearchByTitleAndAlias();
        testSorting();
        testStatusFilters();
        testExplicitStatusOnly();
        testEmptyLibrary();
        testLegacyProgressAndNext();
        testCanonicalProgressAndPlayback();
        testPerSourceActivityOverridesStaleLegacy();
        testDeterministicRepeat();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static Models.LibraryEntry entry(String title, String status, long added,
                                             long activity, int watched, int total) {
        Models.LibraryEntry e = new Models.LibraryEntry();
        e.url = "/pages/" + title + "/";
        e.title = title;
        e.watchStatus = status;
        e.addedTs = added;
        e.updatedTs = activity;
        e.lastWatchTs = activity;
        e.watchedCount = watched;
        e.totalEpisodesKnown = total;
        return e;
    }

    private static void testSearchByTitleAndAlias() {
        List<Models.LibraryEntry> input = new ArrayList<Models.LibraryEntry>();
        input.add(entry("Alpha", Models.WatchStatus.WATCHING, 1, 1, 0, 10));
        input.add(entry("Beta", Models.WatchStatus.PLANNED, 2, 2, 0, 10));
        List<Models.LibraryEntry> result = LibraryQuery.query(input, "  alpha  ", null,
                LibraryQuery.SORT_TITLE);
        check("search: case-insensitive title and trimmed query", result.size() == 1
                && "Alpha".equals(result.get(0).title));
        check("search: empty result is not an error", LibraryQuery.query(input, "missing", null,
                LibraryQuery.SORT_TITLE).isEmpty());

        Fixture f = new Fixture();
        TitleFixture title = addTitle(f, "canonical", Models.WatchStatus.WATCHING, 1, false);
        title.title.canonicalTitle = "Canonical name";
        title.title.altNames.add("Alternative name");
        try {
            commit(f);
            List<LibraryQuery.Row> rows = LibraryQuery.fromSnapshot(snapshot(f), f.progress);
            check("search: canonical alias is searchable", LibraryQuery.apply(rows, "alternative",
                    null, LibraryQuery.SORT_TITLE).size() == 1);
        } catch (Exception e) {
            check("search: canonical alias is searchable", false);
        }
    }

    private static void testSorting() {
        List<Models.LibraryEntry> input = new ArrayList<Models.LibraryEntry>();
        Models.LibraryEntry beta = entry("beta", Models.WatchStatus.WATCHING, 20, 100, 1, 10);
        Models.LibraryEntry alpha = entry("Alpha", Models.WatchStatus.WATCHING, 10, 300, 2, 10);
        Models.LibraryEntry gamma = entry("Gamma", Models.WatchStatus.WATCHING, 30, 200, 3, 10);
        input.add(beta); input.add(alpha); input.add(gamma);
        check("sort: title ascending", titles(LibraryQuery.query(input, "", null,
                LibraryQuery.SORT_TITLE)).equals("Alpha,beta,Gamma"));
        check("sort: added descending", titles(LibraryQuery.query(input, "", null,
                LibraryQuery.SORT_ADDED)).equals("Gamma,beta,Alpha"));
        check("sort: viewing activity descending", titles(LibraryQuery.query(input, "", null,
                LibraryQuery.SORT_ACTIVITY)).equals("Alpha,Gamma,beta"));
        check("sort: legacy updated key remains compatible", titles(LibraryQuery.query(input, "", null,
                LibraryQuery.SORT_UPDATED)).equals("Alpha,Gamma,beta"));
        List<Models.LibraryEntry> tied = new ArrayList<Models.LibraryEntry>();
        tied.add(entry("Same", Models.WatchStatus.WATCHING, 1, 50, 0, 1));
        tied.add(entry("Same", Models.WatchStatus.WATCHING, 1, 50, 0, 1));
        tied.get(0).url = "/z"; tied.get(1).url = "/a";
        List<Models.LibraryEntry> sorted = LibraryQuery.query(tied, "", null, LibraryQuery.SORT_TITLE);
        check("sort: deterministic tie-break", "/a".equals(sorted.get(0).url)
                && "/z".equals(sorted.get(1).url));
    }

    private static void testStatusFilters() {
        List<Models.LibraryEntry> input = new ArrayList<Models.LibraryEntry>();
        String[] statuses = {Models.WatchStatus.WATCHING, Models.WatchStatus.PLANNED,
                Models.WatchStatus.COMPLETED, Models.WatchStatus.ON_HOLD};
        for (int i = 0; i < statuses.length; i++) {
            input.add(entry("Title" + i, statuses[i], i + 1, i + 1, 0, 1));
        }
        for (String status : statuses) {
            List<Models.LibraryEntry> result = LibraryQuery.query(input, "", status,
                    LibraryQuery.SORT_TITLE);
            check("filter: " + status, result.size() == 1 && status.equals(result.get(0).watchStatus));
        }
        check("filter: all statuses includes every row", LibraryQuery.query(input, "", null,
                LibraryQuery.SORT_TITLE).size() == 4);
        check("filter: unknown status is empty", LibraryQuery.query(input, "", "unknown",
                LibraryQuery.SORT_TITLE).isEmpty());
    }

    private static void testExplicitStatusOnly() {
        List<Models.LibraryEntry> input = new ArrayList<Models.LibraryEntry>();
        input.add(entry("Watching", Models.WatchStatus.WATCHING, 1, 1, 0, 1));
        input.add(entry("Planned", Models.WatchStatus.PLANNED, 2, 2, 0, 1));
        input.add(entry("Implicit", Models.WatchStatus.NONE, 3, 3, 0, 1));
        input.add(entry("NullStatus", null, 4, 4, 0, 1));
        input.add(entry("EmptyStatus", "", 5, 5, 0, 1));
        List<LibraryQuery.Row> rows = LibraryQuery.fromEntries(input);
        List<LibraryQuery.Row> filtered = LibraryQuery.explicitStatusOnly(rows);
        check("main library: implicit statuses are hidden", filtered.size() == 2
                && Models.WatchStatus.WATCHING.equals(filtered.get(0).entry.watchStatus)
                && Models.WatchStatus.PLANNED.equals(filtered.get(1).entry.watchStatus));
        check("main library: filtering does not mutate source rows", rows.size() == input.size());
        check("main library: null input is empty", LibraryQuery.explicitStatusOnly(null).isEmpty());
    }

    private static void testEmptyLibrary() {
        check("empty: null input", LibraryQuery.query(null, "", null,
                LibraryQuery.SORT_TITLE).isEmpty());
        check("empty: empty input", LibraryQuery.query(new ArrayList<Models.LibraryEntry>(), "",
                null, LibraryQuery.SORT_TITLE).isEmpty());
        try {
            Fixture f = new Fixture();
            commit(f);
            check("empty: canonical snapshot", LibraryQuery.fromSnapshot(snapshot(f), f.progress).isEmpty());
        } catch (Exception e) {
            check("empty: canonical snapshot", false);
        }
    }

    private static void testLegacyProgressAndNext() {
        Models.LibraryEntry e = entry("Legacy", Models.WatchStatus.WATCHING, 1, 100, 1, 3);
        e.lastEpIndex = 0;
        e.lastEpLabel = "Серия 1";
        e.lastSid = "source-1";
        List<LibraryQuery.Row> rows = LibraryQuery.fromEntries(java.util.Collections.singletonList(e));
        LibraryQuery.Row row = rows.get(0);
        check("progress: legacy watched/total/percent", row.watchedCount == 1
                && row.totalEpisodes == 3 && row.progressPercent == 33);
        check("progress: legacy last and next labels", "Серия 1".equals(row.lastEpisodeLabel)
                && "Серия 2".equals(row.nextEpisodeLabel));
        check("progress: legacy playback uses sid and does not pass a source index",
                row.playback != null && row.playback.available && "source-1".equals(row.playback.sid)
                        && row.playback.index == -1);
    }

    private static void testCanonicalProgressAndPlayback() throws Exception {
        Fixture f = new Fixture();
        TitleFixture title = addTitle(f, "canonicalProgress", Models.WatchStatus.WATCHING, 3, true);
        commit(f);
        write(f, title, 1, false, true, 1000, 2000, 100);
        write(f, title, 1, true, true, 3000, 4000, 200);
        write(f, title, 2, true, false, 5000, 6000, 300);

        List<LibraryQuery.Row> rows = LibraryQuery.fromSnapshot(snapshot(f), f.progress);
        check("canonical: one library row", rows.size() == 1);
        LibraryQuery.Row row = rows.get(0);
        check("canonical: duplicate source watched is not double counted", row.watchedCount == 1
                && row.totalEpisodes == 3 && row.progressPercent == 33);
        check("canonical: latest per-source activity wins over empty legacy projection",
                title.episode(2).id.equals(row.lastEpisodeId)
                        && "Серия 2".equals(row.lastEpisodeLabel));
        check("canonical: unwatched current episode is the next/continue episode",
                title.episode(2).id.equals(row.nextEpisodeId));
        check("canonical: playback keeps sid and lets PlayerActivity resolve its index",
                row.playback != null && row.playback.available
                        && "b-2".equals(row.playback.sid) && row.playback.index == -1);

        write(f, title, 2, true, true, 5000, 6000, 400);
        row = LibraryQuery.fromSnapshot(snapshot(f), f.progress).get(0);
        check("canonical: watched transition keeps conflict explicit", row.conflict
                && title.episode(2).id.equals(row.nextEpisodeId));
        f.progress.resolveWatchedConflict(title.title, title.episode(2).id, true);
        row = LibraryQuery.fromSnapshot(snapshot(f), f.progress).get(0);
        check("canonical: resolved watched episode advances next episode", row.watchedCount == 2
                && title.episode(3).id.equals(row.nextEpisodeId)
                && "Серия 3".equals(row.nextEpisodeLabel));
    }

    private static void testPerSourceActivityOverridesStaleLegacy() throws Exception {
        Fixture f = new Fixture();
        TitleFixture title = addTitle(f, "staleLegacy", Models.WatchStatus.WATCHING, 2, true);
        commit(f);
        write(f, title, 1, false, true, 1000, 2000, 100);
        write(f, title, 2, true, false, 3000, 4000, 200);
        title.title.userState.lastEpisodeId = title.episode(1).id;
        title.title.userState.lastWatchTs = 1000;
        title.title.userState.updatedTs = 1000;
        commit(f);
        LibraryQuery.Row row = LibraryQuery.fromSnapshot(snapshot(f), f.progress).get(0);
        check("progress: newest per-source activity beats stale legacy projection",
                title.episode(2).id.equals(row.lastEpisodeId) && row.activityTs == 200);
    }

    private static void testDeterministicRepeat() throws Exception {
        Fixture f = new Fixture();
        TitleFixture title = addTitle(f, "repeat", Models.WatchStatus.WATCHING, 2, true);
        commit(f);
        write(f, title, 1, false, true, 1000, 2000, 100);
        write(f, title, 2, true, false, 3000, 4000, 200);
        List<LibraryQuery.Row> first = LibraryQuery.fromSnapshot(snapshot(f), f.progress);
        List<LibraryQuery.Row> second = LibraryQuery.fromSnapshot(snapshot(f), f.progress);
        check("repeat: stable row and episode projection", first.size() == 1 && second.size() == 1
                && first.get(0).lastEpisodeId.equals(second.get(0).lastEpisodeId)
                && first.get(0).nextEpisodeId.equals(second.get(0).nextEpisodeId)
                && first.get(0).playback.sid.equals(second.get(0).playback.sid));
    }

    private static String titles(List<Models.LibraryEntry> input) {
        StringBuilder out = new StringBuilder();
        for (Models.LibraryEntry e : input) {
            if (out.length() > 0) out.append(',');
            out.append(e.title);
        }
        return out.toString();
    }

    private static final class Fixture {
        InMemoryPrefStore store = new InMemoryPrefStore();
        StorageManager storage = new StorageManager(store);
        UnifiedProgressService progress = new UnifiedProgressService(storage);
        final List<AnimeTitle> titles = new ArrayList<AnimeTitle>();
    }

    private static final class TitleFixture {
        AnimeTitle title;
        AnimeSeason season;
        String sourceA;
        String sourceB;

        AnimeEpisode episode(int number) { return season.episodes.get(number - 1); }
        String sidA(int number) { return "a-" + number; }
        String sidB(int number) { return "b-" + number; }
    }

    private static TitleFixture addTitle(Fixture f, String key, String status,
                                         int episodeCount, boolean alternative) {
        String url = "/pages/" + key + "/";
        String titleId = ModelIds.legacyTitleId("animakima", url);
        AnimeTitle title = new AnimeTitle(titleId, "Title " + key);
        title.userState = new TitleUserState(titleId);
        title.userState.inLibrary = true;
        title.userState.watchStatus = status;
        title.userState.addedTs = 10;
        title.userState.updatedTs = 10;
        String seasonId = ModelIds.seasonId(titleId, "1");
        AnimeSeason season = new AnimeSeason(seasonId, titleId, SeasonKind.SEASON, "1");
        season.number = 1;
        title.seasons.add(season);
        String sourceA = ModelIds.sourceEntryId(titleId, "animakima", "");
        AnimeSourceEntry a = new AnimeSourceEntry(sourceA, titleId, seasonId,
                "animakima", "", url);
        title.sourceEntries.add(a);
        String sourceB = "";
        if (alternative) {
            sourceB = ModelIds.sourceEntryId(titleId, "animego", "");
            AnimeSourceEntry b = new AnimeSourceEntry(sourceB, titleId, seasonId,
                    "animego", "", "/pages/" + key + "-alt/");
            title.sourceEntries.add(b);
        }
        for (int n = 1; n <= episodeCount; n++) {
            a.episodeSids.add("a-" + n);
            AnimeEpisode episode = new AnimeEpisode(ModelIds.episodeId(seasonId, n), seasonId, n);
            episode.label = "Серия " + n;
            AnimeEpisodeRef ar = new AnimeEpisodeRef(sourceA, "a-" + n, true);
            ar.label = episode.label;
            ar.sourceIndex = n - 1;
            episode.sourceRefs.add(ar);
            if (alternative) {
                String sourceBId = sourceB;
                AnimeSourceEntry b = title.findSourceEntryById(sourceBId);
                b.episodeSids.add("b-" + n);
                AnimeEpisodeRef br = new AnimeEpisodeRef(sourceBId, "b-" + n, true);
                br.label = episode.label;
                br.sourceIndex = n == 2 ? 7 : n - 1;
                episode.sourceRefs.add(br);
            }
            season.episodes.add(episode);
        }
        TitleFixture out = new TitleFixture();
        out.title = title;
        out.season = season;
        out.sourceA = sourceA;
        out.sourceB = sourceB;
        f.titles.add(title);
        return out;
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

    private static StoreFacade.HomeSnapshot snapshot(Fixture f) {
        return StoreFacade.homeFrom(f.store);
    }

    private static void write(Fixture f, TitleFixture fixture, int episodeNumber,
                              boolean alternative, boolean watched, long pos, long dur,
                              long ts) throws Exception {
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
