package com.myanimeworld.app;

import com.myanimeworld.app.library.LibraryQuery;
import com.myanimeworld.app.ui.Theme;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Local stats screen: summary, details, ranking bars and a status donut chart. */
public class StatsScreen extends BaseScreen {
    public StatsScreen(MainActivity act) { super(act); }

    /** Library-only metrics, using the same explicit-status boundary as LibraryScreen. */
    public static final class LibraryMetrics {
        public final List<Models.LibraryEntry> entries;
        public final int watching;
        public final int planned;
        public final int completed;
        public final int onHold;
        public final int dropped;
        public final int watchedEpisodes;
        public final int rated;
        public final long ratingSum;

        private LibraryMetrics(List<Models.LibraryEntry> entries, int watching, int planned,
                               int completed, int onHold, int dropped, int watchedEpisodes,
                               int rated, long ratingSum) {
            this.entries = entries;
            this.watching = watching;
            this.planned = planned;
            this.completed = completed;
            this.onHold = onHold;
            this.dropped = dropped;
            this.watchedEpisodes = watchedEpisodes;
            this.rated = rated;
            this.ratingSum = ratingSum;
        }
    }

    /** Filters implicit favorites/history rows before calculating every library metric. */
    public static LibraryMetrics computeLibraryMetrics(List<Models.LibraryEntry> input) {
        List<LibraryQuery.Row> rows = LibraryQuery.explicitStatusOnly(
                LibraryQuery.fromEntries(input));
        List<Models.LibraryEntry> entries = new ArrayList<Models.LibraryEntry>();
        int watching = 0, planned = 0, completed = 0, onHold = 0, dropped = 0;
        int watchedEpisodes = 0;
        int rated = 0;
        long ratingSum = 0;
        for (LibraryQuery.Row row : rows) {
            Models.LibraryEntry e = row.entry;
            entries.add(e);
            if (Models.WatchStatus.WATCHING.equals(e.watchStatus)) watching++;
            else if (Models.WatchStatus.PLANNED.equals(e.watchStatus)) planned++;
            else if (Models.WatchStatus.COMPLETED.equals(e.watchStatus)) completed++;
            else if (Models.WatchStatus.ON_HOLD.equals(e.watchStatus)) onHold++;
            else if (Models.WatchStatus.DROPPED.equals(e.watchStatus)) dropped++;
            watchedEpisodes += Math.max(0, e.watchedCount);
            if (e.rating > 0) { rated++; ratingSum += e.rating; }
        }
        return new LibraryMetrics(entries, watching, planned, completed, onHold, dropped,
                watchedEpisodes, rated, ratingSum);
    }

    @Override protected View build() {
        LinearLayout root = Theme.linear(act, LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.COLOR_BG);
        root.addView(Theme.topBar(act, "Статистика", new View.OnClickListener() {
            @Override public void onClick(View v) { act.onBackPressed(); }
        }, null));

        ScrollView sv = new ScrollView(act);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout content = Theme.linear(act, LinearLayout.VERTICAL);
        content.setPadding(Theme.dp(act, 16), Theme.dp(act, 8), Theme.dp(act, 16), Theme.dp(act, 28));
        sv.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        fill(content);
        return root;
    }

    private void fill(LinearLayout content) {
        LibraryMetrics metrics = computeLibraryMetrics(Store.library());
        List<Models.LibraryEntry> lib = metrics.entries;
        List<Models.HistoryEntry> hist = Store.history();
        List<DownloadItem> dls = Store.downloads();

        int watching = metrics.watching, planned = metrics.planned, completed = metrics.completed;
        int onHold = metrics.onHold, dropped = metrics.dropped;
        int watchedEpisodes = metrics.watchedEpisodes;
        int rated = metrics.rated;
        long ratingSum = metrics.ratingSum;
        long downloadedBytes = 0;
        for (DownloadItem it : dls) {
            if (it.downloaded > 0) downloadedBytes += it.downloaded;
        }
        String avgRating = rated > 0 ? String.format(java.util.Locale.US, "%.1f", (double) ratingSum / rated) : "—";

        // hero summary
        TextView lead = Theme.text(act, "Ваш прогресс", 13, Theme.COLOR_ON_SURFACE_VARIANT, false);
        content.addView(lead, Theme.match());
        TextView hero = Theme.title(act, String.valueOf(lib.size()) + " тайтл" + titleSuffix(lib.size()) + " в библиотеке", 22);
        LinearLayout.LayoutParams heroLp = Theme.match();
        heroLp.topMargin = Theme.dp(act, 4);
        heroLp.bottomMargin = Theme.dp(act, 14);
        content.addView(hero, heroLp);

        LinearLayout grid = Theme.linear(act, LinearLayout.VERTICAL);
        grid.addView(metricRow(
                metricTile("Эпизодов отмечено", String.valueOf(watchedEpisodes),
                        Theme.COLOR_PRIMARY, R.drawable.ic_play),
                metricTile("Средняя оценка", avgRating,
                        Theme.COLOR_CHART_WARM, R.drawable.ic_star)
        ));
        grid.addView(metricRow(
                metricTile("В истории", String.valueOf(hist.size()),
                        Theme.COLOR_INFO, R.drawable.ic_history),
                metricTile("Скачано", formatBytes(downloadedBytes),
                        Theme.COLOR_SUCCESS, R.drawable.ic_download)
        ));
        LinearLayout.LayoutParams gridLp = Theme.match();
        gridLp.bottomMargin = Theme.dp(act, 16);
        content.addView(grid, gridLp);

        // charts
        content.addView(chartCard("Эпизоды по тайтлам (топ)", "Сколько эпизодов отмечено в самых просматриваемых тайтлах", episodeRows(lib)));
        content.addView(donutCard("Статусы библиотеки", "Распределение тайтлов по вашим статусам",
                statusSlices(watching, planned, completed, onHold, dropped)));

        TextView note = Theme.text(act, "Статистика строится по локальным данным библиотеки, истории и загрузок на этом устройстве.", 12, Theme.COLOR_ON_SURFACE_DISABLED, false);
        note.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams noteLp = Theme.match();
        noteLp.topMargin = Theme.dp(act, 6);
        noteLp.bottomMargin = Theme.dp(act, 4);
        content.addView(note, noteLp);
    }

    private LinearLayout metricRow(View left, View right) {
        LinearLayout row = Theme.linear(act, LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = Theme.match();
        lp.bottomMargin = Theme.dp(act, 10);
        row.setLayoutParams(lp);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ll.rightMargin = Theme.dp(act, 5);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rl.leftMargin = Theme.dp(act, 5);
        row.addView(left, ll);
        row.addView(right, rl);
        return row;
    }

    private LinearLayout metricTile(String label, String value, int accent, int iconRes) {
        LinearLayout tile = Theme.linear(act, LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{blend(accent, Theme.COLOR_SURFACE, 0.86f), Theme.COLOR_SURFACE});
        bg.setCornerRadius(Theme.dp(act, 20));
        bg.setStroke(Math.max(1, Theme.dp(act, 1)), Theme.COLOR_DIVIDER);
        tile.setBackground(bg);
        tile.setPadding(Theme.dp(act, 14), Theme.dp(act, 14), Theme.dp(act, 14), Theme.dp(act, 14));
        tile.setMinimumHeight(Theme.dp(act, 118));

        FrameLayout badge = new FrameLayout(act);
        badge.setBackground(Theme.rounded(withAlpha(accent, 0x2E), 12, act));
        ImageView icon = Theme.icon(act, iconRes, accent, 20);
        badge.addView(icon, new FrameLayout.LayoutParams(Theme.dp(act, 20), Theme.dp(act, 20),
                Gravity.CENTER));
        tile.addView(badge, new LinearLayout.LayoutParams(Theme.dp(act, 38), Theme.dp(act, 38)));

        TextView v = Theme.title(act, value, 26);
        v.setTextColor(Theme.COLOR_ON_BG);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams vlp = Theme.match();
        vlp.topMargin = Theme.dp(act, 10);
        tile.addView(v, vlp);

        TextView l = Theme.text(act, label, 12, Theme.COLOR_ON_SURFACE_VARIANT, false);
        l.setMaxLines(2);
        l.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams llp = Theme.match();
        llp.topMargin = Theme.dp(act, 2);
        tile.addView(l, llp);
        tile.setContentDescription(label + ": " + value);
        return tile;
    }

    private LinearLayout chartSurface() {
        LinearLayout card = Theme.linear(act, LinearLayout.VERTICAL);
        card.setBackground(Theme.roundedStroke(Theme.COLOR_SURFACE, Theme.COLOR_DIVIDER, 1, 20, act));
        card.setPadding(Theme.dp(act, 16), Theme.dp(act, 16), Theme.dp(act, 16), Theme.dp(act, 14));
        LinearLayout.LayoutParams lp = Theme.match();
        lp.bottomMargin = Theme.dp(act, 14);
        card.setLayoutParams(lp);
        return card;
    }

    private void chartHeader(LinearLayout card, int iconRes, int accent,
                             String title, String subtitle) {
        LinearLayout head = Theme.linear(act, LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout badge = new FrameLayout(act);
        badge.setBackground(Theme.rounded(withAlpha(accent, 0x2E), 10, act));
        ImageView icon = Theme.icon(act, iconRes, accent, 18);
        badge.addView(icon, new FrameLayout.LayoutParams(Theme.dp(act, 18), Theme.dp(act, 18),
                Gravity.CENTER));
        head.addView(badge, new LinearLayout.LayoutParams(Theme.dp(act, 34), Theme.dp(act, 34)));

        TextView t = Theme.title(act, title, 17);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Theme.dp(act, 10);
        head.addView(t, tlp);
        card.addView(head, Theme.match());

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = Theme.text(act, subtitle, 12, Theme.COLOR_ON_SURFACE_VARIANT, false);
            LinearLayout.LayoutParams slp = Theme.match();
            slp.topMargin = Theme.dp(act, 8);
            slp.bottomMargin = Theme.dp(act, 12);
            card.addView(s, slp);
        } else {
            card.addView(Theme.vSpace(act, 10));
        }
    }

    private LinearLayout chartCard(String title, String subtitle, List<BarChartView.Row> rows) {
        LinearLayout card = chartSurface();
        chartHeader(card, R.drawable.ic_stats, Theme.COLOR_PRIMARY, title, subtitle);
        BarChartView chart = new BarChartView(act, rows);
        card.addView(chart, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    /** Donut chart card with a color-dot legend (value + percent). */
    private LinearLayout donutCard(String title, String subtitle, List<DonutChartView.Slice> slices) {
        LinearLayout card = chartSurface();
        chartHeader(card, R.drawable.ic_catalog, Theme.COLOR_SECONDARY, title, subtitle);

        DonutChartView chart = new DonutChartView(act, slices);
        card.addView(chart, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int total = 0;
        for (DonutChartView.Slice slice : slices) {
            if (slice != null && slice.value > 0) total += slice.value;
        }

        LinearLayout legend = Theme.linear(act, LinearLayout.VERTICAL);
        LinearLayout.LayoutParams legendLp = Theme.match();
        legendLp.topMargin = Theme.dp(act, 8);
        card.addView(legend, legendLp);

        for (DonutChartView.Slice slice : slices) {
            if (slice == null) continue;
            boolean zero = slice.value <= 0;
            LinearLayout row = Theme.linear(act, LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Theme.dp(act, 7), 0, Theme.dp(act, 7));

            View dot = new View(act);
            dot.setBackground(Theme.rounded(slice.color, 5, act));
            dot.setAlpha(zero ? 0.35f : 1f);
            row.addView(dot, new LinearLayout.LayoutParams(Theme.dp(act, 10), Theme.dp(act, 10)));

            TextView label = Theme.text(act, slice.label, 13,
                    zero ? Theme.COLOR_ON_SURFACE_DISABLED : Theme.COLOR_ON_SURFACE, false);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            labelLp.leftMargin = Theme.dp(act, 10);
            row.addView(label, labelLp);

            int pct = total > 0 ? Math.round(slice.value * 100f / total) : 0;
            TextView value = Theme.text(act, slice.value + " · " + pct + "%", 13,
                    zero ? Theme.COLOR_ON_SURFACE_DISABLED : Theme.COLOR_ON_BG, true);
            row.addView(value);
            legend.addView(row, Theme.match());
        }
        return card;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static int blend(int from, int to, float t) {
        float u = 1f - t;
        int a = Math.round(Color.alpha(from) * u + Color.alpha(to) * t);
        int r = Math.round(Color.red(from) * u + Color.red(to) * t);
        int g = Math.round(Color.green(from) * u + Color.green(to) * t);
        int b = Math.round(Color.blue(from) * u + Color.blue(to) * t);
        return Color.argb(a, r, g, b);
    }

    private List<BarChartView.Row> episodeRows(List<Models.LibraryEntry> lib) {
        List<Models.LibraryEntry> withWatched = new ArrayList<Models.LibraryEntry>();
        for (Models.LibraryEntry e : lib) {
            if (e != null && e.watchedCount > 0) withWatched.add(e);
        }
        java.util.Collections.sort(withWatched, new java.util.Comparator<Models.LibraryEntry>() {
            @Override public int compare(Models.LibraryEntry a, Models.LibraryEntry b) {
                return Integer.compare(b.watchedCount, a.watchedCount);
            }
        });
        List<BarChartView.Row> rows = new ArrayList<BarChartView.Row>();
        int n = Math.min(6, withWatched.size());
        for (int i = 0; i < n; i++) {
            Models.LibraryEntry e = withWatched.get(i);
            String label = (e.title == null || e.title.trim().isEmpty()) ? "Без названия" : e.title.trim();
            rows.add(BarChartView.row(label, e.watchedCount));
        }
        return rows;
    }

    private List<DonutChartView.Slice> statusSlices(int watching, int planned, int completed,
                                                    int onHold, int dropped) {
        List<DonutChartView.Slice> slices = new ArrayList<DonutChartView.Slice>();
        slices.add(DonutChartView.slice("Смотрю", watching, Theme.COLOR_PRIMARY));
        slices.add(DonutChartView.slice("В планах", planned, Theme.COLOR_INFO));
        slices.add(DonutChartView.slice("Просмотрено", completed, Theme.COLOR_SUCCESS));
        slices.add(DonutChartView.slice("Отложено", onHold, Theme.COLOR_CHART_WARM));
        slices.add(DonutChartView.slice("Брошено", dropped, Theme.COLOR_ERROR));
        return slices;
    }

    private String formatBytes(long b) {
        if (b <= 0) return "0 Б";
        if (b < 1024) return b + " Б";
        if (b < 1024 * 1024) return String.format(java.util.Locale.US, "%.1f КБ", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format(java.util.Locale.US, "%.1f МБ", b / (1024.0 * 1024.0));
        return String.format(java.util.Locale.US, "%.2f ГБ", b / (1024.0 * 1024.0 * 1024.0));
    }

    private String titleSuffix(int n) {
        int abs = Math.abs(n) % 100;
        int last = abs % 10;
        if (abs > 10 && abs < 20) return "ов";
        if (last == 1) return "";
        if (last >= 2 && last <= 4) return "а";
        return "ов";
    }
}
