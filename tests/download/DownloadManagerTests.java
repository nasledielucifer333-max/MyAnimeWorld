package com.myanimeworld.app.download;

import com.myanimeworld.app.DownloadItem;
import com.myanimeworld.app.storage.InMemoryPrefStore;

import java.util.List;

/** Plain-JVM tests for the download-manager presentation and actions. */
public final class DownloadManagerTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testSectionsRowsAndActions();
        testProgressAndLabels();
        testManagementActions();
        testActiveDeleteCancelsFirst();
        testEmptyAndCancelledItems();
        testControllerSeesOtherLiveInstance();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static final class Fixture {
        DownloadCore core;
        DownloadItem completed;
        DownloadItem active;
        DownloadItem queued;
        DownloadItem paused;
        DownloadItem failed;
        DownloadItem cancelled;
    }

    private static Fixture fixture() throws Exception {
        Fixture f = new Fixture();
        f.core = new DownloadCore(new InMemoryPrefStore());
        f.completed = f.core.enqueue(item("completed", DownloadCore.QUEUED, 0, -1));
        f.core.start(f.completed.id);
        f.core.complete(f.completed.id, 100, 100);

        f.active = f.core.enqueue(item("active", DownloadCore.QUEUED, 0, -1));
        f.core.start(f.active.id);
        f.core.updateProgress(f.active.id, 50, 200);

        f.queued = f.core.enqueue(item("queued", DownloadCore.QUEUED, 0, -1));
        f.paused = f.core.enqueue(item("paused", DownloadCore.QUEUED, 0, -1));
        f.core.pause(f.paused.id);
        f.failed = f.core.enqueue(item("failed", DownloadCore.QUEUED, 0, -1));
        f.core.fail(f.failed.id, "network");
        f.cancelled = f.core.enqueue(item("cancelled", DownloadCore.QUEUED, 0, -1));
        f.core.cancel(f.cancelled.id);
        return f;
    }

    private static void testSectionsRowsAndActions() throws Exception {
        Fixture f = fixture();
        DownloadManagerScreen.Controller controller = new DownloadManagerScreen.Controller(f.core);
        List<DownloadManagerScreen.Section> sections = controller.sections();
        check("four stable sections", sections.size() == 4);
        check("active includes downloading and paused", controller.count(DownloadManagerScreen.SectionKind.ACTIVE) == 2);
        check("queue contains only queued", controller.count(DownloadManagerScreen.SectionKind.QUEUE) == 1);
        check("completed section", controller.count(DownloadManagerScreen.SectionKind.COMPLETED) == 1);
        check("failed section", controller.count(DownloadManagerScreen.SectionKind.FAILED) == 1);
        check("all visible items counted", controller.total() == 5);

        DownloadManagerScreen.Row active = controller.row(f.active.id);
        DownloadManagerScreen.Row paused = controller.row(f.paused.id);
        DownloadManagerScreen.Row failed = controller.row(f.failed.id);
        DownloadManagerScreen.Row completed = controller.row(f.completed.id);
        check("row keeps identity and title", active != null && active.id == f.active.id
                && "active".equals(active.title));
        check("active actions", active.actions.contains(DownloadManagerScreen.Action.PAUSE)
                && active.actions.contains(DownloadManagerScreen.Action.CANCEL)
                && active.actions.contains(DownloadManagerScreen.Action.DELETE));
        check("paused actions", paused.actions.contains(DownloadManagerScreen.Action.RESUME)
                && !paused.actions.contains(DownloadManagerScreen.Action.PAUSE));
        check("failed actions", failed.actions.contains(DownloadManagerScreen.Action.RETRY)
                && failed.error.equals("network"));
        check("completed actions are compact", completed.actions.size() == 1
                && completed.actions.get(0) == DownloadManagerScreen.Action.DELETE);
        check("cancelled items are not visible", controller.row(f.cancelled.id) == null);
    }

    private static void testProgressAndLabels() {
        DownloadItem item = item("progress", DownloadCore.DOWNLOADING, 50, 200);
        check("known progress percent", DownloadManagerScreen.progressPercent(item) == 25);
        check("known progress text", DownloadManagerScreen.progressText(item).contains("25%")
                && DownloadManagerScreen.progressText(item).contains("50 Б"));
        item.total = -1;
        check("unknown total has no percent", DownloadManagerScreen.progressPercent(item) == -1);
        check("unknown total keeps downloaded bytes", DownloadManagerScreen.progressText(item).equals("50 Б / ?"));
        item.state = DownloadCore.COMPLETED;
        check("completed progress is one hundred", DownloadManagerScreen.progressPercent(item) == 100
                && DownloadManagerScreen.progressText(item).equals("100%"));
        check("byte formatting", DownloadManagerScreen.formatBytes(1024).equals("1.0 КБ")
                && DownloadManagerScreen.formatBytes(1024L * 1024L).equals("1.0 МБ")
                && DownloadManagerScreen.formatBytes(-1).equals("?"));
        check("state labels are understandable", DownloadManagerScreen.statusLabel(DownloadCore.QUEUED).equals("В очереди")
                && DownloadManagerScreen.statusLabel(DownloadCore.PAUSED).equals("На паузе")
                && DownloadManagerScreen.statusLabel(DownloadCore.FAILED).equals("Ошибка"));
    }

    private static void testManagementActions() throws Exception {
        DownloadCore core = new DownloadCore(new InMemoryPrefStore());
        DownloadItem item = core.enqueue(item("actions", DownloadCore.QUEUED, 0, -1));
        core.start(item.id);
        DownloadManagerScreen.Controller controller = new DownloadManagerScreen.Controller(core);

        controller.pause(item.id);
        check("pause action", core.get(item.id).state == DownloadCore.PAUSED);
        controller.resume(item.id);
        check("resume action", core.get(item.id).state == DownloadCore.QUEUED);
        core.start(item.id);
        core.recordFailure(item.id, "fatal", false, 0L);
        controller.retry(item.id);
        check("retry action resets failure", core.get(item.id).state == DownloadCore.QUEUED
                && core.get(item.id).attempts == 0 && core.get(item.id).error.isEmpty());
        controller.cancel(item.id);
        check("cancel action", core.get(item.id).state == DownloadCore.CANCELLED);
        check("cancelled row disappears from UI", controller.row(item.id) == null);
        controller.delete(item.id);
        check("delete action removes queue entry", core.get(item.id) == null);
    }

    private static void testActiveDeleteCancelsFirst() throws Exception {
        DownloadCore core = new DownloadCore(new InMemoryPrefStore());
        DownloadItem item = core.enqueue(item("active-delete", DownloadCore.QUEUED, 0, -1));
        core.start(item.id);
        DownloadManagerScreen.Controller controller = new DownloadManagerScreen.Controller(core);
        controller.delete(item.id);
        check("active delete cancels and removes", core.get(item.id) == null);
    }

    private static void testEmptyAndCancelledItems() throws Exception {
        DownloadCore emptyCore = new DownloadCore(new InMemoryPrefStore());
        DownloadManagerScreen.Controller empty = new DownloadManagerScreen.Controller(emptyCore);
        check("empty manager has no rows", empty.total() == 0
                && empty.rows(DownloadManagerScreen.SectionKind.ACTIVE).isEmpty()
                && empty.rows(DownloadManagerScreen.SectionKind.QUEUE).isEmpty());

        DownloadItem cancelled = emptyCore.enqueue(item("cancelled", DownloadCore.QUEUED, 0, -1));
        emptyCore.cancel(cancelled.id);
        check("cancelled item is hidden but retained by core", empty.total() == 0
                && emptyCore.snapshot().size() == 1);
    }

    private static void testControllerSeesOtherLiveInstance() throws Exception {
        InMemoryPrefStore store = new InMemoryPrefStore();
        DownloadCore first = new DownloadCore(store);
        DownloadCore second = new DownloadCore(store);
        DownloadManagerScreen.Controller controller = new DownloadManagerScreen.Controller(first);
        first.enqueue(item("first", DownloadCore.QUEUED, 0, -1));
        second.enqueue(item("second", DownloadCore.QUEUED, 0, -1));
        check("controller reloads shared queue", controller.total() == 2
                && controller.rows(DownloadManagerScreen.SectionKind.QUEUE).size() == 2);
    }

    private static DownloadItem item(String title, int state, long downloaded, long total) {
        DownloadItem item = new DownloadItem();
        item.titleKey = title;
        item.titleName = title;
        item.url = "https://example.test/" + title + ".mp4";
        item.epIndex = 1;
        item.epLabel = "Episode 1";
        item.sid = "sid-1";
        item.state = state;
        item.downloaded = downloaded;
        item.total = total;
        return item;
    }

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
        } else {
            failed++;
            System.out.println("FAILED: " + name);
        }
    }
}
