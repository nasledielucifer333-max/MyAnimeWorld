package com.myanimeworld.app.download;

import com.myanimeworld.app.DownloadItem;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Filesystem storage, integrity and crash-safety for the Stage VI download core. */
public final class StorageManager {
    public interface FileLocator {
        File fileFor(DownloadItem item);
    }

    public interface SpaceProvider {
        long freeBytes(File directory);
        long totalBytes(File directory);
    }

    public interface ChecksumRegistry {
        String sha256For(DownloadItem item) throws Exception;
    }

    public static final long DEFAULT_RESERVE_BYTES = 32L * 1024L * 1024L;
    public static final String OK = "OK";
    public static final String UNKNOWN_SIZE = "UNKNOWN_SIZE";
    public static final String SPACE_UNKNOWN = "SPACE_UNKNOWN";
    public static final String INSUFFICIENT_SPACE = "INSUFFICIENT_SPACE";

    public static final class SpaceInfo {
        public final long usedBytes;
        public final long freeBytes;
        public final long totalBytes;
        public final long reserveBytes;

        SpaceInfo(long usedBytes, long freeBytes, long totalBytes, long reserveBytes) {
            this.usedBytes = usedBytes;
            this.freeBytes = freeBytes;
            this.totalBytes = totalBytes;
            this.reserveBytes = reserveBytes;
        }
    }

    public static final class SpaceEstimate {
        public final long requiredBytes;
        public final long existingBytes;
        public final long freeBytes;
        public final long reserveBytes;
        public final boolean allowed;
        public final String reason;

        SpaceEstimate(long requiredBytes, long existingBytes, long freeBytes,
                      long reserveBytes, boolean allowed, String reason) {
            this.requiredBytes = requiredBytes;
            this.existingBytes = existingBytes;
            this.freeBytes = freeBytes;
            this.reserveBytes = reserveBytes;
            this.allowed = allowed;
            this.reason = reason;
        }
    }

    public static final class IntegrityResult {
        public final boolean valid;
        public final String reason;
        public final long expectedBytes;
        public final long actualBytes;
        public final String expectedSha256;
        public final String actualSha256;

        IntegrityResult(boolean valid, String reason, long expectedBytes, long actualBytes,
                        String expectedSha256, String actualSha256) {
            this.valid = valid;
            this.reason = reason;
            this.expectedBytes = expectedBytes;
            this.actualBytes = actualBytes;
            this.expectedSha256 = expectedSha256;
            this.actualSha256 = actualSha256;
        }
    }

    public static final class MaintenanceResult {
        public final List<String> deletedTempFiles = new ArrayList<String>();
        public final List<String> quarantinedFiles = new ArrayList<String>();
        public final List<String> preservedPartials = new ArrayList<String>();
        public final List<String> promotedFiles = new ArrayList<String>();
        public final List<String> restoredBackups = new ArrayList<String>();
        public final List<String> errors = new ArrayList<String>();
    }

    public static final class DeleteResult {
        public boolean success = false;
        public String reason = OK;
        public final List<String> deletedFiles = new ArrayList<String>();
        public final List<String> errors = new ArrayList<String>();
    }

    public static final class JdkSpaceProvider implements SpaceProvider {
        @Override public long freeBytes(File directory) {
            return directory == null ? -1 : directory.getUsableSpace();
        }

        @Override public long totalBytes(File directory) {
            return directory == null ? -1 : directory.getTotalSpace();
        }
    }

    private final File root;
    private final FileLocator locator;
    private final SpaceProvider spaces;
    private final ChecksumRegistry checksums;
    private final long reserveBytes;
    private final DownloadCore queue;

    public StorageManager(File root, FileLocator locator) {
        this(root, locator, null, new JdkSpaceProvider(), null, DEFAULT_RESERVE_BYTES);
    }

    public StorageManager(File root, FileLocator locator, SpaceProvider spaces,
                          ChecksumRegistry checksums) {
        this(root, locator, null, spaces, checksums, DEFAULT_RESERVE_BYTES);
    }

    public StorageManager(File root, FileLocator locator, SpaceProvider spaces,
                          ChecksumRegistry checksums, long reserveBytes) {
        this(root, locator, null, spaces, checksums, reserveBytes);
    }

    public StorageManager(File root, FileLocator locator, DownloadCore queue) {
        this(root, locator, queue, new JdkSpaceProvider(), null, DEFAULT_RESERVE_BYTES);
    }

    public StorageManager(File root, FileLocator locator, DownloadCore queue,
                          SpaceProvider spaces, ChecksumRegistry checksums, long reserveBytes) {
        if (root == null || locator == null || spaces == null) {
            throw new IllegalArgumentException("root, locator and space provider are required");
        }
        if (reserveBytes < 0) throw new IllegalArgumentException("reserve must be non-negative");
        this.root = root.getAbsoluteFile();
        this.locator = locator;
        this.queue = queue;
        this.spaces = spaces;
        this.checksums = checksums;
        this.reserveBytes = reserveBytes;
        if (!this.root.exists() && !this.root.mkdirs()) {
            throw new IllegalArgumentException("could not create download root");
        }
        if (!this.root.isDirectory()) throw new IllegalArgumentException("download root is not a directory");
    }

    public File root() {
        return root;
    }

    public File fileFor(DownloadItem item) {
        return item == null ? null : locator.fileFor(item);
    }

    private DownloadItem current(DownloadItem item) {
        if (item == null || queue == null) return item;
        DownloadItem current = queue.get(item.id);
        return current == null ? item : current;
    }

    public File partialFileFor(DownloadItem item) {
        File file = fileFor(item);
        return file == null ? null : new File(file.getPath() + ".part");
    }

    public SpaceInfo spaceInfo() {
        long used = usedBytes(root);
        long free = spaces.freeBytes(root);
        long total = spaces.totalBytes(root);
        if (total <= 0 && free >= 0 && used >= 0) total = used + free;
        return new SpaceInfo(used, free, total, reserveBytes);
    }

    public long usedBytes() {
        return usedBytes(root);
    }

    private static long usedBytes(File file) {
        if (file == null || !file.exists() || Files.isSymbolicLink(file.toPath())) return 0;
        if (file.isFile()) return Math.max(0, file.length());
        long sum = 0;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) sum += usedBytes(child);
        return sum;
    }

    /** Estimate remaining bytes, including an existing partial file as resume offset. */
    public SpaceEstimate estimate(DownloadItem item) {
        if (item == null) throw new IllegalArgumentException("download item is required");
        item = current(item);
        File target = fileFor(item);
        File part = partialFileFor(item);
        long existing = 0;
        if (part != null && part.isFile()) existing = Math.max(0, part.length());
        else if (target != null && target.isFile()) existing = Math.max(0, target.length());
        long required = item.total > 0 ? Math.max(0, item.total - existing) : -1;
        SpaceInfo info = spaceInfo();
        boolean allowed;
        String reason;
        if (required < 0) {
            allowed = true;
            reason = UNKNOWN_SIZE;
        } else if (info.freeBytes < 0) {
            allowed = false;
            reason = SPACE_UNKNOWN;
        } else if (required == 0) {
            allowed = true;
            reason = OK;
        } else {
            long available = info.freeBytes - reserveBytes;
            allowed = info.freeBytes >= reserveBytes && available >= required;
            reason = allowed ? OK : INSUFFICIENT_SPACE;
        }
        return new SpaceEstimate(required, existing, info.freeBytes, reserveBytes, allowed, reason);
    }

    public void requireSpace(DownloadItem item) throws IOException {
        SpaceEstimate estimate = estimate(item);
        if (!estimate.allowed) throw new IOException(estimate.reason);
    }

    public IntegrityResult validate(DownloadItem item) {
        if (item == null) return new IntegrityResult(false, "INVALID_REQUEST", -1, -1, "", "");
        item = current(item);
        return validate(fileFor(item), item);
    }

    /** Validate a specific local file, including the configured checksum registry. */
    public IntegrityResult validate(File file, DownloadItem item) {
        if (item == null) return new IntegrityResult(false, "INVALID_REQUEST", -1, -1, "", "");
        String expected = null;
        try {
            expected = checksums == null ? null : checksums.sha256For(item);
        } catch (Exception e) {
            return new IntegrityResult(false, "CHECKSUM_REGISTRY_ERROR", item.total, -1, "", "");
        }
        return validateFile(file, item, expected);
    }

    public IntegrityResult validate(DownloadItem item, String expectedSha256) {
        if (item == null) return new IntegrityResult(false, "INVALID_REQUEST", -1, -1, "", "");
        item = current(item);
        return validateFile(fileFor(item), item, value(expectedSha256));
    }

    /** Basic size/content validation for callers that do not have a checksum registry. */
    public static IntegrityResult validateLocalFile(File file, DownloadItem item) {
        if (item == null) return new IntegrityResult(false, "INVALID_REQUEST", -1, -1, "", "");
        return validateFile(file, item, "");
    }

    private static IntegrityResult validateFile(File file, DownloadItem item, String expectedSha256) {
        if (file == null || !file.exists()) {
            return new IntegrityResult(false, "MISSING", item.total, -1, value(expectedSha256), "");
        }
        if (!file.isFile()) return new IntegrityResult(false, "NOT_FILE", item.total, -1, value(expectedSha256), "");
        long actual = file.length();
        if (actual <= 0) return new IntegrityResult(false, "EMPTY", item.total, actual, value(expectedSha256), "");
        if (item.total > 0 && actual != item.total) {
            return new IntegrityResult(false, "SIZE_MISMATCH", item.total, actual, value(expectedSha256), "");
        }
        if (looksLikeHtml(file)) {
            return new IntegrityResult(false, "INVALID_CONTENT", item.total, actual, value(expectedSha256), "");
        }
        if (!value(expectedSha256).isEmpty()) {
            try {
                String actualHash = sha256(file);
                if (!expectedSha256.equalsIgnoreCase(actualHash)) {
                    return new IntegrityResult(false, "CHECKSUM_MISMATCH", item.total, actual,
                            expectedSha256, actualHash);
                }
                return new IntegrityResult(true, OK, item.total, actual, expectedSha256, actualHash);
            } catch (IOException e) {
                return new IntegrityResult(false, "CHECKSUM_ERROR", item.total, actual,
                        expectedSha256, "");
            }
        }
        return new IntegrityResult(true, OK, item.total, actual, "", "");
    }

    public static String sha256(File file) throws IOException {
        if (file == null || !file.isFile()) throw new IOException("file is not readable");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            FileInputStream in = new FileInputStream(file);
            try {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = in.read(buffer)) >= 0) if (count > 0) digest.update(buffer, 0, count);
            } finally {
                in.close();
            }
            byte[] bytes = digest.digest();
            StringBuilder out = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) out.append(String.format(Locale.US, "%02x", b & 0xff));
            return out.toString();
        } catch (Exception e) {
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException("SHA-256 failed", e);
        }
    }

    /** Clean orphan/corrupt temp files and quarantine invalid completed files. */
    public MaintenanceResult cleanup() {
        return maintain(false);
    }

    /** Recover interrupted writes; complete valid .part files are promoted atomically. */
    public MaintenanceResult recover() {
        return maintain(true);
    }

    private MaintenanceResult maintain(boolean recover) {
        MaintenanceResult out = new MaintenanceResult();
        if (recover) recoverBackups(out);
        Set<String> handledTemp = new HashSet<String>();
        for (DownloadItem item : downloadsSnapshot()) {
            if (item == null) continue;
            File target = fileFor(item);
            File part = partialFileFor(item);
            if (!inside(target) || !inside(part)) {
                out.errors.add("outside download root: " + String.valueOf(target));
                continue;
            }
            handledTemp.add(path(part));
            boolean targetExists = target.exists();
            if (targetExists && item.state == DownloadCore.COMPLETED) {
                IntegrityResult integrity = validate(item);
                if (!integrity.valid) {
                    String quarantined = quarantine(target);
                    if (quarantined == null) out.errors.add("could not quarantine: " + target);
                    else out.quarantinedFiles.add(quarantined);
                    targetExists = target.exists();
                } else if (part.exists()) {
                    if (deleteFile(part)) out.deletedTempFiles.add(path(part));
                    else out.errors.add("could not delete stale partial: " + part);
                }
            }
            if (!targetExists && part.exists()) {
                if (recover && canPromote(item, part)) {
                    try {
                        moveAtomic(part, target);
                        out.promotedFiles.add(path(target));
                    } catch (IOException e) {
                        out.errors.add("could not promote partial: " + part + " -> " + e.getMessage());
                    }
                } else if (isBadTemp(item, part)) {
                    if (deleteFile(part)) out.deletedTempFiles.add(path(part));
                    else out.errors.add("could not delete corrupt partial: " + part);
                } else {
                    out.preservedPartials.add(path(part));
                }
            } else if (targetExists && part.exists() && item.state != DownloadCore.COMPLETED) {
                out.preservedPartials.add(path(part));
            }
        }
        for (File temp : findTempFiles()) {
            if (handledTemp.contains(path(temp))) continue;
            if (deleteFile(temp)) out.deletedTempFiles.add(path(temp));
            else out.errors.add("could not delete orphan temp: " + temp);
        }
        return out;
    }

    private List<DownloadItem> downloadsSnapshot() {
        return queue == null ? new ArrayList<DownloadItem>() : queue.snapshot();
    }

    private boolean canPromote(DownloadItem item, File part) {
        if (part == null || !part.isFile() || part.length() <= 0) return false;
        if (item.total > 0 && part.length() != item.total) return false;
        String expected = expectedChecksum(item);
        if (item.total <= 0 && value(expected).isEmpty()) return false;
        return validateFile(part, item, expected).valid;
    }

    private String expectedChecksum(DownloadItem item) {
        if (checksums == null) return "";
        try {
            return value(checksums.sha256For(item));
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean isBadTemp(DownloadItem item, File part) {
        if (part == null || !part.isFile() || part.length() <= 0) return true;
        if (item.total > 0 && part.length() > item.total) return true;
        return looksLikeHtml(part);
    }

    private String quarantine(File file) {
        if (file == null || !file.exists()) return null;
        File destination = new File(file.getParentFile(),
                file.getName() + ".corrupt-" + System.nanoTime());
        return file.renameTo(destination) ? path(destination) : null;
    }

    private void recoverBackups(MaintenanceResult out) {
        List<File> backups = new ArrayList<File>();
        collectBackups(root, backups, new HashSet<String>());
        for (File backup : backups) {
            String name = backup.getName();
            File target = new File(backup.getParentFile(), name.substring(0, name.length() - 4));
            if (target.exists()) {
                out.errors.add("backup kept because target exists: " + backup);
                continue;
            }
            try {
                Files.move(backup.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                out.restoredBackups.add(path(target));
            } catch (IOException e) {
                out.errors.add("could not restore backup: " + backup + " -> " + e.getMessage());
            }
        }
    }

    private static void collectBackups(File file, List<File> out, Set<String> visited) {
        if (file == null || !file.exists() || !visited.add(path(file))) return;
        if (Files.isSymbolicLink(file.toPath())) return;
        if (file.isFile()) {
            if (file.getName().endsWith(".bak")) out.add(file);
            return;
        }
        File[] children = file.listFiles();
        if (children != null) for (File child : children) collectBackups(child, out, visited);
    }

    private List<File> findTempFiles() {
        List<File> out = new ArrayList<File>();
        collectTempFiles(root, out, new HashSet<String>());
        return out;
    }

    private static void collectTempFiles(File file, List<File> out, Set<String> visited) {
        if (file == null || !file.exists() || !visited.add(path(file))) return;
        if (Files.isSymbolicLink(file.toPath())) return;
        if (file.isFile()) {
            String name = file.getName();
            if (name.endsWith(".part") || name.endsWith(".tmp")) out.add(file);
            return;
        }
        File[] children = file.listFiles();
        if (children != null) for (File child : children) collectTempFiles(child, out, visited);
    }

    /** Delete files only for a non-active item and only inside the download root. */
    public DeleteResult delete(DownloadItem item) {
        DeleteResult out = new DeleteResult();
        if (item == null) {
            out.reason = "INVALID_REQUEST";
            return out;
        }
        if (queue != null) {
            DownloadItem current = queue.get(item.id);
            if (current == null) {
                out.reason = "DOWNLOAD_NOT_FOUND";
                return out;
            }
            item = current;
        }
        if (item.state == DownloadCore.DOWNLOADING) {
            out.reason = "ACTIVE_DOWNLOAD";
            return out;
        }
        File target = fileFor(item);
        File part = partialFileFor(item);
        if (!inside(target) || !inside(part)) {
            out.reason = "OUTSIDE_ROOT";
            return out;
        }
        return deleteFiles(target, part);
    }

    /**
     * Remove the queue entry first, then delete the paths captured for that entry.
     * If the queue commit fails, no file is touched. If deletion fails while the
     * target still exists, the entry is restored; if the target was already deleted,
     * the entry remains removed so the two states cannot diverge.
     */
    public DeleteResult deleteAndForget(DownloadItem item) {
        DeleteResult out = new DeleteResult();
        if (queue == null) {
            out.reason = "QUEUE_NOT_ATTACHED";
            return out;
        }
        if (item == null) {
            out.reason = "INVALID_REQUEST";
            return out;
        }
        DownloadItem current = queue.get(item.id);
        if (current == null) {
            out.reason = "DOWNLOAD_NOT_FOUND";
            return out;
        }
        if (current.state == DownloadCore.DOWNLOADING) {
            out.reason = "ACTIVE_DOWNLOAD";
            return out;
        }
        File target = fileFor(current);
        File part = partialFileFor(current);
        if (!inside(target) || !inside(part)) {
            out.reason = "OUTSIDE_ROOT";
            return out;
        }
        String validationError = deletionValidationError(target, part);
        if (validationError != null) {
            out.success = false;
            out.reason = "DELETE_FAILED";
            out.errors.add(validationError);
            return out;
        }
        int entryIndex = indexOf(queue().snapshot(), current.id);
        if (entryIndex < 0) {
            out.reason = "DOWNLOAD_NOT_FOUND";
            return out;
        }
        boolean waitingForUserResume = queue().isWaitingForUserResume();
        try {
            queue().remove(current.id);
        } catch (RuntimeException e) {
            out.success = false;
            out.reason = "QUEUE_REMOVE_FAILED";
            out.errors.add(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            return out;
        }
        DeleteResult deleted = deleteFiles(target, part);
        if (!deleted.success && target != null && target.exists()) {
            try {
                queue().restore(entryIndex, current, waitingForUserResume);
            } catch (RuntimeException restoreError) {
                deleted.errors.add("QUEUE_RESTORE_FAILED: "
                        + (restoreError.getMessage() == null
                        ? restoreError.getClass().getSimpleName() : restoreError.getMessage()));
            }
        }
        return deleted;
    }

    private static String deletionValidationError(File target, File part) {
        for (File file : new File[] {target, part}) {
            if (file != null && file.exists() && !file.isFile()) {
                return "not a regular file: " + file;
            }
        }
        return null;
    }

    private static int indexOf(List<DownloadItem> items, int id) {
        for (int i = 0; i < items.size(); i++) if (items.get(i).id == id) return i;
        return -1;
    }

    private DeleteResult deleteFiles(File target, File part) {
        DeleteResult out = new DeleteResult();
        boolean success = true;
        for (File file : new File[] {target, part}) {
            if (file == null || !file.exists()) continue;
            if (!file.isFile()) {
                success = false;
                out.errors.add("not a regular file: " + file);
                continue;
            }
            if (deleteFile(file)) out.deletedFiles.add(path(file));
            else {
                success = false;
                out.errors.add("could not delete: " + file);
            }
        }
        if (success && target != null) removeEmptyParents(target.getParentFile());
        out.success = success;
        if (!success) out.reason = "DELETE_FAILED";
        return out;
    }

    private DownloadCore queue() {
        if (queue == null) throw new IllegalStateException("download queue is not attached");
        return queue;
    }

    private void removeEmptyParents(File directory) {
        File current = directory;
        while (current != null && !current.equals(root) && inside(current)) {
            File[] children = current.listFiles();
            if (children == null || children.length > 0 || !current.delete()) break;
            current = current.getParentFile();
        }
    }

    private static boolean deleteFile(File file) {
        return file == null || !file.exists() || file.delete();
    }

    private boolean inside(File file) {
        if (file == null) return false;
        try {
            String rootPath = root.getCanonicalPath();
            String filePath = file.getCanonicalPath();
            return filePath.startsWith(rootPath + File.separator);
        } catch (IOException e) {
            return false;
        }
    }

    private static String path(File file) {
        try {
            return file == null ? "" : file.getCanonicalPath();
        } catch (IOException e) {
            return file == null ? "" : file.getAbsolutePath();
        }
    }

    private static boolean looksLikeHtml(File file) {
        if (file == null || !file.isFile()) return false;
        try {
            FileInputStream in = new FileInputStream(file);
            try {
                byte[] data = new byte[Math.min(4096, (int) Math.min(Integer.MAX_VALUE, file.length()))];
                int count = in.read(data);
                if (count <= 0) return false;
                String text = new String(data, 0, count, "UTF-8").trim().toLowerCase(Locale.ROOT);
                return text.startsWith("<!doctype html") || text.startsWith("<html")
                        || text.startsWith("<head") || text.startsWith("<body")
                        || text.contains("<html") || text.contains("<!doctype html");
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return false;
        }
    }

    public AtomicWriter atomicWriter(DownloadItem item) throws IOException {
        return new AtomicWriter(fileFor(item));
    }

    public AtomicWriter atomicWriter(File target) throws IOException {
        return new AtomicWriter(target);
    }

    public void writeAtomically(File target, byte[] data) throws IOException {
        AtomicWriter writer = new AtomicWriter(target);
        try {
            writer.write(data);
            writer.commit();
        } catch (IOException e) {
            writer.abort();
            throw e;
        } catch (RuntimeException e) {
            writer.abort();
            throw e;
        }
    }

    /** A target is replaced only after the temporary file is synced and closed. */
    public static final class AtomicWriter {
        private final File target;
        private final File temp;
        private FileOutputStream out;
        private boolean closed;
        private boolean committed;

        AtomicWriter(File target) throws IOException {
            if (target == null) throw new IOException("target is required");
            this.target = target.getAbsoluteFile();
            this.temp = new File(this.target.getPath() + ".part");
            File parent = this.target.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IOException("could not create target directory");
            }
            if (temp.exists() && !temp.delete()) throw new IOException("could not clear old partial");
            out = new FileOutputStream(temp, false);
        }

        public void write(byte[] data) throws IOException {
            if (closed || data == null) throw new IOException("writer is closed or data is null");
            out.write(data);
        }

        public void commit() throws IOException {
            if (closed) throw new IOException("writer is closed");
            out.flush();
            out.getFD().sync();
            out.close();
            closed = true;
            moveAtomic(temp, target);
            committed = true;
        }

        public void abort() {
            if (!closed) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
                closed = true;
            }
            if (!committed && temp.exists()) temp.delete();
        }
    }

    private static void moveAtomic(File source, File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("could not create target directory");
        }
        File backup = null;
        if (target.exists()) {
            backup = new File(target.getPath() + ".bak");
            if (backup.exists() && !backup.delete()) throw new IOException("could not clear old backup");
            if (!target.renameTo(backup)) throw new IOException("could not back up target");
        }
        try {
            try {
                Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            if (backup != null && backup.exists()) backup.delete();
        } catch (Exception e) {
            if (backup != null && backup.exists() && !target.exists()) backup.renameTo(target);
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException("atomic move failed", e);
        }
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0) return "?";
        if (bytes < 1024) return bytes + " Б";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f КБ", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.1f МБ", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.2f ГБ", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
