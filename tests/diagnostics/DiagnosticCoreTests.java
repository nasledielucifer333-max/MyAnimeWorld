package com.myanimeworld.app.diagnostics;

import com.myanimeworld.app.storage.InMemoryPrefStore;

/** Plain-JVM contract tests for the bounded diagnostic core. */
public final class DiagnosticCoreTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testMetadataAndPersistence();
        testRepeatAggregation();
        testCategoryFilterAndClear();
        testVolumeLimit();
        testRedaction();
        testThrowableAndNullSafety();
        testCorruptStorage();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testMetadataAndPersistence() {
        InMemoryPrefStore store = new InMemoryPrefStore();
        DiagnosticCore core = new DiagnosticCore(store);
        DiagnosticCore.Entry entry = core.record(DiagnosticCore.Category.NETWORK,
                DiagnosticCore.Severity.WARNING, "Repo", "title load failed", "HTTP 503", 1000L);
        check("metadata: category and severity", entry.category == DiagnosticCore.Category.NETWORK
                && entry.severity == DiagnosticCore.Severity.WARNING);
        check("metadata: component description and details", "Repo".equals(entry.component)
                && "title load failed".equals(entry.description)
                && "HTTP 503".equals(entry.technicalDetails));
        check("metadata: timestamps and first occurrence", entry.timestampMs == 1000L
                && entry.firstSeenMs == 1000L && entry.lastSeenMs == 1000L
                && entry.occurrences == 1);
        check("persistence: record is stored", store.contains(DiagnosticCore.STORAGE_KEY));
        DiagnosticCore restored = new DiagnosticCore(store);
        check("persistence: entry survives reload", restored.size() == 1
                && "HTTP 503".equals(restored.getEntries().get(0).technicalDetails));
    }

    private static void testRepeatAggregation() {
        DiagnosticCore core = new DiagnosticCore(null);
        core.record(DiagnosticCore.Category.NETWORK, DiagnosticCore.Severity.WARNING,
                "Repo", "load failed", "first", 1000L);
        DiagnosticCore.Entry repeated = core.record(DiagnosticCore.Category.NETWORK,
                DiagnosticCore.Severity.ERROR, " repo ", "  LOAD   failed ", "second", 2000L);
        check("repeat: same logical error is aggregated", core.size() == 1
                && repeated.occurrences == 2);
        check("repeat: first and last timestamps are retained", repeated.firstSeenMs == 1000L
                && repeated.lastSeenMs == 2000L && repeated.timestampMs == 2000L);
        check("repeat: severity is not downgraded and details are refreshed",
                repeated.severity == DiagnosticCore.Severity.ERROR
                        && "second".equals(repeated.technicalDetails));
        core.record(DiagnosticCore.Category.NETWORK, DiagnosticCore.Severity.WARNING,
                "Repo", "load failed", "older", 500L);
        DiagnosticCore.Entry oldest = core.getEntries().get(0);
        check("repeat: out-of-order event keeps earliest and latest timestamps",
                oldest.firstSeenMs == 500L && oldest.lastSeenMs == 2000L
                        && oldest.occurrences == 3);
    }

    private static void testCategoryFilterAndClear() {
        InMemoryPrefStore store = new InMemoryPrefStore();
        DiagnosticCore core = new DiagnosticCore(store);
        core.record(DiagnosticCore.Category.SEARCH, DiagnosticCore.Severity.ERROR,
                "Search", "search failed", "one", 1L);
        core.record(DiagnosticCore.Category.PLAYBACK, DiagnosticCore.Severity.ERROR,
                "Player", "playback failed", "two", 2L);
        check("categories: filter returns only requested component",
                core.getEntries(DiagnosticCore.Category.SEARCH).size() == 1
                        && core.getEntries(DiagnosticCore.Category.SEARCH).get(0).category
                        == DiagnosticCore.Category.SEARCH);
        check("categories: all entries remain available", core.size() == 2);
        core.clear();
        check("categories: clear empties memory and storage", core.size() == 0
                && new DiagnosticCore(store).size() == 0);
    }

    private static void testVolumeLimit() {
        DiagnosticCore core = new DiagnosticCore(new InMemoryPrefStore(), 2);
        for (int i = 0; i < 3; i++) {
            core.record(DiagnosticCore.Category.UI, DiagnosticCore.Severity.INFO,
                    "Component", "error " + i, "details", i + 1L);
        }
        check("volume: entry count is bounded", core.size() == 2);
        check("volume: newest entries are retained", "error 2".equals(core.getEntries().get(0).description)
                && "error 1".equals(core.getEntries().get(1).description));
        String longDetails = repeat('x', DiagnosticCore.MAX_DETAILS_LENGTH + 50);
        DiagnosticCore.Entry details = core.record(DiagnosticCore.Category.STORAGE,
                DiagnosticCore.Severity.ERROR, "Store", "limited", longDetails, 10L);
        check("volume: technical details are truncated",
                details.technicalDetails.codePointCount(0, details.technicalDetails.length())
                        <= DiagnosticCore.MAX_DETAILS_LENGTH);
        String longDescription = repeat('я', DiagnosticCore.MAX_DESCRIPTION_LENGTH + 50);
        DiagnosticCore.Entry description = core.record(DiagnosticCore.Category.UI,
                DiagnosticCore.Severity.WARNING, "Component", longDescription, "details", 11L);
        check("volume: description is truncated without splitting code points",
                description.description.codePointCount(0, description.description.length())
                        <= DiagnosticCore.MAX_DESCRIPTION_LENGTH);

        InMemoryPrefStore totalStore = new InMemoryPrefStore();
        DiagnosticCore total = new DiagnosticCore(totalStore, 1000);
        String detailsBlock = repeat('x', DiagnosticCore.MAX_DETAILS_LENGTH);
        for (int i = 0; i < 70; i++) {
            total.record(DiagnosticCore.Category.BACKGROUND, DiagnosticCore.Severity.ERROR,
                    "Worker", "failure " + i, detailsBlock, i + 1L);
        }
        String raw = totalStore.getString(DiagnosticCore.STORAGE_KEY, "");
        check("volume: serialized storage has a hard size bound", raw.length()
                <= DiagnosticCore.MAX_STORE_CHARS);
        check("volume: oversized history is evicted", total.size() < 70);
    }

    private static void testRedaction() {
        String password = "passSecret123";
        String token = "tokenSecret456";
        String bearer = "bearerSecret789";
        String cookie = "cookieSecret000";
        String apiKey = "apiSecret222";
        String input = "password=" + password + " token=" + token
                + " Authorization: Bearer " + bearer + " api_key=" + apiKey
                + " Cookie: session=" + cookie + "; other=x";
        String clean = DiagnosticCore.sanitize(input);
        check("redaction: assignments and bearer values are removed",
                !clean.contains(password) && !clean.contains(token) && !clean.contains(bearer)
                        && !clean.contains(apiKey) && !clean.contains(cookie)
                        && clean.contains("[REDACTED]"));
        String jwt = "eyJhbGciOiJIUzI1NiJ9.payload.signature";
        check("redaction: standalone JWT is removed", !DiagnosticCore.sanitize(jwt).contains("payload"));
        String json = "{\"password\":\"jsonSecret\",\"access_token\":\"accessSecret\"}";
        String cleanJson = DiagnosticCore.sanitize(json);
        check("redaction: JSON credentials are removed",
                !cleanJson.contains("jsonSecret") && !cleanJson.contains("accessSecret"));
        String url = "https://animakima.ru/pages/x/?access_token=urlSecret&foo=bar";
        String cleanUrl = DiagnosticCore.sanitize(url);
        check("redaction: URL query credentials are removed while other params survive",
                !cleanUrl.contains("urlSecret") && cleanUrl.contains("foo=bar"));
        String userinfo = "https://user:userPassword@example.com/path";
        check("redaction: URL userinfo password is removed",
                !DiagnosticCore.sanitize(userinfo).contains("userPassword"));
        check("redaction: compound secret keys are removed",
                !DiagnosticCore.sanitize("client_secret=clientSecret").contains("clientSecret"));
        String escaped = "{\"password\":\"sec\\\"retUnique\"}";
        check("redaction: escaped quoted credentials are removed",
                !DiagnosticCore.sanitize(escaped).contains("retUnique"));
        check("redaction: credentials containing spaces are removed",
                !DiagnosticCore.sanitize("password: secretWithSpaces").contains("secretWithSpaces"));

        InMemoryPrefStore store = new InMemoryPrefStore();
        DiagnosticCore core = new DiagnosticCore(store);
        core.record(DiagnosticCore.Category.STORAGE, DiagnosticCore.Severity.ERROR,
                "Store", "failed", input, 1L);
        String raw = store.getString(DiagnosticCore.STORAGE_KEY, "");
        check("redaction: persisted JSON contains no credentials",
                !raw.contains(password) && !raw.contains(token) && !raw.contains(bearer)
                        && !raw.contains(apiKey) && !raw.contains(cookie));
        String ordinary = DiagnosticCore.sanitize("password=secret123&foo=bar");
        check("redaction: non-sensitive fields survive", ordinary.contains("foo=bar")
                && !ordinary.contains("secret123"));
    }

    private static void testThrowableAndNullSafety() {
        DiagnosticCore core = new DiagnosticCore(null);
        DiagnosticCore.Entry error = core.recordError(DiagnosticCore.Category.PLAYBACK,
                "Player", "playback failed", new IllegalStateException("token=throwableSecret"));
        check("throwable: technical class is retained", error.technicalDetails.contains(
                "IllegalStateException"));
        check("throwable: sensitive message is redacted", !error.technicalDetails.contains(
                "throwableSecret"));
        DiagnosticCore.Entry fallback = core.record(null, null, null, null, null, 123L);
        check("null safety: defaults are safe", fallback.category == DiagnosticCore.Category.CRITICAL
                && fallback.severity == DiagnosticCore.Severity.ERROR
                && "critical".equals(fallback.component));
    }

    private static void testCorruptStorage() {
        InMemoryPrefStore store = new InMemoryPrefStore();
        store.putRaw(DiagnosticCore.STORAGE_KEY, "{broken");
        DiagnosticCore core = new DiagnosticCore(store);
        check("storage: corrupt JSON is ignored without crash", core.size() == 0);
        store.setFailNextCommits(1);
        core.record(DiagnosticCore.Category.UI, DiagnosticCore.Severity.WARNING,
                "UI", "still in memory", "details", 1L);
        check("storage: commit failure does not lose in-memory diagnostics", core.size() == 1);
    }

    private static String repeat(char value, int count) {
        StringBuilder out = new StringBuilder(count);
        for (int i = 0; i < count; i++) out.append(value);
        return out.toString();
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
