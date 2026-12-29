package com.myanimeworld.app.player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Deterministic playback error classification and retry policy.
 * No Android, network or wall-clock dependency is introduced. Retry delays are
 * returned to the caller instead of being slept by this service.
 */
public final class PlaybackErrorHandler {
    private static final Pattern HTTP_5XX_STATUS = Pattern.compile(
            "\\b(?:http(?:/\\d+(?:\\.\\d+)?)?\\s+)?5\\d{2}\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HTTP_4XX_STATUS = Pattern.compile(
            "\\b(?:http(?:/\\d+(?:\\.\\d+)?)?\\s+)?4\\d{2}\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HTTP_RETRYABLE_4XX_STATUS = Pattern.compile(
            "\\b(?:http(?:/\\d+(?:\\.\\d+)?)?\\s+)?(?:408|429)\\b",
            Pattern.CASE_INSENSITIVE);

    public enum Kind {
        INTERNAL_DEFECT,
        TEMPORARY_EXTERNAL,
        PERMANENT_EXTERNAL,
        REGIONAL_RESTRICTION,
        UNKNOWN
    }

    /** Classified error plus the flags needed by UI and fallback decisions. */
    public static final class ErrorInfo {
        public final Kind kind;
        public final String sourceEntryId;
        public final String detail;
        public final boolean retryable;
        public final boolean regional;
        public final boolean external;
        public final boolean internalDefect;

        public ErrorInfo(Kind kind, String sourceEntryId, String detail) {
            this.kind = kind == null ? Kind.UNKNOWN : kind;
            this.sourceEntryId = sourceEntryId == null ? "" : sourceEntryId;
            this.detail = detail == null ? "" : detail;
            this.retryable = this.kind == Kind.TEMPORARY_EXTERNAL;
            this.regional = this.kind == Kind.REGIONAL_RESTRICTION;
            this.external = this.kind == Kind.TEMPORARY_EXTERNAL
                    || this.kind == Kind.PERMANENT_EXTERNAL || this.regional;
            this.internalDefect = this.kind == Kind.INTERNAL_DEFECT;
        }

        /** Explicit user-facing explanation; technical detail is retained separately. */
        public String userMessage() {
            String source = sourceEntryId.isEmpty() ? "источник" : sourceEntryId;
            String suffix = detail.isEmpty() ? "" : ": " + detail;
            switch (kind) {
                case REGIONAL_RESTRICTION:
                    return "Региональные ограничения источника " + source + suffix;
                case TEMPORARY_EXTERNAL:
                    return "Временная внешняя ошибка источника " + source + suffix
                            + ". Доступна повторная попытка или другой источник.";
                case PERMANENT_EXTERNAL:
                    return "Источник " + source + " недоступен" + suffix
                            + ". Можно выбрать другой источник.";
                case INTERNAL_DEFECT:
                    return "Внутренняя ошибка обработки источника " + source + suffix;
                default:
                    return "Не удалось классифицировать ошибку источника " + source + suffix;
            }
        }
    }

    /** One retryable operation. Implementations may be fixtures or adapter calls. */
    public interface Operation<T> {
        T run() throws Exception;
    }

    /** Result of execute; delaysMs contains recommended delays, not slept durations. */
    public static final class RetryResult<T> {
        public boolean success = false;
        public T value;
        public int attempts = 0;
        public ErrorInfo error;
        public final List<Long> delaysMs = new ArrayList<Long>();
        public String userMessage = "";
    }

    private final int maxAttempts;
    private final long baseDelayMs;

    public PlaybackErrorHandler() {
        this(3, 250L);
    }

    public PlaybackErrorHandler(int maxAttempts, long baseDelayMs) {
        if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts must be positive");
        if (baseDelayMs < 0) throw new IllegalArgumentException("baseDelayMs must be non-negative");
        this.maxAttempts = maxAttempts;
        this.baseDelayMs = baseDelayMs;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    /** Classify an exception and its causes without hiding the original detail. */
    public static ErrorInfo classify(String sourceEntryId, Throwable error) {
        if (error == null) return new ErrorInfo(Kind.INTERNAL_DEFECT, sourceEntryId, "null error");
        StringBuilder text = new StringBuilder();
        Throwable current = error;
        for (int depth = 0; current != null && depth < 4; depth++) {
            if (text.length() > 0) text.append(" | ");
            text.append(current.getClass().getSimpleName());
            if (current.getMessage() != null && !current.getMessage().isEmpty()) {
                text.append(": ").append(current.getMessage());
            }
            current = current.getCause();
        }
        return classify(sourceEntryId, text.toString());
    }

    /** Classify external/network/regional failures before internal parser/data failures. */
    public static ErrorInfo classify(String sourceEntryId, String detail) {
        String text = detail == null ? "" : detail;
        String normalized = text.toLowerCase(Locale.ROOT);
        Kind kind;
        if (containsAny(normalized, "regional", "geo", "лиценз", "регион", "рф", "снг",
                "license", "licence", "not available in", "ivi")) {
            kind = Kind.REGIONAL_RESTRICTION;
        } else if (containsAny(normalized, "timeout", "timed out", "unknownhost", "unknown host",
                "connect", "network", "socket", "temporarily", "временн", "сеть", "интернет", "eof")
                || HTTP_5XX_STATUS.matcher(normalized).find()
                || HTTP_RETRYABLE_4XX_STATUS.matcher(normalized).find()) {
            kind = Kind.TEMPORARY_EXTERNAL;
        } else if (HTTP_4XX_STATUS.matcher(normalized).find()
                || containsAny(normalized, "http 404", "http 403", "not found", "broken",
                "unavailable", "недоступ", "player data missing", "episode_not_found",
                "episodenotfound")) {
            kind = Kind.PERMANENT_EXTERNAL;
        } else if (containsAny(normalized, "parse", "json", "codec", "validation", "storage",
                "mapping", "illegalargument", "nullpointer", "numberformatexception")) {
            kind = Kind.INTERNAL_DEFECT;
        } else {
            kind = Kind.UNKNOWN;
        }
        return new ErrorInfo(kind, sourceEntryId, text);
    }

    /** True only for temporary external failures with attempts left. */
    public boolean shouldRetry(ErrorInfo error, int failedAttempt) {
        return error != null && error.retryable && failedAttempt >= 1 && failedAttempt < maxAttempts;
    }

    /** Exponential backoff recommendation; attempt 1 is the first failed attempt. */
    public long delayMs(int failedAttempt) {
        if (failedAttempt < 1) return 0;
        long multiplier = 1L << Math.min(failedAttempt - 1, 6);
        if (baseDelayMs > Long.MAX_VALUE / multiplier) return Long.MAX_VALUE;
        return baseDelayMs * multiplier;
    }

    /**
     * Execute an operation with bounded retries. The caller may schedule delaysMs;
     * this method never sleeps and never shares state between sources.
     */
    public <T> RetryResult<T> execute(String sourceEntryId, Operation<T> operation) {
        RetryResult<T> out = new RetryResult<T>();
        if (operation == null) {
            out.error = classify(sourceEntryId, "null operation");
            out.userMessage = out.error.userMessage();
            return out;
        }
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            out.attempts = attempt;
            try {
                out.value = operation.run();
                out.success = true;
                out.error = null;
                out.userMessage = "";
                return out;
            } catch (Exception error) {
                out.error = classify(sourceEntryId, error);
                if (!shouldRetry(out.error, attempt)) break;
                out.delaysMs.add(Long.valueOf(delayMs(attempt)));
            }
        }
        out.userMessage = out.error == null ? "Playback failed" : out.error.userMessage();
        return out;
    }

    private static boolean containsAny(String text, String... markers) {
        for (String marker : markers) if (text.contains(marker)) return true;
        return false;
    }
}
