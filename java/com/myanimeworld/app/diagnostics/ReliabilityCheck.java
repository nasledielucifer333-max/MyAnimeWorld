package com.myanimeworld.app.diagnostics;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.Context;

import com.myanimeworld.app.AdBlocker;
import com.myanimeworld.app.DownloadItem;
import com.myanimeworld.app.Models;
import com.myanimeworld.app.ReleaseCheckPolicy;
import com.myanimeworld.app.ReleaseChecker;
import com.myanimeworld.app.ReleaseLogic;
import com.myanimeworld.app.ReleaseScheduler;
import com.myanimeworld.app.Store;
import com.myanimeworld.app.adapter.SourceGateway;
import com.myanimeworld.app.adapter.SourceRegistry;
import com.myanimeworld.app.download.DownloadCore;
import com.myanimeworld.app.download.OfflinePlayer;
import com.myanimeworld.app.library.CollectionManager;
import com.myanimeworld.app.library.CollectionIntegrator;
import com.myanimeworld.app.library.LibraryCollection;
import com.myanimeworld.app.library.LibraryQuery;
import com.myanimeworld.app.matching.MatchDecision;
import com.myanimeworld.app.matching.MatchProfile;
import com.myanimeworld.app.matching.MatchingService;
import com.myanimeworld.app.models.SeasonKind;
import com.myanimeworld.app.player.PlaybackErrorHandler;
import com.myanimeworld.app.schedule.ScheduleAggregator;
import com.myanimeworld.app.schedule.ScheduleItem;
import com.myanimeworld.app.search.UnifiedSearch;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Non-destructive reliability/regression runner for the existing subsystems.
 *
 * <p>Default probes use isolated in-memory stores and temporary files only. They
 * never call ReleaseChecker.check, ReleaseScheduler.ensureScheduled, a network
 * gateway, or a user-data mutation API. A host can replace the scheduler probe
 * with {@link #registerAndroidSchedulerProbe(Context)} for a read-only JobScheduler
 * inspection; the default contract probe is deliberately non-invasive.</p>
 */
public final class ReliabilityCheck {
    public enum Category {
        STORAGE_PROGRESS("storage_progress", "Хранилище и прогресс"),
        SEARCH_MATCHING("search_matching", "Поиск и сопоставление"),
        PLAYER_ADBLOCK("player_adblock", "Плеер и AdBlock"),
        DOWNLOADS_OFFLINE("downloads_offline", "Загрузки и офлайн-плеер"),
        LIBRARY_COLLECTIONS("library_collections", "Библиотека и коллекции"),
        SCHEDULE("schedule", "Расписание"),
        NOTIFICATIONS("notifications", "Уведомления"),
        BACKUP("backup", "Резервное копирование");

        public final String id;
        public final String label;

        Category(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    public enum Status { PASS, FAIL, UNKNOWN }

    /** A probe must be read-only with respect to user data and platform scheduling. */
    public interface Probe {
        void run() throws Exception;
    }

    /** Marks a platform check as unavailable rather than as a product failure. */
    public static final class SkipException extends Exception {
        public SkipException(String message) { super(message); }
    }

    public static final class Result {
        public final String id;
        public final Category category;
        public final Status status;
        public final String message;
        public final String technicalDetails;
        public final long timestampMs;
        public final long durationMs;

        private Result(String id, Category category, Status status, String message,
                       String technicalDetails, long timestampMs, long durationMs) {
            this.id = id;
            this.category = category;
            this.status = status;
            this.message = clean(message);
            this.technicalDetails = clean(technicalDetails);
            this.timestampMs = timestampMs;
            this.durationMs = Math.max(0L, durationMs);
        }
    }

    public static final class Report {
        public final List<Result> results;
        public final Status status;
        public final int passed;
        public final int failed;
        public final int unknown;
        public final long startedAtMs;
        public final long finishedAtMs;

        private Report(List<Result> results, long startedAtMs, long finishedAtMs) {
            this.results = Collections.unmodifiableList(new ArrayList<Result>(results));
            this.startedAtMs = startedAtMs;
            this.finishedAtMs = finishedAtMs;
            int passed = 0;
            int failed = 0;
            int unknown = 0;
            for (Result result : results) {
                if (result.status == Status.PASS) passed++;
                else if (result.status == Status.FAIL) failed++;
                else unknown++;
            }
            this.passed = passed;
            this.failed = failed;
            this.unknown = unknown;
            this.status = results.isEmpty() || (failed == 0 && unknown > 0) ? Status.UNKNOWN
                    : failed > 0 ? Status.FAIL : Status.PASS;
        }

        public Result get(String id) {
            for (Result result : results) if (result.id.equals(id)) return result;
            return null;
        }

        public List<Result> forCategory(Category category) {
            List<Result> out = new ArrayList<Result>();
            for (Result result : results) if (result.category == category) out.add(result);
            return out;
        }

        public String summaryText() {
            return "PASS: " + passed + " · FAIL: " + failed + " · UNKNOWN: " + unknown;
        }
    }

    private static final class Registration {
        final Category category;
        final Probe probe;

        Registration(Category category, Probe probe) {
            this.category = category;
            this.probe = probe;
        }
    }

    private final Map<String, Registration> registrations =
            new LinkedHashMap<String, Registration>();
    private volatile Report lastReport;

    public ReliabilityCheck() {
        registerDefaults();
    }

    /** Replaces or adds a probe. Replacing release_scheduler is the platform adapter hook. */
    public synchronized void register(String id, Category category, Probe probe) {
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("probe id is required");
        if (category == null) throw new IllegalArgumentException("category is required");
        if (probe == null) throw new IllegalArgumentException("probe is required");
        registrations.put(id.trim(), new Registration(category, probe));
        lastReport = null;
    }

    public synchronized void unregister(String id) {
        registrations.remove(id);
        lastReport = null;
    }

    public Report getLastReport() {
        return lastReport;
    }

    public Report runAll() {
        return runProbes(null);
    }

    public Report run(Category category) {
        return runProbes(category);
    }

    private Report runProbes(Category filter) {
        List<Map.Entry<String, Registration>> snapshot;
        synchronized (this) {
            snapshot = new ArrayList<Map.Entry<String, Registration>>(registrations.entrySet());
        }
        long started = System.currentTimeMillis();
        List<Result> results = new ArrayList<Result>();
        for (Map.Entry<String, Registration> entry : snapshot) {
            Registration registration = entry.getValue();
            if (filter != null && registration.category != filter) continue;
            long probeStarted = System.currentTimeMillis();
            Status status = Status.PASS;
            String message = "OK";
            String details = "";
            try {
                registration.probe.run();
            } catch (SkipException skip) {
                status = Status.UNKNOWN;
                message = "Проверка недоступна";
                details = skip.getMessage();
            } catch (Throwable error) {
                status = Status.FAIL;
                message = "Регрессия обнаружена";
                details = errorDetails(error);
            }
            long finished = System.currentTimeMillis();
            results.add(new Result(entry.getKey(), registration.category, status,
                    message, details, finished, finished - probeStarted));
        }
        Report report = new Report(results, started, System.currentTimeMillis());
        lastReport = report;
        return report;
    }

    /**
     * Installs a read-only Android scheduler inspection. It never schedules,
     * cancels, updates or restores jobs and never starts ReleaseChecker.
     */
    public void registerAndroidSchedulerProbe(final Context context) {
        register("release_scheduler", Category.NOTIFICATIONS, new Probe() {
            @Override public void run() throws Exception {
                if (context == null) throw new SkipException("Android context is not provided");
                Context app = context.getApplicationContext();
                if (app == null) app = context;
                JobScheduler scheduler = (JobScheduler) app.getSystemService(
                        Context.JOB_SCHEDULER_SERVICE);
                if (scheduler == null) throw new SkipException("JobScheduler is unavailable");
                boolean enabled = Store.newEpisodeNotifications();
                JobInfo periodic = scheduler.getPendingJob(ReleaseScheduler.JOB_ID);
                JobInfo oneOff = scheduler.getPendingJob(ReleaseScheduler.JOB_ID_ONEOFF);
                if (enabled) {
                    require(periodic != null, "ReleaseScheduler periodic job is not pending");
                } else {
                    require(periodic == null && oneOff == null,
                            "Release jobs remain while notifications are disabled");
                }
            }
        });
    }

    private void registerDefaults() {
        register("storage_progress", Category.STORAGE_PROGRESS, new Probe() {
            @Override public void run() throws Exception { checkStorageProgress(); }
        });
        register("search_matching", Category.SEARCH_MATCHING, new Probe() {
            @Override public void run() throws Exception { checkSearchMatching(); }
        });
        register("player", Category.PLAYER_ADBLOCK, new Probe() {
            @Override public void run() throws Exception { checkPlayer(); }
        });
        register("adblock", Category.PLAYER_ADBLOCK, new Probe() {
            @Override public void run() throws Exception { checkAdblock(); }
        });
        register("downloads", Category.DOWNLOADS_OFFLINE, new Probe() {
            @Override public void run() throws Exception { checkDownloads(); }
        });
        register("offline_playback", Category.DOWNLOADS_OFFLINE, new Probe() {
            @Override public void run() throws Exception { checkOfflinePlayback(); }
        });
        register("library_collections", Category.LIBRARY_COLLECTIONS, new Probe() {
            @Override public void run() throws Exception { checkLibraryCollections(); }
        });
        register("schedule", Category.SCHEDULE, new Probe() {
            @Override public void run() throws Exception { checkSchedule(); }
        });
        register("release_checker", Category.NOTIFICATIONS, new Probe() {
            @Override public void run() throws Exception { checkReleaseChecker(); }
        });
        register("release_scheduler", Category.NOTIFICATIONS, new Probe() {
            @Override public void run() throws Exception { checkReleaseSchedulerContract(); }
        });
        register("backup", Category.BACKUP, new Probe() {
            @Override public void run() throws Exception { checkBackup(); }
        });
    }

    private static void checkStorageProgress() throws Exception {
        MemoryStore store = new MemoryStore();
        StorageManager storage = new StorageManager(store);
        JSONObject titles = new JSONObject().put("schema", 1)
                .put("titles", new JSONArray()).put("aliasMap", new JSONObject());
        JSONObject progress = new JSONObject().put("schema", 1)
                .put("titleStates", new JSONArray()).put("episodeStates", new JSONArray())
                .put("canonicalProgress", new JSONArray());
        require(storage.commitMigration(titles, progress, new JSONObject()),
                "storage migration commit failed");
        require(storage.isCommitted() && storage.readTitles() != null
                && storage.readProgress() != null, "committed storage is not readable");
        progress.put("reliabilityMarker", "ok");
        require(storage.commitProgress(progress), "progress commit failed");
        require("ok".equals(storage.readProgress().optString("reliabilityMarker", "")),
                "progress did not survive reload");
    }

    private static void checkSearchMatching() {
        require("наруто".equals(UnifiedSearch.normalizeQuery("  НАРУТО  ")),
                "search normalization changed");
        MatchProfile season = profile("season", SeasonKind.SEASON);
        MatchProfile film = profile("film", SeasonKind.FILM);
        MatchDecision decision = MatchingService.decide(season, film);
        require(decision.decision == MatchDecision.Decision.REJECTED
                && !decision.autoMergeAllowed(), "matching hard gate was bypassed");
    }

    private static MatchProfile profile(String source, String kind) {
        MatchProfile profile = new MatchProfile();
        profile.sourceEntryId = source + "-entry";
        profile.source = source;
        profile.sourceKey = source + "-key";
        profile.primaryAlias = "same title";
        profile.kind = kind;
        profile.year = 2020;
        profile.seasonNumber = 1;
        return profile;
    }

    private static void checkPlayer() throws Exception {
        PlaybackErrorHandler handler = new PlaybackErrorHandler(2, 10L);
        PlaybackErrorHandler.ErrorInfo error = PlaybackErrorHandler.classify("source", "timeout");
        require(error.kind == PlaybackErrorHandler.Kind.TEMPORARY_EXTERNAL && error.retryable,
                "temporary playback error classification changed");
        final int[] calls = {0};
        PlaybackErrorHandler.RetryResult<String> result = handler.execute("source",
                new PlaybackErrorHandler.Operation<String>() {
                    @Override public String run() throws Exception {
                        calls[0]++;
                        if (calls[0] < 2) throw new Exception("timeout");
                        return "ok";
                    }
                });
        require(result.success && result.attempts == 2 && calls[0] == 2,
                "playback retry did not recover within its bound");
    }

    private static void checkAdblock() {
        List<AdBlocker.TestCase> cases = AdBlocker.selfTest();
        require(!cases.isEmpty(), "AdBlock self-test is empty");
        for (AdBlocker.TestCase testCase : cases) {
            require(testCase.passed(), "AdBlock rule regression: " + testCase.label);
        }
    }

    private static void checkDownloads() throws Exception {
        MemoryStore store = new MemoryStore();
        DownloadCore downloads = new DownloadCore(store);
        DownloadItem item = downloadItem();
        DownloadItem added = downloads.enqueue(item);
        require(downloads.start(added.id).state == DownloadCore.DOWNLOADING,
                "download did not enter DOWNLOADING");
        downloads.complete(added.id, 100, 100);
        DownloadItem restored = new DownloadCore(store).get(added.id);
        require(restored != null && restored.state == DownloadCore.COMPLETED
                && restored.downloaded == 100 && restored.total == 100,
                "download state did not survive reload");
    }

    private static void checkOfflinePlayback() throws Exception {
        MemoryStore store = new MemoryStore();
        final DownloadCore downloads = new DownloadCore(store);
        DownloadItem added = downloads.enqueue(downloadItem());
        downloads.start(added.id);
        downloads.complete(added.id, 100, 100);
        final File file = File.createTempFile("reliability-offline-", ".mp4");
        try {
            FileOutputStream out = new FileOutputStream(file);
            try {
                out.write(new byte[100]);
            } finally {
                out.close();
            }
            OfflinePlayer player = new OfflinePlayer(downloads, new OfflinePlayer.FileLocator() {
                @Override public File fileFor(DownloadItem item) { return file; }
            }, null);
            OfflinePlayer.PlaybackPlan plan = player.play(downloads.get(added.id));
            require(plan.mode == OfflinePlayer.PlaybackMode.LOCAL
                    && OfflinePlayer.OK.equals(plan.reason), "offline playback plan is not LOCAL");
        } finally {
            file.delete();
        }
    }

    private static DownloadItem downloadItem() {
        DownloadItem item = new DownloadItem();
        item.titleKey = "reliability";
        item.titleName = "Reliability";
        item.url = "https://example.invalid/video.mp4";
        item.sid = "1";
        item.epIndex = 1;
        item.epLabel = "Серия 1";
        item.total = -1;
        return item;
    }

    private static void checkLibraryCollections() throws Exception {
        MemoryStore store = new MemoryStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection collection = manager.create("Reliability", 100L);
        Models.Anime anime = new Models.Anime();
        anime.title = "Reliability";
        anime.url = "/pages/reliability/";
        anime.source = "animakima";
        manager.addTitle(collection.id, anime, 200L);
        require(new CollectionManager(store).get(collection.id).titleKeys.size() == 1,
                "collection membership did not persist");

        Models.LibraryEntry explicit = new Models.LibraryEntry();
        explicit.url = "/pages/explicit/";
        explicit.title = "Explicit";
        explicit.watchStatus = Models.WatchStatus.WATCHING;
        Models.LibraryEntry implicit = new Models.LibraryEntry();
        implicit.url = "/pages/implicit/";
        implicit.title = "Implicit";
        implicit.watchStatus = Models.WatchStatus.NONE;
        List<LibraryQuery.Row> rows = LibraryQuery.fromEntries(Arrays.asList(explicit, implicit));
        require(LibraryQuery.explicitStatusOnly(rows).size() == 1,
                "library explicit-status filtering changed");
    }

    private static void checkSchedule() throws Exception {
        ScheduleItem item = ScheduleItem.forSourceEpisode("animakima", "entry", "sid");
        item.titleUrl = "/pages/reliability/";
        item.title = "Reliability";
        item.setConfirmedReleaseTime(123456L);
        item.validate();
        ScheduleItem restored = ScheduleItem.fromJson(item.toJson());
        require(restored.internalId.equals(item.internalId)
                && restored.hasConfirmedReleaseTime()
                && restored.releaseAtMs == 123456L, "schedule JSON roundtrip failed");

        ScheduleAggregator.SourceGateway good = new ScheduleAggregator.SourceGateway() {
            @Override public String sourceId() { return "good"; }
            @Override public List<ScheduleItem> load() {
                return Collections.singletonList(item.copy());
            }
        };
        ScheduleAggregator.SourceGateway bad = new ScheduleAggregator.SourceGateway() {
            @Override public String sourceId() { return "bad"; }
            @Override public List<ScheduleItem> load() throws Exception {
                throw new Exception("fixture source failure");
            }
        };
        ScheduleAggregator aggregator = new ScheduleAggregator(Arrays.asList(good, bad), null);
        ScheduleAggregator.AggregateResult result = aggregator.aggregate();
        require(result.items.size() == 1 && result.errors.size() == 1 && result.isPartial(),
                "schedule source failure did not produce an isolated partial result");
    }

    private static void checkReleaseChecker() {
        ReleaseLogic.Event baseline = ReleaseLogic.evaluate(null, 1, "sid-1", "Серия 1");
        require(!baseline.notify, "release baseline must not notify");
        ReleaseLogic.Event growth = ReleaseLogic.evaluate(
                ReleaseLogic.prev(1, "sid-1", "Серия 1"), 2, "sid-2", "Серия 2");
        require(growth.notify && growth.added == 1, "release growth was not detected");
        ReleaseLogic.Event unchanged = ReleaseLogic.evaluate(
                ReleaseLogic.prev(2, "sid-2", "Серия 2"), 2, "sid-2", "Серия 2");
        require(!unchanged.notify, "unchanged release state must not notify");

        SourceRegistry registry = SourceRegistry.createDefault(new SourceGateway() {
            @Override public String get(String url, String referer) throws Exception {
                throw new Exception("network disabled in reliability fixture");
            }
            @Override public String postForm(String url, String body, String referer) throws Exception {
                throw new Exception("network disabled in reliability fixture");
            }
        });
        Models.LibraryEntry entry = new Models.LibraryEntry();
        entry.url = "/pages/reliability/";
        require(ReleaseCheckPolicy.supports(registry, entry),
                "default release-capable source was skipped");
        entry.source = "animego";
        require(!ReleaseCheckPolicy.supports(registry, entry),
                "unsupported release source was not skipped");
        require(ReleaseChecker.CHANNEL_ID.length() > 0, "release notification channel is empty");
        ReleaseChecker.isRunning(); // read-only class/health probe; never starts a check
    }

    private static void checkReleaseSchedulerContract() throws Exception {
        Class.forName(ReleaseScheduler.class.getName());
        require(ReleaseScheduler.JOB_ID > 0 && ReleaseScheduler.JOB_ID_ONEOFF > 0
                && ReleaseScheduler.JOB_ID != ReleaseScheduler.JOB_ID_ONEOFF,
                "release scheduler job ids are invalid");
        require(ReleaseScheduler.ACTION_ALARM_CHECK.length() > 0,
                "release alarm action is empty");
    }

    private static void checkBackup() throws Exception {
        MemoryStore store = new MemoryStore();
        CollectionManager manager = new CollectionManager(store);
        LibraryCollection collection = manager.create("Backup reliability", 100L);
        CollectionIntegrator integrator = new CollectionIntegrator(store);
        JSONObject base = new JSONObject().put("format", "myanimeworld.backup").put("version", 2);
        JSONObject backup = integrator.exportBackup(base);
        require(backup.has("checksum")
                && CollectionIntegrator.readCollectionsFromBackup(backup).size() == 1,
                "backup collection roundtrip failed");
        JSONObject encoded = backup.getJSONObject("collections");
        require(encoded.optInt("schema", -1) == CollectionIntegrator.COLLECTIONS_SCHEMA_VERSION
                && encoded.getJSONArray("collections").length() == 1
                && encoded.getJSONArray("collections").getJSONObject(0).getString("id")
                .equals(collection.id), "backup collection identity changed");

        CollectionIntegrator restored = new CollectionIntegrator(new MemoryStore());
        CollectionIntegrator.RestoreResult restoreResult = restored.restoreBackup(backup);
        require(restoreResult.collectionsRestored == 1 && restored.list().size() == 1,
                "backup restore did not recover collections");

        JSONObject tampered = new JSONObject(backup.toString());
        tampered.getJSONObject("collections").getJSONArray("collections").getJSONObject(0)
                .put("name", "Changed");
        boolean rejected = false;
        try {
            CollectionIntegrator.readCollectionsFromBackup(tampered);
        } catch (Exception expected) {
            rejected = true;
        }
        require(rejected, "backup checksum accepted tampered data");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static String errorDetails(Throwable error) {
        if (error == null) return "unknown error";
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) message = error.getClass().getSimpleName();
        return error.getClass().getName() + ": " + message;
    }

    private static String clean(String value) {
        if (value == null) return "";
        String clean = DiagnosticCore.sanitize(value);
        return clean.codePointCount(0, clean.length()) <= 1000 ? clean
                : clean.substring(0, clean.offsetByCodePoints(0, 1000));
    }

    /** Minimal atomic PrefStore used only by isolated default fixtures. */
    private static final class MemoryStore implements PrefStore {
        private final Map<String, Object> values = new HashMap<String, Object>();

        @Override public synchronized String getString(String key, String def) {
            Object value = values.get(key);
            return value instanceof String ? (String) value : def;
        }

        @Override public synchronized long getLong(String key, long def) {
            Object value = values.get(key);
            return value instanceof Number ? ((Number) value).longValue() : def;
        }

        @Override public synchronized boolean getBoolean(String key, boolean def) {
            Object value = values.get(key);
            return value instanceof Boolean ? (Boolean) value : def;
        }

        @Override public synchronized boolean contains(String key) {
            return values.containsKey(key);
        }

        @Override public Editor edit() {
            return new MemoryEditor();
        }

        private final class MemoryEditor implements Editor {
            private final Map<String, Object> pending = new HashMap<String, Object>();

            @Override public Editor putString(String key, String value) {
                pending.put(key, value);
                return this;
            }

            @Override public Editor putLong(String key, long value) {
                pending.put(key, value);
                return this;
            }

            @Override public Editor putBoolean(String key, boolean value) {
                pending.put(key, value);
                return this;
            }

            @Override public Editor remove(String key) {
                pending.put(key, null);
                return this;
            }

            @Override public void apply() {
                commit();
            }

            @Override public boolean commit() {
                synchronized (MemoryStore.this) {
                    for (Map.Entry<String, Object> entry : pending.entrySet()) {
                        if (entry.getValue() == null) values.remove(entry.getKey());
                        else values.put(entry.getKey(), entry.getValue());
                    }
                    return true;
                }
            }
        }
    }
}
