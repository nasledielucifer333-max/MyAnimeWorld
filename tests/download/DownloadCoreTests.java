package com.myanimeworld.app.download;

import com.myanimeworld.app.DownloadItem;
import com.myanimeworld.app.MockSharedPreferences;
import com.myanimeworld.app.storage.InMemoryPrefStore;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;

import org.json.JSONArray;
import org.json.JSONObject;

/** Plain-Java regression tests for the Stage VI.1 download core. */
public final class DownloadCoreTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testStateAliasesAndJsonRoundTrip();
        testPersistenceAcrossInstances();
        testLiveInstancesReloadSharedQueue();
        testRecoveryGateIsSharedAcrossLiveInstances();
        testRecoveryGateIsSharedAcrossPreferenceWrappers();
        testLegacyArrayAndObjectFormats();
        testDuplicateProtectionAndReenqueue();
        testQueueTransitions();
        testSingleActiveDownloadAndTransitionGuards();
        testResumePreservesAttempts();
        testRetryBackoffAndAttemptLimit();
        testRecoveryRequiresExplicitResume();
        testRecoveryCommitFailure();
        testFailedCommitKeepsMemoryAndDisk();
        testDefensiveCopies();

        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testStateAliasesAndJsonRoundTrip() throws Exception {
        check("aliases preserve persisted values", DownloadItem.QUEUED == DownloadItem.WAITING
                && DownloadItem.COMPLETED == DownloadItem.FINISHED
                && DownloadItem.FAILED == DownloadItem.ERROR);
        check("core aliases expose all Stage VI states", DownloadCore.QUEUED == 0
                && DownloadCore.DOWNLOADING == 1 && DownloadCore.PAUSED == 2
                && DownloadCore.COMPLETED == 3 && DownloadCore.FAILED == 4
                && DownloadCore.CANCELLED == 5);
        check("state names are stable", "QUEUED".equals(DownloadCore.stateName(0))
                && "DOWNLOADING".equals(DownloadCore.stateName(1))
                && "PAUSED".equals(DownloadCore.stateName(2))
                && "COMPLETED".equals(DownloadCore.stateName(3))
                && "FAILED".equals(DownloadCore.stateName(4))
                && "CANCELLED".equals(DownloadCore.stateName(5)));

        DownloadItem source = item("title", "https://example.test/video.mp4", 2);
        source.poster = "poster";
        source.titleName = "Title";
        source.epLabel = "Episode 2";
        source.sid = "sid-2";
        source.state = DownloadItem.DOWNLOADING;
        source.downloaded = 40;
        source.total = 100;
        source.speed = 12.5;
        source.attempts = 2;
        source.error = "error";
        source.nextAttempt = 1234;
        source.lastProgress = 40;
        source.lastProgressTime = 99;
        DownloadItem restored = DownloadItem.fromJson(source.toJson());
        check("DownloadItem JSON round trip", restored.id == source.id
                && restored.titleKey.equals(source.titleKey)
                && restored.titleName.equals(source.titleName)
                && restored.poster.equals(source.poster)
                && restored.epIndex == source.epIndex
                && restored.epLabel.equals(source.epLabel)
                && restored.sid.equals(source.sid)
                && restored.url.equals(source.url)
                && restored.state == source.state
                && restored.downloaded == source.downloaded
                && restored.total == source.total
                && restored.speed == source.speed
                && restored.attempts == source.attempts
                && restored.error.equals(source.error)
                && restored.nextAttempt == source.nextAttempt
                && restored.lastProgress == source.lastProgress
                && restored.lastProgressTime == source.lastProgressTime);
    }

    private static void testPersistenceAcrossInstances() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        DownloadCore first = new DownloadCore(store);
        DownloadItem added = first.enqueue(item("title", "https://example.test/a.mp4", 1));
        first.start(added.id);
        first.updateProgress(added.id, 25, 100);
        first.complete(added.id, 100, 100);

        DownloadCore second = new DownloadCore(store);
        DownloadItem saved = second.get(added.id);
        check("completed state and progress survive restart", saved != null
                && saved.state == DownloadCore.COMPLETED && saved.downloaded == 100
                && saved.total == 100);
        check("restart does not require resume for finished queue", !second.isWaitingForUserResume());

        DownloadCore third = new DownloadCore(store);
        DownloadItem queued = third.enqueue(item("title2", "https://example.test/b.mp4", 1));
        DownloadCore fourth = new DownloadCore(store);
        check("queued state survives restart", fourth.get(queued.id) != null
                && fourth.get(queued.id).state == DownloadCore.QUEUED);
        check("restored queue is quiescent", fourth.isWaitingForUserResume()
                && !fourth.hasRunnableWork() && fourth.hasResumableWork());
    }

    private static void testLiveInstancesReloadSharedQueue() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        DownloadCore first = new DownloadCore(store);
        DownloadCore second = new DownloadCore(store);

        DownloadItem firstItem = first.enqueue(item("first", "https://example.test/first.mp4", 1));
        DownloadItem secondItem = second.enqueue(item("second", "https://example.test/second.mp4", 1));
        check("live instances reload before enqueue and reads", second.snapshot().size() == 2
                && first.snapshot().size() == 2 && second.get(firstItem.id) != null
                && second.get(secondItem.id) != null);

        first.start(firstItem.id);
        check("live instances observe transitions without overwriting other items",
                second.snapshot().size() == 2 && first.snapshot().size() == 2
                        && second.get(firstItem.id).state == DownloadCore.DOWNLOADING
                        && second.get(secondItem.id) != null);
    }

    private static void testRecoveryGateIsSharedAcrossLiveInstances() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        DownloadItem interrupted = item("shared-recovery", "https://example.test/recovery.mp4", 1);
        interrupted.id = 71;
        interrupted.state = DownloadItem.DOWNLOADING;
        store.putRaw(DownloadCore.STORAGE_KEY, new JSONArray().put(interrupted.toJson()).toString());

        DownloadCore first = new DownloadCore(store);
        DownloadCore second = new DownloadCore(store);
        check("both live instances observe the recovery gate",
                first.isWaitingForUserResume() && second.isWaitingForUserResume());

        second.resumeAll();
        check("resumeAll on one instance releases the other instance gate",
                !first.isWaitingForUserResume() && !second.isWaitingForUserResume()
                        && first.hasRunnableWork());
        check("released shared gate permits the first instance to work",
                first.startNext(1000L) != null);
    }

    private static void testRecoveryGateIsSharedAcrossPreferenceWrappers() throws Exception {
        MockSharedPreferences prefs = new MockSharedPreferences();
        SharedPreferencesPrefStore firstStore = new SharedPreferencesPrefStore(prefs);
        SharedPreferencesPrefStore secondStore = new SharedPreferencesPrefStore(prefs);
        DownloadItem interrupted = item("wrapper-recovery", "https://example.test/wrapper.mp4", 1);
        interrupted.id = 91;
        interrupted.state = DownloadItem.DOWNLOADING;
        prefs.putRaw(DownloadCore.STORAGE_KEY, new JSONArray().put(interrupted.toJson()).toString());

        DownloadCore first = new DownloadCore(firstStore);
        DownloadCore second = new DownloadCore(secondStore);
        boolean before = first.isWaitingForUserResume();
        second.resumeAll();
        check("distinct preference wrappers share the recovery gate and lock",
                before && !first.isWaitingForUserResume() && !second.isWaitingForUserResume()
                        && first.startNext(1000L) != null);

        MockSharedPreferences independentPrefs = new MockSharedPreferences();
        DownloadItem independentInterrupted = item("independent-recovery",
                "https://example.test/independent.mp4", 1);
        independentInterrupted.id = 92;
        independentInterrupted.state = DownloadItem.DOWNLOADING;
        independentPrefs.putRaw(DownloadCore.STORAGE_KEY,
                new JSONArray().put(independentInterrupted.toJson()).toString());
        DownloadCore independent = new DownloadCore(new SharedPreferencesPrefStore(independentPrefs));
        check("different preferences keep independent recovery gates",
                independent.isWaitingForUserResume() && !first.isWaitingForUserResume());
    }

    private static void testLegacyArrayAndObjectFormats() throws Exception {
        InMemoryPrefStore arrayStore = new InMemoryPrefStore();
        DownloadItem legacy = item("legacy", "https://example.test/legacy.mp4", 1);
        legacy.state = DownloadItem.WAITING;
        legacy.downloaded = 7;
        legacy.total = 70;
        arrayStore.putRaw(DownloadCore.STORAGE_KEY, new JSONArray().put(legacy.toJson()).toString());
        DownloadCore fromArray = new DownloadCore(arrayStore);
        check("existing array JSON is readable", fromArray.snapshot().size() == 1
                && fromArray.get(legacy.id).downloaded == 7
                && fromArray.get(legacy.id).total == 70);

        InMemoryPrefStore objectStore = new InMemoryPrefStore();
        JSONObject root = new JSONObject();
        root.put("items", new JSONArray().put(legacy.toJson()));
        objectStore.putRaw(DownloadCore.STORAGE_KEY, root.toString());
        DownloadCore fromObject = new DownloadCore(objectStore);
        check("object wrapper JSON is readable", fromObject.snapshot().size() == 1
                && "legacy".equals(fromObject.get(legacy.id).titleKey));

        InMemoryPrefStore downloadsStore = new InMemoryPrefStore();
        root = new JSONObject();
        root.put("downloads", new JSONArray().put(legacy.toJson()));
        downloadsStore.putRaw(DownloadCore.STORAGE_KEY, root.toString());
        check("downloads wrapper JSON is readable", new DownloadCore(downloadsStore).snapshot().size() == 1);
    }

    private static void testDuplicateProtectionAndReenqueue() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        DownloadCore core = new DownloadCore(store);
        DownloadItem first = core.enqueue(item("title", "https://example.test/a.mp4", 1));
        DownloadItem duplicate = core.enqueue(item("title", "https://example.test/other.mp4", 1));
        check("duplicate title/episode is not enqueued twice", duplicate.id == first.id
                && core.snapshot().size() == 1);
        DownloadItem otherEpisode = core.enqueue(item("title", "https://example.test/a.mp4", 2));
        check("different episode is independent", otherEpisode.id != first.id
                && core.snapshot().size() == 2);

        core.cancel(first.id);
        DownloadItem afterCancel = core.enqueue(item("title", "https://example.test/a.mp4", 1));
        check("cancelled identity can be enqueued again", afterCancel.id != first.id
                && afterCancel.state == DownloadCore.QUEUED && core.snapshot().size() == 3);

        InMemoryPrefStore failedStore = new InMemoryPrefStore();
        DownloadCore failedCore = new DownloadCore(failedStore);
        DownloadItem failed = failedCore.enqueue(item("failed", "https://example.test/f.mp4", 1));
        failedCore.start(failed.id);
        failedCore.recordFailure(failed.id, "retry", 0L);
        failedCore.fail(failed.id, "network");
        DownloadItem afterFailure = failedCore.enqueue(failedCore.get(failed.id));
        check("failed identity can be enqueued again like DownloadQueue", afterFailure.id != failed.id
                && afterFailure.state == DownloadCore.QUEUED && afterFailure.attempts == 0);

        InMemoryPrefStore completedStore = new InMemoryPrefStore();
        DownloadCore completedCore = new DownloadCore(completedStore);
        DownloadItem completed = completedCore.enqueue(item("done", "https://example.test/d.mp4", 1));
        completedCore.start(completed.id);
        completedCore.complete(completed.id, 10, 10);
        DownloadItem duplicateCompleted = completedCore.enqueue(item("done", "https://example.test/d.mp4", 1));
        check("completed identity remains deduplicated", duplicateCompleted.id == completed.id
                && completedCore.snapshot().size() == 1);
    }

    private static void testQueueTransitions() throws Exception {
        DownloadCore core = new DownloadCore(new InMemoryPrefStore());
        DownloadItem first = core.enqueue(item("one", "https://example.test/1.mp4", 1));
        DownloadItem second = core.enqueue(item("two", "https://example.test/2.mp4", 1));
        DownloadItem started = core.startNext(1000);
        check("startNext starts first queued item", started != null && started.id == first.id
                && started.state == DownloadCore.DOWNLOADING);
        check("other item remains queued", core.get(second.id).state == DownloadCore.QUEUED);
        check("startNext does not start a concurrent download", core.startNext(1001L) == null);
        boolean concurrentRejected = false;
        try {
            core.start(second.id);
        } catch (IllegalStateException expected) {
            concurrentRejected = true;
        }
        check("explicit start rejects a concurrent download", concurrentRejected);
        core.updateProgress(first.id, 20, 100);
        check("progress is persisted", core.get(first.id).downloaded == 20
                && core.get(first.id).total == 100);
        check("pause downloading item", core.pause(first.id).state == DownloadCore.PAUSED
                && core.get(first.id).speed == 0);
        check("resume paused item", core.resume(first.id).state == DownloadCore.QUEUED
                && core.get(first.id).attempts == 0);
        check("start resumed item", core.start(first.id).state == DownloadCore.DOWNLOADING);
        check("complete item", core.complete(first.id, 100, 100).state == DownloadCore.COMPLETED);
        check("completed item cannot be cancelled", core.cancel(first.id).state == DownloadCore.COMPLETED);
        check("completed item cannot be failed", core.fail(first.id, "late").state == DownloadCore.COMPLETED);
        check("cancel queued item", core.cancel(second.id).state == DownloadCore.CANCELLED);
        boolean rejected = false;
        try {
            core.start(second.id);
        } catch (IllegalStateException expected) {
            rejected = true;
        }
        check("cancelled item cannot start", rejected);
    }

    private static void testRetryBackoffAndAttemptLimit() throws Exception {
        DownloadCore core = new DownloadCore(new InMemoryPrefStore(), 3, 1000L);
        DownloadItem item = core.enqueue(item("retry", "https://example.test/retry.mp4", 1));
        core.start(item.id);
        DownloadItem firstFailure = core.recordFailure(item.id, "io", 10000L);
        check("first failure schedules retry", firstFailure.state == DownloadCore.QUEUED
                && firstFailure.attempts == 1 && firstFailure.nextAttempt == 11000L
                && "io".equals(firstFailure.error));
        check("retry is not due early", core.startNext(10999L) == null);
        check("retry starts when due", core.startNext(11000L) != null
                && core.get(item.id).state == DownloadCore.DOWNLOADING);
        DownloadItem secondFailure = core.recordFailure(item.id, "io2", 20000L);
        check("second failure uses linear backoff", secondFailure.state == DownloadCore.QUEUED
                && secondFailure.attempts == 2 && secondFailure.nextAttempt == 22000L);
        core.startNext(22000L);
        DownloadItem lastFailure = core.recordFailure(item.id, "io3", 30000L);
        check("attempt limit becomes permanent failure", lastFailure.state == DownloadCore.FAILED
                && lastFailure.attempts == 3 && lastFailure.nextAttempt == 0);
        DownloadItem retried = core.retry(item.id);
        check("manual retry resets attempts", retried.state == DownloadCore.QUEUED
                && retried.attempts == 0 && retried.nextAttempt == 0
                && retried.error.isEmpty());
        core.start(item.id);
        DownloadItem permanent = core.recordFailure(item.id, "fatal", false, 40000L);
        check("non-retryable failure is permanent", permanent.state == DownloadCore.FAILED
                && permanent.attempts == 1 && permanent.nextAttempt == 0);
    }

    private static void testRecoveryRequiresExplicitResume() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        DownloadItem interrupted = item("interrupted", "https://example.test/i.mp4", 1);
        interrupted.id = 41;
        interrupted.state = DownloadItem.DOWNLOADING;
        interrupted.speed = 99;
        interrupted.nextAttempt = 123456;
        DownloadItem paused = item("paused", "https://example.test/p.mp4", 1);
        paused.id = 42;
        paused.state = DownloadItem.PAUSED;
        store.putRaw(DownloadCore.STORAGE_KEY, new JSONArray().put(interrupted.toJson())
                .put(paused.toJson()).toString());

        DownloadCore core = new DownloadCore(store);
        check("interrupted download returns to queued", core.get(41).state == DownloadCore.QUEUED
                && core.get(41).speed == 0 && core.get(41).nextAttempt == 0);
        check("recovery does not auto-start", core.isWaitingForUserResume()
                && core.startNext(999999L) == null && !core.hasRunnableWork());
        core.enqueue(item("new", "https://example.test/new.mp4", 1));
        check("enqueue does not bypass recovery gate", core.isWaitingForUserResume()
                && core.startNext(999999L) == null);
        DownloadCore restored = new DownloadCore(store);
        check("recovery state is durable", restored.get(41).state == DownloadCore.QUEUED
                && restored.get(42).state == DownloadCore.PAUSED);

        core.resumeAll();
        check("explicit resume releases recovery gate", !core.isWaitingForUserResume()
                && core.hasRunnableWork());
        check("resumeAll requeues paused items", core.get(42).state == DownloadCore.QUEUED
                && core.get(42).nextAttempt == 0);
        check("worker can start after explicit resume", core.startNext(999999L) != null);
    }

    private static void testSingleActiveDownloadAndTransitionGuards() throws Exception {
        DownloadCore core = new DownloadCore(new InMemoryPrefStore());
        DownloadItem first = core.enqueue(item("first", "https://example.test/first.mp4", 1));
        DownloadItem second = core.enqueue(item("second", "https://example.test/second.mp4", 1));
        boolean queuedCompleteRejected = false;
        try {
            core.complete(first.id, 1, 1);
        } catch (IllegalStateException expected) {
            queuedCompleteRejected = true;
        }
        check("queued item cannot complete", queuedCompleteRejected);
        core.start(first.id);
        check("startNext is blocked while another item is active", core.startNext(2L) == null);
        boolean concurrentRejected = false;
        try {
            core.start(second.id);
        } catch (IllegalStateException expected) {
            concurrentRejected = true;
        }
        check("explicit start cannot replace active item", concurrentRejected);
        core.pause(first.id);
        DownloadItem next = core.startNext(3L);
        check("next item starts after active item pauses", next != null && next.id == second.id);
        boolean queuedFailureRejected = false;
        try {
            core.recordFailure(first.id, "bad state", 4L);
        } catch (IllegalStateException expected) {
            queuedFailureRejected = true;
        }
        check("failure is recorded only for active item", queuedFailureRejected);
    }

    private static void testResumePreservesAttempts() throws Exception {
        DownloadCore core = new DownloadCore(new InMemoryPrefStore(), 3, 1000L);
        DownloadItem item = core.enqueue(item("resume", "https://example.test/resume.mp4", 1));
        core.start(item.id);
        core.recordFailure(item.id, "io", 0L);
        core.start(item.id);
        core.pause(item.id);
        DownloadItem resumed = core.resume(item.id);
        check("ordinary resume preserves retry count", resumed.state == DownloadCore.QUEUED
                && resumed.attempts == 1 && resumed.nextAttempt == 0);
    }

    private static void testRecoveryCommitFailure() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        DownloadItem interrupted = item("recovery-commit", "https://example.test/recovery.mp4", 1);
        interrupted.id = 51;
        interrupted.state = DownloadItem.DOWNLOADING;
        String before = new JSONArray().put(interrupted.toJson()).toString();
        store.putRaw(DownloadCore.STORAGE_KEY, before);
        store.setFailNextCommits(1);
        boolean rejected = false;
        try {
            new DownloadCore(store);
        } catch (IllegalStateException expected) {
            rejected = true;
        }
        check("failed recovery commit is reported", rejected);
        check("failed recovery commit leaves disk unchanged", before.equals(
                store.getString(DownloadCore.STORAGE_KEY, "")));
        DownloadCore recovered = new DownloadCore(store);
        check("recovery retry succeeds", recovered.get(51).state == DownloadCore.QUEUED);
    }

    private static void testFailedCommitKeepsMemoryAndDisk() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        DownloadCore core = new DownloadCore(store);
        DownloadItem item = core.enqueue(item("atomic", "https://example.test/a.mp4", 1));
        String before = store.getString(DownloadCore.STORAGE_KEY, "");
        store.setFailNextCommits(1);
        boolean rejected = false;
        try {
            core.start(item.id);
        } catch (IllegalStateException expected) {
            rejected = true;
        }
        check("failed commit is reported", rejected);
        check("failed commit leaves memory unchanged", core.get(item.id).state == DownloadCore.QUEUED);
        check("failed commit leaves disk unchanged", before.equals(
                store.getString(DownloadCore.STORAGE_KEY, "")));
        check("retry after failed commit succeeds", core.start(item.id).state == DownloadCore.DOWNLOADING);

        InMemoryPrefStore enqueueStore = new InMemoryPrefStore();
        DownloadCore enqueueCore = new DownloadCore(enqueueStore);
        enqueueStore.setFailNextCommits(1);
        boolean enqueueRejected = false;
        try {
            enqueueCore.enqueue(item("new", "https://example.test/new.mp4", 1));
        } catch (IllegalStateException expected) {
            enqueueRejected = true;
        }
        check("failed enqueue commit is reported", enqueueRejected && enqueueCore.snapshot().isEmpty());
        check("enqueue retry succeeds", enqueueCore.enqueue(item("new", "https://example.test/new.mp4", 1)) != null
                && enqueueCore.snapshot().size() == 1);
    }

    private static void testDefensiveCopies() throws Exception {
        DownloadCore core = new DownloadCore(new InMemoryPrefStore());
        DownloadItem source = item("copy", "https://example.test/copy.mp4", 1);
        DownloadItem added = core.enqueue(source);
        source.titleKey = "changed";
        added.state = DownloadItem.CANCELLED;
        check("input and returned items are defensive copies", "copy".equals(core.get(added.id).titleKey)
                && core.get(added.id).state == DownloadCore.QUEUED);
        DownloadItem snapshotItem = core.snapshot().get(0);
        snapshotItem.state = DownloadItem.COMPLETED;
        check("snapshot is a defensive copy", core.get(added.id).state == DownloadCore.QUEUED);
    }

    private static DownloadItem item(String titleKey, String url, int episode) {
        DownloadItem item = new DownloadItem();
        item.titleKey = titleKey;
        item.titleName = titleKey;
        item.url = url;
        item.epIndex = episode;
        item.epLabel = "Episode " + episode;
        item.sid = "sid-" + episode;
        item.state = DownloadItem.WAITING;
        item.total = -1;
        return item;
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
