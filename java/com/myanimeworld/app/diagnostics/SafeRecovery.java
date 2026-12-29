package com.myanimeworld.app.diagnostics;

import com.myanimeworld.app.storage.PrefStore;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Conservative recovery primitives for interrupted work.
 *
 * <p>This class deliberately does not own the application's download queue or
 * storage manager. A owning component registers a task and supplies the one
 * operation that is safe to repeat. Recovery performs at most one invocation
 * per task per call; it never recursively retries. Active tasks are claimed by
 * an owner token and a generation, so an old worker cannot complete over a new
 * recovery attempt.</p>
 *
 * <p>No task recovery deletes files. Temporary files are removed only by an
 * explicit cleanup call which requires confirmation, excludes user data and
 * protected library/history/backup paths, and refuses corrupt files.</p>
 */
public final class SafeRecovery {
    public static final String UI_STORAGE_KEY = "safe_recovery_ui_v1";
    public static final int DEFAULT_MAX_ATTEMPTS = 3;
    public static final int MAX_ATTEMPTS = 3;
    public static final int MAX_TEXT_LENGTH = 1000;
    public static final int MAX_UI_ACTIVITIES = 50;
    public static final int MAX_UI_VALUES = 100;
    public static final int MAX_UI_STORE_CHARS = 100000;

    public enum TaskType { DOWNLOAD, BACKGROUND, UI, GENERIC }

    public enum TaskStatus {
        PENDING,
        RUNNING,
        RECOVERING,
        INTERRUPTED,
        FAILED,
        SUCCEEDED,
        CORRUPT,
        MANUAL_INTERVENTION
    }

    public enum RecoveryStatus {
        OK,
        RETRYABLE,
        ALREADY_RUNNING,
        CONFLICT,
        CORRUPT,
        MANUAL_INTERVENTION,
        CLEANED,
        NOT_FOUND
    }

    /** One explicitly safe operation to invoke during recovery. */
    public interface TaskHandler {
        void run(Task task) throws Exception;
    }

    /** Applies a copied UI snapshot to a recreated screen. */
    public interface UiStateReceiver {
        void apply(Map<String, String> state) throws Exception;
    }

    /**
     * Describes a file without granting deletion by itself. In particular,
     * userData=true always wins over confirmedTemporary=true.
     */
    public static final class TemporaryFile {
        public final File file;
        public final boolean confirmedTemporary;
        public final boolean userData;
        public final boolean corrupt;

        public TemporaryFile(File file, boolean confirmedTemporary) {
            this(file, confirmedTemporary, false, false);
        }

        public TemporaryFile(File file, boolean confirmedTemporary,
                             boolean userData, boolean corrupt) {
            this.file = file;
            this.confirmedTemporary = confirmedTemporary;
            this.userData = userData;
            this.corrupt = corrupt;
        }

        public static TemporaryFile confirmed(File file) {
            return new TemporaryFile(file, true, false, false);
        }

        public static TemporaryFile userData(File file) {
            return new TemporaryFile(file, false, true, false);
        }

        public TemporaryFile asCorrupt() {
            return new TemporaryFile(file, confirmedTemporary, userData, true);
        }
    }

    /** Immutable task configuration. The handler is supplied by the owner. */
    public static final class Task {
        public final String id;
        public final TaskType type;
        public final String ownerToken;
        public final int maxAttempts;
        public final TemporaryFile temporaryFile;
        public final TaskHandler handler;

        public Task(String id, TaskType type, String ownerToken, int maxAttempts,
                    TemporaryFile temporaryFile, TaskHandler handler) {
            if (id == null || id.trim().isEmpty()) {
                throw new IllegalArgumentException("task id is required");
            }
            if (handler == null) throw new IllegalArgumentException("task handler is required");
            this.id = limit(id.trim(), 120);
            this.type = type == null ? TaskType.GENERIC : type;
            this.ownerToken = value(ownerToken);
            this.maxAttempts = maxAttempts <= 0 ? DEFAULT_MAX_ATTEMPTS
                    : Math.min(maxAttempts, MAX_ATTEMPTS);
            this.temporaryFile = temporaryFile;
            this.handler = handler;
        }

        public Task(String id, TaskType type, String ownerToken,
                    TemporaryFile temporaryFile, TaskHandler handler) {
            this(id, type, ownerToken, DEFAULT_MAX_ATTEMPTS, temporaryFile, handler);
        }
    }

    /** Immutable snapshot of a task's recovery state. */
    public static final class TaskState {
        public final String taskId;
        public final TaskType type;
        public final TaskStatus status;
        public final int attempts;
        public final int maxAttempts;
        public final String ownerToken;
        public final String lastError;
        public final long updatedAtMs;
        public final long generation;

        private TaskState(String taskId, TaskType type, TaskStatus status, int attempts,
                          int maxAttempts, String ownerToken, String lastError,
                          long updatedAtMs, long generation) {
            this.taskId = taskId;
            this.type = type;
            this.status = status;
            this.attempts = attempts;
            this.maxAttempts = maxAttempts;
            this.ownerToken = clean(ownerToken);
            this.lastError = clean(lastError);
            this.updatedAtMs = updatedAtMs;
            this.generation = generation;
        }

        public boolean canRetry() {
            return !isActive(status) && status != TaskStatus.SUCCEEDED
                    && status != TaskStatus.CORRUPT && status != TaskStatus.MANUAL_INTERVENTION
                    && attempts < maxAttempts;
        }
    }

    /** User-readable result; technicalDetails never contains a stack trace. */
    public static final class RecoveryResult {
        public final String taskId;
        public final RecoveryStatus status;
        public final String message;
        public final String technicalDetails;
        public final int attempts;
        public final boolean requiresUserAction;

        private RecoveryResult(String taskId, RecoveryStatus status, String message,
                               String technicalDetails, int attempts,
                               boolean requiresUserAction) {
            this.taskId = clean(taskId);
            this.status = status == null ? RecoveryStatus.MANUAL_INTERVENTION : status;
            this.message = clean(message);
            this.technicalDetails = clean(technicalDetails);
            this.attempts = Math.max(0, attempts);
            this.requiresUserAction = requiresUserAction;
        }

        public boolean isSuccess() {
            return status == RecoveryStatus.OK || status == RecoveryStatus.CLEANED;
        }
    }

    /** Finite batch result from recoverInterrupted/recoverDownloads. */
    public static final class RecoveryReport {
        public final List<RecoveryResult> results;
        public final int recoveredCount;
        public final int failedCount;
        public final boolean requiresUserAction;

        private RecoveryReport(List<RecoveryResult> results) {
            this.results = new ArrayList<RecoveryResult>(results);
            int recovered = 0;
            int failed = 0;
            boolean userAction = false;
            for (RecoveryResult result : results) {
                if (result.status == RecoveryStatus.OK) recovered++;
                else if (result.status != RecoveryStatus.ALREADY_RUNNING) failed++;
                if (result.requiresUserAction) userAction = true;
            }
            this.recoveredCount = recovered;
            this.failedCount = failed;
            this.requiresUserAction = userAction;
        }

        public RecoveryResult resultFor(String taskId) {
            for (RecoveryResult result : results) {
                if (result.taskId.equals(clean(taskId))) return result;
            }
            return null;
        }
    }

    private static final class RuntimeState {
        TaskStatus status = TaskStatus.PENDING;
        int attempts = 0;
        String ownerToken = "";
        String lastError = "";
        long updatedAtMs = System.currentTimeMillis();
        long generation = 0L;
    }

    private final PrefStore store;
    private final File tempRoot;
    private final Map<String, Task> tasks = new LinkedHashMap<String, Task>();
    private final Map<String, RuntimeState> runtimes = new LinkedHashMap<String, RuntimeState>();
    private final LinkedHashMap<String, Map<String, String>> uiStates =
            new LinkedHashMap<String, Map<String, String>>();
    private boolean uiStorageCorrupt = false;

    public SafeRecovery() {
        this(null, null);
    }

    public SafeRecovery(PrefStore store) {
        this(store, null);
    }

    public SafeRecovery(File tempRoot) {
        this(null, tempRoot);
    }

    public SafeRecovery(PrefStore store, File tempRoot) {
        this.store = store;
        this.tempRoot = tempRoot;
        loadUiStates();
    }

    /**
     * Registers a task once. Duplicate registration never replaces a handler or
     * resets its attempt counter, which prevents bypassing the retry bound.
     */
    public synchronized TaskState register(Task task) {
        if (task == null) throw new IllegalArgumentException("task is required");
        Task existing = tasks.get(task.id);
        if (existing != null) return snapshot(existing, runtimes.get(task.id));
        tasks.put(task.id, task);
        RuntimeState state = new RuntimeState();
        state.ownerToken = value(task.ownerToken);
        runtimes.put(task.id, state);
        return snapshot(task, state);
    }

    public synchronized TaskState getTask(String taskId) {
        Task task = tasks.get(cleanId(taskId));
        return task == null ? null : snapshot(task, runtimes.get(task.id));
    }

    public synchronized List<TaskState> getTasks() {
        List<TaskState> out = new ArrayList<TaskState>();
        for (Map.Entry<String, Task> entry : tasks.entrySet()) {
            out.add(snapshot(entry.getValue(), runtimes.get(entry.getKey())));
        }
        return out;
    }

    /**
     * Marks work as interrupted and invalidates its old generation. The next
     * recovery caller may claim it; an old worker's completion is ignored.
     */
    public synchronized TaskState markInterrupted(String taskId) {
        Task task = tasks.get(cleanId(taskId));
        RuntimeState state = runtimes.get(cleanId(taskId));
        if (task == null || state == null) return null;
        if (state.status == TaskStatus.SUCCEEDED || state.status == TaskStatus.CORRUPT
                || state.status == TaskStatus.MANUAL_INTERVENTION) return snapshot(task, state);
        if (state.status == TaskStatus.FAILED && state.attempts >= task.maxAttempts) {
            state.status = TaskStatus.MANUAL_INTERVENTION;
            state.ownerToken = "";
            state.updatedAtMs = System.currentTimeMillis();
            return snapshot(task, state);
        }
        state.status = TaskStatus.INTERRUPTED;
        state.ownerToken = "";
        state.generation++;
        state.updatedAtMs = System.currentTimeMillis();
        return snapshot(task, state);
    }

    public RecoveryReport recoverInterrupted() {
        return recoverInterrupted(null, "");
    }

    public RecoveryReport recoverInterrupted(String ownerToken) {
        return recoverInterrupted(null, ownerToken);
    }

    /** Recovers only one finite snapshot of interrupted tasks of a given type. */
    public RecoveryReport recoverInterrupted(TaskType type, String ownerToken) {
        List<String> ids = new ArrayList<String>();
        synchronized (this) {
            for (Map.Entry<String, Task> entry : tasks.entrySet()) {
                RuntimeState state = runtimes.get(entry.getKey());
                if (state != null && state.status == TaskStatus.INTERRUPTED
                        && (type == null || entry.getValue().type == type)) {
                    ids.add(entry.getKey());
                }
            }
        }
        List<RecoveryResult> results = new ArrayList<RecoveryResult>();
        for (String id : ids) results.add(execute(id, ownerToken, true));
        return new RecoveryReport(results);
    }

    /** Resumes only explicitly registered, interrupted download tasks. */
    public RecoveryReport recoverDownloads(String ownerToken) {
        return recoverInterrupted(TaskType.DOWNLOAD, ownerToken);
    }

    public RecoveryResult retry(String taskId) {
        return retry(taskId, "");
    }

    /** Performs exactly one attempt; a failure is never recursively retried. */
    public RecoveryResult retry(String taskId, String ownerToken) {
        return execute(taskId, ownerToken, false);
    }

    public RecoveryResult start(String taskId, String ownerToken) {
        return retry(taskId, ownerToken);
    }

    private RecoveryResult execute(String taskId, String ownerToken, boolean recovery) {
        final Task task;
        final RuntimeState state;
        final long generation;
        final int attempt;
        final String caller;
        synchronized (this) {
            task = tasks.get(cleanId(taskId));
            if (task == null) return notFound(taskId);
            state = runtimes.get(task.id);
            if (state.status == TaskStatus.SUCCEEDED) {
                return result(task.id, RecoveryStatus.OK,
                        "Операция уже завершена; повторный запуск не нужен", "", state.attempts, false);
            }
            if (state.status == TaskStatus.CORRUPT) {
                return corrupt(task, state, "Временные данные повреждены; файл сохранён для диагностики");
            }
            if (state.status == TaskStatus.MANUAL_INTERVENTION) {
                return manual(task, state, "Восстановление невозможно: попробуйте операцию вручную");
            }
            caller = value(ownerToken).isEmpty() ? value(task.ownerToken) : value(ownerToken);
            if (isActive(state.status)) {
                if (state.ownerToken.equals(caller)) {
                    return result(task.id, RecoveryStatus.ALREADY_RUNNING,
                            "Операция уже выполняется; дублирующий запуск не выполнен",
                            "", state.attempts, false);
                }
                return result(task.id, RecoveryStatus.CONFLICT,
                        "Операция уже выполняется другим процессом. Дождитесь завершения или завершите его вручную.",
                        "active owner conflict", state.attempts, true);
            }
            if (state.attempts >= task.maxAttempts) {
                state.status = TaskStatus.MANUAL_INTERVENTION;
                state.ownerToken = "";
                state.updatedAtMs = System.currentTimeMillis();
                return manual(task, state, "Лимит попыток исчерпан; восстановление требует ручного вмешательства");
            }
            String temporaryProblem = temporaryProblem(task.temporaryFile);
            if (temporaryProblem != null) {
                state.status = TaskStatus.CORRUPT;
                state.ownerToken = "";
                state.lastError = temporaryProblem;
                state.generation++;
                state.updatedAtMs = System.currentTimeMillis();
                return corrupt(task, state, "Временные данные повреждены или отсутствуют; файл не удалён");
            }
            state.status = recovery ? TaskStatus.RECOVERING : TaskStatus.RUNNING;
            state.ownerToken = caller;
            state.attempts++;
            state.lastError = "";
            state.generation++;
            state.updatedAtMs = System.currentTimeMillis();
            generation = state.generation;
            attempt = state.attempts;
        }

        try {
            // Do not hold the monitor while owner code runs: other callers must
            // be able to observe the active owner and reject conflicting work.
            task.handler.run(task);
        } catch (Throwable error) {
            return finishFailure(task, state, generation, attempt, error);
        }

        synchronized (this) {
            if (runtimes.get(task.id) != state || state.generation != generation) {
                return result(task.id, RecoveryStatus.CONFLICT,
                        "Операция была прервана во время восстановления; повторите её вручную.",
                        "stale generation", attempt, true);
            }
            state.status = TaskStatus.SUCCEEDED;
            state.ownerToken = "";
            state.lastError = "";
            state.updatedAtMs = System.currentTimeMillis();
            return result(task.id, RecoveryStatus.OK, "Операция восстановлена",
                    "", state.attempts, false);
        }
    }

    private RecoveryResult finishFailure(Task task, RuntimeState state, long generation,
                                         int attempt, Throwable error) {
        String details = errorDetails(error);
        synchronized (this) {
            if (runtimes.get(task.id) != state || state.generation != generation) {
                return result(task.id, RecoveryStatus.CONFLICT,
                        "Операция была прервана во время восстановления; данные не удалены.",
                        "stale generation: " + details, attempt, true);
            }
            state.lastError = details;
            state.ownerToken = "";
            state.updatedAtMs = System.currentTimeMillis();
            if (state.attempts >= task.maxAttempts) {
                state.status = TaskStatus.MANUAL_INTERVENTION;
                return manual(task, state,
                        "Восстановление невозможно после " + state.attempts
                                + " попыток. Пользовательские данные не изменены; повторите операцию вручную.");
            }
            state.status = TaskStatus.FAILED;
            return result(task.id, RecoveryStatus.RETRYABLE,
                    "Операция не выполнена (попытка " + state.attempts + " из "
                            + task.maxAttempts + "). Можно повторить позже.",
                    details, state.attempts, false);
        }
    }

    /** Inspects a temporary file without modifying it. */
    public RecoveryResult inspectTemporaryFile(TemporaryFile temporaryFile) {
        if (temporaryFile == null) {
            return result("", RecoveryStatus.OK, "Временный файл не требуется", "", 0, false);
        }
        String problem = temporaryProblem(temporaryFile);
        if (problem != null) {
            return result("", RecoveryStatus.CORRUPT,
                    "Временные данные повреждены или отсутствуют; файл не удалён",
                    problem, 0, true);
        }
        return result("", RecoveryStatus.OK, "Временный файл доступен для восстановления",
                "", 0, false);
    }

    /**
     * Deletes one explicitly confirmed temporary file. This method never
     * recursively deletes directories and never clears user data, library,
     * history, downloads, favorites, media or backup data.
     */
    public RecoveryResult cleanupConfirmedTemp(TemporaryFile temporaryFile) {
        if (temporaryFile == null || temporaryFile.file == null) {
            return result("", RecoveryStatus.MANUAL_INTERVENTION,
                    "Файл не указан; удаление не выполнено", "", 0, true);
        }
        File file = temporaryFile.file;
        if (temporaryFile.userData || isProtectedUserDataPath(file)) {
            return result("", RecoveryStatus.MANUAL_INTERVENTION,
                    "Файл является пользовательскими данными и не будет удалён", "", 0, true);
        }
        if (!temporaryFile.confirmedTemporary) {
            return result("", RecoveryStatus.MANUAL_INTERVENTION,
                    "Файл не подтверждён как временный; удаление запрещено", "", 0, true);
        }
        if (temporaryFile.corrupt || looksLikeHtml(file)) {
            return result("", RecoveryStatus.CORRUPT,
                    "Повреждённый временный файл сохранён для диагностики; пользовательские данные не изменены",
                    "corrupt temporary file", 0, true);
        }
        if (!file.exists()) {
            return result("", RecoveryStatus.CLEANED,
                    "Временный файл уже отсутствует; ничего не удалено", "", 0, false);
        }
        if (!file.isFile() || !file.canRead()) {
            return result("", RecoveryStatus.MANUAL_INTERVENTION,
                    "Файл не является доступным обычным файлом; он сохранён", "", 0, true);
        }
        if (!insideTempRoot(file)) {
            return result("", RecoveryStatus.MANUAL_INTERVENTION,
                    "Файл находится вне разрешённой временной области; он сохранён", "", 0, true);
        }
        if (!file.delete()) {
            return result("", RecoveryStatus.MANUAL_INTERVENTION,
                    "Не удалось удалить временный файл; он сохранён", "delete failed", 0, true);
        }
        return result("", RecoveryStatus.CLEANED,
                "Подтверждённый временный файл удалён", "", 0, false);
    }

    /** Returns whether a path belongs to data which must never be auto-cleared. */
    public static boolean isProtectedUserDataPath(File file) {
        if (file == null) return true;
        String path;
        try {
            path = file.getCanonicalPath();
        } catch (Exception e) {
            path = file.getAbsolutePath();
        }
        path = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        String[] segments = path.split("/");
        for (String segment : segments) {
            String name = segment.toLowerCase(Locale.ROOT);
            if (name.equals("library") || name.equals("history") || name.equals("backup")
                    || name.equals("backups") || name.equals("downloads")
                    || name.equals("media") || name.equals("favorites")
                    || name.equals("library_v1") || name.equals("history_v1")
                    || name.equals("backup_v1") || name.equals("titles_v1")
                    || name.equals("progress_v1")) return true;
        }
        return false;
    }

    /** Saves a bounded, redacted UI snapshot; no credentials are persisted. */
    public synchronized RecoveryResult saveUiState(String activityId, Map<String, String> state) {
        String id = cleanId(activityId);
        if (id.isEmpty()) {
            return result("", RecoveryStatus.MANUAL_INTERVENTION,
                    "Экран не указан; состояние не сохранено", "", 0, true);
        }
        uiStates.remove(id);
        uiStates.put(id, cleanUiMap(state));
        trimUiStates();
        if (!persistUiStates()) {
            return result(id, RecoveryStatus.MANUAL_INTERVENTION,
                    "Не удалось сохранить состояние экрана постоянно; повторите действие позже",
                    "UI state commit failed", 0, true);
        }
        return result(id, RecoveryStatus.OK, "Состояние экрана сохранено", "", 0, false);
    }

    /** Returns a copy, so a recreated Activity cannot mutate the snapshot. */
    public synchronized Map<String, String> getUiState(String activityId) {
        if (store != null) loadUiStates();
        Map<String, String> state = uiStates.get(cleanId(activityId));
        return state == null ? new LinkedHashMap<String, String>()
                : new LinkedHashMap<String, String>(state);
    }

    public Map<String, String> restoreUiState(String activityId) {
        return getUiState(activityId);
    }

    /** Applies a snapshot after Activity recreation, or explains why not. */
    public RecoveryResult restoreUiState(String activityId, UiStateReceiver receiver) {
        if (receiver == null) {
            return result(cleanId(activityId), RecoveryStatus.MANUAL_INTERVENTION,
                    "Восстановление экрана невозможно: получатель состояния не указан", "", 0, true);
        }
        final Map<String, String> state;
        synchronized (this) {
            if (store != null) loadUiStates();
            if (uiStorageCorrupt) {
                return result(cleanId(activityId), RecoveryStatus.CORRUPT,
                        "Состояние экрана повреждено; пользовательские данные не изменены",
                        "corrupt UI state", 0, true);
            }
            Map<String, String> saved = uiStates.get(cleanId(activityId));
            state = saved == null ? new LinkedHashMap<String, String>()
                    : new LinkedHashMap<String, String>(saved);
        }
        if (state.isEmpty()) {
            return result(cleanId(activityId), RecoveryStatus.OK,
                    "Сохранённого состояния нет; экран открыт с начальных параметров", "", 0, false);
        }
        try {
            receiver.apply(new LinkedHashMap<String, String>(state));
            return result(cleanId(activityId), RecoveryStatus.OK,
                    "Состояние экрана восстановлено", "", 0, false);
        } catch (Throwable error) {
            return result(cleanId(activityId), RecoveryStatus.MANUAL_INTERVENTION,
                    "Не удалось восстановить состояние экрана; сохранённая копия не изменена",
                    errorDetails(error), 0, true);
        }
    }

    private TaskState snapshot(Task task, RuntimeState state) {
        if (state == null) state = new RuntimeState();
        return new TaskState(task.id, task.type, state.status, state.attempts,
                task.maxAttempts, state.ownerToken, state.lastError,
                state.updatedAtMs, state.generation);
    }

    private static boolean isActive(TaskStatus status) {
        return status == TaskStatus.RUNNING || status == TaskStatus.RECOVERING;
    }

    private RecoveryResult notFound(String taskId) {
        return result(cleanId(taskId), RecoveryStatus.NOT_FOUND,
                "Операция не найдена; повторите действие вручную", "unknown task", 0, true);
    }

    private RecoveryResult corrupt(Task task, RuntimeState state, String message) {
        return result(task.id, RecoveryStatus.CORRUPT, message,
                state.lastError, state.attempts, true);
    }

    private RecoveryResult manual(Task task, RuntimeState state, String message) {
        return result(task.id, RecoveryStatus.MANUAL_INTERVENTION, message,
                state.lastError, state.attempts, true);
    }

    private static RecoveryResult result(String taskId, RecoveryStatus status, String message,
                                         String details, int attempts, boolean userAction) {
        return new RecoveryResult(taskId, status, message, details, attempts, userAction);
    }

    private String temporaryProblem(TemporaryFile temporaryFile) {
        if (temporaryFile == null) return null;
        if (temporaryFile.corrupt) return "temporary file marked corrupt";
        File file = temporaryFile.file;
        if (file == null || !file.isFile()) return "temporary file is missing or not a regular file";
        if (file.length() <= 0L) return "temporary file is empty";
        if (looksLikeHtml(file)) return "temporary file contains HTML instead of media data";
        return null;
    }

    private boolean insideTempRoot(File file) {
        if (tempRoot == null) return true;
        try {
            String root = tempRoot.getCanonicalPath();
            String target = file.getCanonicalPath();
            return target.startsWith(root + File.separator);
        } catch (Exception e) {
            return false;
        }
    }

    /** Only reads a small prefix; it never modifies or deletes the file. */
    private static boolean looksLikeHtml(File file) {
        if (file == null || !file.isFile()) return false;
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            byte[] data = new byte[4096];
            int count = in.read(data);
            if (count <= 0) return false;
            String text = new String(data, 0, count, "UTF-8").trim().toLowerCase(Locale.ROOT);
            return text.startsWith("<!doctype html") || text.startsWith("<html")
                    || text.startsWith("<head") || text.startsWith("<body")
                    || text.contains("<html") || text.contains("<!doctype html");
        } catch (Exception ignored) {
            return false;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) { }
        }
    }

    private static String errorDetails(Throwable error) {
        if (error == null) return "unknown error";
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) message = error.getClass().getSimpleName();
        return clean(error.getClass().getName() + ": " + message);
    }

    private static String clean(String value) {
        if (value == null) return "";
        String clean = DiagnosticCore.sanitize(value);
        return limit(clean, MAX_TEXT_LENGTH);
    }

    private static String cleanId(String value) {
        return value == null ? "" : limit(value.trim(), 120);
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private static String limit(String value, int maxCodePoints) {
        if (value == null || value.codePointCount(0, value.length()) <= maxCodePoints) return value;
        return value.substring(0, value.offsetByCodePoints(0, maxCodePoints));
    }

    private static Map<String, String> cleanUiMap(Map<String, String> input) {
        LinkedHashMap<String, String> out = new LinkedHashMap<String, String>();
        if (input == null) return out;
        for (Map.Entry<String, String> entry : input.entrySet()) {
            if (entry == null || entry.getKey() == null || isSensitiveUiKey(entry.getKey())) continue;
            String key = limit(DiagnosticCore.sanitize(entry.getKey()).trim(), 120);
            if (key.isEmpty()) continue;
            if (out.size() >= MAX_UI_VALUES) break;
            out.put(key, limit(DiagnosticCore.sanitize(value(entry.getValue())), 500));
        }
        return out;
    }

    private static boolean isSensitiveUiKey(String key) {
        String normalized = key.toLowerCase(Locale.ROOT);
        return normalized.contains("password") || normalized.contains("token")
                || normalized.contains("cookie") || normalized.contains("secret")
                || normalized.contains("authorization") || normalized.contains("otp")
                || normalized.contains("one_time_code");
    }

    private void trimUiStates() {
        while (uiStates.size() > MAX_UI_ACTIVITIES) {
            Iterator<String> iterator = uiStates.keySet().iterator();
            if (!iterator.hasNext()) break;
            iterator.next();
            iterator.remove();
        }
    }

    private void loadUiStates() {
        uiStates.clear();
        uiStorageCorrupt = false;
        if (store == null) return;
        try {
            String raw = store.getString(UI_STORAGE_KEY, "");
            if (raw == null || raw.trim().isEmpty()) return;
            JSONObject root = new JSONObject(raw);
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String storedId = keys.next();
                String id = cleanId(storedId);
                JSONObject object = root.optJSONObject(storedId);
                if (id.isEmpty() || object == null) continue;
                Map<String, String> values = new LinkedHashMap<String, String>();
                Iterator<String> valueKeys = object.keys();
                while (valueKeys.hasNext()) {
                    String key = valueKeys.next();
                    if (isSensitiveUiKey(key)) continue;
                    values.put(limit(DiagnosticCore.sanitize(key).trim(), 120),
                            limit(DiagnosticCore.sanitize(object.optString(key, "")), 500));
                    if (values.size() >= MAX_UI_VALUES) break;
                }
                uiStates.remove(id);
                uiStates.put(id, values);
            }
            trimUiStates();
        } catch (Exception e) {
            uiStates.clear();
            uiStorageCorrupt = true;
        }
    }

    private boolean persistUiStates() {
        if (store == null) return true;
        try {
            String raw = serializeUiStates();
            boolean droppedForLimit = false;
            while (raw.length() > MAX_UI_STORE_CHARS && !uiStates.isEmpty()) {
                Iterator<String> iterator = uiStates.keySet().iterator();
                if (!iterator.hasNext()) break;
                iterator.next();
                iterator.remove();
                droppedForLimit = true;
                raw = serializeUiStates();
            }
            if (droppedForLimit) return false;
            return store.edit().putString(UI_STORAGE_KEY, raw).commit();
        } catch (Exception e) {
            return false;
        }
    }

    private String serializeUiStates() {
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, Map<String, String>> activity : uiStates.entrySet()) {
                JSONObject values = new JSONObject();
                for (Map.Entry<String, String> entry : activity.getValue().entrySet()) {
                    values.put(entry.getKey(), entry.getValue());
                }
                root.put(activity.getKey(), values);
            }
            return root.toString();
        } catch (Exception e) {
            return "{}";
        }
    }
}
