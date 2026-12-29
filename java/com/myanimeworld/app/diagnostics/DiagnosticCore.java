package com.myanimeworld.app.diagnostics;

import com.myanimeworld.app.storage.PrefStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Bounded, persistence-aware collection of internal diagnostics.
 *
 * <p>The core deliberately has no Android dependencies. Callers provide a
 * {@link PrefStore}; a null store gives an in-memory-only core. Entries are
 * aggregated by component and description, while the latest technical details
 * and timestamps are retained. All text is redacted before it can be stored.</p>
 */
public final class DiagnosticCore {
    public static final String STORAGE_KEY = "diagnostics_v1";
    public static final int DEFAULT_MAX_ENTRIES = 100;
    public static final int MAX_STORE_CHARS = 100000;
    public static final int MAX_COMPONENT_LENGTH = 120;
    public static final int MAX_DESCRIPTION_LENGTH = 500;
    public static final int MAX_DETAILS_LENGTH = 2000;

    private static final String REDACTED = "[REDACTED]";

    private static final Pattern BEARER = Pattern.compile(
            "(?i)\\b(bearer|basic)\\s+[A-Za-z0-9_\\-.=+/]+");
    private static final Pattern JWT = Pattern.compile(
            "\\beyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\b");
    private static final Pattern URL_USERINFO = Pattern.compile(
            "(?i)(https?://)[^/@\\s]+@");
    private static final Pattern COOKIE_HEADER = Pattern.compile(
            "(?i)\\b(cookie|set-cookie)\\s*:\\s*[^\\r\\n]+");
    private static final Pattern SENSITIVE_ASSIGNMENT = Pattern.compile(
            "(?i)([\"']?(?:password[_-]?hash|passwd[_-]?hash|password|passwd|pwd|pass|token|access[_-]?token|refresh[_-]?token|"
                    + "auth[_-]?token|id[_-]?token|api[_-]?key|apikey|client[_-]?secret|"
                    + "secret[_-]?key|private[_-]?key|secret|authorization|proxy-authorization|"
                    + "cookie|set-cookie|session|session[_-]?id|jwt|auth)[\"']?)\\s*[:=]\\s*"
                    + "(\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'|[^&;,}<\\r\\n]+)");

    private static final Comparator<Entry> NEWEST_FIRST = new Comparator<Entry>() {
        @Override public int compare(Entry a, Entry b) {
            return Long.compare(b.lastSeenMs, a.lastSeenMs);
        }
    };
    private static final Comparator<Entry> OLDEST_FIRST = new Comparator<Entry>() {
        @Override public int compare(Entry a, Entry b) {
            return Long.compare(a.lastSeenMs, b.lastSeenMs);
        }
    };

    public enum Category {
        NETWORK("network", "Сеть/источники"),
        SEARCH("search", "Поиск"),
        PLAYBACK("playback", "Воспроизведение"),
        DOWNLOADS("downloads", "Загрузки"),
        STORAGE("storage", "Хранилище"),
        BACKGROUND("background", "Фоновые задачи"),
        UI("ui", "UI"),
        BACKUP("backup", "Backup"),
        CRITICAL("critical", "Критические");

        public final String id;
        public final String label;

        Category(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public static Category fromId(String id) {
            if (id != null) for (Category value : values()) {
                if (value.id.equals(id)) return value;
            }
            return null;
        }
    }

    public enum Severity {
        INFO("info"),
        WARNING("warning"),
        ERROR("error"),
        CRITICAL("critical");

        public final String id;

        Severity(String id) {
            this.id = id;
        }

        public static Severity fromId(String id) {
            if (id != null) for (Severity value : values()) {
                if (value.id.equals(id)) return value;
            }
            return null;
        }
    }

    /** Immutable snapshot of one aggregated diagnostic event. */
    public static final class Entry {
        public final Category category;
        public final Severity severity;
        public final String component;
        public final String description;
        public final String technicalDetails;
        public final long timestampMs;
        public final long firstSeenMs;
        public final long lastSeenMs;
        public final int occurrences;

        private Entry(Category category, Severity severity, String component,
                      String description, String technicalDetails, long timestampMs,
                      long firstSeenMs, long lastSeenMs, int occurrences) {
            this.category = category;
            this.severity = severity;
            this.component = component;
            this.description = description;
            this.technicalDetails = technicalDetails;
            this.timestampMs = timestampMs;
            this.firstSeenMs = firstSeenMs;
            this.lastSeenMs = lastSeenMs;
            this.occurrences = occurrences;
        }
    }

    private final PrefStore store;
    private final int maxEntries;
    private final LinkedHashMap<String, Entry> entries =
            new LinkedHashMap<String, Entry>();

    public DiagnosticCore(PrefStore store) {
        this(store, DEFAULT_MAX_ENTRIES);
    }

    public DiagnosticCore(PrefStore store, int maxEntries) {
        this.store = store;
        this.maxEntries = Math.max(1, maxEntries);
        load();
    }

    public synchronized Entry record(Category category, Severity severity, String component,
                                     String description, String technicalDetails) {
        return record(category, severity, component, description, technicalDetails,
                System.currentTimeMillis());
    }

    public synchronized Entry record(Category category, Severity severity, String component,
                                     String description, String technicalDetails, long timestampMs) {
        Category actualCategory = category == null ? Category.CRITICAL : category;
        Severity actualSeverity = severity == null ? Severity.ERROR : severity;
        String cleanComponent = clean(component, actualCategory.id, MAX_COMPONENT_LENGTH).trim();
        String cleanDescription = clean(description, "", MAX_DESCRIPTION_LENGTH);
        String cleanDetails = clean(technicalDetails, "", MAX_DETAILS_LENGTH);
        String key = fingerprint(actualCategory, cleanComponent, cleanDescription);
        Entry previous = entries.get(key);
        long firstSeen = previous == null ? timestampMs : Math.min(previous.firstSeenMs, timestampMs);
        long lastSeen = previous == null ? timestampMs : Math.max(previous.lastSeenMs, timestampMs);
        int occurrences = previous == null ? 1 : increment(previous.occurrences);
        Severity mergedSeverity = previous == null
                ? actualSeverity : maxSeverity(previous.severity, actualSeverity);
        Entry entry = new Entry(actualCategory, mergedSeverity, cleanComponent,
                cleanDescription, cleanDetails, lastSeen, firstSeen, lastSeen, occurrences);
        if (previous != null) entries.remove(key);
        entries.put(key, entry);
        trim();
        persist();
        return entry;
    }

    public synchronized Entry record(Category category, Severity severity,
                                     String description, String technicalDetails) {
        return record(category, severity, null, description, technicalDetails);
    }

    public synchronized Entry recordError(Category category, String component,
                                          String description, Throwable error) {
        return recordError(category, Severity.ERROR, component, description, error);
    }

    public synchronized Entry recordError(Category category, Severity severity, String component,
                                          String description, Throwable error) {
        return record(category, severity, component, description, errorDetails(error));
    }

    public synchronized List<Entry> getEntries() {
        List<Entry> out = new ArrayList<Entry>(entries.values());
        Collections.sort(out, NEWEST_FIRST);
        return out;
    }

    public synchronized List<Entry> getEntries(Category category) {
        if (category == null) return getEntries();
        List<Entry> out = new ArrayList<Entry>();
        for (Entry entry : entries.values()) {
            if (entry.category == category) out.add(entry);
        }
        Collections.sort(out, NEWEST_FIRST);
        return out;
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized void clear() {
        entries.clear();
        if (store == null) return;
        try {
            store.edit().remove(STORAGE_KEY).commit();
        } catch (Exception ignored) {
            // Diagnostics must never crash the owning component.
        }
    }

    /** Redacts common credential formats without retaining their values. */
    public static String sanitize(String value) {
        if (value == null || value.isEmpty()) return value == null ? "" : value;
        String out = URL_USERINFO.matcher(value).replaceAll("$1" + REDACTED + "@");
        out = BEARER.matcher(out).replaceAll("$1 " + REDACTED);
        out = JWT.matcher(out).replaceAll(REDACTED);
        out = COOKIE_HEADER.matcher(out).replaceAll("$1: " + REDACTED);
        out = SENSITIVE_ASSIGNMENT.matcher(out).replaceAll(REDACTED);
        return out;
    }

    private void load() {
        if (store == null) return;
        try {
            String raw = store.getString(STORAGE_KEY, "");
            if (raw == null || raw.trim().isEmpty()) return;
            JSONArray array = new JSONArray(raw);
            List<Entry> loaded = new ArrayList<Entry>();
            for (int i = 0; i < array.length(); i++) {
                Entry entry = entryFromJson(array.optJSONObject(i));
                if (entry != null) loaded.add(entry);
            }
            Collections.sort(loaded, OLDEST_FIRST);
            for (Entry entry : loaded) mergeLoaded(entry);
            trim();
        } catch (Exception ignored) {
            entries.clear();
        }
    }

    private void mergeLoaded(Entry entry) {
        String key = fingerprint(entry.category, entry.component, entry.description);
        Entry previous = entries.get(key);
        if (previous == null) {
            entries.put(key, entry);
            return;
        }
        long firstSeen = Math.min(previous.firstSeenMs, entry.firstSeenMs);
        long lastSeen = Math.max(previous.lastSeenMs, entry.lastSeenMs);
        int occurrences = saturatedAdd(previous.occurrences, entry.occurrences);
        Entry merged = new Entry(entry.category,
                maxSeverity(previous.severity, entry.severity), entry.component,
                entry.description, entry.technicalDetails, lastSeen, firstSeen, lastSeen,
                occurrences);
        entries.remove(key);
        entries.put(key, merged);
    }

    private void trim() {
        while (entries.size() > maxEntries) removeEldest();
        while (entries.size() > 1 && serializedSize() > MAX_STORE_CHARS) removeEldest();
    }

    private void removeEldest() {
        if (entries.isEmpty()) return;
        String key = entries.keySet().iterator().next();
        entries.remove(key);
    }

    private int serializedSize() {
        try {
            return toJsonArray(new ArrayList<Entry>(entries.values())).toString().length();
        } catch (Exception ignored) {
            return Integer.MAX_VALUE;
        }
    }

    private void persist() {
        if (store == null) return;
        try {
            String raw = toJsonArray(new ArrayList<Entry>(entries.values())).toString();
            store.edit().putString(STORAGE_KEY, raw).commit();
        } catch (Exception ignored) {
            // Keep the in-memory entry even if persistence is unavailable.
        }
    }

    private static Entry entryFromJson(JSONObject object) {
        if (object == null) return null;
        Category category = Category.fromId(object.optString("category", ""));
        Severity severity = Severity.fromId(object.optString("severity", ""));
        if (category == null || severity == null) return null;
        String component = clean(object.optString("component", ""), category.id,
                MAX_COMPONENT_LENGTH).trim();
        String description = clean(object.optString("description", ""), "",
                MAX_DESCRIPTION_LENGTH);
        String details = clean(object.optString("technicalDetails", ""), "",
                MAX_DETAILS_LENGTH);
        long timestamp = object.optLong("timestampMs", 0L);
        long firstSeen = object.optLong("firstSeenMs", timestamp);
        long lastSeen = object.optLong("lastSeenMs", timestamp);
        int occurrences = Math.max(1, object.optInt("occurrences", 1));
        return new Entry(category, severity, component, description, details,
                timestamp, firstSeen, lastSeen, occurrences);
    }

    private static JSONArray toJsonArray(List<Entry> values) throws Exception {
        JSONArray array = new JSONArray();
        for (Entry entry : values) {
            JSONObject object = new JSONObject();
            object.put("category", entry.category.id);
            object.put("severity", entry.severity.id);
            object.put("component", entry.component);
            object.put("description", entry.description);
            object.put("technicalDetails", entry.technicalDetails);
            object.put("timestampMs", entry.timestampMs);
            object.put("firstSeenMs", entry.firstSeenMs);
            object.put("lastSeenMs", entry.lastSeenMs);
            object.put("occurrences", entry.occurrences);
            array.put(object);
        }
        return array;
    }

    private static String fingerprint(Category category, String component, String description) {
        return category.id + "\n" + normalize(component) + "\n" + normalize(description);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ")
                .toLowerCase(Locale.ROOT);
    }

    private static String clean(String value, String fallback, int maxLength) {
        String raw = value == null ? fallback : value;
        if (raw == null) raw = "";
        if (raw.trim().isEmpty() && fallback != null && !fallback.isEmpty()) raw = fallback;
        return truncate(sanitize(raw), maxLength);
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) return "";
        if (value.codePointCount(0, value.length()) <= maxLength) return value;
        int end = value.offsetByCodePoints(0, maxLength);
        return value.substring(0, end);
    }

    private static String errorDetails(Throwable error) {
        if (error == null) return "";
        StringBuilder out = new StringBuilder();
        out.append(error.getClass().getName());
        if (error.getMessage() != null && !error.getMessage().isEmpty()) {
            out.append(": ").append(error.getMessage());
        }
        StackTraceElement[] trace = error.getStackTrace();
        int limit = Math.min(trace.length, 8);
        for (int i = 0; i < limit; i++) out.append("\n\tat ").append(trace[i]);
        return out.toString();
    }

    private static Severity maxSeverity(Severity a, Severity b) {
        return a.ordinal() >= b.ordinal() ? a : b;
    }

    private static int increment(int value) {
        return value >= Integer.MAX_VALUE ? Integer.MAX_VALUE : value + 1;
    }

    private static int saturatedAdd(int a, int b) {
        long sum = (long) a + (long) b;
        return sum >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) sum;
    }
}
