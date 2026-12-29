package com.myanimeworld.app.schedule;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.myanimeworld.app.AltRepo;
import com.myanimeworld.app.BaseScreen;
import com.myanimeworld.app.MainActivity;
import com.myanimeworld.app.Models;
import com.myanimeworld.app.PlayerActivity;
import com.myanimeworld.app.R;
import com.myanimeworld.app.Repo;
import com.myanimeworld.app.Source;
import com.myanimeworld.app.Ui;
import com.myanimeworld.app.storage.SharedPreferencesPrefStore;

import com.myanimeworld.app.ui.Theme;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Schedule UI contract and its small Android renderer.
 *
 * <p>The outer class is deliberately plain Java so the day/status/navigation
 * rules can be tested without an Android runtime. Network access lives only in
 * {@link AndroidScreen} and in the source gateways below.</p>
 */
public final class ScheduleScreen {
    private ScheduleScreen() {}

    public enum UiState { IDLE, LOADING, CONTENT, EMPTY, ERROR }
    public enum Status { EXPECTED, RELEASED, CLARIFYING }

    public interface Clock { long now(); }

    /** Navigation is kept behind an interface for plain-JVM tests. */
    public interface NavigationGateway {
        void openTitle(ScheduleItem item);
        void openEpisode(ScheduleItem item);
    }

    private static final Clock SYSTEM_CLOCK = new Clock() {
        @Override public long now() { return System.currentTimeMillis(); }
    };

    public static final class Day {
        public final int day;
        public final String label;
        public final int count;

        Day(int day, String label, int count) {
            this.day = day;
            this.label = label;
            this.count = count;
        }
    }

    public static final class Row {
        public final ScheduleItem item;
        public final String title;
        public final String seasonEpisode;
        public final String dateText;
        public final String countdownText;
        public final String sourceLabel;
        public final Status status;
        public final boolean canOpenTitle;
        public final boolean canOpenEpisode;

        Row(ScheduleItem item, String title, String seasonEpisode, String dateText,
            String countdownText, String sourceLabel, Status status,
            boolean canOpenTitle, boolean canOpenEpisode) {
            this.item = item;
            this.title = title;
            this.seasonEpisode = seasonEpisode;
            this.dateText = dateText;
            this.countdownText = countdownText;
            this.sourceLabel = sourceLabel;
            this.status = status;
            this.canOpenTitle = canOpenTitle;
            this.canOpenEpisode = canOpenEpisode;
        }
    }

    /** UI state and all rendering decisions, independent of Android views. */
    public static final class Controller {
        private final NavigationGateway navigation;
        private final Clock clock;
        private final TimeZone zone;
        private final List<ScheduleItem> items = new ArrayList<ScheduleItem>();

        private UiState state = UiState.IDLE;
        private String errorMessage = "";
        private boolean partial;
        private boolean stale;
        private boolean fromCache;
        private int selectedDay;
        private long selectedDateMs;

        public Controller() {
            this(null, null, null);
        }

        public Controller(NavigationGateway navigation) {
            this(navigation, null, null);
        }

        public Controller(NavigationGateway navigation, Clock clock, TimeZone zone) {
            this.navigation = navigation;
            this.clock = clock == null ? SYSTEM_CLOCK : clock;
            this.zone = zone == null ? TimeZone.getDefault() : zone;
            Calendar now = Calendar.getInstance(this.zone);
            now.setTimeInMillis(this.clock.now());
            selectedDay = dayOfWeek(now);
        }

        public UiState state() { return state; }
        public String errorMessage() { return errorMessage; }
        public boolean isPartial() { return partial; }
        public boolean isStale() { return stale; }
        public boolean isFromCache() { return fromCache; }
        public int selectedDay() { return selectedDay; }
        public long selectedDateMs() { return selectedDateMs; }

        public void setLoading() {
            state = UiState.LOADING;
            errorMessage = "";
            partial = false;
            stale = false;
            fromCache = false;
        }

        public void setItems(List<ScheduleItem> values) {
            items.clear();
            if (values != null) {
                for (ScheduleItem item : values) {
                    if (item != null) items.add(item.copy());
                }
            }
            state = items.isEmpty() ? UiState.EMPTY : UiState.CONTENT;
            errorMessage = "";
            partial = false;
            stale = false;
            fromCache = false;
        }

        public void setError(String message) {
            items.clear();
            state = UiState.ERROR;
            errorMessage = value(message).trim().isEmpty() ? "Не удалось загрузить расписание" : message;
            partial = false;
            stale = false;
            fromCache = false;
        }

        /** Applies the aggregator result without hiding partial source errors. */
        public void setResult(ScheduleAggregator.AggregateResult result) {
            setResult(result, result == null ? null : result.items);
        }

        /** Applies a result after a caller-specific filter such as PersonalSchedule. */
        public void setResult(ScheduleAggregator.AggregateResult result, List<ScheduleItem> visibleItems) {
            if (result == null) {
                setItems(null);
                return;
            }
            items.clear();
            if (visibleItems != null) {
                for (ScheduleItem item : visibleItems) {
                    if (item != null) items.add(item.copy());
                }
            }
            partial = result.isPartial();
            stale = result.stale;
            fromCache = result.fromCache;
            if (items.isEmpty()) {
                state = result.errors.isEmpty() ? UiState.EMPTY : UiState.ERROR;
                errorMessage = result.errors.isEmpty() ? "" : result.errors.get(0).message;
            } else {
                state = UiState.CONTENT;
                errorMessage = result.errors.isEmpty() ? "" : result.errors.get(0).message;
            }
        }

        public List<Day> days() {
            List<Day> out = new ArrayList<Day>();
            int[] counts = new int[9];
            int unknown = 0;
            for (ScheduleItem item : items) {
                int day = effectiveDay(item);
                if (day >= 1 && day <= 8) counts[day]++;
                else unknown++;
            }
            for (int day = 1; day <= 7; day++) {
                out.add(new Day(day, dayLabel(day), counts[day]));
            }
            if (counts[8] > 0) out.add(new Day(8, dayLabel(8), counts[8]));
            if (unknown > 0) out.add(new Day(0, dayLabel(0), unknown));
            return out;
        }

        public List<Row> rows() {
            List<Row> out = new ArrayList<Row>();
            for (ScheduleItem item : items) {
                if (!matches(item)) continue;
                String title = value(item.title).trim().isEmpty() ? "Без названия" : item.title;
                String date = dateText(item);
                String source = sourceLabel(item.sourceId);
                boolean canOpenTitle = canOpenTitle(item);
                boolean canOpenEpisode = canOpenTitle && status(item) == Status.RELEASED;
                out.add(new Row(item.copy(), title, seasonEpisode(item), date,
                        countdownText(item), source, status(item),
                        canOpenTitle, canOpenEpisode));
            }
            Collections.sort(out, new Comparator<Row>() {
                @Override public int compare(Row left, Row right) {
                    Long a = left.item.hasConfirmedReleaseTime() ? left.item.releaseAtMs : null;
                    Long b = right.item.hasConfirmedReleaseTime() ? right.item.releaseAtMs : null;
                    if (a != null && b != null && !a.equals(b)) return a.compareTo(b);
                    if (a != null && b == null) return -1;
                    if (a == null && b != null) return 1;
                    int title = left.title.compareToIgnoreCase(right.title);
                    if (title != 0) return title;
                    return value(left.item.internalId).compareTo(value(right.item.internalId));
                }
            });
            return out;
        }

        public boolean openTitle(Row row) {
            if (row == null || !row.canOpenTitle || navigation == null) return false;
            navigation.openTitle(row.item.copy());
            return true;
        }

        public boolean openEpisode(Row row) {
            if (row == null || !row.canOpenEpisode || navigation == null) return false;
            navigation.openEpisode(row.item.copy());
            return true;
        }

        public void selectDay(int day) {
            if (day < 0 || day > 8) throw new IllegalArgumentException("day must be 0..8");
            selectedDay = day;
            selectedDateMs = 0;
        }

        public void selectDate(long epochMs) {
            if (epochMs <= 0) throw new IllegalArgumentException("date must be positive");
            selectedDateMs = epochMs;
            Calendar date = Calendar.getInstance(zone);
            date.setTimeInMillis(epochMs);
            selectedDay = dayOfWeek(date);
        }

        public void moveDay(int delta) {
            int current = selectedDay >= 1 && selectedDay <= 7 ? selectedDay : 1;
            int next = ((current - 1 + delta) % 7 + 7) % 7 + 1;
            selectDay(next);
        }

        public Status status(ScheduleItem item) {
            if (item == null || !item.hasConfirmedReleaseTime()
                    || item.confidence != ScheduleItem.Confidence.CONFIRMED) {
                return Status.CLARIFYING;
            }
            return item.releaseAtMs <= clock.now() ? Status.RELEASED : Status.EXPECTED;
        }

        public String dateText(ScheduleItem item) {
            if (item == null) return "Дата не указана";
            if (item.hasConfirmedReleaseTime()) return formatDate(item.releaseAtMs);
            if (!value(item.sourceWhen).trim().isEmpty()) return item.sourceWhen;
            int day = effectiveDay(item);
            if (day >= 1 && day <= 8) return dayLabel(day) + " · время не указано";
            return "Дата не указана";
        }

        public String formatDate(long epochMs) {
            SimpleDateFormat format = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault());
            format.setTimeZone(zone);
            return format.format(new Date(epochMs));
        }

        /** Human countdown until a confirmed future release, e.g. "через 2 дня"; empty otherwise. */
        public String countdownText(ScheduleItem item) {
            if (item == null || !item.hasConfirmedReleaseTime()) return "";
            return formatCountdown(item.releaseAtMs - clock.now());
        }

        /** Compact Russian countdown; empty for zero/past intervals. */
        public static String formatCountdown(long diffMs) {
            if (diffMs <= 0) return "";
            long days = diffMs / 86400000L;
            if (days >= 1) return "через " + days + " " + plural(days, "день", "дня", "дней");
            long hours = diffMs / 3600000L;
            if (hours >= 1) return "через " + hours + " " + plural(hours, "час", "часа", "часов");
            long minutes = diffMs / 60000L;
            if (minutes >= 1) return "через " + minutes + " " + plural(minutes, "минуту", "минуты", "минут");
            return "меньше минуты";
        }

        private static String plural(long n, String one, String few, String many) {
            long mod100 = Math.abs(n) % 100;
            long mod10 = mod100 % 10;
            if (mod100 >= 11 && mod100 <= 19) return many;
            if (mod10 == 1) return one;
            if (mod10 >= 2 && mod10 <= 4) return few;
            return many;
        }

        /**
         * Enriches schedule items of one title page with its confirmed next-episode
         * timer ({@code <title-timer ends="...">}). The timer belongs to the newest
         * episode of that title in the schedule; older episodes stay untouched.
         * Returns true when any visible item changed.
         */
        public boolean applyTitleTimer(String titleUrl, long endsAtMs) {
            String key = pathKey(titleUrl);
            if (key.isEmpty() || endsAtMs <= 0) return false;
            int maxEpisode = -1;
            for (ScheduleItem item : items) {
                if (!matchesTitle(item, key)) continue;
                if (item.episodeNumber != null && item.episodeNumber > maxEpisode) {
                    maxEpisode = item.episodeNumber;
                }
            }
            boolean changed = false;
            for (ScheduleItem item : items) {
                if (!matchesTitle(item, key)) continue;
                if (maxEpisode >= 0 && item.episodeNumber != null
                        && item.episodeNumber < maxEpisode) continue;
                boolean differs = !item.hasConfirmedReleaseTime()
                        || item.releaseAtMs == null || item.releaseAtMs.longValue() != endsAtMs
                        || item.confidence != ScheduleItem.Confidence.CONFIRMED;
                if (!differs) continue;
                item.setConfirmedReleaseTime(endsAtMs);
                item.confidence = ScheduleItem.Confidence.CONFIRMED;
                changed = true;
            }
            return changed;
        }

        private static boolean matchesTitle(ScheduleItem item, String key) {
            if (item == null) return false;
            String titleKey = pathKey(item.titleUrl);
            if (!titleKey.isEmpty() && titleKey.equals(key)) return true;
            String sourceKey = pathKey(item.sourceUrl);
            return !sourceKey.isEmpty() && sourceKey.equals(key);
        }

        private static String pathKey(String raw) {
            String value = value(raw).trim();
            if (value.isEmpty()) return "";
            int query = value.indexOf('?');
            if (query >= 0) value = value.substring(0, query);
            int fragment = value.indexOf('#');
            if (fragment >= 0) value = value.substring(0, fragment);
            if (value.startsWith("http://") || value.startsWith("https://")) {
                int scheme = value.indexOf("://");
                int slash = value.indexOf('/', scheme + 3);
                value = slash >= 0 ? value.substring(slash) : "/";
            } else if (value.startsWith("//")) {
                int slash = value.indexOf('/', 2);
                value = slash >= 0 ? value.substring(slash) : "/";
            }
            while (value.length() > 1 && value.endsWith("/")) {
                value = value.substring(0, value.length() - 1);
            }
            if (!value.startsWith("/")) value = "/" + value;
            return value;
        }

        private boolean matches(ScheduleItem item) {
            if (selectedDateMs > 0) {
                return item.hasConfirmedReleaseTime() && sameDay(item.releaseAtMs, selectedDateMs);
            }
            return effectiveDay(item) == selectedDay;
        }

        private boolean sameDay(long first, long second) {
            Calendar a = Calendar.getInstance(zone);
            Calendar b = Calendar.getInstance(zone);
            a.setTimeInMillis(first);
            b.setTimeInMillis(second);
            return a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                    && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
        }

        private int effectiveDay(ScheduleItem item) {
            if (item == null) return 0;
            if (item.day != null && item.day >= 1 && item.day <= 8) return item.day;
            if (item.hasConfirmedReleaseTime()) {
                Calendar date = Calendar.getInstance(zone);
                date.setTimeInMillis(item.releaseAtMs);
                return dayOfWeek(date);
            }
            return 0;
        }

        private static int dayOfWeek(Calendar date) {
            int day = date.get(Calendar.DAY_OF_WEEK);
            return day == Calendar.SUNDAY ? 7 : day - 1;
        }

        private boolean canOpenTitle(ScheduleItem item) {
            return item != null && (!value(item.titleUrl).trim().isEmpty()
                    || !value(item.sourceUrl).trim().isEmpty());
        }

        private static String seasonEpisode(ScheduleItem item) {
            String season = value(item.season).trim();
            String episode = item.episodeNumber != null
                    ? "Серия " + item.episodeNumber : value(item.episodeLabel).trim();
            if (!season.isEmpty() && !episode.isEmpty()) return season + " сезон · " + episode;
            if (!season.isEmpty()) return season + " сезон";
            return episode;
        }

        private static String statusLabel(Status status) {
            if (status == Status.RELEASED) return "вышла";
            if (status == Status.EXPECTED) return "ожидается";
            return "данные уточняются";
        }

        private static String sourceLabel(String sourceId) {
            if (Source.ANIMEGO.equals(sourceId)) return "AnimeGO";
            if (Source.ANIMEFOX.equals(sourceId)) return "AnimeFox";
            if (Source.ANIMAKIMA.equals(sourceId)) return "Animakima";
            return value(sourceId).isEmpty() ? "Источник" : sourceId;
        }

        private static String dayLabel(int day) {
            if (day == 0) return "Без даты";
            if (day == 8) return "Нестабильно";
            String[] labels = {"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"};
            return labels[day - 1];
        }

        private static String value(String value) { return value == null ? "" : value; }
    }

    /** Android view implementation. The pure-Java contract above stays usable on a JVM. */
    public static final class AndroidScreen extends BaseScreen {
        private final ScheduleAggregator aggregator;
        private final PersonalSchedule personalSchedule;
        private final Controller controller;
        private final LinearLayout daysBox;
        private final LinearLayout content;
        private final TextView statusLine;
        private final Map<String, Long> titleTimers = new HashMap<String, Long>();
        private final Set<String> timersRequested = new HashSet<String>();
        private int generation;
        private ScheduleAggregator.Request activeRequest;
        private ScheduleAggregator.AggregateResult lastResult;
        private TextView allFilterChip;
        private TextView libraryFilterChip;

        public AndroidScreen(MainActivity act) {
            this(act, createAggregator());
        }

        public AndroidScreen(MainActivity act, ScheduleAggregator aggregator) {
            super(act);
            if (aggregator == null) throw new IllegalArgumentException("aggregator is required");
            this.aggregator = aggregator;
            this.personalSchedule = PersonalSchedule.fromStore(new SharedPreferencesPrefStore(
                    act.getApplicationContext().getSharedPreferences(
                            "maw_prefs", android.content.Context.MODE_PRIVATE)));
            this.controller = new Controller(new NavigationGateway() {
                @Override public void openTitle(ScheduleItem item) {
                    MainActivity act = (MainActivity) AndroidScreen.this.act;
                    act.openTitle(anime(item));
                }

                @Override public void openEpisode(ScheduleItem item) {
                    MainActivity act = (MainActivity) AndroidScreen.this.act;
                    String url = first(item.titleUrl, item.sourceUrl);
                    String sid = first(item.episodeSid, item.sourceEpisodeSid);
                    boolean hasEpisode = !sid.isEmpty() || item.episodeNumber != null;
                    if (!Source.isAlt(item.sourceId) && hasEpisode && !url.isEmpty()) {
                        int index = item.episodeNumber == null ? -1 : item.episodeNumber - 1;
                        PlayerActivity.launch(act, url, sid, index, item.episodeLabel, "", item.title);
                    } else {
                        // Alternative sources do not expose a safe direct player URL here.
                        act.openTitle(anime(item));
                    }
                }
            });
            this.daysBox = Theme.linear(act, LinearLayout.HORIZONTAL);
            this.content = Theme.linear(act, LinearLayout.VERTICAL);
            this.statusLine = Theme.text(act, "", Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false);
            this.statusLine.setPadding(Theme.dp(act, 14), Theme.dp(act, 6),
                    Theme.dp(act, 14), Theme.dp(act, 6));
            this.statusLine.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        }

        public Controller controller() { return controller; }

        @Override public View build() {
            LinearLayout root = Theme.linear(act, LinearLayout.VERTICAL);
            root.setBackgroundColor(Theme.COLOR_BG);
            root.addView(Theme.topBar(act, "Расписание", new View.OnClickListener() {
                @Override public void onClick(View v) { act.onBackPressed(); }
            }, refreshButton()));

            HorizontalScrollView dayScroll = new HorizontalScrollView(act);
            dayScroll.setHorizontalScrollBarEnabled(false);
            daysBox.setPadding(Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_XS),
                    Theme.dp(act, 8), Theme.dp(act, 4));
            dayScroll.addView(daysBox, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(dayScroll, Theme.match());
            root.addView(filterBar(), Theme.match());
            root.addView(statusLine, Theme.match());

            ScrollView scroll = new ScrollView(act);
            scroll.setFillViewport(true);
            content.setPadding(Theme.dp(act, 10), Theme.dp(act, Theme.SPACING_XS),
                    Theme.dp(act, 10), Theme.dp(act, 18));
            content.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(content, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(scroll, Theme.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            render();
            load(false);
            return root;
        }

        /** Filter bar: all schedule episodes vs only the user's library. */
        private View filterBar() {
            HorizontalScrollView filterScroll = new HorizontalScrollView(act);
            filterScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout row = Theme.linear(act, LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Theme.dp(act, Theme.SPACING_SM), 0, Theme.dp(act, 8), Theme.dp(act, 4));
            allFilterChip = Theme.chip(act, "Все серии", !personalSchedule.onlyLibrary());
            libraryFilterChip = Theme.chip(act, "Только из библиотеки", personalSchedule.onlyLibrary());
            allFilterChip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { setOnlyLibraryFilter(false); }
            });
            libraryFilterChip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { setOnlyLibraryFilter(true); }
            });
            row.addView(allFilterChip, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams libLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            libLp.leftMargin = Theme.dp(act, 8);
            row.addView(libraryFilterChip, libLp);
            filterScroll.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return filterScroll;
        }

        private void renderFilter() {
            if (allFilterChip == null || libraryFilterChip == null) return;
            boolean onlyLibrary = personalSchedule.onlyLibrary();
            Theme.setChipSelected(allFilterChip, !onlyLibrary);
            Theme.setChipSelected(libraryFilterChip, onlyLibrary);
        }

        private void setOnlyLibraryFilter(boolean onlyLibrary) {
            if (personalSchedule.onlyLibrary() == onlyLibrary) return;
            try {
                personalSchedule.setOnlyLibrary(onlyLibrary);
            } catch (Exception error) {
                Ui.toast(act, "Не удалось сохранить фильтр");
                return;
            }
            applyStoredResult();
        }

        private void applyStoredResult() {
            if (lastResult != null && controller.state() != UiState.LOADING
                    && controller.state() != UiState.IDLE) {
                try {
                    controller.setResult(lastResult, personalSchedule.filter(lastResult.items));
                } catch (Exception error) {
                    controller.setError("Не удалось применить фильтр библиотеки");
                }
            }
            render();
            loadTimers(false);
        }

        private View refreshButton() {
            android.widget.ImageView refresh = Theme.iconButton(act, R.drawable.ic_refresh, Theme.COLOR_ON_BG, 22,
                    "Обновить расписание", new View.OnClickListener() {
                        @Override public void onClick(View v) { load(true); }
                    });
            return refresh;
        }

        private void load(final boolean force) {
            final int requestGeneration = ++generation;
            if (activeRequest != null) activeRequest.cancel();
            controller.setLoading();
            render();
            activeRequest = aggregator.aggregateAsync(force,
                    new ScheduleAggregator.Callback() {
                        @Override public void onResult(ScheduleAggregator.AggregateResult result) {
                            act.runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    if (requestGeneration != generation) return;
                                    if (result == null) {
                                        lastResult = null;
                                        controller.setResult(null);
                                        render();
                                        return;
                                    }
                                    lastResult = result;
                                    try {
                                        controller.setResult(result, personalSchedule.filter(result.items));
                                    } catch (Exception error) {
                                        controller.setError("Не удалось применить фильтр библиотеки");
                                    }
                                    render();
                                    loadTimers(force);
                                }
                            });
                        }
                    });
        }

        private void render() {
            renderDays();
            renderFilter();
            content.removeAllViews();
            String status = "";
            if (controller.state() == UiState.IDLE || controller.state() == UiState.LOADING) status = "Загрузка расписания…";
            else if (controller.isPartial()) status = "Частичные данные";
            else if (controller.isStale()) status = "Данные из кэша";
            else if (controller.isFromCache()) status = "Кэш";
            if (!controller.errorMessage().isEmpty()) {
                status = status.isEmpty() ? controller.errorMessage()
                        : status + " · " + controller.errorMessage();
            }
            statusLine.setTextColor(!controller.errorMessage().isEmpty() ? Theme.COLOR_ERROR : Theme.COLOR_ON_SURFACE_VARIANT);
            statusLine.setText(status);
            statusLine.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);

            if (controller.state() == UiState.IDLE || controller.state() == UiState.LOADING) {
                content.addView(Theme.loadingView(act, "Загружаем расписание…"), Theme.match());
            } else if (controller.state() == UiState.ERROR) {
                content.addView(Theme.errorState(act, controller.errorMessage(),
                        new View.OnClickListener() {
                            @Override public void onClick(View v) { load(true); }
                        }), Theme.match());
            } else if (controller.state() == UiState.EMPTY) {
                content.addView(Theme.emptyState(act, R.drawable.ic_calendar,
                        "Пусто", emptyHint()), Theme.match());
            } else {
                List<Row> rows = controller.rows();
                if (rows.isEmpty()) {
                    content.addView(Theme.emptyState(act, R.drawable.ic_calendar,
                            "Пусто", emptyHint()), Theme.match());
                } else {
                    for (Row row : rows) {
                        LinearLayout.LayoutParams cardLp = Theme.match();
                        cardLp.bottomMargin = Theme.dp(act, Theme.SPACING_SM);
                        content.addView(rowView(row), cardLp);
                    }
                }
            }
        }

        private void renderDays() {
            daysBox.removeAllViews();
            for (Day day : controller.days()) {
                final int selectedDay = day.day;
                String label = day.label + (day.count > 0 ? " · " + day.count : "");
                TextView chip = Theme.chip(act, label, controller.selectedDay() == selectedDay
                        && controller.selectedDateMs() == 0);
                chip.setContentDescription(chip.getText());
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        controller.selectDay(selectedDay);
                        render();
                        loadTimers(false);
                    }
                });
                daysBox.addView(chip, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        }

        private View rowView(final Row row) {
            String meta = value(row.seasonEpisode);
            String date = value(row.dateText);
            if (!date.isEmpty()) meta = meta.isEmpty() ? date : meta + " · " + date;
            String status;
            int statusColor;
            String countdown = value(row.countdownText);
            if (!countdown.isEmpty()) {
                status = countdown;
                statusColor = Theme.COLOR_PRIMARY;
            } else if (row.status == Status.RELEASED) {
                status = "вышла";
                statusColor = Theme.COLOR_SUCCESS;
            } else if (row.status == Status.EXPECTED) {
                status = "ожидается";
                statusColor = Theme.COLOR_PRIMARY;
            } else {
                status = "уточняется";
                statusColor = Theme.COLOR_ON_SURFACE_VARIANT;
            }
            View.OnClickListener openTitle = new View.OnClickListener() {
                @Override public void onClick(View v) { controller.openTitle(row); }
            };
            View.OnClickListener openEpisode = new View.OnClickListener() {
                @Override public void onClick(View v) { controller.openEpisode(row); }
            };
            return com.myanimeworld.app.Cards.scheduleCard(act, row.item.poster, row.title,
                    meta, row.sourceLabel, status, statusColor,
                    row.canOpenTitle, row.canOpenEpisode, openTitle, openEpisode);
        }

        private String emptyHint() {
            return personalSchedule.onlyLibrary()
                    ? "В библиотеке нет серий на этот день — переключите фильтр на «Все серии»"
                    : "На выбранный день серий нет";
        }

        /**
         * Loads next-episode countdown timers from Animakima title pages for visible
         * rows only. Known values are re-applied synchronously; new ones are fetched
         * in the background (cached by Repo) and applied when they arrive.
         */
        private void loadTimers(boolean force) {
            List<Row> rows = controller.rows();
            final Set<String> toFetch = new LinkedHashSet<String>();
            boolean changed = false;
            for (Row row : rows) {
                String path = timerPath(row.item);
                if (path.isEmpty()) continue;
                Long known = titleTimers.get(path);
                if (!force && known != null) {
                    if (known.longValue() > 0 && controller.applyTitleTimer(path, known.longValue())) {
                        changed = true;
                    }
                } else if (force || (!titleTimers.containsKey(path)
                        && !timersRequested.contains(path))) {
                    timersRequested.add(path);
                    toFetch.add(path);
                }
            }
            if (changed) render();
            if (toFetch.isEmpty()) return;
            Repo.titleTimers(new ArrayList<String>(toFetch), force, new Repo.Cb<Map<String, Long>>() {
                @Override public void ok(Map<String, Long> value, boolean stale) {
                    boolean applied = false;
                    if (value != null) {
                        for (Map.Entry<String, Long> entry : value.entrySet()) {
                            long ends = entry.getValue() == null ? 0L : entry.getValue().longValue();
                            titleTimers.put(entry.getKey(), Long.valueOf(ends));
                            if (ends > 0 && controller.applyTitleTimer(entry.getKey(), ends)) {
                                applied = true;
                            }
                        }
                    }
                    if (applied) render();
                }

                @Override public void fail(String message) {
                    timersRequested.removeAll(toFetch);
                }
            });
        }

        /** Animakima title page path for timer lookup; empty for other sources. */
        private static String timerPath(ScheduleItem item) {
            if (item == null || !Source.ANIMAKIMA.equals(value(item.sourceId))) return "";
            String path = value(item.titleUrl);
            if (path.isEmpty()) path = value(item.sourceUrl);
            if (path.isEmpty()) return "";
            int query = path.indexOf('?');
            if (query >= 0) path = path.substring(0, query);
            int fragment = path.indexOf('#');
            if (fragment >= 0) path = path.substring(0, fragment);
            if (path.startsWith("http://") || path.startsWith("https://")) {
                int scheme = path.indexOf("://");
                int slash = path.indexOf('/', scheme + 3);
                path = slash >= 0 ? path.substring(slash) : "/";
            } else if (path.startsWith("//")) {
                int slash = path.indexOf('/', 2);
                path = slash >= 0 ? path.substring(slash) : "/";
            }
            if (!path.startsWith("/")) path = "/" + path;
            return path;
        }

        private static Models.Anime anime(ScheduleItem item) {
            Models.Anime anime = new Models.Anime();
            anime.url = first(item.titleUrl, item.sourceUrl);
            anime.title = value(item.title);
            anime.poster = value(item.poster);
            anime.status = "";
            anime.episodes = "";
            anime.source = value(item.sourceId);
            anime.season = value(item.season);
            return anime;
        }

        private static String first(String first, String second) {
            return !value(first).isEmpty() ? first : value(second);
        }

        private static String value(String value) { return value == null ? "" : value; }

        private static ScheduleAggregator createAggregator() {
            List<ScheduleAggregator.SourceGateway> gateways =
                    new ArrayList<ScheduleAggregator.SourceGateway>();
            gateways.add(new AnimakimaScheduleGateway());
            gateways.add(new AnimeGoScheduleGateway());
            Executor executor = new Executor() {
                @Override public void execute(Runnable command) { Repo.bg(command); }
            };
            return new ScheduleAggregator(gateways, executor);
        }
    }

    /** Loads the eight real Animakima day buckets without changing ReleaseChecker. */
    private static final class AnimakimaScheduleGateway implements ScheduleAggregator.SourceGateway {
        @Override public String sourceId() { return Source.ANIMAKIMA; }

        @Override public List<ScheduleItem> load() throws Exception {
            List<ScheduleItem> out = new ArrayList<ScheduleItem>();
            for (int day = 1; day <= 8; day++) {
                final AtomicReference<List<Models.ScheduleEntry>> data =
                        new AtomicReference<List<Models.ScheduleEntry>>();
                final AtomicReference<String> error = new AtomicReference<String>();
                final CountDownLatch latch = new CountDownLatch(1);
                Repo.schedule(day, false, new Repo.Cb<List<Models.ScheduleEntry>>() {
                    @Override public void ok(List<Models.ScheduleEntry> value, boolean stale) {
                        data.set(value);
                        latch.countDown();
                    }

                    @Override public void fail(String message) {
                        error.set(message);
                        latch.countDown();
                    }
                });
                if (!latch.await(10, TimeUnit.SECONDS)) {
                    throw new Exception("Animakima schedule timeout, day " + day);
                }
                if (error.get() != null) throw new Exception(error.get());
                if (data.get() != null) {
                    for (Models.ScheduleEntry entry : data.get()) {
                        ScheduleItem converted = fromEntry(Source.ANIMAKIMA, entry);
                        if (converted != null) out.add(converted);
                    }
                }
            }
            return out;
        }
    }

    /** AnimeGO exposes a weekly schedule rather than the Animakima day API. */
    private static final class AnimeGoScheduleGateway implements ScheduleAggregator.SourceGateway {
        @Override public String sourceId() { return Source.ANIMEGO; }

        @Override public List<ScheduleItem> load() throws Exception {
            final AtomicReference<List<Models.ScheduleEntry>> data =
                    new AtomicReference<List<Models.ScheduleEntry>>();
            final AtomicReference<String> error = new AtomicReference<String>();
            final CountDownLatch latch = new CountDownLatch(1);
            AltRepo.animeGoSchedule(new Repo.Cb<List<Models.ScheduleEntry>>() {
                @Override public void ok(List<Models.ScheduleEntry> value, boolean stale) {
                    data.set(value);
                    latch.countDown();
                }

                @Override public void fail(String message) {
                    error.set(message);
                    latch.countDown();
                }
            });
            if (!latch.await(10, TimeUnit.SECONDS)) throw new Exception("AnimeGO schedule timeout");
            if (error.get() != null) throw new Exception(error.get());
            List<ScheduleItem> out = new ArrayList<ScheduleItem>();
            if (data.get() != null) {
                for (Models.ScheduleEntry entry : data.get()) {
                    out.add(fromEntry(Source.ANIMEGO, entry));
                }
            }
            return out;
        }
    }

    private static ScheduleItem fromEntry(String sourceId, Models.ScheduleEntry entry) {
        if (entry == null || entry.anime == null) return null;
        ScheduleItem item = ScheduleItem.forSourceEpisode(sourceId, entry.anime.url, "");
        item.titleUrl = value(entry.anime.url);
        item.sourceUrl = value(entry.anime.url);
        item.title = value(entry.anime.title);
        item.poster = value(entry.anime.poster);
        item.season = value(entry.anime.season);
        item.day = entry.day >= 1 && entry.day <= 8 ? entry.day : null;
        item.sourceWhen = value(entry.when);
        item.episodeLabel = value(entry.episode);
        item.episodeNumber = episodeNumber(entry.episode);
        item.confidence = ScheduleItem.Confidence.LIKELY;
        item.updatedAtMs = System.currentTimeMillis();
        return item;
    }

    private static Integer episodeNumber(String label) {
        if (label == null) return null;
        Matcher matcher = Pattern.compile("(\\d+)").matcher(label);
        if (!matcher.find()) return null;
        try {
            return Integer.valueOf(matcher.group(1));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String value(String value) { return value == null ? "" : value; }
}
