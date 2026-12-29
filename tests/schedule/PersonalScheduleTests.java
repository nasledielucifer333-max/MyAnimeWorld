package com.myanimeworld.app.schedule;

import com.myanimeworld.app.Models;
import com.myanimeworld.app.ReleaseLogic;
import com.myanimeworld.app.storage.InMemoryPrefStore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Plain-JVM regression tests for library-aware personal schedule policy. */
public final class PersonalScheduleTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        run("library filter and default statuses", new Case() {
            @Override public void run() throws Exception { testLibraryFilterAndDefaults(); }
        });
        run("relative absolute URL and source isolation", new Case() {
            @Override public void run() throws Exception { testUrlMatching(); }
        });
        run("preferences persistence and validation", new Case() {
            @Override public void run() throws Exception { testPreferences(); }
        });
        run("watched episode progress", new Case() {
            @Override public void run() throws Exception { testWatchedProgress(); }
        });
        run("existing notification eligibility", new Case() {
            @Override public void run() throws Exception { testNotificationEligibility(); }
        });
        run("seen event duplicate protection", new Case() {
            @Override public void run() throws Exception { testDuplicateProtection(); }
        });
        run("preference commit failure is atomic", new Case() {
            @Override public void run() throws Exception { testCommitFailure(); }
        });
        run("all series vs library-only toggle", new Case() {
            @Override public void run() throws Exception { testOnlyLibraryToggle(); }
        });
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private interface Case { void run() throws Exception; }

    private static void run(String name, Case test) {
        try {
            test.run();
            passed++;
            System.out.println("OK   " + name);
        } catch (Throwable error) {
            failed++;
            System.out.println("FAIL " + name + ": " + error);
        }
    }

    private static final class FakeLibrary implements PersonalSchedule.LibraryGateway {
        final List<Models.LibraryEntry> entries = new ArrayList<Models.LibraryEntry>();
        int loads;
        @Override public List<Models.LibraryEntry> load() {
            loads++;
            return new ArrayList<Models.LibraryEntry>(entries);
        }
    }

    private static final class FakeNotifications implements PersonalSchedule.NotificationGateway {
        boolean global = true;
        final Set<String> muted = new HashSet<String>();
        final Set<String> unsupported = new HashSet<String>();
        final List<String> seen = new ArrayList<String>();
        int muteWrites;

        @Override public boolean globalEnabled() { return global; }
        @Override public boolean isMuted(String titleUrl) { return muted.contains(titleUrl); }
        @Override public void setMuted(String titleUrl, boolean value) {
            muteWrites++;
            if (value) muted.add(titleUrl); else muted.remove(titleUrl);
        }
        @Override public boolean supportsReleaseCheck(Models.LibraryEntry entry) {
            return entry != null && !unsupported.contains(entry.url);
        }
        @Override public List<String> seenReleaseEvents() { return new ArrayList<String>(seen); }
    }

    private static final class Fixture {
        final InMemoryPrefStore prefs = new InMemoryPrefStore();
        final FakeLibrary library = new FakeLibrary();
        final FakeNotifications notifications = new FakeNotifications();
        final PersonalSchedule personal = new PersonalSchedule(library, notifications, prefs);
    }

    private static Models.LibraryEntry entry(String url, String status) {
        return entry(url, status, "animakima");
    }

    private static Models.LibraryEntry entry(String url, String status, String source) {
        Models.LibraryEntry entry = new Models.LibraryEntry();
        entry.url = url;
        entry.title = "Title " + url;
        entry.watchStatus = status;
        entry.source = source;
        return entry;
    }

    private static ScheduleItem schedule(String url, String source) {
        ScheduleItem item = ScheduleItem.forSourceEpisode(source, url, "");
        item.titleUrl = url;
        item.sourceUrl = url;
        item.title = "Scheduled " + url;
        item.episodeNumber = 7;
        item.episodeSid = "sid-7";
        item.episodeLabel = "7 серия";
        return item;
    }

    private static PersonalSchedule.PersonalItem only(PersonalSchedule personal,
                                                       List<ScheduleItem> schedule) throws Exception {
        List<PersonalSchedule.PersonalItem> rows = personal.personalItems(schedule);
        check(rows.size() == 1, "expected one personal row, got " + rows.size());
        return rows.get(0);
    }

    private static ReleaseLogic.Event event(String key, boolean notify) {
        ReleaseLogic.Event event = new ReleaseLogic.Event();
        event.key = key;
        event.notify = notify;
        event.message = "event";
        return event;
    }

    private static void testLibraryFilterAndDefaults() throws Exception {
        Fixture f = new Fixture();
        String base = "https://animakima.ru/pages/";
        f.library.entries.add(entry(base + "watching", Models.WatchStatus.WATCHING));
        f.library.entries.add(entry(base + "planned", Models.WatchStatus.PLANNED));
        f.library.entries.add(entry(base + "onhold", Models.WatchStatus.ON_HOLD));
        f.library.entries.add(entry(base + "completed", Models.WatchStatus.COMPLETED));
        f.library.entries.add(entry(base + "dropped", Models.WatchStatus.DROPPED));
        f.library.entries.add(entry(base + "none", Models.WatchStatus.NONE));
        List<ScheduleItem> schedule = new ArrayList<ScheduleItem>();
        for (Models.LibraryEntry entry : f.library.entries) schedule.add(schedule(entry.url, entry.source));
        schedule.add(schedule(base + "not-in-library", "animakima"));

        check(f.personal.onlyLibrary(), "library-only is default");
        check(f.personal.includedStatuses().contains(Models.WatchStatus.WATCHING), "watching default");
        check(f.personal.includedStatuses().contains(Models.WatchStatus.PLANNED), "planned default");
        check(f.personal.includedStatuses().contains(Models.WatchStatus.ON_HOLD), "on-hold default");
        List<PersonalSchedule.PersonalItem> rows = f.personal.personalItems(schedule);
        check(rows.size() == 3, "only watching/planned/on-hold library rows");
        check(f.personal.filter(schedule).size() == 3, "filter projection agrees");
        for (PersonalSchedule.PersonalItem row : rows) {
            check(row.libraryEntry != null, "library entry attached");
            check(!Models.WatchStatus.COMPLETED.equals(row.watchStatus), "completed excluded");
            check(!Models.WatchStatus.DROPPED.equals(row.watchStatus), "dropped excluded");
        }
    }

    private static void testUrlMatching() throws Exception {
        Fixture f = new Fixture();
        Models.LibraryEntry library = entry("https://animakima.ru/pages/foo/", Models.WatchStatus.WATCHING);
        f.library.entries.add(library);
        ScheduleItem relative = schedule("/pages/foo", "animakima");
        ScheduleItem otherSource = schedule("/pages/foo", "animego");
        List<PersonalSchedule.PersonalItem> rows = f.personal.personalItems(
                Arrays.asList(relative, otherSource));
        check(rows.size() == 1, "same path on another source must not match");
        check(rows.get(0).libraryEntry == library, "relative URL resolves to library entry");
        check(f.personal.findLibraryEntry(relative).url.equals(library.url), "canonical library URL found");
    }

    private static void testPreferences() throws Exception {
        Fixture f = new Fixture();
        String base = "https://animakima.ru/pages/";
        f.library.entries.add(entry(base + "watching", Models.WatchStatus.WATCHING));
        f.library.entries.add(entry(base + "planned", Models.WatchStatus.PLANNED));
        f.library.entries.add(entry(base + "completed", Models.WatchStatus.COMPLETED));
        f.personal.setIncludedStatuses(Arrays.asList(Models.WatchStatus.WATCHING,
                Models.WatchStatus.COMPLETED));
        f.personal.setOnlyLibrary(false);

        PersonalSchedule restored = new PersonalSchedule(f.library, f.notifications, f.prefs);
        check(restored.includedStatuses().equals(new HashSet<String>(Arrays.asList(
                Models.WatchStatus.WATCHING, Models.WatchStatus.COMPLETED))), "statuses restored");
        check(!restored.onlyLibrary(), "library-only preference restored");
        List<ScheduleItem> schedule = Arrays.asList(
                schedule(base + "watching", "animakima"),
                schedule(base + "planned", "animakima"),
                schedule(base + "completed", "animakima"),
                schedule(base + "outside", "animakima"));
        check(restored.personalItems(schedule).size() == 3, "completed and non-library included after prefs");

        boolean rejected = false;
        try {
            restored.setIncludedStatuses(Collections.singletonList("not-a-status"));
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        check(rejected, "unknown status rejected");
        check(restored.includedStatuses().contains(Models.WatchStatus.WATCHING), "failed write preserves old prefs");

        f.prefs.putRaw(PersonalSchedule.KEY_INCLUDED_STATUSES, "not-json");
        PersonalSchedule malformed = new PersonalSchedule(f.library, f.notifications, f.prefs);
        check(malformed.includedStatuses().contains(Models.WatchStatus.PLANNED), "malformed prefs use defaults");
        f.prefs.putRaw(PersonalSchedule.KEY_INCLUDED_STATUSES, "[]");
        PersonalSchedule empty = new PersonalSchedule(f.library, f.notifications, f.prefs);
        check(empty.includedStatuses().isEmpty(), "explicit empty status set is preserved");
    }

    private static void testWatchedProgress() throws Exception {
        Fixture f = new Fixture();
        Models.LibraryEntry entry = entry("https://animakima.ru/pages/progress", Models.WatchStatus.WATCHING);
        entry.watchedSids.add("sid-7");
        entry.lastEpIndex = 7; // opened episode 8, but not necessarily watched
        f.library.entries.add(entry);
        ScheduleItem seventh = schedule(entry.url, entry.source);
        seventh.episodeNumber = 7;
        seventh.episodeSid = "sid-7";
        PersonalSchedule.PersonalItem row = only(f.personal, Collections.singletonList(seventh));
        check(row.episodeWatched, "watched Sid recognized");

        ScheduleItem eighth = schedule(entry.url, entry.source);
        eighth.episodeNumber = 8;
        eighth.episodeSid = "sid-8";
        check(!f.personal.isEpisodeWatched(entry, eighth), "lastEpIndex alone is not watched");
        entry.watchedIdx.add(Integer.valueOf(7));
        check(f.personal.isEpisodeWatched(entry, eighth), "watched zero-based index recognized");
        check(!f.personal.isEpisodeWatched((Models.LibraryEntry) null, eighth), "missing library is safe");
    }

    private static void testNotificationEligibility() throws Exception {
        Fixture f = new Fixture();
        String url = "https://animakima.ru/pages/notify";
        Models.LibraryEntry entry = entry(url, Models.WatchStatus.WATCHING);
        f.library.entries.add(entry);
        PersonalSchedule.PersonalItem row = only(f.personal,
                Collections.singletonList(schedule(url, entry.source)));
        check(row.notificationsEnabled, "watching supported title enabled by default");
        ReleaseLogic.Event event = event("sid:7", true);
        check(f.personal.evaluate(row, event) == PersonalSchedule.NotificationDecision.ELIGIBLE,
                "eligible event");

        f.notifications.global = false;
        check(!f.personal.notificationsEnabled(row), "global switch respected");
        check(f.personal.evaluate(row, event) == PersonalSchedule.NotificationDecision.GLOBAL_DISABLED,
                "global disabled decision");
        f.notifications.global = true;

        f.personal.setTitleNotifications(row, false);
        check(f.notifications.muted.contains(url), "existing per-title mute updated");
        check(f.notifications.muteWrites == 1, "one mute write");
        check(f.personal.evaluate(row, event) == PersonalSchedule.NotificationDecision.MUTED,
                "muted decision");
        f.personal.setTitleNotifications(row, true);
        check(!f.notifications.muted.contains(url), "per-title unmute updated");

        f.notifications.unsupported.add(url);
        check(f.personal.evaluate(row, event) == PersonalSchedule.NotificationDecision.UNSUPPORTED_SOURCE,
                "unsupported adapter stays ineligible");
        f.notifications.unsupported.clear();
        entry.watchStatus = Models.WatchStatus.PLANNED;
        check(f.personal.evaluate(row, event) == PersonalSchedule.NotificationDecision.STATUS_DISABLED,
                "planned title does not notify");
        check(f.notifications.seen.isEmpty(), "eligibility checks never mark events seen");
    }

    private static void testDuplicateProtection() throws Exception {
        Fixture f = new Fixture();
        String url = "https://animakima.ru/pages/duplicate";
        Models.LibraryEntry entry = entry(url, Models.WatchStatus.WATCHING);
        f.library.entries.add(entry);
        ScheduleItem relative = schedule("/pages/duplicate", "animakima");
        PersonalSchedule.PersonalItem row = only(f.personal, Collections.singletonList(relative));
        ReleaseLogic.Event event = event("sid:7", true);
        check(f.personal.evaluate(row, event) == PersonalSchedule.NotificationDecision.ELIGIBLE,
                "first event is eligible");
        String id = PersonalSchedule.eventId(url, event);
        check(id.equals(url + "|sid:7"), "event id matches ReleaseChecker format");
        f.notifications.seen.add(id);
        check(f.personal.isDuplicate(url, event), "seen event detected");
        check(f.personal.evaluate(row, event) == PersonalSchedule.NotificationDecision.DUPLICATE,
                "canonical library URL used for dedupe");
        check(!f.personal.shouldNotify(row, event), "duplicate is not eligible");
        check(f.personal.evaluate(row, event("sid:8", true))
                == PersonalSchedule.NotificationDecision.ELIGIBLE, "different event remains eligible");
        check(f.personal.evaluate(row, event("sid:7", false))
                == PersonalSchedule.NotificationDecision.NO_EVENT, "baseline is not a notification");
        check(f.notifications.seen.size() == 1, "dedupe checks do not mutate seen state");
    }

    private static void testCommitFailure() throws Exception {
        Fixture f = new Fixture();
        f.prefs.setFailNextCommits(1);
        boolean failed = false;
        try {
            f.personal.setOnlyLibrary(false);
        } catch (IllegalStateException expected) {
            failed = true;
        }
        check(failed, "commit failure reported");
        check(f.personal.onlyLibrary(), "in-memory preference unchanged after failed commit");
        PersonalSchedule restored = new PersonalSchedule(f.library, f.notifications, f.prefs);
        check(restored.onlyLibrary(), "persisted preference unchanged after failed commit");
    }

    private static void testOnlyLibraryToggle() throws Exception {
        Fixture f = new Fixture();
        String base = "https://animakima.ru/pages/";
        f.library.entries.add(entry(base + "watching", Models.WatchStatus.WATCHING));
        List<ScheduleItem> schedule = Arrays.asList(
                schedule(base + "watching", "animakima"),
                schedule(base + "outside-one", "animakima"),
                schedule("/pages/outside-two", "animakima"));
        check(f.personal.personalItems(schedule).size() == 1, "library-only filter by default");
        f.personal.setOnlyLibrary(false);
        List<PersonalSchedule.PersonalItem> all = f.personal.personalItems(schedule);
        check(all.size() == 3, "all episodes shown after disabling library-only");
        check(all.get(0).libraryEntry != null, "library metadata still attached in all mode");
        check(all.get(1).libraryEntry == null && all.get(2).libraryEntry == null,
                "non-library rows included in all mode");
        f.personal.setOnlyLibrary(true);
        check(f.personal.personalItems(schedule).size() == 1, "library-only filter restored");
        PersonalSchedule restored = new PersonalSchedule(f.library, f.notifications, f.prefs);
        check(restored.onlyLibrary(), "filter choice persisted");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
