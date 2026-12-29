package com.myanimeworld.app.player;

import com.myanimeworld.app.FeatureFlags;
import com.myanimeworld.app.Models;
import com.myanimeworld.app.Source;
import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.episode.CanonicalEpisodeService;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.ModelIds;
import com.myanimeworld.app.models.TitleCodec;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.storage.StorageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java bridge between the legacy player and the canonical source-switching services.
 * It only reads committed canonical data. It never confirms a mapping or invents a snapshot.
 */
public final class PlayerIntegration {
    private PlayerIntegration() {}

    /** Immutable-by-convention input for one player source selection. */
    public static final class Context {
        public AnimeTitle title;
        public AnimeEpisode episode;
        public AnimeSourceEntry fromEntry;
        public String fromSid = "";
        public List<SourceTitleSnapshot> snapshots = new ArrayList<SourceTitleSnapshot>();
        public long timestampMs = 0;
    }

    /** Load a canonical title only when storage and the new-model flag are active. */
    public static AnimeTitle loadTitle(PrefStore store, String url, String source) {
        if (store == null || url == null || url.isEmpty()) return null;
        StorageManager sm = new StorageManager(store);
        if (!sm.isActive()
                || !FeatureFlags.isEnabled(store, FeatureFlags.NEW_MODEL, FeatureFlags.NEW_MODEL_DEFAULT)) {
            return null;
        }
        JSONObject root = sm.readTitles();
        if (root == null) return null;
        JSONArray titles = root.optJSONArray("titles");
        if (titles == null) return null;
        String src = source == null || source.isEmpty() ? Source.idForUrl(url) : source;
        String deterministic = ModelIds.legacyTitleId(src, url);
        AnimeTitle match = null;
        for (int i = 0; i < titles.length(); i++) {
            AnimeTitle candidate;
            try {
                candidate = TitleCodec.decode(titles.getJSONObject(i));
            } catch (Exception ignored) {
                continue;
            }
            if (deterministic.equals(candidate.id)) return candidate;
            for (AnimeSourceEntry entry : candidate.sourceEntries) {
                if (entry == null || !sameUrl(entry.url, url, src)) continue;
                if (match != null && match != candidate) return null; // ambiguous canonical title
                match = candidate;
            }
        }
        return match;
    }

    /** Resolve the current source entry without guessing between season blocks. */
    public static AnimeSourceEntry findSourceEntry(AnimeTitle title, String url, String source,
                                                   String season) {
        if (title == null || url == null) return null;
        String src = source == null || source.isEmpty() ? Source.idForUrl(url) : source;
        List<AnimeSourceEntry> exact = new ArrayList<AnimeSourceEntry>();
        for (AnimeSourceEntry entry : title.sourceEntries) {
            if (entry != null && sameUrl(entry.url, url, src)) exact.add(entry);
        }
        List<AnimeSourceEntry> candidates = exact;
        if (candidates.size() > 1) candidates = filterSource(candidates, src);
        if (candidates.size() > 1 && season != null && !season.isEmpty()) {
            candidates = filterSeason(title, candidates, season);
        }
        if (candidates.size() == 1) return candidates.get(0);
        if (!exact.isEmpty()) return null;

        List<AnimeSourceEntry> bySource = filterSource(title.sourceEntries, src);
        if (bySource.size() > 1 && season != null && !season.isEmpty()) {
            bySource = filterSeason(title, bySource, season);
        }
        return bySource.size() == 1 ? bySource.get(0) : null;
    }

    /** Current episode is available to the resolver only through a confirmed ref. */
    public static AnimeEpisode findEpisode(AnimeTitle title, AnimeSourceEntry entry, String sid) {
        if (title == null || entry == null || sid == null || sid.isEmpty()) return null;
        return CanonicalEpisodeService.findCanonical(title, entry.id, sid);
    }

    /** Resolve all cached playback options; no network or mapping decision is made here. */
    public static List<PlaybackOption> options(Context context) {
        if (context == null || context.title == null || context.episode == null) {
            return new ArrayList<PlaybackOption>();
        }
        return PlaybackOptionResolver.resolve(context.title, context.episode, context.snapshots);
    }

    /** Delegate one selected option to the Stage III.2 service with an explicit timestamp. */
    public static SourceSwitchResult switchSource(SourceSwitchService service, Context context,
                                                   PlaybackOption target) {
        SourceSwitchResult out = new SourceSwitchResult();
        if (service == null || context == null || context.title == null || context.episode == null
                || context.fromEntry == null || target == null) {
            out.error = SourceSwitchService.ERROR_INVALID_REQUEST;
            return out;
        }
        out.titleId = value(context.title.id);
        out.canonicalEpisodeId = value(context.episode.id);
        out.fromSourceEntryId = value(context.fromEntry.id);
        out.toSourceEntryId = value(target.sourceEntryId);
        SourceSwitchService.Request request = new SourceSwitchService.Request();
        request.title = context.title;
        request.episode = context.episode;
        request.snapshots = context.snapshots;
        request.fromSourceEntryId = context.fromEntry.id;
        request.fromSid = value(context.fromSid);
        request.toSourceEntryId = target.sourceEntryId;
        request.toPlayerKey = value(target.playerKey);
        request.timestampMs = context.timestampMs;
        return service.switchSource(request);
    }

    /** Watched is taken only from an existing state with the same per-source binding. */
    public static boolean watchedFromSourceStates(Iterable<EpisodeUserState> states,
                                                  String sourceEntryId, String sid) {
        if (states == null || sourceEntryId == null || sid == null) return false;
        boolean found = false;
        boolean watched = false;
        for (EpisodeUserState state : states) {
            if (state == null || !sourceEntryId.equals(state.sourceEntryId) || !sid.equals(state.sid)) {
                continue;
            }
            // Duplicate bindings are merged conservatively; canonical projection is never consulted.
            watched = !found ? state.watched : (watched || state.watched);
            found = true;
        }
        return watched;
    }

    /** Legacy episodeList index, never the source snapshot index. */
    public static int legacyEpisodeIndex(Models.TitleInfo info, String sid) {
        return info == null ? -1 : info.episodeIndexBySid(sid);
    }

    private static List<AnimeSourceEntry> filterSource(List<AnimeSourceEntry> input, String source) {
        List<AnimeSourceEntry> out = new ArrayList<AnimeSourceEntry>();
        for (AnimeSourceEntry entry : input) {
            if (entry != null && source.equals(entry.source)) out.add(entry);
        }
        return out;
    }

    private static List<AnimeSourceEntry> filterSeason(AnimeTitle title,
            List<AnimeSourceEntry> input, String season) {
        List<AnimeSourceEntry> out = new ArrayList<AnimeSourceEntry>();
        String seasonId = ModelIds.seasonId(title.id, season);
        for (AnimeSourceEntry entry : input) {
            if (entry != null && (seasonId.equals(entry.seasonId) || season.equals(entry.sectionKey))) {
                out.add(entry);
            }
        }
        return out;
    }

    private static boolean sameUrl(String a, String b, String source) {
        if (a == null || b == null) return false;
        if (a.equals(b)) return true;
        String base = Source.baseFor(source);
        return Source.resolve(base, a).equals(Source.resolve(base, b));
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
