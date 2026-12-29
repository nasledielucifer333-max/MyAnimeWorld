package com.myanimeworld.app.diagnostics;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.myanimeworld.app.BaseScreen;
import com.myanimeworld.app.MainActivity;
import com.myanimeworld.app.Ui;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;
import com.myanimeworld.app.ui.Theme;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Local diagnostics screen. The screen never uploads a report and the default
 * HealthMonitor contains only non-destructive PrefStore probes.
 *
 * <p>The exported JSON is deliberately metadata-only. Free-form error messages
 * and technical details can contain titles, paths or other personal data, so
 * they, and free-form component names, are shown locally but are not exported.</p>
 */
public final class DiagnosticsScreen extends BaseScreen {
    public static final String LAST_CHECK_KEY = "diagnostics_last_check_v1";
    public static final int MAX_RECENT_ERRORS = 10;
    public static final int MAX_REPORT_TEXT_LENGTH = 1000;

    private static final String PRIVACY_UI =
            "Проверка и отчёт остаются на этом устройстве. Личные данные, библиотека, "
                    + "история и резервные копии в отчёт не включаются.";
    private static final String PRIVACY_REPORT =
            "Metadata only. Free-form messages, components, technical details, library, history, "
                    + "backup and device identifiers are excluded. No network upload.";

    private static final Pattern EMAIL = Pattern.compile(
            "(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b");
    private static final Pattern URL = Pattern.compile(
            "(?i)\\b(?:https?://|file://|www\\.)\\S+");
    private static final Pattern PHONE = Pattern.compile(
            "(?<![A-Za-z0-9])\\+?\\d[\\d\\s()/-]{7,}\\d(?![A-Za-z0-9])");
    private static final Pattern IPV4 = Pattern.compile(
            "\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");
    private static final Pattern ABSOLUTE_PATH = Pattern.compile(
            "(?<![A-Za-z0-9])/(?:[^\\s:/]+/)+[^\\s:]*");

    public enum OverallStatus { OK, WARNING, ERROR, UNKNOWN }

    /** Aggregate used by both the screen and the metadata-only report. */
    public static final class Summary {
        public final OverallStatus status;
        public final int errors;
        public final int warnings;
        public final int unknown;
        public final int knownOk;
        public final long lastCheckMs;

        private Summary(OverallStatus status, int errors, int warnings, int unknown,
                        int knownOk, long lastCheckMs) {
            this.status = status;
            this.errors = errors;
            this.warnings = warnings;
            this.unknown = unknown;
            this.knownOk = knownOk;
            this.lastCheckMs = lastCheckMs;
        }

        public String label() {
            switch (status) {
                case ERROR: return "Есть проблемы";
                case WARNING: return "Есть предупреждения";
                case UNKNOWN: return "Есть непроверенные компоненты";
                default: return "Всё работает нормально";
            }
        }

        public String summaryText() {
            return "Ошибки: " + errors + " · предупреждения: " + warnings
                    + " · не проверено: " + unknown;
        }
    }

    private final PrefStore store;
    private final DiagnosticCore diagnosticCore;
    private final HealthMonitor healthMonitor;
    private TextView overallStatusText;
    private TextView summaryText;
    private TextView lastCheckText;
    private TextView runButton;
    private TextView exportButton;
    private TextView exportStatusText;
    private LinearLayout componentsContainer;
    private LinearLayout recentErrorsContainer;
    private boolean checkRunning = false;
    private boolean exportRunning = false;
    private boolean destroyed = false;
    private String checkError = "";
    private long lastCheckMs = 0L;

    public DiagnosticsScreen(MainActivity act) {
        this(act, new SharedPreferencesPrefStore(act.getSharedPreferences(
                "maw_prefs", android.content.Context.MODE_PRIVATE)));
    }

    public DiagnosticsScreen(MainActivity act, PrefStore store) {
        super(act);
        this.store = store;
        this.diagnosticCore = new DiagnosticCore(store);
        this.healthMonitor = new HealthMonitor(store);
    }

    @Override protected View build() {
        LinearLayout root = Theme.linear(act, LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.COLOR_BG);
        root.addView(Theme.topBar(act, "Диагностика", Ui.finish(act), null));

        ScrollView scroll = new ScrollView(act);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = Theme.linear(act, LinearLayout.VERTICAL);
        content.setPadding(Theme.dp(act, Theme.SPACING_MD), Theme.dp(act, Theme.SPACING_SM),
                Theme.dp(act, Theme.SPACING_MD), Theme.dp(act, Theme.SPACING_XL));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        content.addView(buildStatusCard());
        content.addView(buildComponentsCard());
        content.addView(buildRecentErrorsCard());
        lastCheckMs = readLastCheck();
        refresh();
        return root;
    }

    private LinearLayout buildStatusCard() {
        LinearLayout card = card("Состояние приложения");
        overallStatusText = Theme.title(act, "Проверка ещё не выполнялась", Theme.TEXT_TITLE_MEDIUM);
        card.addView(overallStatusText, Theme.match());

        summaryText = Theme.text(act, "", Theme.TEXT_BODY, Theme.COLOR_ON_SURFACE, false);
        LinearLayout.LayoutParams summaryLp = Theme.match();
        summaryLp.topMargin = Theme.dp(act, Theme.SPACING_XS);
        card.addView(summaryText, summaryLp);

        lastCheckText = Theme.caption(act, "");
        LinearLayout.LayoutParams timeLp = Theme.match();
        timeLp.topMargin = Theme.dp(act, Theme.SPACING_XS);
        card.addView(lastCheckText, timeLp);

        TextView privacy = Theme.text(act, PRIVACY_UI, Theme.TEXT_BODY_SMALL,
                Theme.COLOR_ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams privacyLp = Theme.match();
        privacyLp.topMargin = Theme.dp(act, Theme.SPACING_MD);
        privacyLp.bottomMargin = Theme.dp(act, Theme.SPACING_SM);
        card.addView(privacy, privacyLp);

        runButton = Theme.button(act, "Проверить сейчас", true, new View.OnClickListener() {
            @Override public void onClick(View v) { runCheck(); }
        });
        card.addView(runButton, Theme.match());

        exportButton = Theme.button(act, "Экспорт отчёта", false, new View.OnClickListener() {
            @Override public void onClick(View v) { exportReport(); }
        });
        LinearLayout.LayoutParams exportLp = Theme.match();
        exportLp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        card.addView(exportButton, exportLp);

        exportStatusText = Theme.caption(act, "Отчёт сохраняется локально, без отправки в интернет.");
        LinearLayout.LayoutParams exportStatusLp = Theme.match();
        exportStatusLp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        card.addView(exportStatusText, exportStatusLp);
        return card;
    }

    private LinearLayout buildComponentsCard() {
        LinearLayout card = card("Компоненты");
        card.addView(Theme.text(act, "Статусы локальных проверок. Непроверенный компонент "
                + "не считается неисправным.", Theme.TEXT_BODY_SMALL,
                Theme.COLOR_ON_SURFACE_VARIANT, false), Theme.match());
        componentsContainer = Theme.linear(act, LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = Theme.match();
        lp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        card.addView(componentsContainer, lp);
        return card;
    }

    private LinearLayout buildRecentErrorsCard() {
        LinearLayout card = card("Последние ошибки");
        recentErrorsContainer = Theme.linear(act, LinearLayout.VERTICAL);
        card.addView(recentErrorsContainer, Theme.match());
        return card;
    }

    private LinearLayout card(String title) {
        LinearLayout card = Theme.linear(act, LinearLayout.VERTICAL);
        card.setBackground(Theme.roundedStroke(Theme.COLOR_SURFACE, Theme.COLOR_DIVIDER,
                1, Theme.RADIUS_LG, act));
        card.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, Theme.SPACING_MD),
                Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, Theme.SPACING_MD));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Theme.dp(act, Theme.SPACING_MD);
        card.setLayoutParams(lp);
        TextView titleView = Theme.title(act, title, Theme.TEXT_TITLE_SMALL);
        LinearLayout.LayoutParams titleLp = Theme.match();
        titleLp.bottomMargin = Theme.dp(act, Theme.SPACING_SM);
        card.addView(titleView, titleLp);
        return card;
    }

    private LinearLayout row() {
        LinearLayout row = Theme.linear(act, LinearLayout.VERTICAL);
        row.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, Theme.RADIUS_MD, act));
        row.setPadding(Theme.dp(act, Theme.SPACING_MD), Theme.dp(act, Theme.SPACING_SM),
                Theme.dp(act, Theme.SPACING_MD), Theme.dp(act, Theme.SPACING_SM));
        LinearLayout.LayoutParams lp = Theme.match();
        lp.bottomMargin = Theme.dp(act, Theme.SPACING_SM);
        row.setLayoutParams(lp);
        return row;
    }

    private void refresh() {
        if (overallStatusText == null) return;
        Summary summary = summarize(diagnosticCore.getEntries(), healthMonitor.getLastResults(), lastCheckMs);
        overallStatusText.setText(checkRunning ? "Выполняется локальная проверка…" : summary.label());
        overallStatusText.setTextColor(statusColor(summary.status));
        String summaryLine = summary.summaryText();
        if (!checkError.isEmpty()) summaryLine = checkError + "\n" + summaryLine;
        summaryText.setText(summaryLine);
        lastCheckText.setText(lastCheckText(lastCheckMs));
        runButton.setEnabled(!checkRunning);
        runButton.setText(checkRunning ? "Проверяем…" : "Проверить сейчас");
        exportButton.setEnabled(!exportRunning);
        rebuildComponents(healthMonitor.getLastResults());
        rebuildRecentErrors(diagnosticCore.getEntries());
    }

    private void rebuildComponents(Map<HealthMonitor.Component, HealthMonitor.Result> results) {
        if (componentsContainer == null) return;
        componentsContainer.removeAllViews();
        for (HealthMonitor.Component component : HealthMonitor.Component.values()) {
            HealthMonitor.Result result = results.get(component);
            if (result == null) result = HealthMonitor.Result.unknown("Проверка ещё не выполнялась");
            LinearLayout row = row();
            TextView title = Theme.text(act, component.label, Theme.TEXT_BODY_LARGE,
                    Theme.COLOR_ON_BG, true);
            row.addView(title, Theme.match());
            TextView status = Theme.text(act, result.status.label, Theme.TEXT_BODY_SMALL,
                    statusColor(result.status), true);
            LinearLayout.LayoutParams statusLp = Theme.match();
            statusLp.topMargin = Theme.dp(act, 2);
            row.addView(status, statusLp);
            TextView message = Theme.text(act, result.message, Theme.TEXT_BODY_SMALL,
                    Theme.COLOR_ON_SURFACE_VARIANT, false);
            LinearLayout.LayoutParams messageLp = Theme.match();
            messageLp.topMargin = Theme.dp(act, Theme.SPACING_XS);
            row.addView(message, messageLp);
            addExpandableDetails(row, component.label, result.technicalDetails);
            componentsContainer.addView(row);
        }
    }

    private void rebuildRecentErrors(List<DiagnosticCore.Entry> entries) {
        if (recentErrorsContainer == null) return;
        recentErrorsContainer.removeAllViews();
        List<DiagnosticCore.Entry> errors = recentErrors(entries);
        if (errors.isEmpty()) {
            recentErrorsContainer.addView(Theme.text(act, "Ошибок не обнаружено",
                    Theme.TEXT_BODY, Theme.COLOR_ON_SURFACE_VARIANT, false), Theme.match());
            return;
        }
        for (DiagnosticCore.Entry entry : errors) {
            LinearLayout row = row();
            String component = entry.component == null || entry.component.isEmpty()
                    ? entry.category.label : entry.component;
            TextView title = Theme.text(act, entry.category.label + " · " + component,
                    Theme.TEXT_BODY_LARGE, Theme.COLOR_ON_BG, true);
            row.addView(title, Theme.match());
            TextView meta = Theme.text(act, entry.severity.id + " · "
                    + formatTimestamp(entry.lastSeenMs) + " · повторов: " + entry.occurrences,
                    Theme.TEXT_CAPTION, Theme.COLOR_ON_SURFACE_DISABLED, false);
            LinearLayout.LayoutParams metaLp = Theme.match();
            metaLp.topMargin = Theme.dp(act, 2);
            row.addView(meta, metaLp);
            TextView description = Theme.text(act, entry.description, Theme.TEXT_BODY_SMALL,
                    Theme.COLOR_ON_SURFACE, false);
            LinearLayout.LayoutParams descriptionLp = Theme.match();
            descriptionLp.topMargin = Theme.dp(act, Theme.SPACING_XS);
            row.addView(description, descriptionLp);
            addExpandableDetails(row, entry.category.label, entry.technicalDetails);
            recentErrorsContainer.addView(row);
        }
    }

    private void addExpandableDetails(LinearLayout parent, final String title, final String details) {
        if (details == null || details.trim().isEmpty()) return;
        final TextView detailsView = Theme.text(act, details, Theme.TEXT_CAPTION,
                Theme.COLOR_ON_SURFACE_VARIANT, false);
        detailsView.setVisibility(View.GONE);
        detailsView.setContentDescription("Технические детали: " + title);
        LinearLayout.LayoutParams detailsLp = Theme.match();
        detailsLp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        final boolean[] expanded = {false};
        TextView toggle = Theme.button(act, "Показать технические детали", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        expanded[0] = !expanded[0];
                        detailsView.setVisibility(expanded[0] ? View.VISIBLE : View.GONE);
                        String label = expanded[0] ? "Скрыть технические детали"
                                : "Показать технические детали";
                        ((TextView) v).setText(label);
                        v.setContentDescription(label + ": " + title);
                    }
                });
        LinearLayout.LayoutParams toggleLp = Theme.match();
        toggleLp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        parent.addView(toggle, toggleLp);
        parent.addView(detailsView, detailsLp);
    }

    private void runCheck() {
        if (checkRunning || destroyed) return;
        checkRunning = true;
        checkError = "";
        refresh();
        new Thread(new Runnable() {
            @Override public void run() {
                final Throwable[] failure = new Throwable[1];
                try {
                    // Default monitor has local PrefStore probes only: no network call.
                    healthMonitor.checkAll();
                } catch (Throwable error) {
                    failure[0] = error;
                }
                final long finished = System.currentTimeMillis();
                try {
                    act.runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (destroyed) return;
                            checkRunning = false;
                            lastCheckMs = finished;
                            writeLastCheck(finished);
                            if (failure[0] != null) {
                                checkError = "Проверку не удалось завершить. Попробуйте ещё раз.";
                            }
                            refresh();
                        }
                    });
                } catch (Throwable ignored) {
                    // The Activity may already be destroyed.
                }
            }
        }, "diagnostics-check").start();
    }

    private void exportReport() {
        if (exportRunning || destroyed) return;
        exportRunning = true;
        refresh();
        final long requestedAt = System.currentTimeMillis();
        final long checkAt = lastCheckMs;
        new Thread(new Runnable() {
            @Override public void run() {
                final File[] exported = new File[1];
                final String[] failure = new String[1];
                try {
                    File base = act.getExternalFilesDir(null);
                    if (base == null) base = act.getFilesDir();
                    if (base == null) throw new IOException("Local storage is unavailable");
                    File directory = new File(base, "diagnostics");
                    exported[0] = writeReport(directory, diagnosticCore, healthMonitor,
                            requestedAt, checkAt);
                } catch (Throwable error) {
                    failure[0] = error.getMessage() == null
                            ? error.getClass().getSimpleName() : error.getMessage();
                }
                final String error = failure[0];
                try {
                    act.runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (destroyed) return;
                            exportRunning = false;
                            if (exported[0] != null) {
                                exportStatusText.setText("Отчёт сохранён локально: "
                                        + exported[0].getAbsolutePath());
                                Ui.toast(act, "Диагностический отчёт сохранён на устройство");
                            } else {
                                exportStatusText.setText("Не удалось сохранить отчёт локально: "
                                        + DiagnosticCore.sanitize(error));
                                Ui.toast(act, "Не удалось сохранить диагностический отчёт");
                            }
                            refresh();
                        }
                    });
                } catch (Throwable ignored) {
                    // The Activity may already be destroyed.
                }
            }
        }, "diagnostics-export").start();
    }

    private long readLastCheck() {
        if (store == null) return 0L;
        try {
            return store.getLong(LAST_CHECK_KEY, 0L);
        } catch (Exception e) {
            return 0L;
        }
    }

    private void writeLastCheck(long timestampMs) {
        if (store == null) return;
        try {
            store.edit().putLong(LAST_CHECK_KEY, timestampMs).commit();
        } catch (Exception ignored) {
            // The in-memory timestamp still lets the current screen show the attempt.
        }
    }

    @Override public void onShow() {
        refresh();
    }

    @Override public void destroy() {
        destroyed = true;
        super.destroy();
    }

    /** Computes a conservative overall state without treating UNKNOWN as a failure. */
    public static Summary summarize(List<DiagnosticCore.Entry> entries,
                                    Map<HealthMonitor.Component, HealthMonitor.Result> results,
                                    long lastCheckMs) {
        int errors = 0;
        int warnings = 0;
        int unknown = 0;
        int knownOk = 0;
        if (entries != null) for (DiagnosticCore.Entry entry : entries) {
            if (entry == null || entry.severity == null) continue;
            if (entry.severity == DiagnosticCore.Severity.ERROR
                    || entry.severity == DiagnosticCore.Severity.CRITICAL) errors++;
            else if (entry.severity == DiagnosticCore.Severity.WARNING) warnings++;
        }
        for (HealthMonitor.Component component : HealthMonitor.Component.values()) {
            HealthMonitor.Result result = results == null ? null : results.get(component);
            if (result == null || result.status == null
                    || result.status == HealthMonitor.Status.UNKNOWN) unknown++;
            else if (result.status == HealthMonitor.Status.ERROR) errors++;
            else if (result.status == HealthMonitor.Status.WARNING) warnings++;
            else if (result.status == HealthMonitor.Status.OK) knownOk++;
        }
        OverallStatus status = errors > 0 ? OverallStatus.ERROR
                : warnings > 0 ? OverallStatus.WARNING
                : unknown > 0 ? OverallStatus.UNKNOWN : OverallStatus.OK;
        return new Summary(status, errors, warnings, unknown, knownOk, lastCheckMs);
    }

    /** Returns the newest error/critical entries, bounded for UI and reports. */
    public static List<DiagnosticCore.Entry> recentErrors(List<DiagnosticCore.Entry> entries) {
        List<DiagnosticCore.Entry> out = new ArrayList<DiagnosticCore.Entry>();
        if (entries != null) for (DiagnosticCore.Entry entry : entries) {
            if (entry != null && entry.severity != null
                    && (entry.severity == DiagnosticCore.Severity.ERROR
                    || entry.severity == DiagnosticCore.Severity.CRITICAL)) out.add(entry);
        }
        Collections.sort(out, new Comparator<DiagnosticCore.Entry>() {
            @Override public int compare(DiagnosticCore.Entry a, DiagnosticCore.Entry b) {
                return Long.compare(b.lastSeenMs, a.lastSeenMs);
            }
        });
        if (out.size() > MAX_RECENT_ERRORS) {
            return new ArrayList<DiagnosticCore.Entry>(out.subList(0, MAX_RECENT_ERRORS));
        }
        return out;
    }

    public static String lastCheckText(long timestampMs) {
        return timestampMs <= 0L ? "Диагностика ещё не выполнялась"
                : "Последняя диагностика: " + formatTimestamp(timestampMs);
    }

    public static String formatTimestamp(long timestampMs) {
        if (timestampMs <= 0L) return "ещё не было";
        return new SimpleDateFormat("dd.MM.yyyy HH:mm", new Locale("ru"))
                .format(new Date(timestampMs));
    }

    /**
     * Redacts common personal-data formats before any free text is reused.
     * The exported report itself uses metadata only, not these free-text fields.
     */
    public static String sanitizeForReport(String value) {
        String out = DiagnosticCore.sanitize(value);
        if (out == null || out.isEmpty()) return "";
        out = EMAIL.matcher(out).replaceAll("[EMAIL_REDACTED]");
        out = URL.matcher(out).replaceAll("[URL_REDACTED]");
        out = PHONE.matcher(out).replaceAll("[PHONE_REDACTED]");
        out = IPV4.matcher(out).replaceAll("[IP_REDACTED]");
        out = ABSOLUTE_PATH.matcher(out).replaceAll("[PATH_REDACTED]");
        if (out.codePointCount(0, out.length()) <= MAX_REPORT_TEXT_LENGTH) return out;
        return out.substring(0, out.offsetByCodePoints(0, MAX_REPORT_TEXT_LENGTH));
    }

    /** Builds a metadata-only JSON report; no PrefStore values are serialized. */
    public static String reportJson(DiagnosticCore core, HealthMonitor monitor,
                                    long generatedAtMs, long lastCheckMs) throws Exception {
        List<DiagnosticCore.Entry> entries = core == null
                ? new ArrayList<DiagnosticCore.Entry>() : core.getEntries();
        Map<HealthMonitor.Component, HealthMonitor.Result> results = monitor == null
                ? new LinkedHashMap<HealthMonitor.Component, HealthMonitor.Result>()
                : monitor.getLastResults();
        Summary summary = summarize(entries, results, lastCheckMs);
        JSONObject root = new JSONObject();
        root.put("schema", 1);
        root.put("generatedAtMs", generatedAtMs);
        root.put("lastCheckMs", lastCheckMs);
        root.put("overallStatus", summary.status.name());
        root.put("privacy", PRIVACY_REPORT);
        JSONObject counts = new JSONObject();
        counts.put("errors", summary.errors);
        counts.put("warnings", summary.warnings);
        counts.put("unknown", summary.unknown);
        counts.put("ok", summary.knownOk);
        root.put("summary", counts);

        JSONArray components = new JSONArray();
        for (HealthMonitor.Component component : HealthMonitor.Component.values()) {
            HealthMonitor.Result result = results.get(component);
            JSONObject item = new JSONObject();
            item.put("component", sanitizeForReport(component.name()));
            item.put("status", result == null || result.status == null
                    ? HealthMonitor.Status.UNKNOWN.name() : result.status.name());
            item.put("external", result != null && result.external);
            item.put("timestampMs", result == null ? 0L : result.timestampMs);
            components.put(item);
        }
        root.put("components", components);

        JSONArray errors = new JSONArray();
        for (DiagnosticCore.Entry entry : recentErrors(entries)) {
            JSONObject item = new JSONObject();
            item.put("category", entry.category == null ? "UNKNOWN" : entry.category.name());
            item.put("severity", entry.severity == null ? "UNKNOWN" : entry.severity.name());
            item.put("timestampMs", entry.lastSeenMs);
            item.put("occurrences", entry.occurrences);
            errors.put(item);
        }
        root.put("recentErrors", errors);
        return root.toString();
    }

    /**
     * Writes a report only into the supplied local directory. The UI passes an
     * app-specific external-files directory, with an internal-files fallback.
     */
    public static File writeReport(File directory, DiagnosticCore core, HealthMonitor monitor,
                                   long generatedAtMs, long lastCheckMs) throws Exception {
        if (directory == null) throw new IOException("Report directory is required");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Could not create report directory");
        }
        String json = reportJson(core, monitor, generatedAtMs, lastCheckMs);
        File temporary = File.createTempFile("diagnostics-report-", ".tmp", directory);
        Writer writer = null;
        try {
            writer = new OutputStreamWriter(new FileOutputStream(temporary), "UTF-8");
            writer.write(json);
        } finally {
            if (writer != null) writer.close();
        }
        File destination = new File(directory, "diagnostics-report-" + generatedAtMs
                + "-" + System.nanoTime() + ".json");
        if (!temporary.renameTo(destination)) {
            throw new IOException("Could not finalize local report");
        }
        return destination;
    }

    private static int statusColor(HealthMonitor.Status status) {
        if (status == HealthMonitor.Status.ERROR) return Theme.COLOR_ERROR;
        if (status == HealthMonitor.Status.WARNING) return Theme.COLOR_WARNING;
        if (status == HealthMonitor.Status.OK) return Theme.COLOR_SUCCESS;
        return Theme.COLOR_INFO;
    }

    private static int statusColor(OverallStatus status) {
        if (status == OverallStatus.ERROR) return Theme.COLOR_ERROR;
        if (status == OverallStatus.WARNING) return Theme.COLOR_WARNING;
        if (status == OverallStatus.OK) return Theme.COLOR_SUCCESS;
        return Theme.COLOR_INFO;
    }
}
