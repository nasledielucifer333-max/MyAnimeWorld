package com.myanimeworld.app.download;

import com.myanimeworld.app.DownloadItem;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSeason;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.models.SeasonKind;
import com.myanimeworld.app.progress.UnifiedProgressService;
import com.myanimeworld.app.storage.InMemoryPrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Plain-JVM tests for offline library, playback fallback and progress integration. */
public final class OfflinePlayerTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testLibraryProjectionAndAvailability();
        testLocalPlaybackDoesNotUseNetwork();
        testMissingFileFallsBackOnline();
        testFallbackDoesNotTransferOtherSourceProgress();
        testOfflineProgressUsesUnifiedService();
        testUnmappedProgressIsPreserved();
        testUnavailableAndInvalidFiles();
        testCancelledItemsCannotUseLocalPlayback();
        testCorruptLocalFileUsesOnlineFallback();
        testRemovedStaleItemsAreFiltered();
        testCancelledItemDoesNotUseOnlineFallback();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static final class Fixture {
        InMemoryPrefStore store;
        AnimeTitle title;
        AnimeSourceEntry sourceA;
        AnimeSourceEntry sourceB;
        AnimeEpisode episode;
        DownloadCore downloads;
    }

    private static Fixture fixture() throws Exception {
        Fixture f = new Fixture();
        f.store = new InMemoryPrefStore();
        StorageManager sm = new StorageManager(f.store);
        JSONObject titles = new JSONObject().put("schema", 1)
                .put("titles", new JSONArray()).put("aliasMap", new JSONObject());
        JSONObject progress = new JSONObject().put("schema", 1)
                .put("titleStates", new JSONArray()).put("episodeStates", new JSONArray())
                .put("canonicalProgress", new JSONArray());
        if (!sm.commitMigration(titles, progress, new JSONObject())) throw new Exception("migration failed");

        f.title = new AnimeTitle(ModelIds.legacyTitleId("animakima", "/pages/a/"), "T");
        AnimeSeason season = new AnimeSeason(ModelIds.seasonId(f.title.id, "1"), f.title.id,
                SeasonKind.SEASON, "1");
        season.number = 1;
        f.title.seasons.add(season);
        f.sourceA = new AnimeSourceEntry("seA", f.title.id, season.id,
                "animakima", "", "/pages/a/");
        f.sourceA.sourceKey = "a";
        f.sourceA.episodeSids.add("501");
        f.sourceB = new AnimeSourceEntry("seB", f.title.id, season.id,
                "animego", "", "/pages/b/");
        f.sourceB.sourceKey = "b";
        f.sourceB.episodeSids.add("555");
        f.title.sourceEntries.add(f.sourceA);
        f.title.sourceEntries.add(f.sourceB);
        f.episode = new AnimeEpisode(ModelIds.episodeId(season.id, 1), season.id, 1);
        f.episode.label = "Серия 1";
        AnimeEpisodeRef refA = new AnimeEpisodeRef("seA", "501", true);
        refA.sourceIndex = 0;
        AnimeEpisodeRef refB = new AnimeEpisodeRef("seB", "555", true);
        refB.sourceIndex = 0;
        f.episode.sourceRefs.add(refA);
        f.episode.sourceRefs.add(refB);
        season.episodes.add(f.episode);
        f.downloads = new DownloadCore(f.store);
        return f;
    }

    private static DownloadItem item(String titleKey, String sid, int episode) {
        DownloadItem item = new DownloadItem();
        item.titleKey = titleKey;
        item.titleName = "T";
        item.url = "https://example.test/media/" + sid + ".mp4";
        item.sid = sid;
        item.epIndex = episode;
        item.epLabel = "Серия " + episode;
        item.state = DownloadCore.QUEUED;
        item.total = -1;
        return item;
    }

    private static DownloadItem completed(Fixture f, DownloadItem item) throws Exception {
        DownloadItem added = f.downloads.enqueue(item);
        f.downloads.start(added.id);
        f.downloads.complete(added.id, 100, 100);
        return added;
    }

    private static File videoFile() throws Exception {
        File file = File.createTempFile("offline-player-", ".mp4");
        FileOutputStream out = new FileOutputStream(file);
        out.write(new byte[100]);
        out.close();
        file.deleteOnExit();
        return file;
    }

    private static File missingFile() {
        return new File(System.getProperty("java.io.tmpdir"),
                "offline-player-missing-" + System.nanoTime() + ".mp4");
    }

    private static OfflinePlayer.FileLocator locator(final Map<Integer, File> files) {
        return new OfflinePlayer.FileLocator() {
            @Override public File fileFor(DownloadItem item) {
                return files.get(item.id);
            }
        };
    }

    private static Map<Integer, File> files(DownloadItem item, File file) {
        Map<Integer, File> out = new HashMap<Integer, File>();
        out.put(item.id, file);
        return out;
    }

    private static OfflinePlayer.OnlineTarget target(Fixture f, AnimeSourceEntry source, String sid) {
        OfflinePlayer.OnlineTarget out = new OfflinePlayer.OnlineTarget();
        out.url = source.url;
        out.source = source.source;
        out.sourceEntryId = source.id;
        out.episodeId = f.episode.id;
        out.sid = sid;
        out.label = "Серия 1";
        out.title = "T";
        out.index = 0;
        return out;
    }

    private static OfflinePlayer.OfflineEpisode row(List<OfflinePlayer.OfflineEpisode> rows, int id) {
        for (OfflinePlayer.OfflineEpisode row : rows) if (row.downloadId == id) return row;
        return null;
    }

    private static void testLibraryProjectionAndAvailability() throws Exception {
        Fixture f = fixture();
        DownloadItem local = completed(f, item("/pages/a/", "501", 1));
        File video = videoFile();
        DownloadItem queued = f.downloads.enqueue(item("/pages/b/", "555", 1));
        DownloadItem missing = completed(f, item("/pages/a/", "998", 2));
        DownloadItem otherTitle = completed(f, item("/pages/other/", "501", 1));
        DownloadItem cancelled = f.downloads.enqueue(item("/pages/d/", "998", 1));
        f.downloads.cancel(cancelled.id);
        Map<Integer, File> files = files(local, video);
        files.put(missing.id, missingFile());
        OfflinePlayer player = new OfflinePlayer(f.store, f.title, f.downloads, locator(files), null);

        List<OfflinePlayer.OfflineEpisode> rows = player.libraryEpisodes();
        check("library contains completed and playable rows only", rows.size() == 2);
        OfflinePlayer.OfflineEpisode localRow = row(rows, local.id);
        check("local row has confirmed canonical mapping", localRow != null && localRow.localAvailable
                && localRow.mappingConfirmed && f.episode.id.equals(localRow.episodeId)
                && "seA".equals(localRow.sourceEntryId));
        OfflinePlayer.OfflineEpisode missingRow = row(rows, missing.id);
        check("missing completed file remains visible for fallback", missingRow != null
                && missingRow.downloaded && !missingRow.localAvailable);
        check("queued, cancelled and unrelated-title rows are hidden", row(rows, queued.id) == null
                && row(rows, cancelled.id) == null && row(rows, otherTitle.id) == null);
        check("library row exposes local path", localRow.localPath.equals(video.getAbsolutePath()));
    }

    private static void testLocalPlaybackDoesNotUseNetwork() throws Exception {
        Fixture f = fixture();
        DownloadItem item = completed(f, item("/pages/a/", "501", 1));
        File video = videoFile();
        final int[] fallbackCalls = {0};
        OfflinePlayer.OnlineFallback fallback = new OfflinePlayer.OnlineFallback() {
            @Override public OfflinePlayer.OnlineTarget resolve(DownloadItem ignored) {
                fallbackCalls[0]++;
                return target(f, f.sourceA, "501");
            }
        };
        OfflinePlayer player = new OfflinePlayer(f.store, f.title, f.downloads,
                locator(files(item, video)), fallback);
        player.saveProgress(item, 4000, 10000, false, 100);
        OfflinePlayer.PlaybackPlan plan = player.play(item);
        check("local plan uses file", plan.mode == OfflinePlayer.PlaybackMode.LOCAL
                && plan.localPath.equals(video.getAbsolutePath()) && plan.reason.equals(OfflinePlayer.OK));
        check("local play never calls online fallback", fallbackCalls[0] == 0 && !plan.fallbackUsed);
        check("local plan restores per-source position", plan.positionRestored
                && plan.progress.positionMs == 4000);
    }

    private static void testMissingFileFallsBackOnline() throws Exception {
        Fixture f = fixture();
        DownloadItem item = completed(f, item("/pages/a/", "501", 1));
        final int[] fallbackCalls = {0};
        OfflinePlayer.OnlineFallback fallback = new OfflinePlayer.OnlineFallback() {
            @Override public OfflinePlayer.OnlineTarget resolve(DownloadItem ignored) {
                fallbackCalls[0]++;
                return target(f, f.sourceA, "501");
            }
        };
        OfflinePlayer player = new OfflinePlayer(f.store, f.title, f.downloads,
                locator(files(item, missingFile())), fallback);
        player.saveProgress(item, 4000, 10000, false, 100);
        OfflinePlayer.PlaybackPlan plan = player.play(item);
        check("missing local file selects online fallback", plan.mode == OfflinePlayer.PlaybackMode.ONLINE
                && plan.fallbackUsed && fallbackCalls[0] == 1);
        check("fallback reason identifies missing file", plan.reason.equals(OfflinePlayer.LOCAL_FILE_MISSING)
                && plan.online != null && plan.localPath.isEmpty());
        check("same binding restores online position", plan.positionRestored
                && plan.progress.positionMs == 4000);
    }

    private static void testFallbackDoesNotTransferOtherSourceProgress() throws Exception {
        Fixture f = fixture();
        DownloadItem item = completed(f, item("/pages/a/", "501", 1));
        OfflinePlayer player = new OfflinePlayer(f.store, f.title, f.downloads,
                locator(files(item, missingFile())), null);
        player.saveProgress(item, 4000, 10000, false, 100);
        OfflinePlayer.PlaybackPlan plan = player.play(item, target(f, f.sourceB, "555"));
        check("different source still falls back online", plan.mode == OfflinePlayer.PlaybackMode.ONLINE);
        check("position is not transferred across source bindings", !plan.positionRestored
                && !plan.progress.available && plan.progress.positionMs == 0);
    }

    private static void testOfflineProgressUsesUnifiedService() throws Exception {
        Fixture f = fixture();
        DownloadItem a = completed(f, item("/pages/a/", "501", 1));
        DownloadItem b = completed(f, item("/pages/b/", "555", 1));
        OfflinePlayer player = new OfflinePlayer(f.store, f.title, f.downloads,
                locator(new HashMap<Integer, File>()), null);

        OfflinePlayer.ProgressResult first = player.saveProgress(a, 5000, 10000, false, 100);
        check("offline write succeeds without network", first.success && !first.unmapped
                && first.canonicalIntegrated && first.sourceState.positionMs == 5000);
        check("per-source resume reads saved position", player.resume(a).positionMs == 5000);
        OfflinePlayer.ProgressResult second = player.saveProgress(b, 7000, 20000, true, 200);
        check("second source writes independently", second.success && !second.unmapped);
        check("positions remain per source", player.resume(a).positionMs == 5000
                && player.resume(b).positionMs == 7000);
        check("canonical watched aggregates confirmed sources", new UnifiedProgressService(f.store)
                .readAggregated(f.title, f.episode.id).watched);
        check("two per-source states are stored", new StorageManager(f.store).readEpisodeStates().size() == 2);
        player.saveProgress(a, 15000, 10000, false, 300);
        check("position is clamped to duration", player.resume(a).positionMs == 10000);
    }

    private static void testUnmappedProgressIsPreserved() throws Exception {
        Fixture f = fixture();
        DownloadItem item = completed(f, item("/pages/a/", "999", 1));
        OfflinePlayer player = new OfflinePlayer(f.store, f.title, f.downloads,
                locator(new HashMap<Integer, File>()), null);
        OfflinePlayer.ProgressResult result = player.saveProgress(item, 123, 456, true, 500);
        check("unmapped per-source progress is saved", result.success && result.unmapped
                && !result.canonicalIntegrated && result.sourceState.positionMs == 123);
        check("unmapped resume remains available", player.resume(item).available
                && player.resume(item).positionMs == 123);
        check("unmapped state does not set canonical watched", !new UnifiedProgressService(f.store)
                .readAggregated(f.title, f.episode.id).watched);

        DownloadItem unknown = completed(f, item("/pages/unknown/", "998", 1));
        OfflinePlayer.ProgressResult rejected = player.saveProgress(unknown, 1, 2, false, 600);
        check("unknown source binding is reported", !rejected.success && rejected.unmapped
                && rejected.error.equals("SOURCE_BINDING_UNRESOLVED"));
    }

    private static void testUnavailableAndInvalidFiles() throws Exception {
        Fixture f = fixture();
        DownloadItem item = completed(f, item("/pages/a/", "501", 1));
        File empty = File.createTempFile("offline-player-empty-", ".mp4");
        empty.deleteOnExit();
        OfflinePlayer player = new OfflinePlayer(f.store, f.title, f.downloads,
                locator(files(item, empty)), null);
        OfflinePlayer.PlaybackPlan emptyPlan = player.play(item);
        check("empty file is not playable", emptyPlan.mode == OfflinePlayer.PlaybackMode.UNAVAILABLE
                && emptyPlan.reason.equals(OfflinePlayer.LOCAL_FILE_UNREADABLE));
        OfflinePlayer missingPlayer = new OfflinePlayer(f.store, f.title, f.downloads,
                locator(files(item, missingFile())), null);
        OfflinePlayer.PlaybackPlan missingPlan = missingPlayer.play(item, null);
        check("missing file without target is unavailable", missingPlan.mode == OfflinePlayer.PlaybackMode.UNAVAILABLE
                && missingPlan.reason.equals(OfflinePlayer.LOCAL_FILE_MISSING)
                && missingPlan.error.equals(OfflinePlayer.NO_ONLINE_FALLBACK));
        OfflinePlayer.PlaybackPlan invalid = player.play(null);
        check("null request is rejected", invalid.mode == OfflinePlayer.PlaybackMode.UNAVAILABLE
                && invalid.reason.equals(OfflinePlayer.INVALID_REQUEST));
    }

    private static void testCancelledItemsCannotUseLocalPlayback() throws Exception {
        Fixture f = fixture();
        DownloadItem cancelled = f.downloads.enqueue(item("/pages/a/", "501", 1));
        File video = videoFile();
        f.downloads.cancel(cancelled.id);
        OfflinePlayer player = new OfflinePlayer(f.store, f.title, f.downloads,
                locator(files(cancelled, video)), null);

        check("cancelled item is absent from offline library",
                player.libraryEpisodes().isEmpty() && player.episode(cancelled) == null);
        OfflinePlayer.PlaybackPlan plan = player.play(cancelled);
        check("cancelled item never gets a local playback plan",
                plan.mode != OfflinePlayer.PlaybackMode.LOCAL
                        && plan.reason.equals(OfflinePlayer.CANCELLED_DOWNLOAD)
                        && plan.localPath.isEmpty());
    }

    private static void testCorruptLocalFileUsesOnlineFallback() throws Exception {
        Fixture f = fixture();
        DownloadItem item = completed(f, item("/pages/a/", "501", 1));
        File corrupt = File.createTempFile("offline-player-corrupt-", ".mp4");
        FileOutputStream out = new FileOutputStream(corrupt);
        out.write(new byte[] {1, 2, 3, 4});
        out.close();
        corrupt.deleteOnExit();
        final int[] fallbackCalls = {0};
        OfflinePlayer.OnlineFallback fallback = new OfflinePlayer.OnlineFallback() {
            @Override public OfflinePlayer.OnlineTarget resolve(DownloadItem ignored) {
                fallbackCalls[0]++;
                return target(f, f.sourceA, "501");
            }
        };
        OfflinePlayer player = new OfflinePlayer(f.store, f.title, f.downloads,
                locator(files(item, corrupt)), fallback);

        OfflinePlayer.PlaybackPlan plan = player.play(item);
        check("integrity-invalid local file is not played locally",
                plan.mode == OfflinePlayer.PlaybackMode.ONLINE && plan.fallbackUsed
                        && plan.localPath.isEmpty() && fallbackCalls[0] == 1);
        check("integrity failure is identified and library row is not locally available",
                plan.reason.equals(OfflinePlayer.LOCAL_FILE_INVALID)
                        && !player.episode(item).localAvailable);
    }

    private static void testRemovedStaleItemsAreFiltered() throws Exception {
        Fixture f = fixture();
        DownloadItem removed = completed(f, item("/pages/a/", "501", 1));
        File video = videoFile();
        final int[] fallbackCalls = {0};
        OfflinePlayer.OnlineFallback fallback = new OfflinePlayer.OnlineFallback() {
            @Override public OfflinePlayer.OnlineTarget resolve(DownloadItem ignored) {
                fallbackCalls[0]++;
                return target(f, f.sourceA, "501");
            }
        };
        OfflinePlayer player = new OfflinePlayer(f.store, f.title, f.downloads,
                locator(files(removed, video)), fallback);
        f.downloads.remove(removed.id);

        check("removed stale item is not projected", player.episode(removed) == null);
        OfflinePlayer.PlaybackPlan plan = player.play(removed);
        check("removed stale item is unavailable without online fallback",
                plan.mode == OfflinePlayer.PlaybackMode.UNAVAILABLE && !plan.fallbackUsed
                        && fallbackCalls[0] == 0);
    }

    private static void testCancelledItemDoesNotUseOnlineFallback() throws Exception {
        Fixture f = fixture();
        DownloadItem cancelled = f.downloads.enqueue(item("/pages/a/", "501", 1));
        File video = videoFile();
        f.downloads.cancel(cancelled.id);
        final int[] fallbackCalls = {0};
        OfflinePlayer.OnlineFallback fallback = new OfflinePlayer.OnlineFallback() {
            @Override public OfflinePlayer.OnlineTarget resolve(DownloadItem ignored) {
                fallbackCalls[0]++;
                return target(f, f.sourceA, "501");
            }
        };
        OfflinePlayer player = new OfflinePlayer(f.store, f.title, f.downloads,
                locator(files(cancelled, video)), fallback);

        OfflinePlayer.PlaybackPlan plan = player.play(cancelled);
        check("cancelled item is unavailable even with online fallback",
                plan.mode == OfflinePlayer.PlaybackMode.UNAVAILABLE && !plan.fallbackUsed
                        && plan.online == null && fallbackCalls[0] == 0);
        check("cancelled reason is preserved", plan.reason.equals(OfflinePlayer.CANCELLED_DOWNLOAD));
    }

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
        } else {
            failed++;
            System.out.println("FAILED: " + name);
        }
    }
}
