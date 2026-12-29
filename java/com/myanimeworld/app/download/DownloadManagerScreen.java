package com.myanimeworld.app.download;

import com.myanimeworld.app.ui.Theme;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.myanimeworld.app.BaseScreen;
import com.myanimeworld.app.DownloadItem;
import com.myanimeworld.app.MainActivity;
import com.myanimeworld.app.R;
import com.myanimeworld.app.Ui;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java presentation contract for the download manager. The nested AndroidScreen
 * renders this contract; keeping it separate lets JVM tests run without Android runtime.
 */
public final class DownloadManagerScreen {
    public enum SectionKind { ACTIVE, QUEUE, COMPLETED, FAILED }
    public enum Action { PAUSE, RESUME, RETRY, CANCEL, DELETE }

    /** Render-ready representation of one download; no Android objects are exposed. */
    public static final class Row {
        public final int id;
        public final String title;
        public final String episode;
        public final int state;
        public final int progress;
        public final String progressText;
        public final String statusText;
        public final String error;
        public final List<Action> actions;

        private Row(DownloadItem item) {
            id = item.id;
            title = title(item);
            episode = episode(item);
            state = item.state;
            progress = progressPercent(item);
            progressText = progressText(item);
            statusText = statusLabel(item.state);
            error = value(item.error);
            actions = Collections.unmodifiableList(actionsFor(item.state));
        }
    }

    /** One titled group in the screen. Empty groups are retained for stable contracts. */
    public static final class Section {
        public final SectionKind kind;
        public final String title;
        public final List<Row> rows;

        private Section(SectionKind kind, List<Row> rows) {
            this.kind = kind;
            this.title = title(kind);
            this.rows = Collections.unmodifiableList(new ArrayList<Row>(rows));
        }
    }

    /** Presentation and action API shared by Android UI and JVM tests. */
    public static final class Controller {
        private final DownloadCore core;

        public Controller(DownloadCore core) {
            if (core == null) throw new IllegalArgumentException("core is required");
            this.core = core;
        }

        public List<Section> sections() {
            List<Row> active = new ArrayList<Row>();
            List<Row> queue = new ArrayList<Row>();
            List<Row> completed = new ArrayList<Row>();
            List<Row> failed = new ArrayList<Row>();
            for (DownloadItem item : core.snapshot()) {
                if (item == null || item.state == DownloadCore.CANCELLED) continue;
                Row row = new Row(item);
                switch (item.state) {
                    case DownloadCore.DOWNLOADING:
                    case DownloadCore.PAUSED:
                        active.add(row);
                        break;
                    case DownloadCore.QUEUED:
                        queue.add(row);
                        break;
                    case DownloadCore.COMPLETED:
                        completed.add(row);
                        break;
                    case DownloadCore.FAILED:
                        failed.add(row);
                        break;
                    default:
                        break;
                }
            }
            List<Section> out = new ArrayList<Section>();
            out.add(new Section(SectionKind.ACTIVE, active));
            out.add(new Section(SectionKind.QUEUE, queue));
            out.add(new Section(SectionKind.COMPLETED, completed));
            out.add(new Section(SectionKind.FAILED, failed));
            return out;
        }

        public List<Row> rows(SectionKind kind) {
            for (Section section : sections()) {
                if (section.kind == kind) return section.rows;
            }
            return Collections.emptyList();
        }

        public int count(SectionKind kind) {
            return rows(kind).size();
        }

        public int total() {
            int total = 0;
            for (Section section : sections()) total += section.rows.size();
            return total;
        }

        public Row row(int id) {
            for (Section section : sections()) {
                for (Row row : section.rows) if (row.id == id) return row;
            }
            return null;
        }

        public DownloadItem pause(int id) {
            return core.pause(id);
        }

        public DownloadItem resume(int id) {
            return core.resume(id);
        }

        public DownloadItem retry(int id) {
            return core.retry(id);
        }

        public DownloadItem cancel(int id) {
            return core.cancel(id);
        }

        /** Deletes a queue entry, cancelling an active transfer first when necessary. */
        public DownloadItem delete(int id) {
            DownloadItem item = core.get(id);
            if (item == null) throw new IllegalArgumentException("download not found: " + id);
            if (item.state == DownloadCore.DOWNLOADING) core.cancel(id);
            return core.remove(id);
        }
    }

    private final Controller controller;

    public DownloadManagerScreen(DownloadCore core) {
        controller = new Controller(core);
    }

    public Controller controller() {
        return controller;
    }

    public static int progressPercent(DownloadItem item) {
        if (item == null) return -1;
        if (item.state == DownloadCore.COMPLETED) return 100;
        if (item.total <= 0) return -1;
        long downloaded = Math.max(0, item.downloaded);
        return (int) Math.max(0, Math.min(100, Math.round(100.0 * downloaded / item.total)));
    }

    public static String progressText(DownloadItem item) {
        if (item == null) return "—";
        int percent = progressPercent(item);
        if (item.state == DownloadCore.COMPLETED) return "100%";
        if (item.total > 0 && percent >= 0) {
            return percent + "% · " + formatBytes(item.downloaded) + " / " + formatBytes(item.total);
        }
        if (item.downloaded > 0) return formatBytes(item.downloaded) + " / ?";
        return "—";
    }

    public static String statusLabel(int state) {
        switch (state) {
            case DownloadCore.QUEUED: return "В очереди";
            case DownloadCore.DOWNLOADING: return "Загрузка";
            case DownloadCore.PAUSED: return "На паузе";
            case DownloadCore.COMPLETED: return "Завершено";
            case DownloadCore.FAILED: return "Ошибка";
            case DownloadCore.CANCELLED: return "Отменено";
            default: return "Неизвестно";
        }
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0) return "?";
        if (bytes < 1024) return bytes + " Б";
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f КБ", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.1f МБ", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.2f ГБ", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private static String title(SectionKind kind) {
        switch (kind) {
            case ACTIVE: return "Активные";
            case QUEUE: return "Очередь";
            case COMPLETED: return "Завершённые";
            case FAILED: return "Неудачные";
            default: return "";
        }
    }

    private static String title(DownloadItem item) {
        if (!value(item.titleName).isEmpty()) return item.titleName;
        if (!value(item.titleKey).isEmpty()) return item.titleKey;
        return "Без названия";
    }

    private static String episode(DownloadItem item) {
        String label = value(item.epLabel);
        if (item.epIndex > 0) return "Серия " + item.epIndex + (label.isEmpty() ? "" : " · " + label);
        return label;
    }

    private static List<Action> actionsFor(int state) {
        List<Action> out = new ArrayList<Action>();
        switch (state) {
            case DownloadCore.DOWNLOADING:
            case DownloadCore.QUEUED:
                out.add(Action.PAUSE);
                out.add(Action.CANCEL);
                out.add(Action.DELETE);
                break;
            case DownloadCore.PAUSED:
                out.add(Action.RESUME);
                out.add(Action.CANCEL);
                out.add(Action.DELETE);
                break;
            case DownloadCore.FAILED:
                out.add(Action.RETRY);
                out.add(Action.CANCEL);
                out.add(Action.DELETE);
                break;
            case DownloadCore.COMPLETED:
                out.add(Action.DELETE);
                break;
            case DownloadCore.CANCELLED:
                out.add(Action.DELETE);
                break;
            default:
                break;
        }
        return out;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    /** Android renderer for the pure-Java download-manager contract. */
    public static final class AndroidScreen extends BaseScreen {
        private final DownloadManagerScreen screen;
        private LinearLayout content;
        private TextView summary;

        public AndroidScreen(MainActivity act) {
            this(act, createCore(act));
        }

        public AndroidScreen(MainActivity act, DownloadCore core) {
            super(act);
            screen = new DownloadManagerScreen(core);
        }

        private static DownloadCore createCore(MainActivity act) {
            if (act == null) throw new IllegalArgumentException("activity is required");
            try {
                return new DownloadCore(new SharedPreferencesPrefStore(
                        act.getSharedPreferences("maw_prefs", Context.MODE_PRIVATE)));
            } catch (Exception e) {
                throw new IllegalStateException("Could not open downloads", e);
            }
        }

        public Controller controller() {
            return screen.controller();
        }

        @Override protected View build() {
            LinearLayout root = Theme.linear(act, LinearLayout.VERTICAL);
            root.setBackgroundColor(Theme.COLOR_BG);
            LinearLayout header = Theme.linear(act, LinearLayout.VERTICAL);
            header.setPadding(Theme.dp(act, 16), Theme.dp(act, 14), Theme.dp(act, 16), Theme.dp(act, 8));
            header.addView(Theme.title(act, "Управление загрузками", 22));
            summary = Theme.text(act, "", 12, Theme.COLOR_ON_SURFACE_VARIANT, false);
            header.addView(summary, Theme.match());
            root.addView(header);

            ScrollView scroll = new ScrollView(act);
            scroll.setFillViewport(true);
            scroll.setVerticalScrollBarEnabled(false);
            content = Theme.linear(act, LinearLayout.VERTICAL);
            content.setPadding(0, Theme.dp(act, 4), 0, Theme.dp(act, 24));
            scroll.addView(content, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            return root;
        }

        @Override public void onShow() {
            refresh();
        }

        private void refresh() {
            if (content == null) return;
            Controller controller = controller();
            List<Section> sections = controller.sections();
            int active = controller.count(SectionKind.ACTIVE);
            int queue = controller.count(SectionKind.QUEUE);
            int completed = controller.count(SectionKind.COMPLETED);
            int failed = controller.count(SectionKind.FAILED);
            summary.setText("Активные: " + active + " · Очередь: " + queue
                    + " · Завершено: " + completed + " · Ошибки: " + failed);
            content.removeAllViews();
            boolean hasRows = false;
            for (Section section : sections) {
                if (section.rows.isEmpty()) continue;
                hasRows = true;
                addSection(section);
            }
            if (!hasRows) {
                content.addView(Theme.emptyState(act, R.drawable.ic_download, "Пока нет загрузок",
                        "Активные загрузки, очередь и завершённые серии появятся здесь."));
            }
        }

        private void addSection(Section section) {
            TextView title = Theme.text(act, section.title + " · " + section.rows.size(), 14, Theme.COLOR_ON_BG, true);
            title.setPadding(Theme.dp(act, 16), Theme.dp(act, 10), Theme.dp(act, 16), Theme.dp(act, 4));
            content.addView(title, Theme.match());
            for (Row row : section.rows) addRow(row);
        }

        private void addRow(final Row row) {
            LinearLayout card = Theme.linear(act, LinearLayout.VERTICAL);
            card.setPadding(Theme.dp(act, 14), Theme.dp(act, 9), Theme.dp(act, 14), Theme.dp(act, 9));
            card.setBackground(Theme.rounded(Theme.COLOR_SURFACE, 14, act));

            LinearLayout heading = Theme.linear(act, LinearLayout.HORIZONTAL);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = Theme.text(act, row.title, 14, Theme.COLOR_ON_BG, true);
            title.setSingleLine(true);
            heading.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView state = Theme.text(act, row.statusText, 11,
                    row.state == DownloadCore.FAILED ? Theme.COLOR_ERROR : Theme.COLOR_ON_SURFACE_VARIANT, true);
            heading.addView(state, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            card.addView(heading, Theme.match());

            if (!row.episode.isEmpty()) {
                card.addView(Theme.text(act, row.episode, 11, Theme.COLOR_ON_SURFACE_VARIANT, false), Theme.match());
            }
            ProgressBar progress = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
            progress.setMax(100);
            progress.setProgress(Math.max(0, row.progress));
            progress.setContentDescription(row.progressText);
            LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(act, 5));
            progressLp.topMargin = Theme.dp(act, 7);
            card.addView(progress, progressLp);
            card.addView(Theme.text(act, row.progressText, 11, Theme.COLOR_ON_SURFACE_VARIANT, false), Theme.match());
            if (!row.error.isEmpty()) {
                card.addView(Theme.text(act, row.error, 11, Theme.COLOR_ERROR, false), Theme.match());
            }

            LinearLayout actions = Theme.linear(act, LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            actions.setPadding(0, Theme.dp(act, 5), 0, 0);
            for (final Action action : row.actions) {
                actions.addView(small(act, actionLabel(action), new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        requestAction(action, row);
                    }
                }), new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            if (actions.getChildCount() > 0) card.addView(actions, Theme.match());
            content.addView(card, Theme.match());
        }

        private TextView small(Context context, String label, View.OnClickListener click) {
            TextView button = Theme.text(context, label, 11, Theme.COLOR_PRIMARY, true);
            button.setPadding(Theme.dp(context, 8), Theme.dp(context, 4), Theme.dp(context, 6), Theme.dp(context, 4));
            button.setContentDescription(label);
            button.setOnClickListener(click);
            return button;
        }

        private void requestAction(final Action action, final Row row) {
            if (action == Action.CANCEL || action == Action.DELETE) {
                final boolean delete = action == Action.DELETE;
                Ui.confirm(act, delete ? "Удалить загрузку?" : "Отменить загрузку?", row.title,
                        delete ? "Удалить" : "Отменить", new Runnable() {
                            @Override public void run() {
                                performAction(action, row.id);
                            }
                        });
            } else {
                performAction(action, row.id);
            }
        }

        private void performAction(Action action, int id) {
            try {
                switch (action) {
                    case PAUSE:
                        controller().pause(id);
                        break;
                    case RESUME:
                        controller().resume(id);
                        break;
                    case RETRY:
                        controller().retry(id);
                        break;
                    case CANCEL:
                        controller().cancel(id);
                        break;
                    case DELETE:
                        controller().delete(id);
                        break;
                    default:
                        break;
                }
            } catch (RuntimeException e) {
                Ui.toast(act, e.getMessage() == null ? "Не удалось выполнить действие" : e.getMessage());
            } finally {
                refresh();
            }
        }

        private static String actionLabel(Action action) {
            switch (action) {
                case PAUSE: return "Пауза";
                case RESUME: return "Продолжить";
                case RETRY: return "Повторить";
                case CANCEL: return "Отмена";
                case DELETE: return "Удалить";
                default: return "";
            }
        }
    }
}
