package com.myanimeworld.app.sync;

import com.myanimeworld.app.FeatureFlags;
import com.myanimeworld.app.Models;
import com.myanimeworld.app.Source;
import com.myanimeworld.app.episode.CanonicalEpisodeService;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.models.TitleCodec;
import com.myanimeworld.app.progress.CanonicalProgress;
import com.myanimeworld.app.progress.UnifiedProgressService;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Orchestrates canonical progress synchronization (Stage II.3).
 *
 * UnifiedProgressService remains the only writer of canonical aggregation.
 * This class adds title-wide startup synchronization and a player entry point.
 * It never transfers positionMs/durationMs between source bindings and never
 * resolves a watched conflict by choosing a source silently.
 */
public final class ProgressSynchronizer {
    private static final Object LOCK = new Object();

    private final StorageManager sm;
    private final UnifiedProgressService progress;

    public ProgressSynchronizer(StorageManager sm) {
        if (sm == null) throw new IllegalArgumentException("storage manager is required");
        this.sm = sm;
        this.progress = new UnifiedProgressService(sm);
    }

    public ProgressSynchronizer(PrefStore store) {
        this(new StorageManager(store));
    }

    public static final class Result {
        public boolean success = true;
        public boolean skipped = false;
        public boolean changed = false;
        public int titlesSynchronized = 0;
        public int titlesFailed = 0;
        public final List<String> warnings = new ArrayList<String>();
        public final List<String> errors = new ArrayList<String>();
    }

    public static final class PlayerResult {
        public boolean found = false;
        public boolean unmapped = false;
        public boolean changed = false;
        public String titleId = "";
        public String episodeId = "";
        public String sourceEntryId = "";
        public CanonicalProgress canonical;
        public String error = "";
        public final List<String> warnings = new ArrayList<String>();
    }

    /** Synchronize every committed title. Safe to call from App.onCreate. */
    public static Result start(PrefStore store) {
        if (store == null) {
            Result out = new Result();
            out.success = false;
            out.errors.add("null store");
            return out;
        }
        synchronized (LOCK) {
            try {
                return new ProgressSynchronizer(store).synchronizeAllInternal();
            } catch (Exception e) {
                Result out = new Result();
                out.success = false;
                out.errors.add(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                return out;
            }
        }
    }

    /** Player entry point used by PlayerActivity; failures are reported, not thrown to UI. */
    public static PlayerResult syncPlayer(PrefStore store, Models.Anime anime, String sid) {
        PlayerResult out = new PlayerResult();
        if (store == null || anime == null) {
            out.unmapped = true;
            out.error = "store and anime are required";
            return out;
        }
        synchronized (LOCK) {
            try {
                return new ProgressSynchronizer(store).synchronizePlayerInternal(anime, sid);
            } catch (Exception e) {
                out.unmapped = true;
                out.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                return out;
            }
        }
    }

    /** Resolve a watched conflict by canonical title/episode IDs after an explicit UI choice. */
    public static UnifiedProgressService.SyncResult resolveWatchedConflict(
            PrefStore store, String titleId, String episodeId, boolean watched) throws Exception {
        if (store == null || titleId == null || episodeId == null) {
            throw new IllegalArgumentException("store, titleId and episodeId are required");
        }
        synchronized (LOCK) {
            ProgressSynchronizer synchronizer = new ProgressSynchronizer(store);
            if (!synchronizer.sm.isActive()
                    || !FeatureFlags.isEnabled(store, FeatureFlags.NEW_MODEL, FeatureFlags.NEW_MODEL_DEFAULT)) {
                throw new IllegalStateException("new model is not active");
            }
            for (AnimeTitle title : synchronizer.loadTitles()) {
                if (titleId.equals(title.id)) {
                    return synchronizer.progress.resolveWatchedConflict(title, episodeId, watched);
                }
            }
            throw new IllegalArgumentException("canonical title not found: " + titleId);
        }
    }

    /** Synchronize one title through the II.2 service. */
    public UnifiedProgressService.SyncResult synchronize(AnimeTitle title) throws Exception {
        if (title == null) throw new IllegalArgumentException("title is required");
        synchronized (LOCK) {
            return progress.synchronize(title);
        }
    }

    /** Synchronize all titles, isolating a malformed title from the others. */
    public Result synchronizeAll() {
        synchronized (LOCK) {
            try {
                return synchronizeAllInternal();
            } catch (Exception e) {
                Result out = new Result();
                out.success = false;
                out.errors.add(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                return out;
            }
        }
    }

    /** Synchronize the current player source and return its effective canonical progress. */
    public PlayerResult synchronizePlayer(Models.Anime anime, String sid) throws Exception {
        if (anime == null) throw new IllegalArgumentException("anime is required");
        synchronized (LOCK) {
            return synchronizePlayerInternal(anime, sid);
        }
    }

    private Result synchronizeAllInternal() {
        Result out = new Result();
        if (!sm.isActive()) {
            out.skipped = true;
            out.warnings.add("new structure is not COMMITTED; synchronization skipped");
            return out;
        }
        if (!FeatureFlags.isEnabled(sm.store(), FeatureFlags.NEW_MODEL, FeatureFlags.NEW_MODEL_DEFAULT)) {
            out.skipped = true;
            out.warnings.add("new model feature flag is disabled; synchronization skipped");
            return out;
        }
        JSONObject titlesJson = sm.readTitles();
        if (titlesJson == null) return out;
        JSONArray titles = titlesJson.optJSONArray("titles");
        if (titles == null) return out;
        List<AnimeTitle> titleList = new ArrayList<AnimeTitle>();
        for (int i = 0; i < titles.length(); i++) {
            try {
                titleList.add(TitleCodec.decode(titles.getJSONObject(i)));
            } catch (Exception e) {
                out.titlesFailed++;
                out.success = false;
                out.errors.add("title " + i + ": "
                        + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        }
        try {
            List<UnifiedProgressService.SyncResult> syncResults = progress.synchronizeAll(titleList);
            for (UnifiedProgressService.SyncResult sync : syncResults) {
                out.titlesSynchronized++;
                out.changed = out.changed || sync.changed;
                out.warnings.addAll(sync.warnings);
                out.warnings.addAll(sync.conflicts);
            }
        } catch (Exception e) {
            out.success = false;
            out.errors.add("batch sync failed: "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        return out;
    }

    private PlayerResult synchronizePlayerInternal(Models.Anime anime, String sid) throws Exception {
        PlayerResult out = new PlayerResult();
        if (!sm.isActive()) {
            out.unmapped = true;
            out.warnings.add("new structure is not COMMITTED; player synchronization skipped");
            return out;
        }
        if (!FeatureFlags.isEnabled(sm.store(), FeatureFlags.NEW_MODEL, FeatureFlags.NEW_MODEL_DEFAULT)) {
            out.unmapped = true;
            out.warnings.add("new model feature flag is disabled; player synchronization skipped");
            return out;
        }
        List<AnimeTitle> titles = loadTitles();
        AnimeTitle title = findTitle(titles, anime);
        if (title == null) {
            out.unmapped = true;
            out.warnings.add("canonical title not found for player URL");
            return out;
        }
        out.found = true;
        out.titleId = title.id;
        AnimeSourceEntry entry = findSourceEntry(title, anime);
        if (entry == null || sid == null || sid.isEmpty()) {
            out.unmapped = true;
            out.warnings.add("source entry or episode sid is not resolved");
            return out;
        }
        AnimeEpisode episode = CanonicalEpisodeService.findCanonical(title, entry.id, sid);
        if (episode == null) {
            out.unmapped = true;
            out.sourceEntryId = entry.id;
            out.warnings.add("episode mapping is not confirmed");
            return out;
        }
        out.episodeId = episode.id;
        out.sourceEntryId = entry.id;
        UnifiedProgressService.SyncResult sync = progress.synchronize(title);
        out.changed = sync.changed;
        out.warnings.addAll(sync.warnings);
        out.warnings.addAll(sync.conflicts);
        out.canonical = progress.readAggregated(title, episode.id);
        return out;
    }

    private List<AnimeTitle> loadTitles() throws Exception {
        List<AnimeTitle> out = new ArrayList<AnimeTitle>();
        JSONObject root = sm.readTitles();
        if (root == null) return out;
        JSONArray titles = root.optJSONArray("titles");
        if (titles == null) return out;
        for (int i = 0; i < titles.length(); i++) out.add(TitleCodec.decode(titles.getJSONObject(i)));
        return out;
    }

    private static AnimeTitle findTitle(List<AnimeTitle> titles, Models.Anime anime) {
        if (anime == null || anime.url == null || anime.url.isEmpty()) return null;
        String source = sourceOf(anime);
        String deterministic = ModelIds.legacyTitleId(source, anime.url);
        AnimeTitle ambiguous = null;
        for (AnimeTitle title : titles) {
            if (deterministic.equals(title.id)) return title;
            for (AnimeSourceEntry entry : title.sourceEntries) {
                if (anime.url.equals(entry.url)) {
                    if (ambiguous != null && ambiguous != title) return null;
                    ambiguous = title;
                }
            }
        }
        if (ambiguous != null) return ambiguous;
        for (AnimeTitle title : titles) if (deterministic.equals(title.id)) return title;
        return null;
    }

    private static AnimeSourceEntry findSourceEntry(AnimeTitle title, Models.Anime anime) {
        List<AnimeSourceEntry> exact = new ArrayList<AnimeSourceEntry>();
        for (AnimeSourceEntry entry : title.sourceEntries) {
            if (anime.url != null && anime.url.equals(entry.url)) exact.add(entry);
        }
        if (exact.size() == 1) return exact.get(0);
        if (exact.size() > 1) {
            String season = anime.season == null ? "" : anime.season;
            String seasonId = ModelIds.seasonId(title.id, season);
            AnimeSourceEntry selected = null;
            for (AnimeSourceEntry entry : exact) {
                if (seasonId.equals(entry.seasonId) || season.equals(entry.sectionKey)) {
                    if (selected != null) return null;
                    selected = entry;
                }
            }
            return selected;
        }
        String source = sourceOf(anime);
        AnimeSourceEntry selected = null;
        for (AnimeSourceEntry entry : title.sourceEntries) {
            if (!source.equals(entry.source)) continue;
            if (selected != null) return null; // do not guess between season blocks
            selected = entry;
        }
        return selected;
    }

    private static String sourceOf(Models.Anime anime) {
        return anime.source == null || anime.source.isEmpty()
                ? Source.idForUrl(anime.url) : anime.source;
    }
}
