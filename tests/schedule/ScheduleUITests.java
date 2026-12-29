package com.myanimeworld.app.schedule;

import com.myanimeworld.app.Parser;
import com.myanimeworld.app.Source;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.TimeZone;

/** Plain-JVM contract tests for the Stage VIII.3 schedule screen. */
public final class ScheduleUITests {
    private static int passed = 0;
    private static int failed = 0;
    private static final long NOW = 1767623400000L; // 2026-01-05 12:30 UTC
    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");

    public static void main(String[] args) {
        testDaySwitchAndMetadata();
        testConfirmedPastAndFutureStatuses();
        testRawSourceDateStaysUnconfirmed();
        testExactDateSelection();
        testNavigationGuards();
        testLoadingEmptyAndErrorStates();
        testPartialAggregateResult();
        testUnstableAndUnknownDays();
        testMoveDayWraps();
        testCountdownAndTitleTimer();
        testTitleTimerParser();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static final class MutableClock implements ScheduleScreen.Clock {
        long now = NOW;
        @Override public long now() { return now; }
    }

    private static final class Navigation implements ScheduleScreen.NavigationGateway {
        int titles;
        int episodes;
        ScheduleItem last;
        @Override public void openTitle(ScheduleItem item) { titles++; last = item; }
        @Override public void openEpisode(ScheduleItem item) { episodes++; last = item; }
    }

    private static ScheduleScreen.Controller controller(Navigation navigation, MutableClock clock) {
        return new ScheduleScreen.Controller(navigation, clock, UTC);
    }

    private static ScheduleItem item(String title, int day) {
        ScheduleItem item = ScheduleItem.forSourceEpisode(Source.ANIMAKIMA,
                "https://example.test/title", "");
        item.title = title;
        item.titleUrl = "https://example.test/title";
        item.sourceUrl = item.titleUrl;
        item.day = day;
        item.season = "2";
        item.episodeNumber = 7;
        item.episodeLabel = "7 серия";
        item.confidence = ScheduleItem.Confidence.LIKELY;
        return item;
    }

    private static ScheduleItem confirmed(String title, long at, ScheduleItem.Confidence confidence) {
        ScheduleItem item = item(title, 1);
        item.day = null;
        item.setConfirmedReleaseTime(at);
        item.confidence = confidence;
        return item;
    }

    private static void testDaySwitchAndMetadata() {
        Navigation navigation = new Navigation();
        MutableClock clock = new MutableClock();
        ScheduleScreen.Controller controller = controller(navigation, clock);
        ScheduleItem item = item("Тест", 1);
        item.sourceWhen = "22 Дек 16:00";
        controller.setItems(Collections.singletonList(item));
        check(controller.state() == ScheduleScreen.UiState.CONTENT, "content state");
        controller.selectDay(1);
        check(controller.rows().size() == 1, "selected day contains item");
        ScheduleScreen.Row row = controller.rows().get(0);
        check(row.title.equals("Тест"), "title rendered");
        check(row.seasonEpisode.contains("2 сезон"), "season rendered");
        check(row.seasonEpisode.contains("Серия 7"), "episode rendered");
        check(row.dateText.equals("22 Дек 16:00"), "raw source date rendered");
        check(row.status == ScheduleScreen.Status.CLARIFYING, "unconfirmed date needs clarification");
        check(row.sourceLabel.equals("Animakima"), "source label rendered");
        controller.selectDay(2);
        check(controller.rows().isEmpty(), "other day is empty");
        check(controller.days().get(0).count == 1, "day counter retained");
        ok("day switching and metadata");
    }

    private static void testConfirmedPastAndFutureStatuses() {
        MutableClock clock = new MutableClock();
        ScheduleScreen.Controller controller = controller(new Navigation(), clock);
        ScheduleItem past = confirmed("Прошлая", NOW - 1000, ScheduleItem.Confidence.CONFIRMED);
        ScheduleItem future = confirmed("Будущая", NOW + 100000, ScheduleItem.Confidence.CONFIRMED);
        ScheduleItem likely = confirmed("Вероятная", NOW - 1000, ScheduleItem.Confidence.LIKELY);
        controller.setItems(Arrays.asList(past, future, likely));
        check(controller.status(past) == ScheduleScreen.Status.RELEASED, "past confirmed is released");
        check(controller.status(future) == ScheduleScreen.Status.EXPECTED, "future confirmed is expected");
        check(controller.status(likely) == ScheduleScreen.Status.CLARIFYING, "unconfirmed confidence clarifies");
        controller.selectDay(1);
        // Confirmed items derive their day from the timestamp when day is null.
        check(controller.rows().size() == 3, "confirmed items use timestamp day");
        ok("confirmed past future and confidence statuses");
    }

    private static void testRawSourceDateStaysUnconfirmed() {
        MutableClock clock = new MutableClock();
        ScheduleScreen.Controller controller = controller(new Navigation(), clock);
        ScheduleItem item = item("Сырая дата", 1);
        item.sourceWhen = "22 Дек 16:00";
        controller.setItems(Collections.singletonList(item));
        controller.selectDay(1);
        ScheduleScreen.Row row = controller.rows().get(0);
        check(row.item.releaseAtMs == null, "raw label does not create timestamp");
        check(!row.item.dateConfirmed, "raw label does not confirm date");
        check(row.dateText.equals("22 Дек 16:00"), "raw label remains visible");
        check(row.status == ScheduleScreen.Status.CLARIFYING, "raw label is not released");
        check(!row.canOpenEpisode, "unreleased raw item cannot open episode");
        ok("raw source date remains unconfirmed");
    }

    private static void testExactDateSelection() {
        MutableClock clock = new MutableClock();
        ScheduleScreen.Controller controller = controller(new Navigation(), clock);
        long sameDay = NOW + 3600000L;
        long otherDay = NOW + 24 * 3600000L;
        ScheduleItem first = confirmed("Первая", sameDay, ScheduleItem.Confidence.CONFIRMED);
        ScheduleItem second = confirmed("Вторая", otherDay, ScheduleItem.Confidence.CONFIRMED);
        ScheduleItem raw = item("Без точной даты", 1);
        raw.sourceWhen = "сегодня";
        controller.setItems(Arrays.asList(first, second, raw));
        controller.selectDate(sameDay);
        check(controller.rows().size() == 1, "exact date filters to one confirmed item");
        check(controller.rows().get(0).item.title.equals("Первая"), "exact date item");
        check(controller.selectedDateMs() == sameDay, "selected date retained");
        ok("exact date selection");
    }

    private static void testNavigationGuards() {
        Navigation navigation = new Navigation();
        MutableClock clock = new MutableClock();
        ScheduleScreen.Controller controller = controller(navigation, clock);
        ScheduleItem released = confirmed("Доступная", NOW - 1000, ScheduleItem.Confidence.CONFIRMED);
        released.episodeSid = "episode-7";
        ScheduleItem expected = confirmed("Ожидаемая", NOW + 100000, ScheduleItem.Confidence.CONFIRMED);
        ScheduleItem noLink = confirmed("Без ссылки", NOW - 1000, ScheduleItem.Confidence.CONFIRMED);
        noLink.titleUrl = "";
        noLink.sourceUrl = "";
        controller.setItems(Arrays.asList(released, expected, noLink));
        controller.selectDay(1);
        ScheduleScreen.Row releasedRow = find(controller.rows(), "Доступная");
        ScheduleScreen.Row expectedRow = find(controller.rows(), "Ожидаемая");
        ScheduleScreen.Row noLinkRow = find(controller.rows(), "Без ссылки");
        check(releasedRow.canOpenTitle && releasedRow.canOpenEpisode, "released item actions enabled");
        check(controller.openTitle(releasedRow), "title navigation accepted");
        check(controller.openEpisode(releasedRow), "episode navigation accepted");
        check(navigation.titles == 1 && navigation.episodes == 1, "navigation callbacks counted");
        check(!controller.openEpisode(expectedRow), "future episode guarded");
        check(!controller.openTitle(noLinkRow) && !controller.openEpisode(noLinkRow), "missing link guarded");
        check(controller.openTitle(null) == false, "null row guarded");
        ok("navigation guards");
    }

    private static void testLoadingEmptyAndErrorStates() {
        ScheduleScreen.Controller controller = controller(new Navigation(), new MutableClock());
        check(controller.state() == ScheduleScreen.UiState.IDLE, "initial idle");
        controller.setLoading();
        check(controller.state() == ScheduleScreen.UiState.LOADING, "loading state");
        controller.setItems(Collections.<ScheduleItem>emptyList());
        check(controller.state() == ScheduleScreen.UiState.EMPTY, "empty state");
        controller.setError("network");
        check(controller.state() == ScheduleScreen.UiState.ERROR, "error state");
        check(controller.errorMessage().equals("network"), "error message retained");
        controller.setItems(Collections.singletonList(item("Есть", 1)));
        check(controller.state() == ScheduleScreen.UiState.CONTENT, "content after error");
        ok("loading empty and error states");
    }

    private static void testPartialAggregateResult() {
        ScheduleScreen.Controller controller = controller(new Navigation(), new MutableClock());
        ScheduleItem item = item("Частичный", 1);
        ScheduleAggregator.SourceError error = new ScheduleAggregator.SourceError(
                Source.ANIMEGO, "source unavailable");
        ScheduleAggregator.AggregateResult partial = new ScheduleAggregator.AggregateResult(
                Collections.singletonList(item), Collections.singletonList(error),
                Collections.<ScheduleAggregator.Conflict>emptyList(),
                Collections.<ScheduleAggregator.SourceOutcome>emptyList(),
                new HashMap<String, List<ScheduleItem>>(), false, false);
        controller.setResult(partial);
        check(controller.state() == ScheduleScreen.UiState.CONTENT, "partial result keeps content");
        check(controller.isPartial(), "partial flag exposed");
        check(controller.errorMessage().equals("source unavailable"), "partial error exposed");
        ScheduleAggregator.AggregateResult failed = new ScheduleAggregator.AggregateResult(
                Collections.<ScheduleItem>emptyList(), Collections.singletonList(error),
                Collections.<ScheduleAggregator.Conflict>emptyList(),
                Collections.<ScheduleAggregator.SourceOutcome>emptyList(),
                new HashMap<String, List<ScheduleItem>>(), false, false);
        controller.setResult(failed);
        check(controller.state() == ScheduleScreen.UiState.ERROR, "all sources failed is error");
        ScheduleAggregator.AggregateResult empty = new ScheduleAggregator.AggregateResult(
                Collections.<ScheduleItem>emptyList(), Collections.<ScheduleAggregator.SourceError>emptyList(),
                Collections.<ScheduleAggregator.Conflict>emptyList(),
                Collections.<ScheduleAggregator.SourceOutcome>emptyList(),
                new HashMap<String, List<ScheduleItem>>(), false, false);
        controller.setResult(empty);
        check(controller.state() == ScheduleScreen.UiState.EMPTY, "successful empty result is empty");
        ok("partial aggregate result states");
    }

    private static void testUnstableAndUnknownDays() {
        ScheduleScreen.Controller controller = controller(new Navigation(), new MutableClock());
        ScheduleItem unstable = item("Нестабильно", 8);
        ScheduleItem unknown = item("Без дня", 1);
        unknown.day = null;
        controller.setItems(Arrays.asList(unstable, unknown));
        boolean hasUnstable = false;
        boolean hasUnknown = false;
        for (ScheduleScreen.Day day : controller.days()) {
            if (day.day == 8) hasUnstable = true;
            if (day.day == 0) hasUnknown = true;
        }
        check(hasUnstable && hasUnknown, "special day buckets exposed");
        controller.selectDay(8);
        check(controller.rows().size() == 1, "unstable bucket filtered");
        controller.selectDay(0);
        check(controller.rows().size() == 1, "unknown bucket filtered");
        ok("unstable and unknown day buckets");
    }

    private static void testMoveDayWraps() {
        ScheduleScreen.Controller controller = controller(new Navigation(), new MutableClock());
        controller.selectDay(7);
        controller.moveDay(1);
        check(controller.selectedDay() == 1, "Sunday wraps to Monday");
        controller.moveDay(-1);
        check(controller.selectedDay() == 7, "Monday wraps to Sunday");
        ok("day movement wraps");
    }

    private static void testCountdownAndTitleTimer() {
        MutableClock clock = new MutableClock();
        Navigation navigation = new Navigation();
        ScheduleScreen.Controller controller = controller(navigation, clock);
        ScheduleItem older = item("Старая серия", 7);
        older.titleUrl = "/pages/timer/";
        older.sourceUrl = older.titleUrl;
        older.episodeNumber = 173;
        older.episodeLabel = "173 серия";
        ScheduleItem next = item("Новая серия", 7);
        next.titleUrl = "/pages/timer/";
        next.sourceUrl = next.titleUrl;
        next.episodeNumber = 174;
        next.episodeLabel = "174 серия";
        controller.setItems(Arrays.asList(older, next));
        controller.selectDay(7);
        check(find(controller.rows(), "Новая серия").countdownText.isEmpty(),
                "no countdown before timer is applied");

        long ends = NOW + 2L * 86400000L + 3L * 3600000L;
        check(controller.applyTitleTimer("/pages/timer/", ends), "title timer applied");
        check(!find(controller.rows(), "Старая серия").item.hasConfirmedReleaseTime(),
                "older schedule item untouched");
        ScheduleScreen.Row nextRow = find(controller.rows(), "Новая серия");
        check(nextRow.item.hasConfirmedReleaseTime() && nextRow.item.releaseAtMs == ends,
                "newest episode got confirmed release time");
        check(nextRow.item.confidence == ScheduleItem.Confidence.CONFIRMED,
                "timer marks date confirmed");
        check(nextRow.status == ScheduleScreen.Status.EXPECTED, "future timer is expected");
        check(nextRow.countdownText.equals("через 2 дня"), "countdown in days rendered");
        check(find(controller.rows(), "Старая серия").countdownText.isEmpty(),
                "older episode has no countdown");
        check(nextRow.canOpenTitle && !nextRow.canOpenEpisode, "future episode not playable yet");

        check(ScheduleScreen.Controller.formatCountdown(2L * 86400000L + 5L * 3600000L)
                .equals("через 2 дня"), "two days plural");
        check(ScheduleScreen.Controller.formatCountdown(86400000L + 1000L)
                .equals("через 1 день"), "one day plural");
        check(ScheduleScreen.Controller.formatCountdown(5L * 86400000L)
                .equals("через 5 дней"), "five days plural");
        check(ScheduleScreen.Controller.formatCountdown(3L * 3600000L)
                .equals("через 3 часа"), "hours plural");
        check(ScheduleScreen.Controller.formatCountdown(5L * 60000L)
                .equals("через 5 минут"), "minutes plural");
        check(ScheduleScreen.Controller.formatCountdown(30000L).equals("меньше минуты"),
                "less than a minute");
        check(ScheduleScreen.Controller.formatCountdown(0L).isEmpty(), "zero interval empty");
        check(ScheduleScreen.Controller.formatCountdown(-10L).isEmpty(), "past interval empty");

        // Slash-insensitive matching and updates from refreshed title pages.
        long refreshed = ends + 3600000L;
        check(controller.applyTitleTimer("https://animakima.ru/pages/timer", refreshed),
                "absolute title URL matches");
        check(find(controller.rows(), "Новая серия").item.releaseAtMs == refreshed,
                "timer refresh updates release time");

        clock.now = refreshed + 1000L;
        ScheduleScreen.Row released = find(controller.rows(), "Новая серия");
        check(released.status == ScheduleScreen.Status.RELEASED, "past timer is released");
        check(released.countdownText.isEmpty(), "released episode has no countdown");
        check(released.canOpenEpisode, "released episode playable after timer elapsed");
        ok("countdown and title timer");
    }

    private static void testTitleTimerParser() {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        long parsed = Parser.parseTitleTimerEnd(
                "<div></div><title-timer ends='2027-01-03 18:00:00' class='timer'>", utc);
        Calendar cal = Calendar.getInstance(utc);
        cal.setTimeInMillis(parsed);
        check(cal.get(Calendar.YEAR) == 2027 && cal.get(Calendar.MONTH) == Calendar.JANUARY
                && cal.get(Calendar.DAY_OF_MONTH) == 3 && cal.get(Calendar.HOUR_OF_DAY) == 18
                && cal.get(Calendar.MINUTE) == 0 && cal.get(Calendar.SECOND) == 0,
                "title timer ends parsed");
        check(Parser.parseTitleTimerEnd("<title-timer class='timer' ends=\"2027-01-03T18:00:00\">", utc) > 0,
                "double quotes and ISO separator supported");
        check(Parser.parseTitleTimerEnd("<div>no timer</div>", utc) == 0L, "missing timer is zero");
        check(Parser.parseTitleTimerEnd("<title-timer ends='not-a-date'>", utc) == 0L,
                "malformed timer is zero");
        check(Parser.parseTitleTimerEnd(null, utc) == 0L, "null html is zero");
        ok("title timer parser");
    }

    private static ScheduleScreen.Row find(List<ScheduleScreen.Row> rows, String title) {
        for (ScheduleScreen.Row row : rows) if (row.title.equals(title)) return row;
        throw new AssertionError("row not found: " + title);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void ok(String name) {
        passed++;
        System.out.println("OK   " + name);
    }
}
