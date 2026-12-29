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

/** Pure-JVM tests for Stage III.4 error classification, retries and fallback. */
public final class PlaybackErrorHandlerTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testClassificationAndRetry();
        testHttp5xxClassification();
        testHttp4xxClassification();
        testOneSourceErrorDoesNotBreakOthers();
        testAltWithoutDirectUrlIsSkipped();
        testFallbackSwitchPreservesContext();
        testNoFallbackMessageAndContext();
        testFailedFallbackRestoresContext();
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
        AnimeTitle title = new AnimeTitle(titleId, "Playback Errors");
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

    private static PlayerIntegration.Context context(Fixture f) {
        AnimeTitle loaded = PlayerIntegration.loadTitle(f.store, "/pages/a/", "animakima");
        if (loaded == null) throw new IllegalStateException("canonical title not loaded");
        AnimeSourceEntry entry = PlayerIntegration.findSourceEntry(loaded, "/pages/a/", "animakima", "1");
        AnimeEpisode episode = PlayerIntegration.findEpisode(loaded, entry, "a-1");
        if (entry == null || episode == null) throw new IllegalStateException("context not resolved");
        PlayerIntegration.Context context = new PlayerIntegration.Context();
        context.title = loaded;
        context.episode = episode;
        context.fromEntry = entry;
        context.fromSid = "a-1";
        context.snapshots = f.snapshots;
        context.timestampMs = 1000;
        return context;
    }

    private static void testClassificationAndRetry() {
        PlaybackErrorHandler handler = new PlaybackErrorHandler(3, 100L);
        PlaybackErrorHandler.ErrorInfo timeout = PlaybackErrorHandler.classify("a", "timeout while loading");
        check("errors -> timeout is temporary external",
                timeout.kind == PlaybackErrorHandler.Kind.TEMPORARY_EXTERNAL
                        && timeout.external && !timeout.internalDefect && timeout.retryable);
        final int[] calls = new int[1];
        PlaybackErrorHandler.RetryResult<String> recovered = handler.execute("a",
                new PlaybackErrorHandler.Operation<String>() {
                    @Override public String run() throws Exception {
                        calls[0]++;
                        if (calls[0] < 3) throw new Exception("timeout");
                        return "ok";
                    }
                });
        check("errors -> temporary operation recovers", recovered.success && "ok".equals(recovered.value));
        check("errors -> retry attempts are bounded", recovered.attempts == 3 && calls[0] == 3);
        check("errors -> exponential delays", recovered.delaysMs.size() == 2
                && recovered.delaysMs.get(0) == 100L && recovered.delaysMs.get(1) == 200L);

        PlaybackErrorHandler.ErrorInfo regional = PlaybackErrorHandler.classify("b",
                "Regional restriction: license");
        check("errors -> regional is external not internal",
                regional.kind == PlaybackErrorHandler.Kind.REGIONAL_RESTRICTION
                        && regional.regional && regional.external && !regional.internalDefect);
        check("errors -> regional is not retried", !handler.shouldRetry(regional, 1));
        PlaybackErrorHandler.ErrorInfo permanent = PlaybackErrorHandler.classify("b", "HTTP 404 not found");
        check("errors -> permanent external classification",
                permanent.kind == PlaybackErrorHandler.Kind.PERMANENT_EXTERNAL && !permanent.retryable);
        PlaybackErrorHandler.ErrorInfo internal = PlaybackErrorHandler.classify("c", "JSON parse error");
        check("errors -> parser failure is internal",
                internal.kind == PlaybackErrorHandler.Kind.INTERNAL_DEFECT
                        && internal.internalDefect && !internal.external);

        PlaybackErrorHandler.RetryResult<String> permanentResult = handler.execute("b",
                new PlaybackErrorHandler.Operation<String>() {
                    @Override public String run() throws Exception { throw new Exception("HTTP 404 not found"); }
                });
        check("errors -> permanent failure is not retried", !permanentResult.success
                && permanentResult.attempts == 1);
        PlaybackErrorHandler.RetryResult<String> exhausted = handler.execute("a",
                new PlaybackErrorHandler.Operation<String>() {
                    @Override public String run() throws Exception { throw new Exception("timeout"); }
                });
        check("errors -> temporary retries exhaust explicitly", !exhausted.success
                && exhausted.attempts == 3 && exhausted.delaysMs.size() == 2);
        check("errors -> failure has user message", exhausted.userMessage.length() > 0);
    }

    private static void testHttp5xxClassification() {
        PlaybackErrorHandler handler = new PlaybackErrorHandler(3, 100L);
        String[] messages = {
                "HTTP/1.1 500 Internal Server Error",
                "HTTP/1.1 501 Not Implemented",
                "HTTP/1.0 502 Bad Gateway",
                "HTTP/2 503 Service Unavailable",
                "HTTP 504 Gateway Timeout",
                "599 Network Error"
        };
        boolean allTemporary = true;
        for (String message : messages) {
            PlaybackErrorHandler.ErrorInfo info = PlaybackErrorHandler.classify("a", message);
            allTemporary = allTemporary && info.kind == PlaybackErrorHandler.Kind.TEMPORARY_EXTERNAL
                    && info.retryable;
        }
        check("audit http -> all 5xx variants are temporary and retryable", allTemporary);
        PlaybackErrorHandler.ErrorInfo not5xx = PlaybackErrorHandler.classify("a", "HTTP/1.1 404 Not Found");
        check("audit http -> non-5xx is not temporary",
                not5xx.kind == PlaybackErrorHandler.Kind.PERMANENT_EXTERNAL && !not5xx.retryable);
        PlaybackErrorHandler.RetryResult<String> exhausted = handler.execute("a",
                new PlaybackErrorHandler.Operation<String>() {
                    @Override public String run() throws Exception {
                        throw new Exception("HTTP/1.1 500 Internal Server Error");
                    }
                });
        check("audit http -> realistic 5xx exhausts bounded retries", !exhausted.success
                && exhausted.attempts == 3
                && exhausted.error.kind == PlaybackErrorHandler.Kind.TEMPORARY_EXTERNAL);
    }

    private static void testHttp4xxClassification() {
        String[] messages = {
                "HTTP/1.1 400 Bad Request",
                "HTTP/1.1 401 Unauthorized",
                "HTTP/1.1 403 Forbidden",
                "HTTP/1.1 404",
                "HTTP/2 404",
                "HTTP/1.0 410 Gone",
                "HTTP 404",
                "404"
        };
        boolean allPermanent = true;
        for (String message : messages) {
            PlaybackErrorHandler.ErrorInfo info = PlaybackErrorHandler.classify("a", message);
            allPermanent = allPermanent && info.kind == PlaybackErrorHandler.Kind.PERMANENT_EXTERNAL
                    && info.external && !info.retryable && !info.internalDefect;
        }
        check("audit http -> protocol 4xx variants are permanent", allPermanent);

        PlaybackErrorHandler handler = new PlaybackErrorHandler(3, 100L);
        boolean noRetries = true;
        for (final String message : messages) {
            PlaybackErrorHandler.RetryResult<String> result = handler.execute("a",
                    new PlaybackErrorHandler.Operation<String>() {
                        @Override public String run() throws Exception { throw new Exception(message); }
                    });
            noRetries = noRetries && !result.success && result.attempts == 1
                    && result.delaysMs.isEmpty() && result.error != null
                    && result.error.kind == PlaybackErrorHandler.Kind.PERMANENT_EXTERNAL;
        }
        check("audit http -> permanent 4xx variants are not retried", noRetries);

        PlaybackErrorHandler.ErrorInfo timeout = PlaybackErrorHandler.classify("a",
                "HTTP/1.1 408");
        check("audit http -> 408 remains temporary and retryable",
                timeout.kind == PlaybackErrorHandler.Kind.TEMPORARY_EXTERNAL && timeout.retryable);
        PlaybackErrorHandler.ErrorInfo rateLimited = PlaybackErrorHandler.classify("a",
                "HTTP/2 429");
        check("audit http -> 429 remains temporary and retryable",
                rateLimited.kind == PlaybackErrorHandler.Kind.TEMPORARY_EXTERNAL && rateLimited.retryable);
    }

    private static void testOneSourceErrorDoesNotBreakOthers() throws Exception {
        Fixture f = fixture();
        SourceTitleSnapshot stale = snapshot(f.a, Arrays.asList(ep("a-1", "Серия 1", 0)),
                Arrays.asList(player("main", "https://player.a/1")));
        stale.stale = true;
        f.snapshots.set(0, stale);
        PlayerIntegration.Context context = context(f);
        List<PlaybackOption> options = PlayerIntegration.options(context);
        check("fallback -> one stale source does not remove other options", options.size() == 2);
        check("fallback -> stale source is unavailable", !option(options, f.a.id).available);
        check("fallback -> healthy source remains available", option(options, f.b.id).available);
        PlaybackOption candidate = PlaybackFallback.findCandidate(context, f.a.id);
        check("fallback -> healthy alternative is selected", candidate != null
                && f.b.id.equals(candidate.sourceEntryId));
    }

    private static void testAltWithoutDirectUrlIsSkipped() throws Exception {
        Fixture f = fixture();
        AnimeSourceEntry c = new AnimeSourceEntry(
                ModelIds.sourceEntryId(f.title.id, "animefox", ""), f.title.id, f.episode.seasonId,
                "animefox", "", "/pages/c/");
        c.sourceKey = "c";
        c.episodeSids.add("c-1");
        f.title.sourceEntries.add(c);
        AnimeEpisodeRef cr = new AnimeEpisodeRef(c.id, "c-1", true);
        cr.label = "Серия 1";
        cr.sourceIndex = 0;
        f.episode.sourceRefs.add(cr);
        f.snapshots.set(1, snapshot(f.b, Arrays.asList(ep("b-1", "Серия 1", 0)),
                Arrays.asList(new SourceTitleSnapshot.PlayerInfo(
                        "main", "Main", "", "", "", false))));
        f.snapshots.add(snapshot(c, Arrays.asList(ep("c-1", "Серия 1", 0)),
                Arrays.asList(player("main", "https://player.c/1"))));

        PlayerIntegration.Context context = new PlayerIntegration.Context();
        context.title = f.title;
        context.episode = f.episode;
        context.fromEntry = f.a;
        context.fromSid = "a-1";
        context.snapshots = f.snapshots;
        context.timestampMs = 1000;
        check("audit alt -> key-only option is resolver available",
                option(PlayerIntegration.options(context), f.b.id).available);
        List<PlaybackOption> alternatives = PlaybackFallback.availableAlternatives(context, f.a.id);
        check("audit alt -> key-only alternative is filtered", alternatives.size() == 1
                && c.id.equals(alternatives.get(0).sourceEntryId));
        PlaybackOption candidate = PlaybackFallback.findCandidate(context, f.a.id);
        check("audit alt -> candidate skips to next healthy source", candidate != null
                && c.id.equals(candidate.sourceEntryId)
                && "https://player.c/1".equals(candidate.playerUrl));
    }

    private static void testFallbackSwitchPreservesContext() throws Exception {
        Fixture f = fixture();
        seed(f, f.a, "a-1", 1000, 10000, false, 100);
        seed(f, f.b, "b-1", 5000, 20000, false, 200);
        PlayerIntegration.Context context = context(f);
        PlaybackErrorHandler.ErrorInfo error = PlaybackErrorHandler.classify(f.a.id, "timeout");
        PlaybackFallback.Result result = PlaybackFallback.fallback(
                new SourceSwitchService(f.store), context, f.a.id, error);
        check("fallback -> alternative switch succeeds", result.success && result.fallbackUsed);
        check("fallback -> selected healthy source", result.selectedOption != null
                && f.b.id.equals(result.selectedOption.sourceEntryId));
        check("fallback -> canonical episode preserved", f.episode.id.equals(result.canonicalEpisodeId)
                && result.contextPreserved);
        check("fallback -> target per-source position restored",
                result.positionRestored && result.positionMs == 5000 && result.durationMs == 20000);
        check("fallback -> source position is not copied",
                readState(f, f.a.id, "a-1").positionMs == 1000
                        && readState(f, f.b.id, "b-1").positionMs == 5000);
        check("fallback -> user receives success message", result.userMessage.length() > 0);
    }

    private static void testNoFallbackMessageAndContext() throws Exception {
        Fixture f = fixture();
        seed(f, f.a, "a-1", 1000, 10000, false, 100);
        PlayerIntegration.Context context = context(f);
        f.snapshots.remove(1);
        String episodeId = context.episode.id;
        String fromSid = context.fromSid;
        PlaybackFallback.Result result = PlaybackFallback.fallback(
                new SourceSwitchService(f.store), context, f.a.id,
                PlaybackErrorHandler.classify(f.a.id, "HTTP 404 not found"));
        check("fallback -> no alternative is explicit", !result.success
                && PlaybackFallback.ERROR_NO_AVAILABLE_FALLBACK.equals(result.error));
        check("fallback -> unrecoverable message is shown", result.userMessage.length() > 0);
        check("fallback -> context ids are unchanged",
                episodeId.equals(context.episode.id) && fromSid.equals(context.fromSid));
        check("fallback -> no alternative state is created", f.storage.readEpisodeStates().size() == 1);
    }

    private static void testFailedFallbackRestoresContext() throws Exception {
        Fixture f = fixture();
        PlayerIntegration.Context context = context(f);
        context.title.userState.lastEpisodeId = "keep-me";
        PlaybackFallback.Result result = PlaybackFallback.fallback(
                new SourceSwitchService(f.store), context, f.a.id,
                PlaybackErrorHandler.classify(f.a.id, "timeout"));
        check("fallback -> failed switch is reported", !result.success
                && PlaybackFallback.ERROR_FALLBACK_FAILED.equals(result.error));
        check("fallback -> failed switch preserves episode and sid",
                f.episode.id.equals(context.episode.id) && "a-1".equals(context.fromSid));
        check("fallback -> failed switch restores title user state",
                "keep-me".equals(context.title.userState.lastEpisodeId));
        check("fallback -> failed switch has explicit errors", !result.errors.isEmpty()
                && result.userMessage.length() > 0);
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
