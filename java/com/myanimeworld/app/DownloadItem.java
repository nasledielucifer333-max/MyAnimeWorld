package com.myanimeworld.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** One downloadable episode of an anime title. */
public class DownloadItem {
    public static final int WAITING = 0;
    public static final int DOWNLOADING = 1;
    public static final int PAUSED = 2;
    public static final int FINISHED = 3;
    public static final int ERROR = 4;
    public static final int CANCELLED = 5;

    /** Stage VI names; values remain compatible with the existing persisted queue. */
    public static final int QUEUED = WAITING;
    public static final int COMPLETED = FINISHED;
    public static final int FAILED = ERROR;

    public int id = 0;
    public String titleKey = "";
    public String titleName = "";
    public String poster = "";
    public int epIndex = 0;          // 1-based episode number
    public String epLabel = "";
    public String sid = "";
    public String url = "";         // resolved download URL (empty until known)
    public int state = WAITING;
    public long downloaded = 0;
    public long total = -1;         // total size in bytes, -1 = unknown
    public double speed = 0;        // bytes per second (smoothed)
    public int attempts = 0;
    public String error = "";
    public long nextAttempt = 0;    // epoch ms; skip the item until this time (retry backoff)
    public long lastProgress = -1;
    public long lastProgressTime = 0;

    public DownloadItem() {}

    public DownloadItem(int id, String titleKey, String titleName, String poster,
                        int epIndex, String epLabel, String sid, String url) {
        this.id = id;
        this.titleKey = titleKey;
        this.titleName = titleName;
        this.poster = poster;
        this.epIndex = epIndex;
        this.epLabel = epLabel;
        this.sid = sid;
        this.url = url == null ? "" : url;
    }

    public String stateLabel() {
        switch (state) {
            case WAITING: return "Ожидает";
            case DOWNLOADING: return "Загружается";
            case PAUSED: return "Приостановлена";
            case FINISHED: return "Завершена";
            case ERROR: return "Ошибка";
            case CANCELLED: return "Отменена";
            default: return "Ожидает";
        }
    }

    public String progressLabel() {
        if (state == FINISHED) return "Завершена";
        if (total > 0) {
            int pct = (int) Math.round(100.0 * downloaded / total);
            return pct + "%";
        }
        return "";
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("titleKey", titleKey);
            o.put("titleName", titleName);
            o.put("poster", poster);
            o.put("epIndex", epIndex);
            o.put("epLabel", epLabel);
            o.put("sid", sid);
            o.put("url", url);
            o.put("state", state);
            o.put("downloaded", downloaded);
            o.put("total", total);
            o.put("speed", (float) speed);
            o.put("attempts", attempts);
            o.put("error", error);
            o.put("nextAttempt", nextAttempt);
            o.put("lastProgress", lastProgress);
            o.put("lastProgressTime", lastProgressTime);
        } catch (Exception ignored) {}
        return o;
    }

    public static DownloadItem fromJson(JSONObject o) {
        DownloadItem it = new DownloadItem();
        if (o == null) return it;
        it.id = o.optInt("id", 0);
        it.titleKey = o.optString("titleKey", "");
        it.titleName = o.optString("titleName", "");
        it.poster = o.optString("poster", "");
        it.epIndex = o.optInt("epIndex", 0);
        it.epLabel = o.optString("epLabel", "");
        it.sid = o.optString("sid", "");
        it.url = o.optString("url", "");
        it.state = o.optInt("state", WAITING);
        it.downloaded = o.optLong("downloaded", 0);
        it.total = o.optLong("total", -1);
        it.speed = o.optDouble("speed", 0.0);
        it.attempts = o.optInt("attempts", 0);
        it.error = o.optString("error", "");
        it.nextAttempt = o.optLong("nextAttempt", 0);
        it.lastProgress = o.optLong("lastProgress", -1);
        it.lastProgressTime = o.optLong("lastProgressTime", 0);
        return it;
    }

    public static List<DownloadItem> fromJsonArray(JSONArray arr) {
        List<DownloadItem> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            DownloadItem it = fromJson(arr.optJSONObject(i));
            if (it != null) out.add(it);
        }
        return out;
    }
}
