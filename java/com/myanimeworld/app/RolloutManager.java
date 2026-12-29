package com.myanimeworld.app;

import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.LegacyReadCodec;
import com.myanimeworld.app.models.ModelValidator;
import com.myanimeworld.app.models.TitleCodec;
import com.myanimeworld.app.models.TitleUserState;
import com.myanimeworld.app.models.UserStateCodec;
import com.myanimeworld.app.storage.MigrationManager;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rollout orchestration (ЭТАП I.8).
 *
 * MigrationManager I.2 не изменён. Для staged migration он запускается на
 * isolated PrefStore-view с legacy arrays, отфильтрованными по batch. Results
 * собираются в accumulator, final graph валидируется и фиксируется одним
 * StorageManager.commitMigration (atomic visibility, как в I.2).
 */
public final class RolloutManager {
    public static final String KEY_ROLLOUT_STATE = "rollout_state_v1";
    public static final int DEFAULT_BATCH_SIZE = 50;
    private static final String INVALID_GROUP = "\u0000invalid";
    private static final Object LOCK = new Object();
    private static boolean running = false;

    private RolloutManager() {}

    public static final class RolloutResult {
        public boolean success = false;
        public boolean skipped = false;
        public boolean alreadyCommitted = false;
        public String status = "";
        public String state = StorageManager.STATE_NONE;
        public String error = "";
        public int batchesCompleted = 0;
        public int totalBatches = 0;
        public int titlesCount = 0;
        public int episodeStatesCount = 0;
        public final List<String> warnings = new ArrayList<String>();
    }

    public static RolloutResult start(PrefStore store) {
        return start(store, DEFAULT_BATCH_SIZE);
    }

    /** Synchronous entry point; useful for first-launch single-writer migration and tests. */
    public static RolloutResult start(PrefStore store, int batchSize) {
        if (store == null) return result(false, "FAILED", "null store", 0, 0, 0, 0);
        synchronized (LOCK) {
            if (running) return result(false, "RUNNING", "rollout already running", 0, 0, 0, 0);
            running = true;
        }
        try {
            return startInternal(store, batchSize);
        } finally {
            synchronized (LOCK) { running = false; }
        }
    }

    /** Background entry point for callers that explicitly accept concurrent legacy writers. */
    public static void startAsync(final PrefStore store) {
        startAsync(store, DEFAULT_BATCH_SIZE);
    }

    public static void startAsync(final PrefStore store, final int batchSize) {
        Thread t = new Thread(new Runnable() {
            @Override public void run() { start(store, batchSize); }
        }, "maw-rollout");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Rollback: first project canonical user state back to legacy arrays, then
     * disable the runtime flag. Canonical keys are retained for re-enable.
     */
    public static RolloutResult rollback(PrefStore store) {
        if (store == null) return result(false, "FAILED", "null store", 0, 0, 0, 0);
        synchronized (LOCK) {
            if (running) return result(false, "RUNNING", "rollout already running", 0, 0, 0, 0);
            running = true;
        }
        try {
            MigrationMonitor monitor = new MigrationMonitor(store);
            if (!LegacyRollback.syncToLegacy(store)) {
                String error = "legacy projection failed";
                writeState(store, "FAILED", 0, 0, error, 0, 0);
                RolloutResult failed = result(false, "FAILED", error, 0, 0, 0, 0);
                failed.state = new StorageManager(store).getMigrationState();
                return failed;
            }
            boolean ok = FeatureFlags.setEnabled(store, FeatureFlags.NEW_MODEL, false);
            if (ok) monitor.rollback();
            String status = ok ? "ROLLED_BACK" : "FAILED";
            String error = ok ? "" : "feature flag commit failed";
            writeState(store, status, 0, 0, error, 0, 0);
            RolloutResult r = result(ok, status, error, 0, 0, 0, 0);
            r.state = new StorageManager(store).getMigrationState();
            return r;
        } finally {
            synchronized (LOCK) { running = false; }
        }
    }

    public static JSONObject rolloutState(PrefStore store) {
        if (store == null) return new JSONObject();
        try {
            String raw = store.getString(KEY_ROLLOUT_STATE, null);
            return raw == null || raw.isEmpty() ? new JSONObject() : new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static RolloutResult startInternal(PrefStore store, int batchSize) {
        if (!FeatureFlags.isEnabled(store, FeatureFlags.NEW_MODEL, FeatureFlags.NEW_MODEL_DEFAULT)) {
            writeState(store, "SKIPPED", 0, 0, "new model flag disabled", 0, 0);
            RolloutResult skipped = result(true, "SKIPPED", "", 0, 0, 0, 0);
            skipped.skipped = true;
            skipped.state = StorageManager.STATE_NONE;
            return skipped;
        }

        StorageManager sm = new StorageManager(store);
        if (sm.isCommitted()) {
            writeState(store, "COMPLETED", 0, 0, "", 0, 0);
            RolloutResult r = result(true, "COMPLETED", "", 0, 0, 0, 0);
            r.alreadyCommitted = true;
            r.state = StorageManager.STATE_COMMITTED;
            return r;
        }

        MigrationMonitor monitor = new MigrationMonitor(store);
        long runStarted = System.currentTimeMillis();
        final List<Batch> batches;
        try {
            batches = planBatches(store, batchSize);
        } catch (Exception planError) {
            // Preserve the original I.2 behavior for malformed legacy input.
            monitor.runStarted(0);
            MigrationManager.MigrationResult legacy = MigrationManager.migrate(store);
            long duration = System.currentTimeMillis() - runStarted;
            if (legacy.success) {
                monitor.runSucceeded(duration);
                writeState(store, "COMPLETED", 1, 1, "", legacy.titlesCount, legacy.episodeStatesCount);
                return legacyResult(legacy, true);
            }
            monitor.runFailed(legacy.error, duration);
            writeState(store, "FAILED", 0, 1, legacy.error, 0, 0);
            return legacyResult(legacy, false);
        }

        monitor.runStarted(batches.size());
        int completed = 0;
        Accumulator acc = null;
        try {
            acc = new Accumulator();
            for (int i = 0; i < batches.size(); i++) {
                Batch batch = batches.get(i);
                long batchStarted = System.currentTimeMillis();
                BatchPrefStore overlay = new BatchPrefStore(store, batch);
                MigrationManager.MigrationResult br = MigrationManager.migrate(overlay);
                long batchDuration = System.currentTimeMillis() - batchStarted;
                if (!br.success) {
                    String error = br.error == null || br.error.isEmpty()
                            ? "batch migration failed" : br.error;
                    monitor.batchFailed(i + 1, batches.size(), error, batchDuration);
                    return fail(store, monitor, runStarted, completed, batches.size(), error, 0, 0);
                }
                try {
                    JSONObject bt = new JSONObject(overlay.getString(StorageManager.KEY_TITLES, null));
                    JSONObject bp = new JSONObject(overlay.getString(StorageManager.KEY_PROGRESS, null));
                    JSONObject bm = new JSONObject(overlay.getString(StorageManager.KEY_LEGACY_MAP, null));
                    acc.add(bt, bp, bm);
                } catch (Exception mergeError) {
                    String error = "batch result invalid: " + mergeError.getMessage();
                    monitor.batchFailed(i + 1, batches.size(), error, batchDuration);
                    return fail(store, monitor, runStarted, completed, batches.size(), error, 0, 0);
                }
                completed++;
                monitor.batchSucceeded(i + 1, batches.size(), br.titlesCount,
                        br.episodeStatesCount, batchDuration);
                writeState(store, "RUNNING", completed, batches.size(), "",
                        acc.titleCount(), acc.episodeCount());
            }
            acc.validate();
        } catch (Exception e) {
            String error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return fail(store, monitor, runStarted, completed, batches.size(), error,
                    acc == null ? 0 : acc.titleCount(), acc == null ? 0 : acc.episodeCount());
        }

        final boolean committed;
        try {
            committed = sm.commitMigration(acc.titles, acc.progress, acc.legacyMap);
        } catch (Exception e) {
            return fail(store, monitor, runStarted, completed, batches.size(),
                    "atomic commit failed: " + e.getMessage(), acc.titleCount(), acc.episodeCount());
        }
        if (!committed) {
            return fail(store, monitor, runStarted, completed, batches.size(),
                    "atomic commit failed", acc.titleCount(), acc.episodeCount());
        }

        long duration = System.currentTimeMillis() - runStarted;
        monitor.runSucceeded(duration);
        writeState(store, "COMPLETED", completed, batches.size(), "",
                acc.titleCount(), acc.episodeCount());
        RolloutResult r = result(true, "COMPLETED", "", completed, batches.size(),
                acc.titleCount(), acc.episodeCount());
        r.state = StorageManager.STATE_COMMITTED;
        return r;
    }

    private static RolloutResult fail(PrefStore store, MigrationMonitor monitor, long runStarted,
                                      int completed, int total, String error, int titles, int episodes) {
        monitor.runFailed(error, System.currentTimeMillis() - runStarted);
        writeState(store, "FAILED", completed, total, error, titles, episodes);
        RolloutResult r = result(false, "FAILED", error, completed, total, titles, episodes);
        r.state = StorageManager.STATE_FAILED;
        return r;
    }

    private static RolloutResult legacyResult(MigrationManager.MigrationResult legacy, boolean success) {
        RolloutResult r = result(success, success ? "COMPLETED" : "FAILED", legacy.error,
                success ? 1 : 0, 1, legacy.titlesCount, legacy.episodeStatesCount);
        r.alreadyCommitted = legacy.alreadyCommitted;
        r.state = legacy.state;
        r.warnings.addAll(legacy.warnings);
        return r;
    }

    private static RolloutResult result(boolean success, String status, String error,
                                        int completed, int total, int titles, int episodes) {
        RolloutResult r = new RolloutResult();
        r.success = success;
        r.status = status;
        r.error = error == null ? "" : error;
        r.batchesCompleted = completed;
        r.totalBatches = total;
        r.titlesCount = titles;
        r.episodeStatesCount = episodes;
        return r;
    }

    private static void writeState(PrefStore store, String status, int completed, int total,
                                   String error, int titles, int episodes) {
        try {
            JSONObject o = new JSONObject();
            o.put("schema", 1);
            o.put("status", status);
            o.put("currentBatch", completed);
            o.put("totalBatches", total);
            o.put("startedTs", System.currentTimeMillis());
            o.put("updatedTs", System.currentTimeMillis());
            o.put("error", error == null ? "" : error);
            o.put("titlesCount", titles);
            o.put("episodeStatesCount", episodes);
            store.edit().putString(KEY_ROLLOUT_STATE, o.toString()).apply();
        } catch (Exception ignored) {
            // rollout state is diagnostic, not the migration commit
        }
    }

    // ---------------------------------------------------------- batch planning

    private static final class Batch {
        final Set<String> groups;
        JSONArray favorites = new JSONArray();
        JSONArray history = new JSONArray();
        JSONArray library = new JSONArray();
        JSONArray downloads = new JSONArray();
        JSONArray notifyMuted = new JSONArray();
        Batch(Set<String> groups) { this.groups = groups; }
    }

    private static List<Batch> planBatches(PrefStore store, int requestedSize) throws Exception {
        int size = requestedSize > 0 ? requestedSize : DEFAULT_BATCH_SIZE;
        JSONArray favorites = readArray(store, "favorites");
        JSONArray history = readArray(store, "history");
        JSONArray library = readArray(store, "library_v1");
        JSONArray downloads = readArray(store, "downloads");
        JSONArray muted = readArray(store, "notify_muted_urls");

        LinkedHashMap<String, Boolean> groups = new LinkedHashMap<String, Boolean>();
        collectGroups(library, groups);
        collectGroups(favorites, groups);
        collectGroups(history, groups);
        if (groups.isEmpty()) groups.put(INVALID_GROUP, Boolean.TRUE);

        List<String> keys = new ArrayList<String>(groups.keySet());
        List<Batch> batches = new ArrayList<Batch>();
        for (int from = 0; from < keys.size(); from += size) {
            int to = Math.min(keys.size(), from + size);
            batches.add(new Batch(new HashSet<String>(keys.subList(from, to))));
        }
        for (Batch batch : batches) {
            batch.favorites = filter(favorites, batch.groups);
            batch.history = filter(history, batch.groups);
            batch.library = filter(library, batch.groups);
        }
        // Downloads and global mute list are built once, in the last batch.
        Batch last = batches.get(batches.size() - 1);
        last.downloads = downloads;
        last.notifyMuted = muted;
        return batches;
    }

    private static void collectGroups(JSONArray array, Map<String, Boolean> groups) {
        for (int i = 0; i < array.length(); i++) {
            Object value = array.opt(i);
            groups.put(value instanceof JSONObject
                    ? groupKey((JSONObject) value) : INVALID_GROUP, Boolean.TRUE);
        }
    }

    private static String groupKey(JSONObject object) {
        if (object == null || object.optString("url", "").isEmpty()) return INVALID_GROUP;
        return LegacyReadCodec.legacyTitleId(object);
    }

    private static JSONArray filter(JSONArray array, Set<String> groups) {
        JSONArray out = new JSONArray();
        for (int i = 0; i < array.length(); i++) {
            Object value = array.opt(i);
            String key = value instanceof JSONObject
                    ? groupKey((JSONObject) value) : INVALID_GROUP;
            if (groups.contains(key)) out.put(value);
        }
        return out;
    }

    private static JSONArray readArray(PrefStore store, String key) throws Exception {
        String raw = store.getString(key, null);
        if (raw == null || raw.isEmpty()) return new JSONArray();
        return new JSONArray(raw);
    }

    // ---------------------------------------------------------- isolated PrefStore view

    /** MigrationManager writes only to this overlay; the real store is never a batch writer. */
    private static final class BatchPrefStore implements PrefStore {
        private final PrefStore delegate;
        private final Batch batch;
        private final Map<String, Object> values = new LinkedHashMap<String, Object>();
        private final Set<String> newKeys = new HashSet<String>(Arrays.asList(
                StorageManager.KEY_TITLES, StorageManager.KEY_PROGRESS,
                StorageManager.KEY_LEGACY_MAP, StorageManager.KEY_MIGRATION_STATE));

        BatchPrefStore(PrefStore delegate, Batch batch) {
            this.delegate = delegate;
            this.batch = batch;
        }

        private boolean isNew(String key) { return newKeys.contains(key); }

        private JSONArray legacyArray(String key) {
            if ("favorites".equals(key)) return batch.favorites;
            if ("history".equals(key)) return batch.history;
            if ("library_v1".equals(key)) return batch.library;
            if ("downloads".equals(key)) return batch.downloads;
            if ("notify_muted_urls".equals(key)) return batch.notifyMuted;
            return null;
        }

        @Override public String getString(String key, String def) {
            JSONArray legacy = legacyArray(key);
            if (legacy != null) return legacy.toString();
            if (isNew(key)) {
                Object value = values.get(key);
                return value instanceof String ? (String) value : def;
            }
            return delegate.getString(key, def);
        }

        @Override public long getLong(String key, long def) {
            if (isNew(key)) {
                Object value = values.get(key);
                return value instanceof Number ? ((Number) value).longValue() : def;
            }
            return delegate.getLong(key, def);
        }

        @Override public boolean getBoolean(String key, boolean def) {
            if (isNew(key)) {
                Object value = values.get(key);
                return value instanceof Boolean ? (Boolean) value : def;
            }
            return delegate.getBoolean(key, def);
        }

        @Override public boolean contains(String key) {
            if (isNew(key)) return values.containsKey(key);
            if (legacyArray(key) != null) return true;
            return delegate.contains(key);
        }

        @Override public Editor edit() {
            return new Editor() {
                private final Map<String, Object> pending = new LinkedHashMap<String, Object>();
                @Override public Editor putString(String key, String value) { pending.put(key, value); return this; }
                @Override public Editor putLong(String key, long value) { pending.put(key, value); return this; }
                @Override public Editor putBoolean(String key, boolean value) { pending.put(key, value); return this; }
                @Override public Editor remove(String key) { pending.put(key, null); return this; }
                @Override public void apply() { applyPending(); }
                @Override public boolean commit() { applyPending(); return true; }
                private void applyPending() {
                    for (Map.Entry<String, Object> e : pending.entrySet()) {
                        if (e.getValue() == null) values.remove(e.getKey());
                        else values.put(e.getKey(), e.getValue());
                    }
                }
            };
        }
    }

    // ---------------------------------------------------------- accumulator / final validation

    private static final class Accumulator {
        JSONObject titles;
        JSONObject progress;
        JSONObject legacyMap;
        private final Set<String> titleIds = new HashSet<String>();
        private final Set<String> titleStateIds = new HashSet<String>();
        private final Set<String> episodeBindings = new HashSet<String>();

        Accumulator() throws Exception {
            titles = new JSONObject();
            titles.put("schema", 1);
            titles.put("titles", new JSONArray());
            titles.put("aliasMap", new JSONObject());
            progress = new JSONObject();
            progress.put("schema", 1);
            progress.put("titleStates", new JSONArray());
            progress.put("episodeStates", new JSONArray());
            legacyMap = new JSONObject();
            legacyMap.put("schema", 1);
            legacyMap.put("byLegacyUrl", new JSONObject());
            legacyMap.put("byLegacyKey", new JSONObject());
            legacyMap.put("mergedAliases", new JSONObject());
            legacyMap.put("notifyMutedUrls", new JSONArray());
        }

        int titleCount() { return titles.optJSONArray("titles").length(); }
        int episodeCount() { return progress.optJSONArray("episodeStates").length(); }

        void add(JSONObject bt, JSONObject bp, JSONObject bm) throws Exception {
            appendTitles(bt.getJSONArray("titles"));
            mergeStringMap(titles, "aliasMap", bt.optJSONObject("aliasMap"));
            appendTitleStates(bp.getJSONArray("titleStates"));
            appendEpisodeStates(bp.getJSONArray("episodeStates"));
            mergeStringMap(legacyMap, "byLegacyUrl", bm.optJSONObject("byLegacyUrl"));
            mergeStringMap(legacyMap, "byLegacyKey", bm.optJSONObject("byLegacyKey"));
            mergeAliasesInstance(bm.optJSONObject("mergedAliases"));
            mergeArray(legacyMap, "notifyMutedUrls", bm.optJSONArray("notifyMutedUrls"));
        }

        private void appendTitles(JSONArray array) throws Exception {
            for (int i = 0; i < array.length(); i++) {
                JSONObject encoded = array.getJSONObject(i);
                JSONObject body = encoded.optJSONObject("title");
                String id = body == null ? "" : body.optString("id", "");
                if (id.isEmpty()) throw new Exception("batch title without id");
                if (!titleIds.add(id)) throw new Exception("duplicate title across batches: " + id);
                titles.getJSONArray("titles").put(encoded);
            }
        }

        private void appendTitleStates(JSONArray array) throws Exception {
            for (int i = 0; i < array.length(); i++) {
                JSONObject encoded = array.getJSONObject(i);
                JSONObject body = encoded.optJSONObject("state");
                String id = body == null ? "" : body.optString("titleId", "");
                if (id.isEmpty()) throw new Exception("titleState without titleId");
                if (!titleStateIds.add(id)) throw new Exception("duplicate titleState across batches: " + id);
                progress.getJSONArray("titleStates").put(encoded);
            }
        }

        private void appendEpisodeStates(JSONArray array) throws Exception {
            for (int i = 0; i < array.length(); i++) {
                JSONObject encoded = array.getJSONObject(i);
                JSONObject body = encoded.optJSONObject("state");
                if (body == null) throw new Exception("episodeState without state");
                String binding = body.optString("episodeId", "") + "\u0001"
                        + body.optString("sourceEntryId", "") + "\u0001" + body.optString("sid", "");
                if (!episodeBindings.add(binding)) throw new Exception("duplicate episode state across batches");
                progress.getJSONArray("episodeStates").put(encoded);
            }
        }

        private static void mergeStringMap(JSONObject target, String field, JSONObject incoming) throws Exception {
            if (incoming == null) return;
            JSONObject dest = target.optJSONObject(field);
            if (dest == null) { dest = new JSONObject(); target.put(field, dest); }
            java.util.Iterator<String> keys = incoming.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = incoming.get(key);
                if (dest.has(key) && !String.valueOf(dest.get(key)).equals(String.valueOf(value))) {
                    throw new Exception("conflicting legacy mapping: " + field + "/" + key);
                }
                dest.put(key, value);
            }
        }

        private void mergeAliasesInstance(JSONObject incoming) throws Exception {
            if (incoming == null) return;
            JSONObject dest = legacyMap.optJSONObject("mergedAliases");
            if (dest == null) { dest = new JSONObject(); legacyMap.put("mergedAliases", dest); }
            java.util.Iterator<String> keys = incoming.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONArray source = incoming.optJSONArray(key);
                if (source == null) throw new Exception("invalid mergedAliases entry");
                JSONArray target = dest.optJSONArray(key);
                if (target == null) { target = new JSONArray(); dest.put(key, target); }
                for (int i = 0; i < source.length(); i++) {
                    String value = source.optString(i, "");
                    boolean found = false;
                    for (int j = 0; j < target.length(); j++) {
                        if (value.equals(target.optString(j, ""))) { found = true; break; }
                    }
                    if (!found) target.put(value);
                }
            }
        }

        private static void mergeArray(JSONObject target, String field, JSONArray incoming) throws Exception {
            if (incoming == null) return;
            JSONArray dest = target.optJSONArray(field);
            if (dest == null) { dest = new JSONArray(); target.put(field, dest); }
            for (int i = 0; i < incoming.length(); i++) {
                Object value = incoming.opt(i);
                boolean found = false;
                for (int j = 0; j < dest.length(); j++) {
                    if (String.valueOf(dest.opt(j)).equals(String.valueOf(value))) { found = true; break; }
                }
                if (!found) dest.put(value);
            }
        }

        void validate() throws Exception {
            Set<String> validTitleIds = new HashSet<String>();
            Set<String> sourceEntryIds = new HashSet<String>();
            JSONArray ta = titles.getJSONArray("titles");
            for (int i = 0; i < ta.length(); i++) {
                AnimeTitle t = TitleCodec.decode(ta.getJSONObject(i));
                List<String> errors = ModelValidator.validateTitle(t);
                if (!errors.isEmpty()) throw new Exception("final title validation failed: " + errors);
                validTitleIds.add(t.id);
                for (AnimeSourceEntry se : t.sourceEntries) sourceEntryIds.add(se.id);
            }
            JSONArray ts = progress.getJSONArray("titleStates");
            for (int i = 0; i < ts.length(); i++) {
                TitleUserState st = UserStateCodec.decodeTitleUserStateWrapped(ts.getJSONObject(i));
                List<String> errors = ModelValidator.validateTitleUserState(st);
                if (!errors.isEmpty() || !validTitleIds.contains(st.titleId)) {
                    throw new Exception("final titleState validation failed: " + errors);
                }
            }
            JSONArray es = progress.getJSONArray("episodeStates");
            for (int i = 0; i < es.length(); i++) {
                EpisodeUserState state = UserStateCodec.decodeEpisodeUserState(es.getJSONObject(i));
                List<String> errors = ModelValidator.validateEpisodeUserState(state);
                if (!errors.isEmpty() || !sourceEntryIds.contains(state.sourceEntryId)) {
                    throw new Exception("final episodeState validation failed: " + errors);
                }
            }
        }
    }
}
