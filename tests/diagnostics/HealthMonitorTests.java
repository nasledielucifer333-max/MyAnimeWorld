package com.myanimeworld.app.diagnostics;

import com.myanimeworld.app.storage.InMemoryPrefStore;

import java.io.IOException;
import java.net.UnknownHostException;
import java.util.Map;

/** Plain-JVM tests for component health states and remote/local error separation. */
public final class HealthMonitorTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testStatusesAndIndependentChecks();
        testExternalFailuresAreUnknown();
        testLocalPrefStoreProbes();
        testResultMetadataAndRedaction();
        testRegistrationAndLastResults();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testStatusesAndIndependentChecks() {
        HealthMonitor monitor = new HealthMonitor();
        Map<HealthMonitor.Component, HealthMonitor.Result> initial = monitor.checkAll();
        check("health: all components are reported", initial.size()
                == HealthMonitor.Component.values().length);
        check("health: missing probe means check impossible",
                initial.get(HealthMonitor.Component.PLAYER).status == HealthMonitor.Status.UNKNOWN);

        monitor.register(HealthMonitor.Component.STORAGE, returning(HealthMonitor.Result.ok("ok")));
        monitor.register(HealthMonitor.Component.SEARCH, returning(HealthMonitor.Result.warning("warning")));
        monitor.register(HealthMonitor.Component.DOWNLOADS, returning(HealthMonitor.Result.error("error")));
        monitor.register(HealthMonitor.Component.BACKGROUND, returning(null));
        Map<HealthMonitor.Component, HealthMonitor.Result> results = monitor.checkAll();
        check("health: OK status", results.get(HealthMonitor.Component.STORAGE).status
                == HealthMonitor.Status.OK);
        check("health: WARNING status", results.get(HealthMonitor.Component.SEARCH).status
                == HealthMonitor.Status.WARNING);
        check("health: ERROR status", results.get(HealthMonitor.Component.DOWNLOADS).status
                == HealthMonitor.Status.ERROR);
        check("health: null probe result is UNKNOWN", results.get(HealthMonitor.Component.BACKGROUND)
                .status == HealthMonitor.Status.UNKNOWN);
        check("health: one failed probe does not stop other checks",
                results.get(HealthMonitor.Component.STORAGE).status == HealthMonitor.Status.OK
                        && results.get(HealthMonitor.Component.SEARCH).status
                        == HealthMonitor.Status.WARNING);
    }

    private static void testExternalFailuresAreUnknown() {
        HealthMonitor monitor = new HealthMonitor();
        monitor.register(HealthMonitor.Component.SEARCH,
                throwing(new UnknownHostException("server offline")));
        HealthMonitor.Result remote = monitor.check(HealthMonitor.Component.SEARCH);
        check("remote: UnknownHost is UNKNOWN, not ERROR", remote.status == HealthMonitor.Status.UNKNOWN);
        check("remote: UnknownHost is marked external", remote.external);

        monitor.register(HealthMonitor.Component.DOWNLOADS,
                throwing(new HealthMonitor.ExternalException("HTTP 503")));
        HealthMonitor.Result http = monitor.check(HealthMonitor.Component.DOWNLOADS);
        check("remote: ExternalException is UNKNOWN", http.status == HealthMonitor.Status.UNKNOWN
                && http.external);
        monitor.register(HealthMonitor.Component.DOWNLOADS,
                throwing(new IOException("Server returned error 503")));
        HealthMonitor.Result httpIo = monitor.check(HealthMonitor.Component.DOWNLOADS);
        check("remote: HTTP IOException is also UNKNOWN", httpIo.status == HealthMonitor.Status.UNKNOWN
                && httpIo.external);

        monitor.register(HealthMonitor.Component.STORAGE, throwing(new IOException("disk failed")));
        HealthMonitor.Result local = monitor.check(HealthMonitor.Component.STORAGE);
        check("remote: local IOException remains ERROR", local.status == HealthMonitor.Status.ERROR
                && !local.external);

        monitor.register(HealthMonitor.Component.PLAYER, returning(
                new HealthMonitor.Result(HealthMonitor.Status.ERROR, "remote down", "", true)));
        HealthMonitor.Result normalized = monitor.check(HealthMonitor.Component.PLAYER);
        check("remote: external ERROR result is normalized to UNKNOWN",
                normalized.status == HealthMonitor.Status.UNKNOWN && normalized.external);
    }

    private static void testLocalPrefStoreProbes() {
        InMemoryPrefStore store = new InMemoryPrefStore();
        HealthMonitor monitor = new HealthMonitor(store);
        check("local: storage probe", monitor.check(HealthMonitor.Component.STORAGE).status
                == HealthMonitor.Status.OK);
        check("local: empty library/history is normal", monitor.check(
                HealthMonitor.Component.LIBRARY_HISTORY).status == HealthMonitor.Status.OK);
        check("local: empty search/downloads/schedule/backup are normal",
                monitor.check(HealthMonitor.Component.SEARCH).status == HealthMonitor.Status.OK
                        && monitor.check(HealthMonitor.Component.DOWNLOADS).status
                        == HealthMonitor.Status.OK
                        && monitor.check(HealthMonitor.Component.SCHEDULE).status
                        == HealthMonitor.Status.OK
                        && monitor.check(HealthMonitor.Component.BACKUP).status
                        == HealthMonitor.Status.OK);
        check("local: platform probes are honestly UNKNOWN",
                monitor.check(HealthMonitor.Component.BACKGROUND).status == HealthMonitor.Status.UNKNOWN
                        && monitor.check(HealthMonitor.Component.NOTIFICATIONS).status
                        == HealthMonitor.Status.UNKNOWN
                        && monitor.check(HealthMonitor.Component.PLAYER).status
                        == HealthMonitor.Status.UNKNOWN);

        store.putRaw("library_v1", "{broken");
        check("local: malformed library JSON is ERROR", monitor.check(
                HealthMonitor.Component.LIBRARY_HISTORY).status == HealthMonitor.Status.ERROR);
        store.putRaw("downloads", "{broken");
        check("local: malformed downloads JSON is ERROR", monitor.check(
                HealthMonitor.Component.DOWNLOADS).status == HealthMonitor.Status.ERROR);
        store.putRaw("search_history_v1", "[]");
        check("local: valid search JSON is readable", monitor.check(
                HealthMonitor.Component.SEARCH).status == HealthMonitor.Status.OK);
    }

    private static void testResultMetadataAndRedaction() {
        HealthMonitor monitor = new HealthMonitor();
        monitor.register(HealthMonitor.Component.STORAGE,
                throwing(new IllegalStateException("password=secret123")));
        HealthMonitor.Result result = monitor.check(HealthMonitor.Component.STORAGE);
        check("result: component and timestamp are attached", result.component
                == HealthMonitor.Component.STORAGE && result.timestampMs > 0L);
        check("result: error text is redacted", !result.message.contains("secret123"));
        check("result: last result is available", monitor.getLastResult(
                HealthMonitor.Component.STORAGE) == result);

        monitor.register(HealthMonitor.Component.SEARCH,
                returning(HealthMonitor.Result.externalUnavailable("server down")));
        HealthMonitor.Result external = monitor.check(HealthMonitor.Component.SEARCH);
        check("result: externalUnavailable keeps remote marker", external.external
                && external.status == HealthMonitor.Status.UNKNOWN);
    }

    private static void testRegistrationAndLastResults() {
        HealthMonitor monitor = new HealthMonitor();
        monitor.register(HealthMonitor.Component.STORAGE, returning(HealthMonitor.Result.ok("first")));
        check("registration: no result before first check", monitor.getLastResult(
                HealthMonitor.Component.STORAGE) == null);
        monitor.check(HealthMonitor.Component.STORAGE);
        check("registration: result stored after check", monitor.getLastResult(
                HealthMonitor.Component.STORAGE).status == HealthMonitor.Status.OK);
        monitor.register(HealthMonitor.Component.STORAGE, returning(HealthMonitor.Result.warning("second")));
        check("registration: replacement takes effect on next check", monitor.check(
                HealthMonitor.Component.STORAGE).status == HealthMonitor.Status.WARNING);
        monitor.unregister(HealthMonitor.Component.STORAGE);
        check("registration: unregister restores UNKNOWN", monitor.check(
                HealthMonitor.Component.STORAGE).status == HealthMonitor.Status.UNKNOWN);
        check("registration: last results are a snapshot", monitor.getLastResults().size() == 1);
    }

    private static HealthMonitor.Probe returning(final HealthMonitor.Result result) {
        return new HealthMonitor.Probe() {
            @Override public HealthMonitor.Result run() { return result; }
        };
    }

    private static HealthMonitor.Probe throwing(final Exception error) {
        return new HealthMonitor.Probe() {
            @Override public HealthMonitor.Result run() throws Exception { throw error; }
        };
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
