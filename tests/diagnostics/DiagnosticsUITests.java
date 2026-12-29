package com.myanimeworld.app.diagnostics;

import com.myanimeworld.app.storage.InMemoryPrefStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Plain-JVM contract tests for diagnostics UI state and privacy-safe local reports. */
public final class DiagnosticsUITests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testSummaryStatuses();
        testRecentErrorsAreBounded();
        testReportPrivacy();
        testSanitizer();
        testLocalReportExport();
        testUiSourceContract();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testSummaryStatuses() {
        InMemoryPrefStore store = new InMemoryPrefStore();
        DiagnosticCore core = new DiagnosticCore(store);
        core.record(DiagnosticCore.Category.NETWORK, DiagnosticCore.Severity.ERROR,
                "network", "network error", "details", 100L);
        core.record(DiagnosticCore.Category.SEARCH, DiagnosticCore.Severity.WARNING,
                "search", "search warning", "details", 200L);
        core.record(DiagnosticCore.Category.UI, DiagnosticCore.Severity.INFO,
                "ui", "info", "details", 300L);
        HealthMonitor monitor = new HealthMonitor();
        monitor.register(HealthMonitor.Component.STORAGE, returning(HealthMonitor.Result.ok("ok")));
        monitor.register(HealthMonitor.Component.SEARCH, returning(HealthMonitor.Result.warning("warning")));
        monitor.register(HealthMonitor.Component.DOWNLOADS, returning(HealthMonitor.Result.error("error")));
        monitor.checkAll();
        DiagnosticsScreen.Summary summary = DiagnosticsScreen.summarize(
                core.getEntries(), monitor.getLastResults(), 1234L);
        check("summary: errors dominate overall status", summary.status
                == DiagnosticsScreen.OverallStatus.ERROR);
        check("summary: diagnostic and component errors are counted", summary.errors == 2
                && summary.warnings == 2 && summary.unknown == 6 && summary.knownOk == 1);
        check("summary: last check timestamp is retained", summary.lastCheckMs == 1234L);
        check("summary: user-facing labels are present", summary.label().length() > 0
                && summary.summaryText().contains("Ошибки"));

        HealthMonitor allOk = new HealthMonitor();
        for (HealthMonitor.Component component : HealthMonitor.Component.values()) {
            allOk.register(component, returning(HealthMonitor.Result.ok("ok")));
        }
        allOk.checkAll();
        DiagnosticsScreen.Summary ok = DiagnosticsScreen.summarize(
                new DiagnosticCore(null).getEntries(), allOk.getLastResults(), 0L);
        check("summary: all known components can be OK", ok.status
                == DiagnosticsScreen.OverallStatus.OK && ok.unknown == 0 && ok.knownOk == 9);

        HealthMonitor notChecked = new HealthMonitor();
        DiagnosticsScreen.Summary unknown = DiagnosticsScreen.summarize(
                new DiagnosticCore(null).getEntries(), notChecked.getLastResults(), 0L);
        check("summary: missing checks are UNKNOWN, not errors", unknown.status
                == DiagnosticsScreen.OverallStatus.UNKNOWN && unknown.unknown == 9
                && unknown.errors == 0);
    }

    private static void testRecentErrorsAreBounded() {
        DiagnosticCore core = new DiagnosticCore(null);
        for (int i = 0; i < 12; i++) {
            core.record(DiagnosticCore.Category.UI, DiagnosticCore.Severity.ERROR,
                    "ui", "error-" + i, "details", 1000L + i);
        }
        core.record(DiagnosticCore.Category.UI, DiagnosticCore.Severity.WARNING,
                "ui", "warning-not-error", "details", 2000L);
        List<DiagnosticCore.Entry> errors = DiagnosticsScreen.recentErrors(core.getEntries());
        check("recent errors: warning and info are excluded", errors.size()
                == DiagnosticsScreen.MAX_RECENT_ERRORS);
        check("recent errors: newest first and bounded", errors.get(0).lastSeenMs == 1011L
                && errors.get(errors.size() - 1).lastSeenMs == 1002L);
        check("recent errors: timestamps have readable fallback",
                DiagnosticsScreen.lastCheckText(0L).contains("ещё")
                        && DiagnosticsScreen.formatTimestamp(1000L).length() > 0);
    }

    private static void testReportPrivacy() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        store.putRaw("library_v1", "{\"title\":\"Private Title\"}");
        store.putRaw("history", "private-history-value");
        DiagnosticCore core = new DiagnosticCore(store);
        core.record(DiagnosticCore.Category.NETWORK, DiagnosticCore.Severity.ERROR,
                "User Name", "user@example.com password=secret123 https://example.com/private",
                "token=abc /home/user/file", 1000L);
        HealthMonitor monitor = new HealthMonitor(store);
        monitor.register(HealthMonitor.Component.STORAGE, new HealthMonitor.Probe() {
            @Override public HealthMonitor.Result run() {
                return HealthMonitor.Result.error("user@example.com https://example.com/private");
            }
        });
        monitor.checkAll();
        String json = DiagnosticsScreen.reportJson(core, monitor, 2000L, 1000L);
        check("report: expected sections are present", json.contains("components")
                && json.contains("recentErrors") && json.contains("overallStatus")
                && json.contains("privacy"));
        check("report: raw user data is not serialized", !json.contains("Private Title")
                && !json.contains("private-history-value") && !json.contains("library_v1")
                && !json.contains("\"history\""));
        check("report: free text and credentials are excluded", !json.contains("user@example.com")
                && !json.contains("secret123") && !json.contains("https://")
                && !json.contains("/home/user") && !json.contains("User Name")
                && !json.contains("\"technicalDetails\":") && !json.contains("\"description\":")
                && !json.contains("\"message\":"));
        check("report: safe component identifiers remain useful", json.contains("STORAGE")
                && json.contains("NETWORK"));
    }

    private static void testSanitizer() {
        String safe = DiagnosticsScreen.sanitizeForReport(
                "user@example.com https://example.com/private password=secret123 "
                        + "/home/user/file +7 999 123-45-67 192.168.1.1");
        check("sanitizer: email, URL, credentials and path are redacted", !safe.contains("user@example.com")
                && !safe.contains("https://") && !safe.contains("secret123")
                && !safe.contains("/home/user"));
        check("sanitizer: phone and IP are redacted", !safe.contains("+7 999")
                && !safe.contains("192.168.1.1"));
        check("sanitizer: null is safe", DiagnosticsScreen.sanitizeForReport(null).isEmpty());
    }

    private static void testLocalReportExport() throws Exception {
        File root = newTempRoot();
        try {
            DiagnosticCore core = new DiagnosticCore(null);
            core.record(DiagnosticCore.Category.STORAGE, DiagnosticCore.Severity.ERROR,
                    "storage", "private description", "private details", 1000L);
            HealthMonitor monitor = new HealthMonitor();
            File report = DiagnosticsScreen.writeReport(root, core, monitor, 3000L, 1000L);
            check("export: report file is created locally", report.isFile()
                    && report.getParentFile().equals(root) && report.getName().endsWith(".json"));
            String json = read(report);
            check("export: content is metadata-only JSON", json.contains("\"schema\":1")
                    && !json.contains("private description") && !json.contains("private details"));
            check("export: temporary file was finalized", root.listFiles() != null
                    && root.listFiles().length == 1);
        } finally {
            deleteTree(root);
        }
    }

    private static void testUiSourceContract() throws Exception {
        String screen = read(new File("java/com/myanimeworld/app/diagnostics/DiagnosticsScreen.java"));
        String settings = read(new File("java/com/myanimeworld/app/SettingsScreen.java"));
        String main = read(new File("java/com/myanimeworld/app/MainActivity.java"));
        check("ui: settings provides diagnostics entry point", settings.contains("new DiagnosticsScreen(act)"));
        check("ui: theme and required controls are present", screen.contains("Theme.")
                && screen.contains("Проверить сейчас") && screen.contains("Экспорт отчёта")
                && screen.contains("Показать технические детали"));
        check("ui: export has no network/share API", !screen.contains("ACTION_SEND")
                && !screen.contains("URLConnection") && !screen.contains("java.net"));
        int push = main.indexOf("public void push(BaseScreen s)");
        int root = main.indexOf("BaseScreen root = tab(currentTab);", push);
        int pushed = main.indexOf("stack.add(s);", push);
        check("back: push preserves a root screen for pop", push >= 0 && root > push
                && pushed > root && main.contains("if (stack.isEmpty())"));
    }

    private static HealthMonitor.Probe returning(final HealthMonitor.Result result) {
        return new HealthMonitor.Probe() {
            @Override public HealthMonitor.Result run() { return result; }
        };
    }

    private static File newTempRoot() throws IOException {
        File root = new File("/tmp/diagnostics-ui-tests-" + System.nanoTime());
        if (!root.mkdir()) throw new IOException("could not create " + root);
        return root;
    }

    private static String read(File file) throws IOException {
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
