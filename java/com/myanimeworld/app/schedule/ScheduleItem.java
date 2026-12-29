package com.myanimeworld.app.schedule;

import org.json.JSONObject;

import java.util.Locale;
import java.util.UUID;

/**
 * One planned episode release.
 *
 * <p>The internal id is independent of source ids, so a source url or sid change
 * does not change the item identity. A release timestamp exists only when the
 * source explicitly confirmed it; unknown or unstable dates stay null.</p>
 */
public final class ScheduleItem {
    /** Reliability of the source/data, separate from date confirmation. */
    public enum Confidence { CONFIRMED, LIKELY, UNCONFIRMED }

    public String internalId;
    public String titleUrl = "";
    public String title = "";
    public String poster = "";
    public String episodeSid = "";
    public String episodeLabel = "";
    public Integer episodeNumber;
    public String season = "";
    /** Source day bucket: 1..7 = Mon..Sun, 8 = unstable, null = unknown. */
    public Integer day;
    /** Raw source date label; never treated as a confirmed timestamp. */
    public String sourceWhen = "";

    public String sourceId = "";
    public String sourceEntryId = "";
    public String sourceEpisodeSid = "";
    public String sourceUrl = "";

    /** Epoch milliseconds; null means unknown, never a guessed date. */
    public Long releaseAtMs;
    public boolean dateConfirmed = false;
    public Confidence confidence = Confidence.UNCONFIRMED;
    public long createdAtMs = 0;
    public long updatedAtMs = 0;

    public ScheduleItem() {
        internalId = newInternalId();
    }

    public ScheduleItem(String internalId) {
        this.internalId = requireInternalId(internalId);
    }

    public static String newInternalId() {
        return UUID.randomUUID().toString();
    }

    /** Creates an unconfirmed source-linked item without inventing a date. */
    public static ScheduleItem forSourceEpisode(String sourceId, String sourceEntryId,
                                                 String sourceEpisodeSid) {
        ScheduleItem out = new ScheduleItem();
        out.setSource(sourceId, sourceEntryId, sourceEpisodeSid, "");
        return out;
    }

    public ScheduleItem setSource(String sourceId, String sourceEntryId,
                                  String sourceEpisodeSid, String sourceUrl) {
        this.sourceId = value(sourceId);
        this.sourceEntryId = value(sourceEntryId);
        this.sourceEpisodeSid = value(sourceEpisodeSid);
        this.sourceUrl = value(sourceUrl);
        return this;
    }

    public boolean hasConfirmedReleaseTime() {
        return dateConfirmed && releaseAtMs != null && releaseAtMs > 0;
    }

    /**
     * Sets a date only when confirmed. Clearing confirmation also clears the
     * timestamp, preventing an unconfirmed date from being persisted.
     */
    public ScheduleItem setReleaseTime(Long epochMs, boolean confirmed) {
        if (!confirmed) {
            releaseAtMs = null;
            dateConfirmed = false;
            return this;
        }
        if (epochMs == null || epochMs <= 0) {
            throw new IllegalArgumentException("confirmed release time must be positive");
        }
        releaseAtMs = epochMs;
        dateConfirmed = true;
        return this;
    }

    public ScheduleItem setConfirmedReleaseTime(long epochMs) {
        return setReleaseTime(epochMs, true);
    }

    public ScheduleItem clearReleaseTime() {
        return setReleaseTime(null, false);
    }

    /** Validates invariants for objects populated directly or by a store. */
    public void validate() {
        if (value(internalId).trim().isEmpty()) {
            throw new IllegalStateException("internalId is required");
        }
        if (confidence == null) {
            throw new IllegalStateException("confidence is required");
        }
        if (day != null && (day < 1 || day > 8)) {
            throw new IllegalStateException("day must be in 1..8");
        }
        if (dateConfirmed) {
            if (!hasConfirmedReleaseTime()) {
                throw new IllegalStateException("confirmed date requires a positive timestamp");
            }
        } else if (releaseAtMs != null) {
            throw new IllegalStateException("unconfirmed item cannot contain a release timestamp");
        }
    }

    public ScheduleItem copy() {
        ScheduleItem out = new ScheduleItem();
        out.internalId = internalId;
        out.titleUrl = titleUrl;
        out.title = title;
        out.poster = poster;
        out.episodeSid = episodeSid;
        out.episodeLabel = episodeLabel;
        out.episodeNumber = episodeNumber;
        out.season = season;
        out.day = day;
        out.sourceWhen = sourceWhen;
        out.sourceId = sourceId;
        out.sourceEntryId = sourceEntryId;
        out.sourceEpisodeSid = sourceEpisodeSid;
        out.sourceUrl = sourceUrl;
        out.releaseAtMs = releaseAtMs;
        out.dateConfirmed = dateConfirmed;
        out.confidence = confidence;
        out.createdAtMs = createdAtMs;
        out.updatedAtMs = updatedAtMs;
        return out;
    }

    public JSONObject toJson() {
        JSONObject out = new JSONObject();
        try {
            out.put("internalId", value(internalId));
            out.put("titleUrl", value(titleUrl));
            out.put("title", value(title));
            out.put("poster", value(poster));
            out.put("episodeSid", value(episodeSid));
            out.put("episodeLabel", value(episodeLabel));
            if (episodeNumber != null) out.put("episodeNumber", episodeNumber);
            out.put("season", value(season));
            if (day != null) out.put("day", day);
            out.put("sourceWhen", value(sourceWhen));
            out.put("sourceId", value(sourceId));
            out.put("sourceEntryId", value(sourceEntryId));
            out.put("sourceEpisodeSid", value(sourceEpisodeSid));
            out.put("sourceUrl", value(sourceUrl));
            boolean confirmed = hasConfirmedReleaseTime();
            out.put("dateConfirmed", confirmed);
            if (confirmed) out.put("releaseAtMs", releaseAtMs);
            out.put("confidence", confidence == null
                    ? Confidence.UNCONFIRMED.name() : confidence.name());
            out.put("createdAtMs", createdAtMs);
            out.put("updatedAtMs", updatedAtMs);
        } catch (Exception ignored) {
            // JSONObject put failures are not expected for these primitive values.
        }
        return out;
    }

    /**
     * Restores valid data. Missing, malformed or unconfirmed dates are normalized
     * to null rather than being promoted to confirmed values.
     */
    public static ScheduleItem fromJson(JSONObject input) {
        ScheduleItem out = new ScheduleItem();
        if (input == null) return out;
        String id = input.optString("internalId", "").trim();
        if (!id.isEmpty()) out.internalId = id;
        out.titleUrl = input.optString("titleUrl", "");
        out.title = input.optString("title", "");
        out.poster = input.optString("poster", "");
        out.episodeSid = input.optString("episodeSid", "");
        out.episodeLabel = input.optString("episodeLabel", "");
        if (input.has("episodeNumber") && !input.isNull("episodeNumber")) {
            out.episodeNumber = input.optInt("episodeNumber", 0);
        }
        out.season = input.optString("season", "");
        if (input.has("day") && !input.isNull("day")) {
            int day = input.optInt("day", 0);
            if (day >= 1 && day <= 8) out.day = day;
        }
        out.sourceWhen = input.optString("sourceWhen", "");
        out.sourceId = input.optString("sourceId", "");
        out.sourceEntryId = input.optString("sourceEntryId", "");
        out.sourceEpisodeSid = input.optString("sourceEpisodeSid", "");
        out.sourceUrl = input.optString("sourceUrl", "");
        long candidate = input.optLong("releaseAtMs", 0L);
        if (input.optBoolean("dateConfirmed", false) && candidate > 0) {
            out.releaseAtMs = candidate;
            out.dateConfirmed = true;
        } else {
            out.releaseAtMs = null;
            out.dateConfirmed = false;
        }
        String rawConfidence = input.optString("confidence", Confidence.UNCONFIRMED.name());
        try {
            out.confidence = Confidence.valueOf(rawConfidence.toUpperCase(Locale.ROOT));
        } catch (Exception ignored) {
            out.confidence = Confidence.UNCONFIRMED;
        }
        out.createdAtMs = input.optLong("createdAtMs", 0L);
        out.updatedAtMs = input.optLong("updatedAtMs", 0L);
        return out;
    }

    private static String requireInternalId(String id) {
        if (value(id).trim().isEmpty()) {
            throw new IllegalArgumentException("internalId is required");
        }
        return id;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
