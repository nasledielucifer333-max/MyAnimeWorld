package com.myanimeworld.app.schedule;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;

/** Plain-JVM tests for schedule aggregation, conflicts, cache and async requests. */
public final class ScheduleAggregatorTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        testConfirmedMergeAndDeduplication();
        testDifferentSeasonsStaySeparate();
        testConflictDoesNotChooseDate();
        testStaleUpdateAndPartialResults();
        testCacheAndRateLimit();
        testAsyncJoinAndCancellation();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static final class MutableClock implements ScheduleAggregator.Clock {
        long now;

        @Override public long now() {
            return now;
        }
    }

    private static final class QueuedExecutor implements Executor {
        final List<Runnable> tasks = new ArrayList<Runnable>();

        @Override public void execute(Runnable command) {
            tasks.add(command);
        }

        void runAll() {
            while (!tasks.isEmpty()) tasks.remove(0).run();
        }
    }

    private static final class FakeGateway implements ScheduleAggregator.SourceGateway {
        final String id;
        List<ScheduleItem> items = new ArrayList<ScheduleItem>();
        Exception failure;
        int calls;

        FakeGateway(String id) {
            this.id = id;
        }

        @Override public String sourceId() {
            return id;
        }

        @Override public List<ScheduleItem> load() throws Exception {
            calls++;
            if (failure != null) throw failure;
            return items;
        }
    }

    private static final class Recorder implements ScheduleAggregator.Callback {
        int calls;
        ScheduleAggregator.AggregateResult result;

        @Override public void onResult(ScheduleAggregator.AggregateResult value) {
            calls++;
            result = value;
        }
    }

    private static Executor direct() {
        return new Executor() {
            @Override public void execute(Runnable command) {
                command.run();
            }
        };
    }

    private static ScheduleItem item(String source, String entry, String sid, String title,
                                     Integer number, Long confirmedDate, long updated) {
        ScheduleItem out = ScheduleItem.forSourceEpisode(source, entry, sid);
        out.title = title;
        out.titleUrl = "https://example/" + source + "/" + entry;
        out.episodeNumber = number;
        out.episodeLabel = number == null ? "" : "Серия " + number;
        out.episodeSid = sid;
        out.sourceUrl = out.titleUrl;
        out.updatedAtMs = updated;
        out.createdAtMs = 1;
        if (confirmedDate != null) {
            out.setConfirmedReleaseTime(confirmedDate);
            out.confidence = ScheduleItem.Confidence.CONFIRMED;
        } else {
            out.clearReleaseTime();
            out.confidence = ScheduleItem.Confidence.UNCONFIRMED;
        }
        return out;
    }

    private static ScheduleAggregator aggregator(MutableClock clock, long ttl, long interval,
                                                  ScheduleAggregator.SourceGateway... gateways) {
        return new ScheduleAggregator(new ArrayList<ScheduleAggregator.SourceGateway>(Arrays.asList(gateways)),
                direct(), ttl, interval, clock);
    }

    private static ScheduleItem find(ScheduleAggregator.AggregateResult result, String title) {
        for (ScheduleItem item : result.items) if (title.equals(item.title)) return item;
        throw new AssertionError("item not found: " + title);
    }

    private static void testConfirmedMergeAndDeduplication() {
        MutableClock clock = new MutableClock();
        FakeGateway a = new FakeGateway("a");
        FakeGateway b = new FakeGateway("b");
        a.items.add(item("a", "entry-a", "sid-a", "Наруто", 1, null, 100));
        a.items.add(item("a", "entry-a", "sid-a", "Наруто", 1, 1000L, 200));
        b.items.add(item("b", "entry-b", "sid-b", "Наруто", 1, 1000L, 150));
        ScheduleAggregator.AggregateResult result = aggregator(clock, 1000, 0, a, b).aggregate();

        check("same-source and cross-source duplicates are merged", result.items.size() == 1);
        ScheduleItem merged = find(result, "Наруто");
        check("confirmed information wins over unconfirmed", merged.hasConfirmedReleaseTime()
                && merged.releaseAtMs == 1000L && merged.dateConfirmed);
        check("all source origins are retained", result.origins.get(merged.internalId).size() == 3);
        check("successful sources are reported", result.errors.isEmpty() && result.sources.size() == 2
                && result.sources.get(0).success && result.sources.get(1).success);
    }

    private static void testDifferentSeasonsStaySeparate() {
        MutableClock clock = new MutableClock();
        FakeGateway a = new FakeGateway("a");
        FakeGateway b = new FakeGateway("b");
        ScheduleItem first = item("a", "entry-a", "sid-a", "Show", 1, null, 100);
        first.season = "1";
        ScheduleItem secondSeason = first.copy();
        secondSeason.season = "2";
        secondSeason.updatedAtMs = 200;
        a.items.add(first);
        a.items.add(secondSeason);
        ScheduleItem sameSeasonOtherSource = item("b", "entry-b", "sid-b", "Show", 1, null, 150);
        sameSeasonOtherSource.season = "1";
        b.items.add(sameSeasonOtherSource);

        ScheduleAggregator.AggregateResult result = aggregator(clock, 1000, 0, a, b).aggregate();
        check("different seasons remain separate rows", result.items.size() == 2);
        check("separate rows have distinct internal ids", !result.items.get(0).internalId.equals(
                result.items.get(1).internalId));
        int seasonOne = 0;
        int seasonTwo = 0;
        for (ScheduleItem merged : result.items) {
            if ("1".equals(merged.season)) {
                seasonOne++;
                check("same season from another source is still deduplicated",
                        result.origins.get(merged.internalId).size() == 2);
            } else if ("2".equals(merged.season)) {
                seasonTwo++;
                check("different season keeps only its own origin",
                        result.origins.get(merged.internalId).size() == 1);
            }
        }
        check("both season rows are present", seasonOne == 1 && seasonTwo == 1);
        check("origins map retains both rows", result.origins.size() == 2);
    }

    private static void testConflictDoesNotChooseDate() {
        MutableClock clock = new MutableClock();
        FakeGateway a = new FakeGateway("a");
        FakeGateway b = new FakeGateway("b");
        a.items.add(item("a", "entry-a", "sid-a", "Film", 1, 1000L, 100));
        b.items.add(item("b", "entry-b", "sid-b", "Film", 1, 2000L, 200));
        ScheduleAggregator.AggregateResult result = aggregator(clock, 1000, 0, a, b).aggregate();

        check("conflicting rows are represented once", result.items.size() == 1);
        ScheduleItem merged = find(result, "Film");
        check("conflict does not invent or select a date", !merged.dateConfirmed
                && merged.releaseAtMs == null && !merged.hasConfirmedReleaseTime());
        check("conflict is exposed with both dates", result.conflicts.size() == 1
                && result.conflicts.get(0).releaseTimesMs.equals(Arrays.asList(1000L, 2000L))
                && result.conflicts.get(0).sources.contains("a")
                && result.conflicts.get(0).sources.contains("b"));
        check("conflict lowers confidence instead of hiding it", merged.confidence
                == ScheduleItem.Confidence.LIKELY);
    }

    private static void testStaleUpdateAndPartialResults() {
        MutableClock clock = new MutableClock();
        FakeGateway good = new FakeGateway("good");
        FakeGateway bad = new FakeGateway("bad");
        good.items.add(item("good", "good-entry", "good-sid", "Show", 1, null, 100));
        bad.items.add(item("bad", "bad-entry", "bad-sid", "Old", 2, null, 100));
        ScheduleAggregator aggregator = aggregator(clock, 1000, 0, good, bad);
        ScheduleAggregator.AggregateResult first = aggregator.aggregate();
        check("initial aggregation contains both sources", first.items.size() == 2);

        good.items.clear();
        good.items.add(item("good", "good-entry", "good-sid", "Show", 1, 5000L, 200));
        bad.failure = new Exception("offline");
        clock.now += 1001;
        ScheduleAggregator.AggregateResult second = aggregator.aggregate(true);
        ScheduleItem updated = find(second, "Show");
        check("newer source data replaces stale metadata", updated.hasConfirmedReleaseTime()
                && updated.releaseAtMs == 5000L && updated.updatedAtMs == 200);
        check("failed source retains last known item", find(second, "Old") != null);
        check("partial result exposes source error", second.errors.size() == 1
                && second.errors.get(0).sourceId.equals("bad") && second.isPartial());
        check("partial result is marked stale", second.stale);
        check("failed source outcome is marked cached", second.sources.get(1).cached
                && !second.sources.get(1).success);
    }

    private static void testCacheAndRateLimit() {
        MutableClock clock = new MutableClock();
        FakeGateway gateway = new FakeGateway("a");
        gateway.items.add(item("a", "entry", "sid", "Show", 1, null, 100));
        ScheduleAggregator aggregator = aggregator(clock, 1000, 100, gateway);

        ScheduleAggregator.AggregateResult first = aggregator.aggregate();
        check("first request loads source", gateway.calls == 1 && !first.fromCache);
        ScheduleAggregator.AggregateResult cached = aggregator.aggregate();
        check("fresh cache avoids repeated request", gateway.calls == 1 && cached.fromCache);
        clock.now += 1001;
        aggregator.aggregate();
        check("TTL expiry refreshes source", gateway.calls == 2);
        ScheduleAggregator.AggregateResult throttled = aggregator.aggregate(true);
        check("force still respects minimum interval", gateway.calls == 2 && throttled.fromCache);
        clock.now += 100;
        aggregator.aggregate(true);
        check("request after interval is allowed", gateway.calls == 3);
        aggregator.clearCache();
        aggregator.aggregate();
        check("clear cache permits a fresh request", gateway.calls == 4);
    }

    private static void testAsyncJoinAndCancellation() {
        QueuedExecutor executor = new QueuedExecutor();
        MutableClock clock = new MutableClock();
        FakeGateway gateway = new FakeGateway("a");
        gateway.items.add(item("a", "entry", "sid", "Show", 1, null, 100));
        ScheduleAggregator aggregator = new ScheduleAggregator(
                new ArrayList<ScheduleAggregator.SourceGateway>(Arrays.asList(gateway)),
                executor, 1000, 0, clock);
        Recorder first = new Recorder();
        Recorder second = new Recorder();

        ScheduleAggregator.Request one = aggregator.aggregateAsync(first);
        ScheduleAggregator.Request two = aggregator.aggregateAsync(second);
        check("async identical requests share one flight", executor.tasks.size() == 1
                && gateway.calls == 0);
        executor.runAll();
        check("async waiters receive the same result", one.isDone() && two.isDone()
                && one.getResult() == two.getResult() && first.calls == 1 && second.calls == 1
                && gateway.calls == 1);
        Recorder cached = new Recorder();
        aggregator.aggregateAsync(cached);
        check("async cache hit does not schedule work", executor.tasks.isEmpty()
                && cached.calls == 1 && cached.result.fromCache && gateway.calls == 1);

        Recorder cancelledCallback = new Recorder();
        ScheduleAggregator.Request cancelled = aggregator.aggregateAsync(true, cancelledCallback);
        cancelled.cancel();
        executor.runAll();
        check("cancelled async request does not callback", cancelled.isCancelled()
                && cancelledCallback.calls == 0);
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
