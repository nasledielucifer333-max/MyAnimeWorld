package com.myanimeworld.app.player;

import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Deterministic playback-option resolver (Stage III.1).
 *
 * The resolver never performs network I/O and never creates a title/episode
 * mapping. A source episode is considered confirmed only when the canonical
 * AnimeEpisode contains an AnimeEpisodeRef for that sourceEntryId. Such refs
 * are the persisted representation of a confirmed EpisodeMatcher decision.
 *
 * Input snapshots are cached adapter results. Snapshot matching uses source,
 * sectionKey and, when available, sourceKey/URL. Ambiguous snapshots are
 * reported instead of being selected arbitrarily.
 *
 * Lookup order is exact sid, unique normalized label, then the confirmed
 * AnimeEpisodeRef.sourceIndex. Canonical episode.number is never used as an
 * index fallback, and an unconfirmed ref can never supply an index hint.
 */
public final class PlaybackOptionResolver {
    public static final String REASON_UNCONFIRMED_MAPPING = "UNCONFIRMED_MAPPING";
    public static final String REASON_AMBIGUOUS_MAPPING = "AMBIGUOUS_MAPPING";
    public static final String REASON_INVALID_SOURCE_ENTRY = "INVALID_SOURCE_ENTRY";
    public static final String REASON_SOURCE_UNAVAILABLE = "SOURCE_UNAVAILABLE";
    public static final String REASON_SNAPSHOT_NOT_CACHED = "SNAPSHOT_NOT_CACHED";
    public static final String REASON_AMBIGUOUS_SNAPSHOT = "AMBIGUOUS_SNAPSHOT";
    public static final String REASON_STALE_SNAPSHOT = "STALE_SNAPSHOT";
    public static final String REASON_EPISODE_NOT_FOUND = "EPISODE_NOT_FOUND";
    public static final String REASON_AMBIGUOUS_EPISODE = "AMBIGUOUS_EPISODE";
    public static final String REASON_INVALID_SOURCE_INDEX = "INVALID_SOURCE_INDEX";
    public static final String REASON_NO_CACHED_PLAYER = "NO_CACHED_PLAYER";
    public static final String REASON_PLAYER_BROKEN = "PLAYER_BROKEN";
    public static final String REASON_PLAYER_DATA_MISSING = "PLAYER_DATA_MISSING";

    private PlaybackOptionResolver() {}

    /** Resolve using cached snapshots and confirmed ref.sourceIndex metadata. */
    public static List<PlaybackOption> resolve(AnimeTitle title, AnimeEpisode episode,
                                                List<SourceTitleSnapshot> snapshots) {
        List<PlaybackOption> out = new ArrayList<PlaybackOption>();
        if (title == null || episode == null || title.sourceEntries == null) return out;
        for (AnimeSourceEntry entry : title.sourceEntries) {
            if (entry != null) resolveEntry(episode, entry, snapshots, out);
        }
        return out;
    }

    private static void resolveEntry(AnimeEpisode episode, AnimeSourceEntry entry,
                                     List<SourceTitleSnapshot> snapshots, List<PlaybackOption> out) {
        if (value(entry.id).isEmpty()) {
            out.add(unavailable(entry, null, REASON_INVALID_SOURCE_ENTRY));
            return;
        }
        List<AnimeEpisodeRef> refs = refsFor(episode, entry.id);
        List<AnimeEpisodeRef> confirmed = new ArrayList<AnimeEpisodeRef>();
        for (AnimeEpisodeRef ref : refs) {
            if (ref.confirmed) confirmed.add(ref);
        }
        if (confirmed.isEmpty()) {
            AnimeEpisodeRef placeholder = refs.isEmpty() ? null : refs.get(0);
            out.add(unavailable(entry, placeholder, REASON_UNCONFIRMED_MAPPING));
            return;
        }
        refs = confirmed;
        AnimeEpisodeRef ref = refs.get(0);
        for (int i = 1; i < refs.size(); i++) {
            if (!sameRef(ref, refs.get(i))) {
                out.add(unavailable(entry, ref, REASON_AMBIGUOUS_MAPPING));
                return;
            }
        }
        if (!entry.available) {
            out.add(unavailable(entry, ref, REASON_SOURCE_UNAVAILABLE));
            return;
        }

        SnapshotSelection selection = selectSnapshot(entry, snapshots);
        if (selection.snapshot == null) {
            out.add(unavailable(entry, ref, selection.reason));
            return;
        }
        if (selection.snapshot.stale) {
            out.add(unavailable(entry, ref, REASON_STALE_SNAPSHOT));
            return;
        }

        EpisodeResolution resolved = resolveEpisode(entry, episode, ref, selection.snapshot);
        if (!resolved.found) {
            PlaybackOption option = unavailable(entry, ref, resolved.reason);
            option.sid = resolved.sid;
            option.label = resolved.label;
            out.add(option);
            return;
        }

        List<SourceTitleSnapshot.PlayerInfo> players = selection.snapshot.players;
        if (players == null || players.isEmpty()) {
            PlaybackOption option = unavailable(entry, ref, REASON_NO_CACHED_PLAYER);
            option.sid = resolved.sid;
            option.label = resolved.label;
            option.sourceIndex = resolved.index;
            option.confirmedSid = value(ref.sourceEpisodeSid);
            option.episodeFound = true;
            out.add(option);
            return;
        }
        for (SourceTitleSnapshot.PlayerInfo player : players) {
            if (player == null) {
                PlaybackOption option = unavailable(entry, ref, REASON_PLAYER_DATA_MISSING);
                option.sid = resolved.sid;
                option.label = resolved.label;
                option.sourceIndex = resolved.index;
                option.episodeFound = true;
                out.add(option);
                continue;
            }
            String playerUrl = value(player.url);
            String playerKey = value(player.key);
            boolean usable = !player.broken && (!playerUrl.isEmpty() || !playerKey.isEmpty());
            String reason = player.broken ? REASON_PLAYER_BROKEN
                    : (usable ? "" : REASON_PLAYER_DATA_MISSING);
            PlaybackOption option = new PlaybackOption(sourceName(entry.source), value(entry.id),
                    resolved.sid, resolved.label, playerUrl, playerKey, usable, reason);
            option.sourceIndex = resolved.index;
            option.confirmedSid = value(ref.sourceEpisodeSid);
            option.episodeFound = true;
            out.add(option);
        }
    }

    // ---------------------------------------------------------- confirmed refs

    private static List<AnimeEpisodeRef> refsFor(AnimeEpisode episode, String sourceEntryId) {
        List<AnimeEpisodeRef> out = new ArrayList<AnimeEpisodeRef>();
        if (episode.sourceRefs == null) return out;
        for (AnimeEpisodeRef ref : episode.sourceRefs) {
            if (ref != null && sourceEntryId.equals(value(ref.sourceEntryId))) out.add(ref);
        }
        return out;
    }

    private static boolean sameRef(AnimeEpisodeRef a, AnimeEpisodeRef b) {
        return value(a.sourceEntryId).equals(value(b.sourceEntryId))
                && value(a.sourceEpisodeSid).equals(value(b.sourceEpisodeSid))
                && value(a.label).equals(value(b.label))
                && a.sourceIndex == b.sourceIndex;
    }

    // ---------------------------------------------------------- snapshot selection

    private static final class SnapshotSelection {
        SourceTitleSnapshot snapshot;
        String reason = REASON_SNAPSHOT_NOT_CACHED;
    }

    private static final class SnapshotCandidate {
        final SourceTitleSnapshot snapshot;
        final boolean keyMatch;
        final boolean urlMatch;

        SnapshotCandidate(SourceTitleSnapshot snapshot, boolean keyMatch, boolean urlMatch) {
            this.snapshot = snapshot;
            this.keyMatch = keyMatch;
            this.urlMatch = urlMatch;
        }
    }

    private static SnapshotSelection selectSnapshot(AnimeSourceEntry entry,
                                                     List<SourceTitleSnapshot> snapshots) {
        SnapshotSelection result = new SnapshotSelection();
        if (snapshots == null || snapshots.isEmpty()) return result;
        List<SnapshotCandidate> candidates = new ArrayList<SnapshotCandidate>();
        String entryKey = value(entry.sourceKey);
        String entryUrl = value(entry.url);
        for (SourceTitleSnapshot snapshot : snapshots) {
            if (snapshot == null) continue;
            if (!sourceName(entry.source).equals(sourceName(snapshot.source))) continue;
            if (!value(entry.sectionKey).equals(value(snapshot.sectionKey))) continue;
            String snapshotKey = value(snapshot.sourceKey);
            boolean keyMatch = !entryKey.isEmpty() && entryKey.equals(snapshotKey);
            boolean keyConflict = !entryKey.isEmpty() && !snapshotKey.isEmpty() && !keyMatch;
            boolean urlMatch = !entryUrl.isEmpty()
                    && (entryUrl.equals(value(snapshot.originalUrl))
                    || entryUrl.equals(value(snapshot.canonicalUrl)));
            if (keyConflict) continue;
            if (!keyMatch && !urlMatch && (!entryKey.isEmpty() || !entryUrl.isEmpty())) continue;
            boolean duplicate = false;
            for (SnapshotCandidate candidate : candidates) {
                if (candidate.snapshot == snapshot) { duplicate = true; break; }
            }
            if (!duplicate) candidates.add(new SnapshotCandidate(snapshot, keyMatch, urlMatch));
        }
        if (candidates.isEmpty()) return result;
        if (candidates.size() == 1) {
            result.snapshot = candidates.get(0).snapshot;
            return result;
        }
        SnapshotCandidate keySelected = null;
        int keyMatches = 0;
        SnapshotCandidate urlSelected = null;
        int urlMatches = 0;
        for (SnapshotCandidate candidate : candidates) {
            if (candidate.keyMatch) { keyMatches++; keySelected = candidate; }
            if (candidate.urlMatch) { urlMatches++; urlSelected = candidate; }
        }
        if (keyMatches == 1) {
            result.snapshot = keySelected.snapshot;
        } else if (urlMatches == 1) {
            result.snapshot = urlSelected.snapshot;
        } else {
            result.reason = REASON_AMBIGUOUS_SNAPSHOT;
        }
        return result;
    }

    // ---------------------------------------------------------- episode lookup

    private static final class EpisodeResolution {
        boolean found = false;
        String sid = "";
        String label = "";
        int index = -1;
        String reason = REASON_EPISODE_NOT_FOUND;
    }

    private static EpisodeResolution resolveEpisode(AnimeSourceEntry entry, AnimeEpisode canonical,
                                                     AnimeEpisodeRef ref, SourceTitleSnapshot snapshot) {
        EpisodeResolution result = new EpisodeResolution();
        List<SourceTitleSnapshot.EpisodeInfo> infos = snapshot.episodes == null
                ? Collections.<SourceTitleSnapshot.EpisodeInfo>emptyList() : snapshot.episodes;
        String refSid = value(ref.sourceEpisodeSid);
        String refLabel = value(ref.label).isEmpty() ? value(canonical.label) : value(ref.label);
        result.sid = refSid;
        result.label = refLabel;

        if (!refSid.isEmpty()) {
            List<SourceTitleSnapshot.EpisodeInfo> bySid = bySid(infos, refSid);
            if (bySid.size() == 1) return found(bySid.get(0), refSid, refLabel);
            if (bySid.size() > 1) {
                result.reason = REASON_AMBIGUOUS_EPISODE;
                return result;
            }
        }

        String normalizedLabel = normalizeLabel(refLabel);
        List<SourceTitleSnapshot.EpisodeInfo> byLabel = new ArrayList<SourceTitleSnapshot.EpisodeInfo>();
        if (!normalizedLabel.isEmpty()) {
            for (SourceTitleSnapshot.EpisodeInfo info : infos) {
                if (info != null && normalizeLabel(info.label).equals(normalizedLabel)) byLabel.add(info);
            }
        }
        Integer hint = ref.sourceIndex >= 0 ? Integer.valueOf(ref.sourceIndex) : null;
        if (hint != null && (hint.intValue() < 0 || hint.intValue() >= infos.size())) {
            result.reason = REASON_INVALID_SOURCE_INDEX;
            return result;
        }
        if (byLabel.size() == 1) return found(byLabel.get(0), refSid, refLabel);
        if (byLabel.size() > 1) {
            if (hint != null) {
                List<SourceTitleSnapshot.EpisodeInfo> filtered = byIndex(byLabel, hint.intValue());
                if (filtered.size() == 1) return found(filtered.get(0), refSid, refLabel);
            }
            result.reason = REASON_AMBIGUOUS_EPISODE;
            return result;
        }

        if (hint != null) {
            List<SourceTitleSnapshot.EpisodeInfo> byIndex = byIndex(infos, hint.intValue());
            if (byIndex.size() == 1) return found(byIndex.get(0), refSid, refLabel);
            if (byIndex.size() > 1) {
                result.reason = REASON_AMBIGUOUS_EPISODE;
            } else {
                result.reason = REASON_INVALID_SOURCE_INDEX;
            }
            return result;
        }

        // episodeSids is also cached source data. It can establish that the sid
        // exists only when the snapshot omitted episode details entirely; a
        // non-empty but non-matching list is contradictory and stays unavailable.
        if (infos.isEmpty() && !refSid.isEmpty() && entry.episodeSids != null
                && entry.episodeSids.contains(refSid)) {
            result.found = true;
            result.index = -1;
            return result;
        }
        result.reason = REASON_EPISODE_NOT_FOUND;
        return result;
    }

    private static EpisodeResolution found(SourceTitleSnapshot.EpisodeInfo info,
                                            String refSid, String refLabel) {
        EpisodeResolution result = new EpisodeResolution();
        result.found = true;
        result.sid = value(info.sid).isEmpty() ? refSid : value(info.sid);
        result.label = value(info.label).isEmpty() ? refLabel : value(info.label);
        result.index = info.index;
        return result;
    }

    private static List<SourceTitleSnapshot.EpisodeInfo> bySid(
            List<SourceTitleSnapshot.EpisodeInfo> infos, String sid) {
        List<SourceTitleSnapshot.EpisodeInfo> out = new ArrayList<SourceTitleSnapshot.EpisodeInfo>();
        for (SourceTitleSnapshot.EpisodeInfo info : infos) {
            if (info != null && sid.equals(value(info.sid))) out.add(info);
        }
        return out;
    }

    private static List<SourceTitleSnapshot.EpisodeInfo> byIndex(
            List<SourceTitleSnapshot.EpisodeInfo> infos, int index) {
        List<SourceTitleSnapshot.EpisodeInfo> out = new ArrayList<SourceTitleSnapshot.EpisodeInfo>();
        for (SourceTitleSnapshot.EpisodeInfo info : infos) {
            if (info != null && info.index == index) out.add(info);
        }
        return out;
    }

    // ---------------------------------------------------------- options/helpers

    private static PlaybackOption unavailable(AnimeSourceEntry entry, AnimeEpisodeRef ref, String reason) {
        PlaybackOption option = new PlaybackOption();
        option.source = sourceName(entry.source);
        option.sourceEntryId = value(entry.id);
        option.reason = reason;
        if (ref != null) {
            option.sid = value(ref.sourceEpisodeSid);
            option.confirmedSid = value(ref.sourceEpisodeSid);
            option.label = value(ref.label);
        }
        return option;
    }

    private static String sourceName(String source) {
        String value = value(source);
        return value.isEmpty() ? "animakima" : value;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private static String normalizeLabel(String label) {
        return value(label).trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}
