package com.myanimeworld.app.schedule;

import org.json.JSONObject;

/** Plain-JVM tests for the Stage VIII.1 schedule data model. */
public final class ScheduleDataTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testInternalIdsAndSourceLinkage();
        testConfirmedDatesOnly();
        testValidation();
        testJsonRoundTrip();
        System.out.println("PASSED: " + passed + ", FAILED: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static ScheduleItem item() {
        ScheduleItem out = ScheduleItem.forSourceEpisode("animakima", "entry-1", "sid-1");
        out.titleUrl = "/pages/one/";
        out.title = "Title";
        out.episodeSid = "sid-1";
        out.episodeLabel = "7 серия";
        out.episodeNumber = 7;
        out.season = "1";
        out.day = 1;
        out.sourceWhen = "22 Дек 16:00";
        return out;
    }

    private static void testInternalIdsAndSourceLinkage() {
        ScheduleItem first = new ScheduleItem();
        ScheduleItem second = new ScheduleItem();
        check("internal ids are generated and non-empty", !first.internalId.isEmpty()
                && !second.internalId.isEmpty());
        check("internal ids are independent", !first.internalId.equals(second.internalId));

        ScheduleItem linked = ScheduleItem.forSourceEpisode("animakima", "entry-1", "sid-1");
        check("source linkage is retained", linked.sourceId.equals("animakima")
                && linked.sourceEntryId.equals("entry-1")
                && linked.sourceEpisodeSid.equals("sid-1"));
        check("new source item has no date", linked.releaseAtMs == null && !linked.dateConfirmed);
        check("new source item is unconfirmed", linked.confidence == ScheduleItem.Confidence.UNCONFIRMED);
        linked.setSource("animego", "entry-2", "sid-2", "https://animego.me/title");
        check("source can be rebound without changing internal id", linked.sourceId.equals("animego")
                && linked.sourceEntryId.equals("entry-2") && linked.sourceEpisodeSid.equals("sid-2")
                && linked.sourceUrl.contains("animego"));
        ScheduleItem sameSource = ScheduleItem.forSourceEpisode("animego", "entry-2", "sid-2");
        check("same source episode still has a distinct internal identity",
                !linked.internalId.equals(sameSource.internalId));
    }

    private static void testConfirmedDatesOnly() {
        final long timestamp = 1700000000000L;
        ScheduleItem item = item();
        item.setConfirmedReleaseTime(timestamp);
        check("confirmed timestamp is stored", item.hasConfirmedReleaseTime()
                && item.dateConfirmed && item.releaseAtMs == timestamp);
        item.setReleaseTime(123L, false);
        check("unconfirmed setter clears timestamp", item.releaseAtMs == null && !item.dateConfirmed
                && !item.hasConfirmedReleaseTime());
        item.setConfirmedReleaseTime(timestamp);
        item.clearReleaseTime();
        check("clear removes confirmed date", item.releaseAtMs == null && !item.dateConfirmed);

        expectThrows("zero confirmed date is rejected", new Runnable() {
            @Override public void run() {
                item().setConfirmedReleaseTime(0L);
            }
        });
        expectThrows("null confirmed date is rejected", new Runnable() {
            @Override public void run() {
                item().setReleaseTime(null, true);
            }
        });
    }

    private static void testValidation() {
        expectThrows("empty internal id is rejected", new Runnable() {
            @Override public void run() {
                new ScheduleItem("  ");
            }
        });
        final ScheduleItem missingDate = item();
        missingDate.dateConfirmed = true;
        missingDate.releaseAtMs = null;
        expectThrows("confirmed flag without date is rejected", new Runnable() {
            @Override public void run() {
                missingDate.validate();
            }
        });
        final ScheduleItem unconfirmedWithDate = item();
        unconfirmedWithDate.dateConfirmed = false;
        unconfirmedWithDate.releaseAtMs = 123L;
        expectThrows("unconfirmed timestamp is rejected", new Runnable() {
            @Override public void run() {
                unconfirmedWithDate.validate();
            }
        });
        final ScheduleItem missingConfidence = item();
        missingConfidence.confidence = null;
        expectThrows("missing confidence is rejected", new Runnable() {
            @Override public void run() {
                missingConfidence.validate();
            }
        });
        item().validate();
        check("valid item passes validation", true);
    }

    private static void testJsonRoundTrip() throws Exception {
        ScheduleItem original = item();
        original.internalId = "internal-1";
        original.sourceUrl = "https://animakima.ru/title/1";
        original.confidence = ScheduleItem.Confidence.CONFIRMED;
        original.createdAtMs = 10L;
        original.updatedAtMs = 20L;
        original.setConfirmedReleaseTime(1700000000000L);
        ScheduleItem restored = ScheduleItem.fromJson(original.toJson());
        check("json preserves identity and source linkage", restored.internalId.equals("internal-1")
                && restored.sourceId.equals("animakima") && restored.sourceEntryId.equals("entry-1")
                && restored.sourceEpisodeSid.equals("sid-1") && restored.sourceUrl.equals(original.sourceUrl));
        check("json preserves confirmed date and confidence", restored.hasConfirmedReleaseTime()
                && restored.releaseAtMs == 1700000000000L
                && restored.confidence == ScheduleItem.Confidence.CONFIRMED);
        check("json preserves episode metadata and timestamps", restored.episodeNumber == 7
                && restored.createdAtMs == 10L && restored.updatedAtMs == 20L);
        check("json preserves day season and raw source label", restored.day == 1
                && restored.season.equals("1") && restored.sourceWhen.equals("22 Дек 16:00"));

        ScheduleItem unconfirmed = item();
        unconfirmed.releaseAtMs = 123L;
        unconfirmed.dateConfirmed = false;
        JSONObject json = unconfirmed.toJson();
        check("json omits unconfirmed timestamp", !json.has("releaseAtMs")
                && !json.optBoolean("dateConfirmed", true));
        ScheduleItem restoredUnconfirmed = ScheduleItem.fromJson(json);
        check("json restores unconfirmed date as null", restoredUnconfirmed.releaseAtMs == null
                && !restoredUnconfirmed.dateConfirmed);

        JSONObject malformed = new JSONObject();
        malformed.put("internalId", "malformed");
        malformed.put("dateConfirmed", true);
        ScheduleItem safe = ScheduleItem.fromJson(malformed);
        check("malformed confirmed date is not promoted", safe.releaseAtMs == null
                && !safe.dateConfirmed);
    }

    private static void expectThrows(String name, Runnable action) {
        try {
            action.run();
            check(name, false);
        } catch (RuntimeException expected) {
            check(name, true);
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
