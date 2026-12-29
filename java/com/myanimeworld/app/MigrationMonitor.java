package com.myanimeworld.app;

import com.myanimeworld.app.storage.PrefStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Best-effort migration metrics (ЭТАП I.8). Metrics/rollout state use apply(),
 * поэтому наблюдаемость не может потребить atomic commit миграции I.2.
 */
public final class MigrationMonitor {
    public static final String KEY_METRICS = "migration_metrics_v1";
    private static final int MAX_BATCH_RECORDS = 200;

    private final PrefStore store;
    private Metrics metrics;

    public MigrationMonitor(PrefStore store) {
        this.store = store;
        this.metrics = load(store);
    }

    public static final class BatchRecord {
        public int index;
        public int totalBatches;
        public int titles;
        public int episodeStates;
        public long durationMs;
        public long ts;
        public boolean success;
        public String error = "";

        private BatchRecord copy() {
            BatchRecord r = new BatchRecord();
            r.index = index;
            r.totalBatches = totalBatches;
            r.titles = titles;
            r.episodeStates = episodeStates;
            r.durationMs = durationMs;
            r.ts = ts;
            r.success = success;
            r.error = error;
            return r;
        }

        private JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("index", index);
            o.put("totalBatches", totalBatches);
            o.put("titles", titles);
            o.put("episodeStates", episodeStates);
            o.put("durationMs", durationMs);
            o.put("ts", ts);
            o.put("success", success);
            o.put("error", error);
            return o;
        }

        private static BatchRecord fromJson(JSONObject o) {
            BatchRecord r = new BatchRecord();
            r.index = o.optInt("index", 0);
            r.totalBatches = o.optInt("totalBatches", 0);
            r.titles = o.optInt("titles", 0);
            r.episodeStates = o.optInt("episodeStates", 0);
            r.durationMs = o.optLong("durationMs", 0);
            r.ts = o.optLong("ts", 0);
            r.success = o.optBoolean("success", false);
            r.error = o.optString("error", "");
            return r;
        }
    }

    public static final class Metrics {
        public int runs = 0;
        public int successfulRuns = 0;
        public int failedRuns = 0;
        public int rolledBackRuns = 0;
        public int batchesCompleted = 0;
        public int batchesFailed = 0;
        public int titlesMigrated = 0;
        public int episodeStatesMigrated = 0;
        public int currentTotalBatches = 0;
        public long totalDurationMs = 0;
        public long lastDurationMs = 0;
        public long lastUpdatedTs = 0;
        public String lastError = "";
        public final List<BatchRecord> batchRecords = new ArrayList<BatchRecord>();

        private Metrics copy() {
            Metrics m = new Metrics();
            m.runs = runs;
            m.successfulRuns = successfulRuns;
            m.failedRuns = failedRuns;
            m.rolledBackRuns = rolledBackRuns;
            m.batchesCompleted = batchesCompleted;
            m.batchesFailed = batchesFailed;
            m.titlesMigrated = titlesMigrated;
            m.episodeStatesMigrated = episodeStatesMigrated;
            m.currentTotalBatches = currentTotalBatches;
            m.totalDurationMs = totalDurationMs;
            m.lastDurationMs = lastDurationMs;
            m.lastUpdatedTs = lastUpdatedTs;
            m.lastError = lastError;
            for (BatchRecord r : batchRecords) m.batchRecords.add(r.copy());
            return m;
        }

        private JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("schema", 1);
            o.put("runs", runs);
            o.put("successfulRuns", successfulRuns);
            o.put("failedRuns", failedRuns);
            o.put("rolledBackRuns", rolledBackRuns);
            o.put("batchesCompleted", batchesCompleted);
            o.put("batchesFailed", batchesFailed);
            o.put("titlesMigrated", titlesMigrated);
            o.put("episodeStatesMigrated", episodeStatesMigrated);
            o.put("currentTotalBatches", currentTotalBatches);
            o.put("totalDurationMs", totalDurationMs);
            o.put("lastDurationMs", lastDurationMs);
            o.put("lastUpdatedTs", lastUpdatedTs);
            o.put("lastError", lastError);
            JSONArray records = new JSONArray();
            for (BatchRecord r : batchRecords) records.put(r.toJson());
            o.put("batchRecords", records);
            return o;
        }
    }

    public Metrics snapshot() {
        return metrics.copy();
    }

    public void runStarted(int totalBatches) {
        metrics.runs++;
        metrics.currentTotalBatches = Math.max(0, totalBatches);
        metrics.lastError = "";
        touch();
        persist();
    }

    public void batchSucceeded(int index, int totalBatches, int titles, int episodeStates,
                               long durationMs) {
        metrics.batchesCompleted++;
        metrics.titlesMigrated += Math.max(0, titles);
        metrics.episodeStatesMigrated += Math.max(0, episodeStates);
        addRecord(index, totalBatches, titles, episodeStates, durationMs, true, "");
        touch();
        persist();
    }

    public void batchFailed(int index, int totalBatches, String error, long durationMs) {
        metrics.batchesFailed++;
        addRecord(index, totalBatches, 0, 0, durationMs, false, error);
        metrics.lastError = error == null ? "" : error;
        touch();
        persist();
    }

    public void runSucceeded(long durationMs) {
        metrics.successfulRuns++;
        finish(durationMs);
        metrics.lastError = "";
        persist();
    }

    public void runFailed(String error, long durationMs) {
        metrics.failedRuns++;
        metrics.lastError = error == null ? "" : error;
        finish(durationMs);
        persist();
    }

    public void rollback() {
        metrics.rolledBackRuns++;
        touch();
        persist();
    }

    private void finish(long durationMs) {
        long d = Math.max(0, durationMs);
        metrics.totalDurationMs += d;
        metrics.lastDurationMs = d;
        touch();
    }

    private void addRecord(int index, int totalBatches, int titles, int episodeStates,
                           long durationMs, boolean success, String error) {
        BatchRecord r = new BatchRecord();
        r.index = index;
        r.totalBatches = totalBatches;
        r.titles = Math.max(0, titles);
        r.episodeStates = Math.max(0, episodeStates);
        r.durationMs = Math.max(0, durationMs);
        r.ts = System.currentTimeMillis();
        r.success = success;
        r.error = error == null ? "" : error;
        metrics.batchRecords.add(r);
        while (metrics.batchRecords.size() > MAX_BATCH_RECORDS) {
            metrics.batchRecords.remove(0);
        }
    }

    private void touch() {
        metrics.lastUpdatedTs = System.currentTimeMillis();
    }

    private void persist() {
        if (store == null) return;
        try {
            store.edit().putString(KEY_METRICS, metrics.toJson().toString()).apply();
        } catch (Exception ignored) {
            // monitoring must never break migration
        }
    }

    private static Metrics load(PrefStore store) {
        Metrics m = new Metrics();
        if (store == null) return m;
        try {
            String raw = store.getString(KEY_METRICS, null);
            if (raw == null || raw.isEmpty()) return m;
            JSONObject o = new JSONObject(raw);
            m.runs = o.optInt("runs", 0);
            m.successfulRuns = o.optInt("successfulRuns", 0);
            m.failedRuns = o.optInt("failedRuns", 0);
            m.rolledBackRuns = o.optInt("rolledBackRuns", 0);
            m.batchesCompleted = o.optInt("batchesCompleted", 0);
            m.batchesFailed = o.optInt("batchesFailed", 0);
            m.titlesMigrated = o.optInt("titlesMigrated", 0);
            m.episodeStatesMigrated = o.optInt("episodeStatesMigrated", 0);
            m.currentTotalBatches = o.optInt("currentTotalBatches", 0);
            m.totalDurationMs = o.optLong("totalDurationMs", 0);
            m.lastDurationMs = o.optLong("lastDurationMs", 0);
            m.lastUpdatedTs = o.optLong("lastUpdatedTs", 0);
            m.lastError = o.optString("lastError", "");
            JSONArray records = o.optJSONArray("batchRecords");
            if (records != null) {
                for (int i = 0; i < records.length(); i++) {
                    JSONObject ro = records.optJSONObject(i);
                    if (ro != null) m.batchRecords.add(BatchRecord.fromJson(ro));
                }
            }
        } catch (Exception ignored) {
            return new Metrics();
        }
        return m;
    }
}
