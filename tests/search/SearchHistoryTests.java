package com.myanimeworld.app.search;

import com.myanimeworld.app.adapter.SourceTitleSnapshot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Plain-JVM tests for history, TTL cache, request joining and cancellation. */
public final class SearchHistoryTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testHistoryAndSessionState();
        testTtlCache();
        testParallelIdenticalRequests();
        testCancellation();
        testErrorsAndHistoryLimit();
        testOlderResponseDoesNotOverwriteNewerState();
        testHistoryPersistenceIsOrdered();
        testConcurrentHistoryAndStateAreAtomic();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static final class MutableClock implements SearchHistory.Clock {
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
            while (!tasks.isEmpty()) {
                Runnable next = tasks.remove(0);
                next.run();
            }
        }
    }

    private static final class ReorderingStore implements SearchHistory.HistoryStore {
        final CountDownLatch firstEntered = new CountDownLatch(1);
        final AtomicInteger saves = new AtomicInteger();
        volatile List<String> persisted = new ArrayList<String>();

        @Override public List<String> load() {
            return new ArrayList<String>(persisted);
        }

        @Override public void save(List<String> values) {
            int call = saves.incrementAndGet();
            if (call == 1) {
                firstEntered.countDown();
                try {
                    Thread.sleep(150);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            persisted = values == null ? new ArrayList<String>() : new ArrayList<String>(values);
        }

        @Override public void clear() {
            persisted = new ArrayList<String>();
        }
    }

    private static final class Recorder implements SearchHistory.Callback {
        int successes;
        int errors;
        int cached;
        UnifiedSearch.SearchResult result;
        String error;

        @Override public void onSuccess(UnifiedSearch.SearchResult value, boolean fromCache) {
            successes++;
            cached += fromCache ? 1 : 0;
            result = value;
        }

        @Override public void onError(String message) {
            errors++;
            error = message;
        }
    }

    private static UnifiedSearch.SearchResult result(String query) {
        SourceTitleSnapshot snapshot = new SourceTitleSnapshot();
        snapshot.source = "animakima";
        snapshot.sourceKey = query;
        snapshot.title = query;
        snapshot.originalUrl = "https://example/" + query;
        snapshot.canonicalUrl = snapshot.originalUrl;
        return new UnifiedSearch.SearchResult(query, UnifiedSearch.normalizeQuery(query),
                new ArrayList<SourceTitleSnapshot>(Arrays.asList(snapshot)),
                null, null, "", null);
    }

    private static SearchHistory.SearchTask task(final int[] calls) {
        return new SearchHistory.SearchTask() {
            @Override public UnifiedSearch.SearchResult execute(String query) {
                calls[0]++;
                return result(query);
            }
        };
    }

    private static Executor direct() {
        return new Executor() {
            @Override public void execute(Runnable command) {
                command.run();
            }
        };
    }

    private static void testHistoryAndSessionState() {
        SearchHistory.MemoryHistoryStore store = new SearchHistory.MemoryHistoryStore();
        SearchHistory history = new SearchHistory(store, direct(), 1000, new MutableClock());
        int[] calls = {0};
        Recorder first = new Recorder();
        Recorder second = new Recorder();

        history.execute("  Naruto!!!  ", task(calls), first);
        history.execute("naruto", task(calls), second);
        check("history deduplicates normalized queries", history.history().size() == 1
                && history.history().get(0).equals("naruto"));
        check("history is persisted", store.load().size() == 1
                && store.load().get(0).equals("naruto"));
        check("normalized repeat uses cache", calls[0] == 1 && second.cached == 1
                && second.result == first.result);
        check("last state retains query and result", history.lastState().query.equals("naruto")
                && history.lastState().result == first.result);

        history.clearHistory();
        check("clear history clears memory and persistence", history.history().isEmpty()
                && store.load().isEmpty() && history.lastState().query.isEmpty());

        SearchHistory.MemoryHistoryStore restoredStore = new SearchHistory.MemoryHistoryStore();
        restoredStore.save(Arrays.asList("Naruto!!!", "naruto", "Other"));
        SearchHistory restored = new SearchHistory(restoredStore, direct(), 1000, new MutableClock());
        check("loaded history keeps newest normalized duplicate", restored.history().size() == 2
                && restored.history().get(0).equals("Naruto!!!")
                && restored.history().get(1).equals("Other"));
    }

    private static void testTtlCache() {
        MutableClock clock = new MutableClock();
        SearchHistory history = new SearchHistory(new SearchHistory.MemoryHistoryStore(),
                direct(), 100, clock);
        int[] calls = {0};
        Recorder first = new Recorder();
        Recorder second = new Recorder();
        Recorder third = new Recorder();

        history.execute("Naruto", task(calls), first);
        history.execute(" ＮＡＲＵＴＯ!!! ", task(calls), second);
        check("cache key uses unified normalization", calls[0] == 1 && second.cached == 1);
        clock.now += 99;
        check("entry is valid before TTL", history.getCached("naruto") != null);
        clock.now += 1;
        check("entry expires at TTL", history.getCached("naruto") == null);
        history.execute("naruto", task(calls), third);
        check("expired entry is refreshed", calls[0] == 2 && third.cached == 0);

        UnifiedSearch.SearchResult failed = new UnifiedSearch.SearchResult(
                "bad", "bad", null, null, null, "ERROR", null);
        history.putCached("bad", failed);
        check("global errors are never cached", history.getCached("bad") == null);
    }

    private static void testParallelIdenticalRequests() {
        QueuedExecutor executor = new QueuedExecutor();
        SearchHistory history = new SearchHistory(new SearchHistory.MemoryHistoryStore(),
                executor, 1000, new MutableClock());
        int[] firstCalls = {0};
        int[] secondCalls = {0};
        Recorder first = new Recorder();
        Recorder second = new Recorder();

        SearchHistory.Request one = history.execute("same", task(firstCalls), first);
        SearchHistory.Request two = history.execute(" SAME!!! ", task(secondCalls), second);
        check("identical in-flight query is joined", executor.tasks.size() == 1
                && history.inFlightCount() == 1 && firstCalls[0] == 0 && secondCalls[0] == 0);
        executor.runAll();
        check("joined callers share one task result", firstCalls[0] == 1 && secondCalls[0] == 0
                && first.successes == 1 && second.successes == 1
                && one.getResult() == two.getResult() && one.isDone() && two.isDone());
        check("completed request is cached", history.inFlightCount() == 0
                && history.cacheSize() == 1);
    }

    private static void testCancellation() {
        QueuedExecutor executor = new QueuedExecutor();
        SearchHistory history = new SearchHistory(new SearchHistory.MemoryHistoryStore(),
                executor, 1000, new MutableClock());
        int[] firstCalls = {0};
        int[] secondCalls = {0};
        int[] cancelledCalls = {0};
        Recorder first = new Recorder();
        Recorder second = new Recorder();
        Recorder cancelled = new Recorder();

        SearchHistory.Request one = history.execute("cancel", task(firstCalls), first);
        SearchHistory.Request two = history.execute("cancel", task(secondCalls), second);
        one.cancel();
        check("one waiter cancellation preserves shared task", one.isCancelled() && one.isDone()
                && !two.isCancelled() && history.inFlightCount() == 1);
        executor.runAll();
        check("cancelled waiter gets no callback", firstCalls[0] == 1 && secondCalls[0] == 0
                && first.successes == 0 && second.successes == 1);

        SearchHistory.Request last = history.execute("other", task(cancelledCalls), cancelled);
        last.cancel();
        check("last waiter cancellation removes flight", last.isCancelled()
                && history.inFlightCount() == 0);
        executor.runAll();
        check("cancelled future never starts task", cancelledCalls[0] == 0
                && cancelled.successes == 0 && cancelled.errors == 0);
    }

    private static void testErrorsAndHistoryLimit() {
        SearchHistory history = new SearchHistory(new SearchHistory.MemoryHistoryStore(),
                direct(), 1000, new MutableClock());
        Recorder failure = new Recorder();
        history.execute("bad", new SearchHistory.SearchTask() {
            @Override public UnifiedSearch.SearchResult execute(String query) throws Exception {
                throw new Exception("boom");
            }
        }, failure);
        check("task failure reaches callback and is not cached", failure.errors == 1
                && failure.error.equals("boom") && history.getCached("bad") == null);

        Recorder empty = new Recorder();
        history.execute("   ", task(new int[1]), empty);
        check("blank query is rejected without task", empty.errors == 1
                && empty.error.equals(SearchHistory.EMPTY_QUERY));

        int[] calls = {0};
        for (int i = 0; i < 25; i++) {
            history.execute("query" + i, task(calls), new Recorder());
        }
        check("history is bounded and newest first", history.history().size() == 20
                && history.history().get(0).equals("query24")
                && history.history().get(19).equals("query5"));
    }

    private static void testOlderResponseDoesNotOverwriteNewerState() {
        QueuedExecutor executor = new QueuedExecutor();
        SearchHistory history = new SearchHistory(new SearchHistory.MemoryHistoryStore(),
                executor, 1000, new MutableClock());
        Recorder first = new Recorder();
        Recorder second = new Recorder();
        history.execute("first", task(new int[1]), first);
        history.execute("second", task(new int[1]), second);

        Runnable newer = executor.tasks.remove(1);
        newer.run();
        check("newer result is visible before older completion", history.lastState().query.equals("second")
                && history.lastState().result == second.result);
        Runnable older = executor.tasks.remove(0);
        older.run();
        check("older response cannot overwrite newer lastState", history.lastState().query.equals("second")
                && history.lastState().result == second.result);
    }

    private static void testHistoryPersistenceIsOrdered() throws Exception {
        ReorderingStore store = new ReorderingStore();
        final SearchHistory history = new SearchHistory(store, direct(), 1000, new MutableClock());
        Thread first = new Thread(new Runnable() {
            @Override public void run() {
                history.execute("A", task(new int[1]), new Recorder());
            }
        }, "history-a");
        first.start();
        check("first persistence save entered", store.firstEntered.await(2, TimeUnit.SECONDS));
        Thread second = new Thread(new Runnable() {
            @Override public void run() {
                history.execute("B", task(new int[1]), new Recorder());
            }
        }, "history-b");
        second.start();
        first.join(3000);
        second.join(3000);
        check("history threads finish", !first.isAlive() && !second.isAlive());
        check("memory and persistence contain the same history", history.history().equals(store.load()));
        check("newest history order is persisted", store.load().equals(Arrays.asList("B", "A")));
    }

    private static void testConcurrentHistoryAndStateAreAtomic() throws Exception {
        String mismatch = null;
        for (int iteration = 0; iteration < 300; iteration++) {
            final SearchHistory history = new SearchHistory(new SearchHistory.MemoryHistoryStore(),
                    new QueuedExecutor(), 1000, new MutableClock());
            final CountDownLatch start = new CountDownLatch(1);
            Thread a = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    history.execute("A", task(new int[1]), new Recorder());
                }
            }, "atomic-a");
            Thread b = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    history.execute("B", task(new int[1]), new Recorder());
                }
            }, "atomic-b");
            a.start();
            b.start();
            start.countDown();
            a.join(2000);
            b.join(2000);
            List<String> values = history.history();
            if (a.isAlive() || b.isAlive() || values.isEmpty()
                    || !history.lastQuery().equals(values.get(0))) {
                mismatch = "iteration=" + iteration + ", history=" + values
                        + ", lastQuery=" + history.lastQuery();
                break;
            }
        }
        check("concurrent history and lastQuery use one atomic order", mismatch == null);
        if (mismatch != null) System.out.println("DETAIL " + mismatch);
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
