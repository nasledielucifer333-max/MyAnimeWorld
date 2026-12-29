package com.myanimeworld.app.diagnostics;

import com.myanimeworld.app.storage.InMemoryPrefStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Plain-JVM tests for conservative recovery and temporary-file safety. */
public final class SafeRecoveryTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testInterruptedDownloadRecovery();
        testRetryBoundAndRedaction();
        testConflictAndStaleGeneration();
        testTemporaryCleanupSafety();
        testCorruptTemporaryState();
        testUiStateRestoreAndPersistence();
        testImpossibleRecoveryExplainsUserAction();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testInterruptedDownloadRecovery() throws Exception {
        File root = newTempRoot("download");
        try {
            File partial = new File(root, "episode.part");
            write(partial, "partial-data");
            final SafeRecovery recovery = new SafeRecovery(root);
            final int[] runs = {0};
            SafeRecovery.Task task = new SafeRecovery.Task("download-1",
                    SafeRecovery.TaskType.DOWNLOAD, "owner-a", 3,
                    SafeRecovery.TemporaryFile.confirmed(partial),
                    new SafeRecovery.TaskHandler() {
                        @Override public void run(SafeRecovery.Task task) {
                            runs[0]++;
                        }
                    });
            recovery.register(task);
            recovery.markInterrupted(task.id);
            SafeRecovery.RecoveryReport report = recovery.recoverDownloads("owner-b");
            check("download: interrupted task is recovered", report.recoveredCount == 1
                    && runs[0] == 1 && report.resultFor(task.id).status
                    == SafeRecovery.RecoveryStatus.OK);
            check("download: recovery does not delete partial", partial.isFile());
            check("download: terminal state is visible", recovery.getTask(task.id).status
                    == SafeRecovery.TaskStatus.SUCCEEDED);
        } finally {
            deleteTree(root);
        }
    }

    private static void testRetryBoundAndRedaction() {
        final SafeRecovery recovery = new SafeRecovery();
        final int[] runs = {0};
        SafeRecovery.Task task = new SafeRecovery.Task("failing", SafeRecovery.TaskType.BACKGROUND,
                "owner", 99, null, new SafeRecovery.TaskHandler() {
            @Override public void run(SafeRecovery.Task task) throws Exception {
                runs[0]++;
                throw new IOException("password=secret123");
            }
        });
        recovery.register(task);
        SafeRecovery.RecoveryResult first = recovery.retry(task.id, "owner");
        check("retry: first failure is retryable", first.status
                == SafeRecovery.RecoveryStatus.RETRYABLE && first.attempts == 1);
        SafeRecovery.RecoveryResult second = recovery.retry(task.id, "owner");
        check("retry: second failure is retryable", second.status
                == SafeRecovery.RecoveryStatus.RETRYABLE && second.attempts == 2);
        SafeRecovery.RecoveryResult third = recovery.retry(task.id, "owner");
        check("retry: hard cap is three attempts", third.status
                == SafeRecovery.RecoveryStatus.MANUAL_INTERVENTION && third.attempts == 3);
        SafeRecovery.RecoveryResult fourth = recovery.retry(task.id, "owner");
        check("retry: exhausted task is not invoked again", fourth.status
                == SafeRecovery.RecoveryStatus.MANUAL_INTERVENTION && runs[0] == 3);
        check("retry: technical error is redacted", !third.technicalDetails.contains("secret123")
                && third.technicalDetails.contains("[REDACTED]"));
        check("retry: duplicate registration cannot reset attempts",
                recovery.register(new SafeRecovery.Task(task.id, SafeRecovery.TaskType.BACKGROUND,
                        "other", 1, null, new SafeRecovery.TaskHandler() {
                    @Override public void run(SafeRecovery.Task task) { runs[0]++; }
                })).attempts == 3 && runs[0] == 3);
    }

    private static void testConflictAndStaleGeneration() {
        final SafeRecovery[] holder = {new SafeRecovery()};
        final SafeRecovery recovery = holder[0];
        final int[] runs = {0};
        final SafeRecovery.RecoveryResult[] nested = new SafeRecovery.RecoveryResult[2];
        SafeRecovery.Task task = new SafeRecovery.Task("conflict", SafeRecovery.TaskType.GENERIC,
                "owner-a", 3, null, new SafeRecovery.TaskHandler() {
            @Override public void run(SafeRecovery.Task task) {
                runs[0]++;
                nested[0] = recovery.retry(task.id, "owner-b");
                nested[1] = recovery.retry(task.id, "owner-a");
            }
        });
        recovery.register(task);
        SafeRecovery.RecoveryResult outer = recovery.retry(task.id, "owner-a");
        check("conflict: different owner cannot start duplicate", nested[0].status
                == SafeRecovery.RecoveryStatus.CONFLICT && nested[0].requiresUserAction);
        check("conflict: same owner does not duplicate active work", nested[1].status
                == SafeRecovery.RecoveryStatus.ALREADY_RUNNING);
        check("conflict: nested calls invoke handler only once", runs[0] == 1
                && outer.status == SafeRecovery.RecoveryStatus.OK);

        final int[] staleRuns = {0};
        SafeRecovery.Task stale = new SafeRecovery.Task("stale", SafeRecovery.TaskType.BACKGROUND,
                "owner-a", 3, null, new SafeRecovery.TaskHandler() {
            @Override public void run(SafeRecovery.Task task) {
                staleRuns[0]++;
                if (staleRuns[0] == 1) recovery.markInterrupted(task.id);
            }
        });
        recovery.register(stale);
        SafeRecovery.RecoveryResult interrupted = recovery.retry(stale.id, "owner-a");
        check("generation: old worker cannot overwrite interruption", interrupted.status
                == SafeRecovery.RecoveryStatus.CONFLICT && recovery.getTask(stale.id).status
                == SafeRecovery.TaskStatus.INTERRUPTED);
        SafeRecovery.RecoveryReport recovered = recovery.recoverInterrupted("owner-b");
        check("generation: new owner can recover interrupted work", recovered.recoveredCount == 1
                && staleRuns[0] == 2 && recovery.getTask(stale.id).status
                == SafeRecovery.TaskStatus.SUCCEEDED);
    }

    private static void testTemporaryCleanupSafety() throws Exception {
        File root = newTempRoot("cleanup");
        File outside = newTempRoot("outside");
        try {
            SafeRecovery recovery = new SafeRecovery(root);
            File confirmed = new File(root, "confirmed.tmp");
            write(confirmed, "temporary");
            check("cleanup: confirmed temp is removed", recovery.cleanupConfirmedTemp(
                    SafeRecovery.TemporaryFile.confirmed(confirmed)).status
                    == SafeRecovery.RecoveryStatus.CLEANED && !confirmed.exists());

            File unconfirmed = new File(root, "unconfirmed.tmp");
            write(unconfirmed, "temporary");
            check("cleanup: unconfirmed file is preserved", recovery.cleanupConfirmedTemp(
                    new SafeRecovery.TemporaryFile(unconfirmed, false)).status
                    == SafeRecovery.RecoveryStatus.MANUAL_INTERVENTION && unconfirmed.isFile());

            File userData = new File(root, "user-data.tmp");
            write(userData, "user");
            check("cleanup: userData wins over confirmation", recovery.cleanupConfirmedTemp(
                    new SafeRecovery.TemporaryFile(userData, true, true, false)).status
                    == SafeRecovery.RecoveryStatus.MANUAL_INTERVENTION && userData.isFile());

            String[] protectedNames = {"library", "history", "backup"};
            for (String name : protectedNames) {
                File directory = new File(root, name);
                check("cleanup: test directory created " + name, directory.mkdir());
                File protectedFile = new File(directory, "data.tmp");
                write(protectedFile, "protected");
                check("cleanup: protected path preserved " + name, recovery.cleanupConfirmedTemp(
                        SafeRecovery.TemporaryFile.confirmed(protectedFile)).status
                        == SafeRecovery.RecoveryStatus.MANUAL_INTERVENTION && protectedFile.isFile());
            }

            File corrupt = new File(root, "corrupt.tmp");
            write(corrupt, "not html");
            check("cleanup: explicitly corrupt file is preserved", recovery.cleanupConfirmedTemp(
                    SafeRecovery.TemporaryFile.confirmed(corrupt).asCorrupt()).status
                    == SafeRecovery.RecoveryStatus.CORRUPT && corrupt.isFile());
            File html = new File(root, "html.tmp");
            write(html, "<!doctype html><html>error</html>");
            check("cleanup: HTML temp is preserved", recovery.cleanupConfirmedTemp(
                    SafeRecovery.TemporaryFile.confirmed(html)).status
                    == SafeRecovery.RecoveryStatus.CORRUPT && html.isFile());

            File outsideFile = new File(outside, "outside.tmp");
            write(outsideFile, "outside");
            check("cleanup: outside temp root is preserved", recovery.cleanupConfirmedTemp(
                    SafeRecovery.TemporaryFile.confirmed(outsideFile)).status
                    == SafeRecovery.RecoveryStatus.MANUAL_INTERVENTION && outsideFile.isFile());

            File directory = new File(root, "directory.tmp");
            check("cleanup: directory test created", directory.mkdir());
            check("cleanup: directories are never recursively deleted", recovery.cleanupConfirmedTemp(
                    SafeRecovery.TemporaryFile.confirmed(directory)).status
                    == SafeRecovery.RecoveryStatus.MANUAL_INTERVENTION && directory.isDirectory());
            check("cleanup: missing confirmed temp is harmless", recovery.cleanupConfirmedTemp(
                    SafeRecovery.TemporaryFile.confirmed(new File(root, "missing.tmp"))).status
                    == SafeRecovery.RecoveryStatus.CLEANED);
        } finally {
            deleteTree(root);
            deleteTree(outside);
        }
    }

    private static void testCorruptTemporaryState() throws Exception {
        File root = newTempRoot("corrupt-state");
        try {
            final SafeRecovery recovery = new SafeRecovery(root);
            File empty = new File(root, "empty.part");
            check("corrupt: empty fixture created", empty.createNewFile());
            final int[] runs = {0};
            SafeRecovery.Task task = new SafeRecovery.Task("bad-download",
                    SafeRecovery.TaskType.DOWNLOAD, "owner", 3,
                    SafeRecovery.TemporaryFile.confirmed(empty), new SafeRecovery.TaskHandler() {
                @Override public void run(SafeRecovery.Task task) { runs[0]++; }
            });
            recovery.register(task);
            SafeRecovery.RecoveryResult result = recovery.retry(task.id, "owner");
            check("corrupt: invalid temp blocks operation", result.status
                    == SafeRecovery.RecoveryStatus.CORRUPT && result.requiresUserAction
                    && runs[0] == 0 && empty.isFile());
            check("corrupt: inspection explains without deleting", recovery.inspectTemporaryFile(
                    SafeRecovery.TemporaryFile.confirmed(empty)).status
                    == SafeRecovery.RecoveryStatus.CORRUPT && empty.isFile());
            check("corrupt: corrupt task cannot be retried blindly", recovery.retry(task.id, "owner")
                    .status == SafeRecovery.RecoveryStatus.CORRUPT && runs[0] == 0);
        } finally {
            deleteTree(root);
        }
    }

    private static void testUiStateRestoreAndPersistence() {
        InMemoryPrefStore store = new InMemoryPrefStore();
        SafeRecovery first = new SafeRecovery(store);
        Map<String, String> state = new LinkedHashMap<String, String>();
        state.put("selectedTab", "library");
        state.put("scroll", "42");
        state.put("password", "secret123");
        state.put("authToken", "token-value");
        SafeRecovery.RecoveryResult saved = first.saveUiState("MainActivity", state);
        check("ui: snapshot saved", saved.status == SafeRecovery.RecoveryStatus.OK);
        String raw = store.getString(SafeRecovery.UI_STORAGE_KEY, "");
        check("ui: credentials are not persisted", !raw.contains("secret123")
                && !raw.contains("token-value") && raw.contains("selectedTab"));
        Map<String, String> copy = first.getUiState("MainActivity");
        check("ui: sensitive keys are omitted", !copy.containsKey("password")
                && !copy.containsKey("authToken") && copy.size() == 2);
        copy.put("selectedTab", "changed");
        check("ui: returned snapshot is a copy", "library".equals(
                first.getUiState("MainActivity").get("selectedTab")));

        SafeRecovery recreated = new SafeRecovery(store);
        final Map<String, String> applied = new LinkedHashMap<String, String>();
        SafeRecovery.RecoveryResult restored = recreated.restoreUiState("MainActivity",
                new SafeRecovery.UiStateReceiver() {
                    @Override public void apply(Map<String, String> state) {
                        applied.putAll(state);
                    }
                });
        check("ui: new recovery instance restores snapshot", restored.status
                == SafeRecovery.RecoveryStatus.OK && "library".equals(applied.get("selectedTab"))
                && "42".equals(applied.get("scroll")));
        applied.put("scroll", "changed");
        check("ui: receiver receives a copy", "42".equals(
                recreated.getUiState("MainActivity").get("scroll")));

        store.setFailNextCommits(1);
        SafeRecovery.RecoveryResult failedSave = recreated.saveUiState("OtherActivity",
                java.util.Collections.singletonMap("tab", "one"));
        check("ui: commit failure is reported", failedSave.status
                == SafeRecovery.RecoveryStatus.MANUAL_INTERVENTION && failedSave.requiresUserAction);

        store.putRaw(SafeRecovery.UI_STORAGE_KEY, "{broken");
        final int[] calls = {0};
        SafeRecovery corrupt = new SafeRecovery(store);
        SafeRecovery.RecoveryResult corruptResult = corrupt.restoreUiState("MainActivity",
                new SafeRecovery.UiStateReceiver() {
                    @Override public void apply(Map<String, String> state) { calls[0]++; }
                });
        check("ui: corrupt snapshot is preserved and explained", corruptResult.status
                == SafeRecovery.RecoveryStatus.CORRUPT && calls[0] == 0
                && "{broken".equals(store.getString(SafeRecovery.UI_STORAGE_KEY, "")));
    }

    private static void testImpossibleRecoveryExplainsUserAction() {
        SafeRecovery recovery = new SafeRecovery();
        SafeRecovery.Task task = new SafeRecovery.Task("impossible", SafeRecovery.TaskType.GENERIC,
                "owner", 1, null, new SafeRecovery.TaskHandler() {
            @Override public void run(SafeRecovery.Task task) throws Exception {
                throw new IOException("disk failed");
            }
        });
        recovery.register(task);
        SafeRecovery.RecoveryResult result = recovery.retry(task.id, "owner");
        check("impossible: exhausted recovery asks for manual action", result.status
                == SafeRecovery.RecoveryStatus.MANUAL_INTERVENTION && result.requiresUserAction
                && result.message.contains("вручную") && result.message.contains("Пользовательские данные"));
        SafeRecovery.RecoveryResult missing = recovery.retry("missing", "owner");
        check("impossible: unknown operation is not silently ignored", missing.status
                == SafeRecovery.RecoveryStatus.NOT_FOUND && missing.requiresUserAction);
    }

    private static File newTempRoot(String label) throws IOException {
        File root = new File("/tmp/safe-recovery-" + label + "-" + System.nanoTime());
        if (!root.mkdir()) throw new IOException("could not create " + root);
        return root;
    }

    private static void write(File file, String value) throws IOException {
        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(value.getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        file.delete();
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
