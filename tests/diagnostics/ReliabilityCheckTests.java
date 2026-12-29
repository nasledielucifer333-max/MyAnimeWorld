package com.myanimeworld.app.diagnostics;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.HashSet;
import java.util.Set;

/** Plain-JVM tests for isolated reliability probes and regression isolation. */
public final class ReliabilityCheckTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testDefaultSuite();
        testFailureIsolationAndCategoryFilter();
        testAndroidSchedulerHookIsReadOnly();
        testSourceContract();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testDefaultSuite() {
        ReliabilityCheck check = new ReliabilityCheck();
        ReliabilityCheck.Report report = check.runAll();
        dumpIfFailed(report);
        check("default: every reliability probe passes", report.status
                == ReliabilityCheck.Status.PASS && report.failed == 0 && report.unknown == 0);
        check("default: all probes are present", report.results.size() == 11
                && report.passed == 11);
        Set<ReliabilityCheck.Category> categories = new HashSet<ReliabilityCheck.Category>();
        for (ReliabilityCheck.Result result : report.results) categories.add(result.category);
        check("default: all eight requested categories are covered",
                categories.size() == ReliabilityCheck.Category.values().length);
        check("default: notification checker and scheduler are separate",
                report.forCategory(ReliabilityCheck.Category.NOTIFICATIONS).size() == 2
                        && report.get("release_checker") != null
                        && report.get("release_scheduler") != null);
        check("default: report metadata and lookup are usable", check.getLastReport() == report
                && report.get("missing") == null && report.finishedAtMs >= report.startedAtMs
                && report.results.get(0).durationMs >= 0);
    }

    private static void testFailureIsolationAndCategoryFilter() {
        ReliabilityCheck check = new ReliabilityCheck();
        check.register("storage_progress", ReliabilityCheck.Category.STORAGE_PROGRESS,
                new ReliabilityCheck.Probe() {
                    @Override public void run() throws Exception {
                        throw new Exception("password=secret123");
                    }
                });
        check.register("search_matching", ReliabilityCheck.Category.SEARCH_MATCHING,
                new ReliabilityCheck.Probe() {
                    @Override public void run() throws Exception {
                        throw new ReliabilityCheck.SkipException("platform fixture unavailable");
                    }
                });
        ReliabilityCheck.Report report = check.runAll();
        check("isolation: one failure does not stop other probes", report.failed == 1
                && report.unknown == 1 && report.passed == 9
                && report.get("downloads").status == ReliabilityCheck.Status.PASS);
        check("isolation: failure details are redacted", report.get("storage_progress").status
                == ReliabilityCheck.Status.FAIL
                && !report.get("storage_progress").technicalDetails.contains("secret123"));
        check("isolation: skipped platform check is UNKNOWN not FAIL",
                report.get("search_matching").status == ReliabilityCheck.Status.UNKNOWN
                && report.status == ReliabilityCheck.Status.FAIL);

        ReliabilityCheck.Report notifications = check.run(ReliabilityCheck.Category.NOTIFICATIONS);
        check("filter: notification category contains both components",
                notifications.results.size() == 2 && notifications.failed == 0
                        && notifications.unknown == 0 && notifications.status
                        == ReliabilityCheck.Status.PASS);
        check("filter: non-notification probes are excluded", notifications.get("downloads") == null
                && notifications.get("release_checker") != null
                && notifications.get("release_scheduler") != null);
    }

    private static void testAndroidSchedulerHookIsReadOnly() {
        ReliabilityCheck check = new ReliabilityCheck();
        check.registerAndroidSchedulerProbe(null);
        ReliabilityCheck.Report report = check.run(ReliabilityCheck.Category.NOTIFICATIONS);
        check("android hook: missing context is UNKNOWN, not a product failure",
                report.get("release_scheduler").status == ReliabilityCheck.Status.UNKNOWN
                        && report.get("release_checker").status == ReliabilityCheck.Status.PASS);
        check("android hook: checker remains independent", report.failed == 0
                && report.unknown == 1);
    }

    private static void testSourceContract() throws Exception {
        String source = read(new File("java/com/myanimeworld/app/diagnostics/ReliabilityCheck.java"));
        check("contract: no live release check or scheduler mutation", !source.contains("ReleaseChecker.check(")
                && !source.contains("ensureScheduled(") && !source.contains("scheduleOneOffCheck("));
        check("contract: no network client in reliability runner", !source.contains("URLConnection")
                && !source.contains("java.net") && !source.contains("Http."));
    }

    private static void dumpIfFailed(ReliabilityCheck.Report report) {
        if (report.status == ReliabilityCheck.Status.PASS) return;
        for (ReliabilityCheck.Result result : report.results) {
            if (result.status != ReliabilityCheck.Status.PASS) {
                System.out.println("DETAIL " + result.id + " " + result.status + ": "
                        + result.message + " " + result.technicalDetails);
            }
        }
    }

    private static String read(File file) throws Exception {
        FileInputStream in = new FileInputStream(file);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) >= 0) if (count > 0) out.write(buffer, 0, count);
            return new String(out.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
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
