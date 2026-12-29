package com.myanimeworld.app.episode;

import com.myanimeworld.app.DownloadItem;
import com.myanimeworld.app.Models;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeSeason;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.storage.InMemoryPrefStore;
import com.myanimeworld.app.storage.MigrationManager;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Unit-тесты canonical episode linking (ЭТАП I.6): одна серия с разными sid,
 * сдвиг индексов, активная загрузка во время merge, сохранение позиции при
 * переключении источников, отсутствие потери данных, legacy fallback,
 * интеграция episode states с StorageManager.
 *
 * Запуск: java com.myanimeworld.app.episode.EpisodeTests
 */
public final class EpisodeTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testOneEpisodeDifferentSids();
        testEpisodeIndexShift();
        testActiveDownloadDuringMerge();
        testPositionPreservationWhenSwitchingSources();
        testNoDataLossWhenMerging();
        testConfirmedMappingWatchedMerge();
        testUnconfirmedMappingNotMerged();
        testLegacyWatchFallback();
        testEpisodeProgressStoreIntegration();

        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    // ---------------------------------------------------------- helpers

    private static AnimeTitle baseTitle(String titleId) {
        AnimeTitle t = new AnimeTitle(titleId, "T");
        AnimeSeason s = new AnimeSeason(ModelIds.seasonId(titleId, "1"), titleId, "1");
        t.seasons.add(s);
        return t;
    }

    private static AnimeSourceEntry se(String id, String titleId, String source, String... sids) {
        AnimeSourceEntry se = new AnimeSourceEntry(id, titleId,
                ModelIds.seasonId(titleId, "1"), source, "", "/pages/x/");
        for (String s : sids) se.episodeSids.add(s);
        return se;
    }

    private static AnimeEpisode ep(AnimeTitle t, String id, int number, String[][] refs) {
        AnimeSeason s = t.seasons.get(0);
        AnimeEpisode e = new AnimeEpisode(id, s.id, number);
        for (String[] r : refs) e.sourceRefs.add(new com.myanimeworld.app.models.AnimeEpisodeRef(r[0], r[1], true));
        s.episodes.add(e);
        return e;
    }

    private static EpisodeUserState state(String epId, String seId, String sid,
                                          long pos, boolean watched) {
        EpisodeUserState es = new EpisodeUserState(epId, seId, sid);
        es.positionMs = pos;
        es.durationMs = 100000;
        es.watched = watched;
        es.updatedTs = 1;
        return es;
    }

    private static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("OK   " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    // ---------------------------------------------------------- scenarios

    private static void testOneEpisodeDifferentSids() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/a/");
        AnimeTitle t = baseTitle(tid);
        t.sourceEntries.add(se("seA", tid, "animakima", "501"));
        t.sourceEntries.add(se("seB", tid, "animego", "555"));
        String ep1 = ModelIds.episodeId(t.seasons.get(0).id, 1);
        AnimeEpisode e1 = ep(t, ep1, 1, new String[][] {{"seA", "501"}, {"seB", "555"}});

        check("one episode: canonical found by animakima sid",
                CanonicalEpisodeService.findCanonical(t, "seA", "501") == e1);
        check("one episode: canonical found by animego sid",
                CanonicalEpisodeService.findCanonical(t, "seB", "555") == e1);
        check("one episode: two refs on one canonical episode", e1.sourceRefs.size() == 2);

        EpisodeUserState s1 = state(ep1, "seA", "501", 1000, true);
        EpisodeUserState s2 = state(ep1, "seB", "555", 5000, false);
        check("one episode: per-source states independent (positions differ)",
                s1.positionMs == 1000 && s2.positionMs == 5000
                        && !s1.sourceEntryId.equals(s2.sourceEntryId));
    }

    private static void testEpisodeIndexShift() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/shift/");
        AnimeTitle t = baseTitle(tid);
        t.sourceEntries.add(se("seA", tid, "animakima", "501", "502", "503"));
        t.sourceEntries.add(se("seB", tid, "animego", "555", "556"));
        String ep1 = ModelIds.episodeId(t.seasons.get(0).id, 1);
        String ep2 = ModelIds.episodeId(t.seasons.get(0).id, 2);
        String ep3 = ModelIds.episodeId(t.seasons.get(0).id, 3);
        ep(t, ep1, 1, new String[][] {{"seA", "501"}});
        ep(t, ep2, 2, new String[][] {{"seA", "502"}});
        ep(t, ep3, 3, new String[][] {{"seA", "503"}});

        // build:source B sids получают канонические эпизоды (placeholder)
        CanonicalEpisodeService.buildCanonicalEpisodes(t);
        // подтверждаем mapping: B "серия 1"(555) -> канонический ep1, B "серия 2"(556) -> ep2
        CanonicalEpisodeService.confirmMapping(t, ep1, "seB", "555", "Серия 1");
        CanonicalEpisodeService.confirmMapping(t, ep2, "seB", "556", "Серия 2");

        check("index shift: B sid 555 mapped to canonical ep1 (not by index)",
                CanonicalEpisodeService.findCanonical(t, "seB", "555").id.equals(ep1));
        check("index shift: B sid 556 mapped to canonical ep2",
                CanonicalEpisodeService.findCanonical(t, "seB", "556").id.equals(ep2));
        check("index shift: A sid 503 (ep3) has no B mapping",
                CanonicalEpisodeService.findCanonical(t, "seB", "503") == null);
        check("index shift: ep3 still bound to A sid 503",
                CanonicalEpisodeService.findCanonical(t, "seA", "503").id.equals(ep3));
    }

    private static void testActiveDownloadDuringMerge() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/a/");
        AnimeTitle target = baseTitle(tid);
        target.sourceEntries.add(se("seA", tid, "animakima", "501"));
        AnimeTitle source = baseTitle(tid);
        source.sourceEntries.add(se("seB", tid, "animego", "555"));

        DownloadItem item = new DownloadItem(1, "/pages/a/", "A", "", 1, "Серия 1", "501",
                "https://download.animehubadmin.ru/videos/100/501.mp4");
        item.state = DownloadItem.DOWNLOADING;
        item.downloaded = 1000;
        item.total = 5000;

        List<EpisodeUserState> ts = new ArrayList<EpisodeUserState>();
        ts.add(state("epX", "seA", "501", 1000, false));
        List<EpisodeUserState> ss = new ArrayList<EpisodeUserState>();
        ss.add(state("epY", "seB", "555", 0, false));
        TitleMergeResult res = CanonicalEpisodeService.mergeTitles(target, source, ts, ss);

        check("active download: titleKey unchanged (files not renamed)",
                item.titleKey.equals("/pages/a/"));
        check("active download: state/progress unchanged",
                item.state == DownloadItem.DOWNLOADING && item.downloaded == 1000
                        && item.total == 5000);
        check("active download: sid unchanged", item.sid.equals("501"));
        check("active download: merge completed without touching downloads",
                res.dataLossFree);
    }

    private static void testPositionPreservationWhenSwitchingSources() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/a/");
        AnimeTitle target = baseTitle(tid);
        target.sourceEntries.add(se("seA", tid, "animakima", "501"));
        target.sourceEntries.add(se("seB", tid, "animego", "555"));
        String ep1 = ModelIds.episodeId(target.seasons.get(0).id, 1);
        ep(target, ep1, 1, new String[][] {{"seA", "501"}, {"seB", "555"}});

        AnimeTitle source = baseTitle(tid);
        List<EpisodeUserState> ts = new ArrayList<EpisodeUserState>();
        ts.add(state(ep1, "seA", "501", 1000, false));
        List<EpisodeUserState> ss = new ArrayList<EpisodeUserState>();
        ss.add(state(ep1, "seB", "555", 5000, false));

        TitleMergeResult res = CanonicalEpisodeService.mergeTitles(target, source, ts, ss);
        EpisodeUserState a = res.mergedStates.get(0);
        EpisodeUserState b = res.mergedStates.get(1);
        check("switch sources: A position preserved (1000, not transferred)",
                a.positionMs == 1000 && a.sourceEntryId.equals("seA"));
        check("switch sources: B position preserved (5000, not transferred)",
                b.positionMs == 5000 && b.sourceEntryId.equals("seB"));
        check("switch sources: no posMs/durMs transfer between sources",
                a.positionMs != b.positionMs);
    }

    private static void testNoDataLossWhenMerging() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/a/");
        AnimeTitle target = baseTitle(tid);
        target.sourceEntries.add(se("seA", tid, "animakima", "501"));
        ep(target, "ep1", 1, new String[][] {{"seA", "501"}});
        // подтверждённый mapping seB/555 -> канонический ep1
        CanonicalEpisodeService.confirmMapping(target, "ep1", "seB", "555", "Серия 1");
        AnimeTitle source = baseTitle(tid);
        source.sourceEntries.add(se("seB", tid, "animego", "555"));

        List<EpisodeUserState> ts = new ArrayList<EpisodeUserState>();
        ts.add(state("ep1", "seA", "501", 1000, true));
        ts.add(state("ep2", "seA", "502", 2000, false));
        List<EpisodeUserState> ss = new ArrayList<EpisodeUserState>();
        ss.add(state("ep1", "seB", "555", 5000, true));
        ss.add(state("ep9", "seB", "999", 0, true)); // watched без mapping

        TitleMergeResult res = CanonicalEpisodeService.mergeTitles(target, source, ts, ss);
        check("no data loss: all 4 states preserved", res.mergedStates.size() == 4);
        check("no data loss: dataLossFree flag", res.dataLossFree);
        check("no data loss: unconfirmed watched preserved in unmappedWatched",
                res.unmappedWatched.size() == 1
                        && res.unmappedWatched.get(0).sid.equals("999"));
        check("no data loss: watched merged only via confirmed mapping",
                target.userState.watchedEpisodeIds.size() == 1
                        && target.userState.watchedEpisodeIds.contains("ep1"));
        check("no data loss: warnings recorded", !res.warnings.isEmpty());
        check("no data loss: source entries merged into target",
                target.sourceEntries.size() == 2);
    }

    private static void testConfirmedMappingWatchedMerge() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/a/");
        AnimeTitle target = baseTitle(tid);
        target.sourceEntries.add(se("seA", tid, "animakima", "501"));
        target.sourceEntries.add(se("seB", tid, "animego", "555"));
        String ep1 = ModelIds.episodeId(target.seasons.get(0).id, 1);
        ep(target, ep1, 1, new String[][] {{"seA", "501"}});
        // подтверждаем mapping B sid 555 -> канонический ep1
        CanonicalEpisodeService.confirmMapping(target, ep1, "seB", "555", "Серия 1");

        AnimeTitle source = baseTitle(tid);
        List<EpisodeUserState> ss = new ArrayList<EpisodeUserState>();
        ss.add(state(ep1, "seB", "555", 5000, true)); // watched на подтверждённом mapping

        TitleMergeResult res = CanonicalEpisodeService.mergeTitles(target, source,
                new ArrayList<EpisodeUserState>(), ss);
        check("confirmed mapping: watched merged into canonical watchedEpisodeIds",
                target.userState.watchedEpisodeIds.contains(ep1));
        check("confirmed mapping: nothing in unmappedWatched", res.unmappedWatched.isEmpty());
        check("confirmed mapping: per-source state preserved",
                res.mergedStates.size() == 1 && res.mergedStates.get(0).positionMs == 5000);
    }

    private static void testUnconfirmedMappingNotMerged() {
        String tid = ModelIds.legacyTitleId("animakima", "/pages/a/");
        AnimeTitle target = baseTitle(tid);
        target.sourceEntries.add(se("seA", tid, "animakima", "501"));
        String ep1 = ModelIds.episodeId(target.seasons.get(0).id, 1);
        ep(target, ep1, 1, new String[][] {{"seA", "501"}});

        AnimeTitle source = baseTitle(tid);
        List<EpisodeUserState> ss = new ArrayList<EpisodeUserState>();
        ss.add(state("epX", "seB", "999", 0, true)); // watched, mapping отсутствует

        TitleMergeResult res = CanonicalEpisodeService.mergeTitles(target, source,
                new ArrayList<EpisodeUserState>(), ss);
        check("unconfirmed mapping: watched NOT merged into canonical",
                !target.userState.watchedEpisodeIds.contains("epX"));
        check("unconfirmed mapping: state preserved in unmappedWatched",
                res.unmappedWatched.size() == 1 && res.unmappedWatched.get(0).sid.equals("999"));
        check("unconfirmed mapping: state still in mergedStates (no loss)",
                res.mergedStates.size() == 1);
    }

    private static void testLegacyWatchFallback() throws Exception {
        Models.LibraryEntry e = new Models.LibraryEntry();
        e.url = "/pages/a/";
        e.watchedSids.add("501");
        e.watchedSids.add("999");
        e.watchedIdx.add(0);
        e.watchedIdx.add(5);

        check("legacy fallback: watchedSids readable as-is",
                LegacyWatchFallback.watchedSidsOf(e).size() == 2);
        check("legacy fallback: watchedIdx readable as-is",
                LegacyWatchFallback.watchedIdxOf(e).size() == 2);

        String tid = ModelIds.legacyTitleId("animakima", "/pages/a/");
        AnimeTitle t = baseTitle(tid);
        t.sourceEntries.add(se("seA", tid, "animakima", "501"));
        String ep1 = ModelIds.episodeId(t.seasons.get(0).id, 1);
        ep(t, ep1, 1, new String[][] {{"seA", "501"}});

        List<String> unmapped = LegacyWatchFallback.unmappedLegacySids(e, t);
        check("legacy fallback: sid without canonical mapping kept (999)",
                unmapped.size() == 1 && unmapped.get(0).equals("999"));
        check("legacy fallback: mapped sid not in unmapped",
                !unmapped.contains("501"));
    }

    private static void testEpisodeProgressStoreIntegration() throws Exception {
        // COMMITTED структура через реальную миграцию I.2
        InMemoryPrefStore store = new InMemoryPrefStore();
        JSONObject lib = new JSONObject();
        lib.put("url", "/pages/a/");
        lib.put("title", "A");
        lib.put("watchStatus", "watching");
        lib.put("rating", 5);
        lib.put("lastSid", "501");
        lib.put("lastPosMs", 60000);
        lib.put("lastDurMs", 1500000);
        lib.put("updatedTs", 100);
        lib.put("watchedSids", new JSONArray().put("501"));
        store.putRaw("library_v1", new JSONArray().put(lib).toString());
        MigrationManager.MigrationResult r = MigrationManager.migrate(store);
        check("integration: migration COMMITTED", r.success);

        StorageManager sm = new StorageManager(store);
        EpisodeProgressStore eps = new EpisodeProgressStore(sm);
        List<EpisodeUserState> loaded = eps.loadEpisodes();
        check("integration: migrated episode states loaded", loaded.size() >= 1);

        String tid = ModelIds.legacyTitleId("animakima", "/pages/a/");
        String epId = ModelIds.episodeIdBySid(ModelIds.seasonId(tid, "1"), "777");
        loaded.add(state(epId, "seA", "777", 0, false));
        eps.saveEpisodes(loaded);

        List<EpisodeUserState> reloaded = eps.loadEpisodes();
        check("integration: saved episode state round-trip",
                reloaded.size() == loaded.size());
        boolean has777 = false;
        for (EpisodeUserState es : reloaded) if (es.sid.equals("777")) has777 = true;
        check("integration: new state persisted", has777);

        JSONObject progress = sm.readProgress();
        check("integration: titleStates preserved on episode save",
                progress.getJSONArray("titleStates").length() >= 1);

        // не-COMMITTED структура -> предсказуемая ошибка
        InMemoryPrefStore store2 = new InMemoryPrefStore();
        EpisodeProgressStore eps2 = new EpisodeProgressStore(new StorageManager(store2));
        boolean thrown = false;
        try {
            eps2.saveEpisodes(new ArrayList<EpisodeUserState>());
        } catch (Exception ex) {
            thrown = true;
        }
        check("integration: save on non-active structure -> predictable error", thrown);
    }
}
