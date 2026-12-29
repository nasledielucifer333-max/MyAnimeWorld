package com.myanimeworld.app.diagnostics;

import com.myanimeworld.app.storage.PrefStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Component health checks with explicit local/remote failure semantics.
 *
 * <p>A probe describes one component. The monitor never turns a network
 * unavailability into a component error: remote failures are UNKNOWN, while
 * local probe failures are ERROR. Probes are independent, so one failed check
 * does not prevent the remaining checks from running.</p>
 */
public final class HealthMonitor {
    private static final int MAX_TEXT_LENGTH = 1000;

    public enum Component {
        STORAGE("storage", "Локальное хранилище"),
        LIBRARY_HISTORY("library_history", "Библиотека и история"),
        SEARCH("search", "Поиск"),
        DOWNLOADS("downloads", "Загрузки"),
        BACKGROUND("background", "Фоновые задачи"),
        NOTIFICATIONS("notifications", "Уведомления"),
        SCHEDULE("schedule", "Расписание"),
        PLAYER("player", "Плеер"),
        BACKUP("backup", "Резервное копирование");

        public final String id;
        public final String label;

        Component(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    public enum Status {
        OK("ok", "Работает нормально"),
        WARNING("warning", "Предупреждение"),
        ERROR("error", "Ошибка"),
        UNKNOWN("unknown", "Проверка невозможна");

        public final String id;
        public final String label;

        Status(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public static Status fromId(String id) {
            if (id != null) for (Status value : values()) {
                if (value.id.equals(id) || value.name().equalsIgnoreCase(id)) return value;
            }
            return null;
        }
    }

    /** Marks a failure as belonging to an external service, not the local component. */
    public static final class ExternalException extends Exception {
        public ExternalException(String message) { super(message); }
        public ExternalException(String message, Throwable cause) { super(message, cause); }
        public ExternalException(Throwable cause) { super(cause); }
    }

    public interface Probe {
        Result run() throws Exception;
    }

    /** Immutable result of one check. Probe-created results may have a null component. */
    public static final class Result {
        public final Component component;
        public final Status status;
        public final String message;
        public final String technicalDetails;
        public final long timestampMs;
        public final boolean external;

        public Result(Status status, String message) {
            this(null, status, message, "", 0L, false);
        }

        public Result(Status status, String message, String technicalDetails, boolean external) {
            this(null, status, message, technicalDetails, 0L, external);
        }

        private Result(Component component, Status status, String message,
                       String technicalDetails, long timestampMs, boolean external) {
            this.component = component;
            this.status = status == null ? Status.UNKNOWN : status;
            this.message = clean(message);
            this.technicalDetails = clean(technicalDetails);
            this.timestampMs = timestampMs;
            this.external = external;
        }

        public static Result ok(String message) {
            return new Result(Status.OK, message);
        }

        public static Result warning(String message) {
            return new Result(Status.WARNING, message);
        }

        public static Result error(String message) {
            return new Result(Status.ERROR, message);
        }

        public static Result unknown(String message) {
            return new Result(Status.UNKNOWN, message);
        }

        public static Result externalUnavailable(String message) {
            return new Result(null, Status.UNKNOWN, message, "", 0L, true);
        }

        private Result forComponent(Component component, long timestampMs) {
            return new Result(component, status, message, technicalDetails, timestampMs, external);
        }
    }

    private final Map<Component, Probe> probes = new EnumMap<Component, Probe>(Component.class);
    private final Map<Component, Result> lastResults =
            new EnumMap<Component, Result>(Component.class);

    public HealthMonitor() {
    }

    /** Creates a monitor with read-only local PrefStore probes. */
    public HealthMonitor(PrefStore store) {
        registerLocalProbes(store);
    }

    public synchronized void register(Component component, Probe probe) {
        if (component == null) return;
        if (probe == null) probes.remove(component);
        else probes.put(component, probe);
    }

    public synchronized void unregister(Component component) {
        if (component != null) probes.remove(component);
    }

    /**
     * Registers non-destructive local checks. Empty/missing data is a normal
     * state; malformed local JSON is an error. No network request is made.
     */
    public final void registerLocalProbes(PrefStore store) {
        if (store == null) return;
        register(Component.STORAGE, new StorageProbe(store));
        register(Component.LIBRARY_HISTORY, new JsonProbe(store, JsonMode.ANY,
                "library_v1", "titles_v1", "history", "progress_v1"));
        register(Component.SEARCH, new JsonProbe(store, JsonMode.ARRAY, "search_history_v1"));
        register(Component.DOWNLOADS, new JsonProbe(store, JsonMode.ARRAY, "downloads"));
        register(Component.SCHEDULE, new JsonProbe(store, JsonMode.ANY,
                "schedule_v1", "release_state"));
        register(Component.BACKUP, new JsonProbe(store, JsonMode.ANY, "backup_v1"));
    }

    public Result check(Component component) {
        if (component == null) {
            return new Result(null, Status.UNKNOWN, "Component is required", "", 0L, false)
                    .forComponent(null, System.currentTimeMillis());
        }
        Probe probe;
        synchronized (this) {
            probe = probes.get(component);
        }
        if (probe == null) {
            return storeResult(component, Result.unknown(
                    "Проверка невозможна: probe не зарегистрирован"), System.currentTimeMillis());
        }
        try {
            Result result = probe.run();
            if (result == null) result = Result.unknown("Probe returned no result");
            // An external error is never reported as a local component failure.
            if (result.external && result.status == Status.ERROR) {
                result = new Result(Status.UNKNOWN, result.message,
                        result.technicalDetails, true);
            }
            return storeResult(component, result, System.currentTimeMillis());
        } catch (ExternalException e) {
            return storeResult(component, Result.externalUnavailable(message(e)),
                    System.currentTimeMillis());
        } catch (UnknownHostException e) {
            return storeResult(component, Result.externalUnavailable(message(e)),
                    System.currentTimeMillis());
        } catch (SocketTimeoutException e) {
            return storeResult(component, Result.externalUnavailable(message(e)),
                    System.currentTimeMillis());
        } catch (NoRouteToHostException e) {
            return storeResult(component, Result.externalUnavailable(message(e)),
                    System.currentTimeMillis());
        } catch (Exception e) {
            if (isExternal(e)) {
                return storeResult(component, Result.externalUnavailable(message(e)),
                        System.currentTimeMillis());
            }
            return storeResult(component, Result.error(message(e)), System.currentTimeMillis());
        }
    }

    /** Runs every component independently and returns results in enum order. */
    public Map<Component, Result> checkAll() {
        Map<Component, Result> out = new LinkedHashMap<Component, Result>();
        for (Component component : Component.values()) out.put(component, check(component));
        return out;
    }

    public synchronized Result getLastResult(Component component) {
        return lastResults.get(component);
    }

    public synchronized Map<Component, Result> getLastResults() {
        return new LinkedHashMap<Component, Result>(lastResults);
    }

    private Result storeResult(Component component, Result result, long timestampMs) {
        Result stored = result.forComponent(component, timestampMs);
        synchronized (this) {
            lastResults.put(component, stored);
        }
        return stored;
    }

    private static boolean isExternal(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < 8; depth++) {
            if (current instanceof ExternalException || current instanceof UnknownHostException
                    || current instanceof SocketTimeoutException || current instanceof NoRouteToHostException) {
                return true;
            }
            if (current instanceof IOException) {
                String message = current.getMessage();
                if (message != null) {
                    String normalized = message.toLowerCase(Locale.ROOT);
                    if (normalized.contains("http") || normalized.contains("server")
                            || normalized.contains("сервер") || normalized.contains("network")
                            || normalized.contains("сеть") || normalized.contains("timeout")
                            || normalized.contains("timed out") || normalized.contains("connect")
                            || normalized.contains("соедин") || normalized.contains("черк")
                            || normalized.contains("перенаправл")) return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private static String message(Throwable error) {
        if (error == null) return "Unknown error";
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) message = error.getClass().getSimpleName();
        return message;
    }

    private static String clean(String value) {
        if (value == null) return "";
        String clean = DiagnosticCore.sanitize(value);
        if (clean.codePointCount(0, clean.length()) <= MAX_TEXT_LENGTH) return clean;
        return clean.substring(0, clean.offsetByCodePoints(0, MAX_TEXT_LENGTH));
    }

    private enum JsonMode { ANY, ARRAY, OBJECT }

    private static final class StorageProbe implements Probe {
        private final PrefStore store;

        StorageProbe(PrefStore store) {
            this.store = store;
        }

        @Override public Result run() {
            if (store == null) return Result.unknown("Local storage is not provided");
            store.getString("diagnostics_health_probe", "");
            store.contains("diagnostics_health_probe");
            if (store.edit() == null) return Result.error("Local storage editor is unavailable");
            return Result.ok("Локальное хранилище доступно");
        }
    }

    private static final class JsonProbe implements Probe {
        private final PrefStore store;
        private final JsonMode mode;
        private final String[] keys;

        JsonProbe(PrefStore store, JsonMode mode, String... keys) {
            this.store = store;
            this.mode = mode;
            this.keys = keys;
        }

        @Override public Result run() throws Exception {
            if (store == null) return Result.unknown("Local storage is not provided");
            boolean found = false;
            for (String key : keys) {
                String raw = store.getString(key, null);
                if (raw == null || raw.trim().isEmpty()) continue;
                found = true;
                try {
                    if (mode == JsonMode.ARRAY) {
                        new JSONArray(raw);
                    } else if (mode == JsonMode.OBJECT) {
                        new JSONObject(raw);
                    } else {
                        try {
                            new JSONArray(raw);
                        } catch (Exception notArray) {
                            new JSONObject(raw);
                        }
                    }
                } catch (Exception e) {
                    throw new Exception("Invalid local JSON in " + key, e);
                }
            }
            return Result.ok(found ? "Локальные данные читаются"
                    : "Локальных данных нет; пустое состояние нормально");
        }
    }
}
