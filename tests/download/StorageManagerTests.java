package com.myanimeworld.app.download;

import com.myanimeworld.app.DownloadItem;
import com.myanimeworld.app.storage.InMemoryPrefStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/** Plain-JVM filesystem tests for Stage VI.4 storage reliability. */
public final class StorageManagerTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testSpaceAndEstimate();
        testAtomicWriteAndAbort();
        testIntegrityAndChecksum();
        testCleanupAndRecovery();
        testSafeDelete();
        testPartialDeleteDoesNotRestoreMissingTarget();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static final class TargetDeleteCreatesPartDirectory extends File {
        TargetDeleteCreatesPartDirectory(String path) {
            super(path);
        }

        @Override public boolean delete() {
            boolean deleted = super.delete();
            if (deleted) {
                File part = new File(getPath() + ".part");
                if (!part.mkdir()) throw new IllegalStateException("could not create part directory");
            }
            return deleted;
        }
    }

    private static final class FakeSpaces implements StorageManager.SpaceProvider {
        long free = 1000;
        long total = 2000;

        @Override public long freeBytes(File directory) {
            return free;
        }

        @Override public long totalBytes(File directory) {
            return total;
        }
    }

    private static final class Fixture {
        File root;
        InMemoryPrefStore store;
        DownloadCore core;
        FakeSpaces spaces;
        StorageManager manager;
        Map<Integer, File> files = new HashMap<Integer, File>();
    }

    private static Fixture fixture() throws Exception {
        Fixture f = new Fixture();
        f.root = new File(System.getProperty("java.io.tmpdir"),
                "storage-manager-" + System.nanoTime());
        if (!f.root.mkdirs()) throw new IOException("could not create temp root");
        f.store = new InMemoryPrefStore();
        f.core = new DownloadCore(f.store);
        f.spaces = new FakeSpaces();
        StorageManager.FileLocator locator = new StorageManager.FileLocator() {
            @Override public File fileFor(DownloadItem item) {
                File file = f.files.get(item.id);
                return file == null ? new File(f.root, "item-" + item.id + ".mp4") : file;
            }
        };
        f.manager = new StorageManager(f.root, locator, f.core, f.spaces, null, 10);
        return f;
    }

    private static DownloadItem item(Fixture f, String title, int episode, long total) throws Exception {
        DownloadItem item = new DownloadItem();
        item.titleKey = title;
        item.titleName = title;
        item.epIndex = episode;
        item.epLabel = "Серия " + episode;
        item.sid = title + "-" + episode;
        item.url = "https://example.test/" + title + ".mp4";
        item.total = total;
        item.state = DownloadCore.QUEUED;
        return f.core.enqueue(item);
    }

    private static DownloadItem completed(Fixture f, DownloadItem item) throws Exception {
        f.core.start(item.id);
        long bytes = item.total > 0 ? item.total : 4;
        f.core.complete(item.id, bytes, bytes);
        return item;
    }

    private static void write(File file, byte[] data) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("mkdir failed");
        FileOutputStream out = new FileOutputStream(file, false);
        try {
            out.write(data);
        } finally {
            out.close();
        }
    }

    private static byte[] bytes(String value) throws Exception {
        return value.getBytes("UTF-8");
    }

    private static byte[] read(File file) throws IOException {
        return Files.readAllBytes(file.toPath());
    }

    private static void testSpaceAndEstimate() throws Exception {
        Fixture f = fixture();
        write(new File(f.root, "used.bin"), new byte[100]);
        DownloadItem item = item(f, "space", 1, 500);
        write(f.manager.fileFor(item), new byte[100]);

        StorageManager.SpaceInfo info = f.manager.spaceInfo();
        check("used space includes download files", info.usedBytes >= 100);
        check("free and total space are exposed", info.freeBytes == 1000 && info.totalBytes == 2000);
        StorageManager.SpaceEstimate estimate = f.manager.estimate(item);
        check("estimate subtracts existing bytes", estimate.existingBytes == 100
                && estimate.requiredBytes == 400 && estimate.allowed);
        f.spaces.free = 50;
        check("reserve protects insufficient space", !f.manager.estimate(item).allowed
                && f.manager.estimate(item).reason.equals(StorageManager.INSUFFICIENT_SPACE));
        boolean rejected = false;
        try {
            f.manager.requireSpace(item);
        } catch (IOException expected) {
            rejected = true;
        }
        check("requireSpace rejects low space", rejected);
        DownloadItem unknown = item(f, "unknown", 1, -1);
        check("unknown size does not invent a requirement", f.manager.estimate(unknown).allowed
                && f.manager.estimate(unknown).reason.equals(StorageManager.UNKNOWN_SIZE));
        f.spaces.free = -1;
        check("unknown free space fails closed for known size", !f.manager.estimate(item).allowed
                && f.manager.estimate(item).reason.equals(StorageManager.SPACE_UNKNOWN));
        check("space formatting", StorageManager.formatBytes(1024).equals("1.0 КБ"));
    }

    private static void testAtomicWriteAndAbort() throws Exception {
        Fixture f = fixture();
        File target = new File(f.root, "atomic.mp4");
        write(target, bytes("old"));
        StorageManager.AtomicWriter aborted = f.manager.atomicWriter(target);
        aborted.write(bytes("new"));
        aborted.abort();
        check("abort preserves previous target", new String(read(target), "UTF-8").equals("old"));
        check("abort removes temporary file", !new File(target.getPath() + ".part").exists());

        StorageManager.AtomicWriter committed = f.manager.atomicWriter(target);
        committed.write(bytes("new"));
        committed.commit();
        check("commit replaces target", new String(read(target), "UTF-8").equals("new"));
        check("commit leaves no partial", !new File(target.getPath() + ".part").exists());
        f.manager.writeAtomically(target, bytes("final"));
        check("convenience atomic write", new String(read(target), "UTF-8").equals("final"));

        File crashedTarget = new File(f.root, "crashed.mp4");
        File backup = new File(crashedTarget.getPath() + ".bak");
        write(backup, bytes("backup"));
        StorageManager.MaintenanceResult recovered = f.manager.recover();
        check("recovery restores interrupted backup", recovered.restoredBackups.contains(
                crashedTarget.getCanonicalPath()) && crashedTarget.exists() && !backup.exists()
                && new String(read(crashedTarget), "UTF-8").equals("backup"));
    }

    private static void testIntegrityAndChecksum() throws Exception {
        Fixture f = fixture();
        final String[] expected = {""};
        StorageManager.FileLocator locator = new StorageManager.FileLocator() {
            @Override public File fileFor(DownloadItem item) {
                return new File(f.root, "integrity.mp4");
            }
        };
        f.manager = new StorageManager(f.root, locator, f.core, f.spaces,
                new StorageManager.ChecksumRegistry() {
                    @Override public String sha256For(DownloadItem item) {
                        return expected[0];
                    }
                }, 10);
        DownloadItem item = item(f, "integrity", 1, 4);
        completed(f, item);
        File target = f.manager.fileFor(item);
        write(target, new byte[] {1, 2, 3, 4});
        expected[0] = StorageManager.sha256(target);
        check("valid size and checksum", f.manager.validate(item).valid);
        check("sha256 has stable representation", expected[0].length() == 64);

        write(target, new byte[] {1, 2, 3, 4, 5});
        check("wrong size is rejected", f.manager.validate(item).reason.equals("SIZE_MISMATCH"));
        write(target, new byte[] {1, 2, 3, 4});
        expected[0] = "0000000000000000000000000000000000000000000000000000000000000000";
        check("wrong checksum is rejected", f.manager.validate(item).reason.equals("CHECKSUM_MISMATCH"));
        DownloadItem htmlItem = item(f, "html", 1, 6);
        completed(f, htmlItem);
        write(f.manager.fileFor(htmlItem), bytes("<html>"));
        check("HTML content is rejected", f.manager.validate(htmlItem).reason.equals("INVALID_CONTENT"));
    }

    private static void testCleanupAndRecovery() throws Exception {
        Fixture f = fixture();
        DownloadItem stale = completed(f, item(f, "stale", 1, 4));
        write(f.manager.fileFor(stale), new byte[] {1, 2, 3, 4});
        File stalePart = f.manager.partialFileFor(stale);
        write(stalePart, new byte[] {1, 2});

        DownloadItem damaged = completed(f, item(f, "damaged", 1, 4));
        write(f.manager.fileFor(damaged), bytes("<html>"));
        File completePart = f.manager.partialFileFor(damaged);
        write(completePart, new byte[] {1, 2, 3, 4});

        DownloadItem partial = item(f, "partial", 1, 10);
        File partialFile = f.manager.partialFileFor(partial);
        write(partialFile, new byte[] {1, 2, 3});
        File orphan = new File(f.root, "orphan.tmp");
        write(orphan, new byte[] {9});

        StorageManager.MaintenanceResult cleaned = f.manager.cleanup();
        check("cleanup deletes stale partial", !stalePart.exists()
                && cleaned.deletedTempFiles.contains(stalePart.getCanonicalPath()));
        check("cleanup deletes orphan temp", !orphan.exists());
        check("cleanup quarantines damaged completed file", cleaned.quarantinedFiles.size() == 1);
        check("cleanup preserves valid partial for resume", cleaned.preservedPartials.contains(
                completePart.getCanonicalPath()) && completePart.exists());

        StorageManager.MaintenanceResult recovered = f.manager.recover();
        check("recovery promotes complete partial", recovered.promotedFiles.size() == 1
                && f.manager.fileFor(damaged).exists() && !completePart.exists());
        check("recovery preserves incomplete partial", recovered.preservedPartials.contains(
                partialFile.getCanonicalPath()) && partialFile.exists());
        check("recovered file passes integrity", f.manager.validate(damaged).valid);
    }

    private static void testSafeDelete() throws Exception {
        Fixture f = fixture();
        DownloadItem active = item(f, "active", 1, 4);
        f.core.start(active.id);
        File activeFile = f.manager.fileFor(active);
        write(activeFile, new byte[] {1, 2, 3, 4});
        StorageManager.DeleteResult activeDelete = f.manager.delete(active);
        check("active download cannot be deleted", !activeDelete.success
                && activeDelete.reason.equals("ACTIVE_DOWNLOAD") && activeFile.exists());

        f.core.pause(active.id);
        StorageManager.DeleteResult deleted = f.manager.deleteAndForget(active);
        check("safe delete removes files and queue entry", deleted.success && !activeFile.exists()
                && f.core.get(active.id) == null);

        DownloadItem queueFailure = item(f, "queue-failure", 1, 4);
        f.core.start(queueFailure.id);
        f.core.pause(queueFailure.id);
        File queueFailureFile = f.manager.fileFor(queueFailure);
        write(queueFailureFile, new byte[] {1, 2, 3, 4});
        f.store.setFailNextCommits(1);
        StorageManager.DeleteResult failedForget = f.manager.deleteAndForget(queueFailure);
        check("queue removal failure preserves both entry and files", !failedForget.success
                && failedForget.reason.equals("QUEUE_REMOVE_FAILED") && queueFailureFile.exists()
                && f.core.get(queueFailure.id) != null);

        DownloadItem deleteFailure = item(f, "delete-failure", 1, 4);
        File lockedFile = new File(f.root, "locked.mp4") {
            @Override public boolean delete() {
                return false;
            }
        };
        f.files.put(deleteFailure.id, lockedFile);
        write(lockedFile, new byte[] {1, 2, 3, 4});
        StorageManager.DeleteResult failedDelete = f.manager.deleteAndForget(deleteFailure);
        check("file deletion failure restores the queue entry", !failedDelete.success
                && failedDelete.reason.equals("DELETE_FAILED") && lockedFile.exists()
                && f.core.get(deleteFailure.id) != null);

        DownloadItem outside = item(f, "outside", 1, 4);
        File external = new File(System.getProperty("java.io.tmpdir"),
                "storage-manager-external-" + System.nanoTime() + ".mp4");
        write(external, new byte[] {1});
        f.files.put(outside.id, external);
        StorageManager.DeleteResult outsideDelete = f.manager.delete(outside);
        check("outside root deletion is rejected", !outsideDelete.success
                && outsideDelete.reason.equals("OUTSIDE_ROOT") && external.exists());
    }

    private static void testPartialDeleteDoesNotRestoreMissingTarget() throws Exception {
        Fixture f = fixture();
        DownloadItem item = item(f, "partial-delete", 1, 4);
        File target = new TargetDeleteCreatesPartDirectory(
                new File(f.root, "partial-target.mp4").getPath());
        f.files.put(item.id, target);
        write(target, new byte[] {1, 2, 3, 4});

        StorageManager.DeleteResult result = f.manager.deleteAndForget(item);
        check("partial deletion reports DELETE_FAILED", !result.success
                && result.reason.equals("DELETE_FAILED"));
        check("partial deletion does not restore entry for missing target",
                f.core.get(item.id) == null && !target.exists());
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
