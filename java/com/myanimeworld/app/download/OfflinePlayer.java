package com.myanimeworld.app.download;

import com.myanimeworld.app.DownloadItem;
import com.myanimeworld.app.MainActivity;
import com.myanimeworld.app.PlayerActivity;
import com.myanimeworld.app.episode.CanonicalEpisodeService;
import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSeason;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.progress.CanonicalProgress;
import com.myanimeworld.app.progress.UnifiedProgressService;
import com.myanimeworld.app.storage.PrefStore;
import com.myanimeworld.app.storage.StorageManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Offline playback coordinator. The outer class is pure Java so library/progression
 * contracts can be tested without Android. AndroidLauncher only translates a plan
 * into the existing PlayerActivity intents.
 */
public final class OfflinePlayer {
    public interface FileLocator {
        File fileFor(DownloadItem item);
    }

    public interface OnlineFallback {
        OnlineTarget resolve(DownloadItem item);
    }

    public enum PlaybackMode { LOCAL, ONLINE, UNAVAILABLE }

    public static final String OK = "OK";
    public static final String LOCAL_FILE_MISSING = "LOCAL_FILE_MISSING";
    public static final String LOCAL_FILE_UNREADABLE = "LOCAL_FILE_UNREADABLE";
    public static final String LOCAL_FILE_INVALID = "LOCAL_FILE_INVALID";
    public static final String CANCELLED_DOWNLOAD = "CANCELLED_DOWNLOAD";
    public static final String NO_ONLINE_FALLBACK = "NO_ONLINE_FALLBACK";
    public static final String ONLINE_FALLBACK_FAILED = "ONLINE_FALLBACK_FAILED";
    public static final String INVALID_REQUEST = "INVALID_REQUEST";

    /** Online coordinates are explicit; no network request is made by OfflinePlayer. */
    public static final class OnlineTarget {
        public String url = "";
        public String webUrl = "";
        public String referer = "";
        public String source = "";
        public String sourceEntryId = "";
        public String episodeId = "";
        public String sid = "";
        public String label = "";
        public String title = "";
        public String player = "";
        public int index = -1;

        public boolean available() {
            return !value(url).isEmpty() || !value(webUrl).isEmpty();
        }
    }

    /** UI-ready downloaded episode, including canonical mapping when confirmed. */
    public static final class OfflineEpisode {
        public int downloadId;
        public String titleId = "";
        public String titleName = "";
        public String episodeId = "";
        public String sourceEntryId = "";
        public String sid = "";
        public String label = "";
        public String localPath = "";
        public String onlineUrl = "";
        public int episodeNumber = 0;
        public int state = 0;
        public boolean downloaded = false;
        public boolean localAvailable = false;
        public boolean mappingConfirmed = false;
    }

    /** Per-source position; it is never transferred to another source binding. */
    public static final class ResumeState {
        public boolean available = false;
        public String episodeId = "";
        public String sourceEntryId = "";
        public String sid = "";
        public long positionMs = 0;
        public long durationMs = 0;
        public long updatedTs = 0;
        public boolean watched = false;
    }

    public static final class PlaybackPlan {
        public PlaybackMode mode = PlaybackMode.UNAVAILABLE;
        public DownloadItem item;
        public String localPath = "";
        public OnlineTarget online;
        public String reason = NO_ONLINE_FALLBACK;
        public String error = "";
        public boolean fallbackUsed = false;
        public ResumeState progress = new ResumeState();
        public boolean positionRestored = false;
    }

    public static final class ProgressResult {
        public boolean success = false;
        public boolean unmapped = false;
        public boolean canonicalIntegrated = false;
        public boolean conflict = false;
        public boolean changed = false;
        public String error = "";
        public EpisodeUserState sourceState;
        public CanonicalProgress canonical;
        public final List<String> warnings = new ArrayList<String>();
    }

    private final PrefStore store;
    private final AnimeTitle title;
    private final DownloadCore downloads;
    private final FileLocator files;
    private final OnlineFallback online;
    private final com.myanimeworld.app.download.StorageManager storage;

    public OfflinePlayer(PrefStore store, AnimeTitle title, DownloadCore downloads,
                         FileLocator files, OnlineFallback online) {
        this(store, title, downloads, files, online, null);
    }

    public OfflinePlayer(PrefStore store, AnimeTitle title, DownloadCore downloads,
                         FileLocator files, OnlineFallback online,
                         com.myanimeworld.app.download.StorageManager storage) {
        if (downloads == null) throw new IllegalArgumentException("downloads are required");
        if (files == null) throw new IllegalArgumentException("file locator is required");
        this.store = store;
        this.title = title;
        this.downloads = downloads;
        this.files = files;
        this.online = online;
        this.storage = storage;
    }

    public OfflinePlayer(DownloadCore downloads, FileLocator files, OnlineFallback online) {
        this(null, null, downloads, files, online, null);
    }

    public OfflinePlayer(DownloadCore downloads, FileLocator files, OnlineFallback online,
                         com.myanimeworld.app.download.StorageManager storage) {
        this(null, null, downloads, files, online, storage);
    }

    /** Completed downloads and any locally playable partial file are library rows. */
    public List<OfflineEpisode> libraryEpisodes() {
        List<OfflineEpisode> out = new ArrayList<OfflineEpisode>();
        for (DownloadItem item : downloads.snapshot()) {
            if (item.state == DownloadCore.CANCELLED) continue;
            if (title != null && binding(item) == null) continue;
            OfflineEpisode row = episode(item);
            if (row != null && (row.downloaded || row.localAvailable)) out.add(row);
        }
        return out;
    }

    public OfflineEpisode episode(DownloadItem item) {
        if (item == null) return null;
        item = currentItem(item);
        if (item == null || item.state == DownloadCore.CANCELLED) return null;
        Binding binding = binding(item);
        File file = localFile(item);
        OfflineEpisode out = new OfflineEpisode();
        out.downloadId = item.id;
        out.titleId = binding != null && title != null ? value(title.id) : "";
        out.titleName = !value(item.titleName).isEmpty() ? item.titleName
                : (!value(item.titleKey).isEmpty() ? item.titleKey
                : (binding != null && title != null ? value(title.canonicalTitle) : ""));
        out.episodeNumber = item.epIndex;
        out.sid = value(item.sid);
        out.label = !value(item.epLabel).isEmpty() ? item.epLabel
                : (item.epIndex > 0 ? "Серия " + item.epIndex : "");
        out.state = item.state;
        out.downloaded = item.state == DownloadCore.COMPLETED;
        out.localPath = file == null ? "" : file.getAbsolutePath();
        out.localAvailable = localIntegrityError(item, file).equals(OK);
        if (binding != null) {
            out.sourceEntryId = value(binding.source.id);
            out.onlineUrl = value(binding.source.url);
            if (binding.episode != null) {
                out.mappingConfirmed = true;
                out.episodeId = value(binding.episode.id);
                if (!value(binding.episode.label).isEmpty()) out.label = binding.episode.label;
            }
        }
        return out;
    }

    /** Resolve a playback plan without performing network I/O. */
    public PlaybackPlan play(DownloadItem item) {
        return playInternal(item, null, true);
    }

    /** Resolve with an explicit online target; a null target disables fallback. */
    public PlaybackPlan play(DownloadItem item, OnlineTarget fallback) {
        return playInternal(item, fallback, false);
    }

    private PlaybackPlan playInternal(DownloadItem item, OnlineTarget explicitFallback,
                                      boolean useRegisteredFallback) {
        PlaybackPlan out = new PlaybackPlan();
        if (item != null) item = currentItem(item);
        out.item = item;
        if (item == null) {
            out.reason = INVALID_REQUEST;
            return out;
        }
        if (item.state == DownloadCore.CANCELLED) {
            out.reason = CANCELLED_DOWNLOAD;
            out.error = CANCELLED_DOWNLOAD;
            return out;
        }
        File file = localFile(item);
        String localError = localIntegrityError(item, file);
        if (OK.equals(localError)) {
            out.mode = PlaybackMode.LOCAL;
            out.localPath = file.getAbsolutePath();
            out.reason = OK;
            out.progress = resume(item);
            out.positionRestored = out.progress.available && out.progress.positionMs > 0;
            return out;
        }
        if (LOCAL_FILE_MISSING.equals(localError)
                || LOCAL_FILE_UNREADABLE.equals(localError)) {
            out.reason = localError;
        } else {
            out.reason = LOCAL_FILE_INVALID;
        }

        OnlineTarget target = null;
        try {
            target = useRegisteredFallback
                    ? (online == null ? null : online.resolve(item)) : explicitFallback;
        } catch (RuntimeException e) {
            out.reason = ONLINE_FALLBACK_FAILED;
            out.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return out;
        }
        if (target == null || !target.available()) {
            out.error = NO_ONLINE_FALLBACK;
            return out;
        }
        out.mode = PlaybackMode.ONLINE;
        out.online = target;
        out.fallbackUsed = true;
        if (sameBinding(item, target)) {
            out.progress = resume(item);
            out.positionRestored = out.progress.available && out.progress.positionMs > 0;
        }
        return out;
    }

    /** Read the exact per-source state, never a position from another source. */
    public ResumeState resume(DownloadItem item) {
        ResumeState out = new ResumeState();
        if (store == null || item == null || value(item.sid).isEmpty()) return out;
        Binding binding = binding(item);
        if (binding == null || binding.source == null) return out;
        try {
            List<EpisodeUserState> states = new StorageManager(store).readEpisodeStates();
            for (EpisodeUserState state : states) {
                if (state == null || !binding.source.id.equals(state.sourceEntryId)
                        || !value(item.sid).equals(state.sid)) continue;
                if (binding.episode != null && !value(state.episodeId).isEmpty()
                        && !binding.episode.id.equals(state.episodeId)) continue;
                if (!out.available || state.updatedTs > out.updatedTs
                        || (state.updatedTs == out.updatedTs && state.positionMs > out.positionMs)) {
                    out.available = true;
                    out.episodeId = value(state.episodeId);
                    out.sourceEntryId = value(state.sourceEntryId);
                    out.sid = value(state.sid);
                    out.positionMs = Math.max(0, state.positionMs);
                    out.durationMs = Math.max(0, state.durationMs);
                    out.updatedTs = state.updatedTs;
                    out.watched = state.watched;
                }
            }
        } catch (Exception ignored) {
            return new ResumeState();
        }
        return out;
    }

    /** Save offline position/watched state through the Stage II unified service. */
    public ProgressResult saveProgress(DownloadItem item, long positionMs, long durationMs,
                                       boolean watched, long timestampMs) {
        ProgressResult out = new ProgressResult();
        if (store == null) {
            out.error = "PROGRESS_STORAGE_UNAVAILABLE";
            return out;
        }
        if (title == null) {
            out.unmapped = true;
            out.error = "TITLE_REQUIRED";
            return out;
        }
        if (item == null) {
            out.unmapped = true;
            out.error = INVALID_REQUEST;
            return out;
        }
        Binding binding = binding(item);
        if (binding == null || binding.source == null) {
            out.unmapped = true;
            out.error = "SOURCE_BINDING_UNRESOLVED";
            return out;
        }
        long duration = Math.max(0, durationMs);
        long position = Math.max(0, positionMs);
        if (duration > 0) position = Math.min(position, duration);
        String episodeId = binding.episode != null ? binding.episode.id
                : legacyEpisodeId(binding.source, item);
        EpisodeUserState state = new EpisodeUserState(
                episodeId, binding.source.id, value(item.sid));
        state.positionMs = position;
        state.durationMs = duration;
        state.watched = watched;
        state.updatedTs = Math.max(0, timestampMs);
        try {
            UnifiedProgressService.WriteResult write =
                    new UnifiedProgressService(store).writeSourceProgress(title, state);
            out.success = true;
            out.unmapped = write.unmapped;
            out.canonicalIntegrated = !write.unmapped;
            out.conflict = write.conflict;
            out.changed = write.changed;
            out.sourceState = write.sourceState;
            out.canonical = write.canonical;
            out.warnings.addAll(write.warnings);
        } catch (Exception e) {
            out.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
        return out;
    }

    private DownloadItem currentItem(DownloadItem item) {
        return downloads.get(item.id);
    }

    private File localFile(DownloadItem item) {
        try {
            return files.fileFor(item);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean playable(File file) {
        return file != null && file.isFile() && file.canRead() && file.length() > 0;
    }

    private String localIntegrityError(DownloadItem item, File file) {
        if (file == null || !file.exists()) return LOCAL_FILE_MISSING;
        if (!playable(file)) return LOCAL_FILE_UNREADABLE;
        if (storage != null) {
            com.myanimeworld.app.download.StorageManager.IntegrityResult result =
                    storage.validate(file, item);
            return result.valid ? OK : result.reason;
        }
        com.myanimeworld.app.download.StorageManager.IntegrityResult result =
                com.myanimeworld.app.download.StorageManager.validateLocalFile(file, item);
        return result.valid ? OK : result.reason;
    }

    private boolean sameBinding(DownloadItem item, OnlineTarget target) {
        Binding binding = binding(item);
        if (binding == null || binding.source == null || target == null) return false;
        String targetSource = value(target.sourceEntryId);
        if (!targetSource.isEmpty() && !binding.source.id.equals(targetSource)) return false;
        if (!value(target.episodeId).isEmpty()
                && (binding.episode == null || !binding.episode.id.equals(target.episodeId))) return false;
        return !value(target.sid).isEmpty() && value(item.sid).equals(target.sid);
    }

    private Binding binding(DownloadItem item) {
        if (title == null || item == null) return null;
        AnimeSourceEntry source = findSource(item);
        if (source == null) return null;
        Binding out = new Binding();
        out.source = source;
        if (!value(item.sid).isEmpty()) {
            out.episode = CanonicalEpisodeService.findCanonical(title, source.id, item.sid);
        } else if (item.epIndex > 0) {
            out.episode = findByConfirmedSourceIndex(source.id, item.epIndex - 1);
        }
        return out;
    }

    private AnimeSourceEntry findSource(DownloadItem item) {
        String key = value(item.titleKey);
        String sid = value(item.sid);
        List<AnimeSourceEntry> exact = new ArrayList<AnimeSourceEntry>();
        for (AnimeSourceEntry source : title.sourceEntries) {
            if (source == null) continue;
            if (!key.isEmpty() && (key.equals(value(source.url)) || key.equals(value(source.sourceKey))
                    || key.equals(value(source.externalId)) || key.equals(value(title.id)))) {
                exact.add(source);
            }
        }
        if (exact.size() == 1) return exact.get(0);
        if (!key.isEmpty() && exact.isEmpty()) return null;
        if (!sid.isEmpty()) {
            List<AnimeSourceEntry> candidates = exact.isEmpty() ? title.sourceEntries : exact;
            List<AnimeSourceEntry> bySid = new ArrayList<AnimeSourceEntry>();
            for (AnimeSourceEntry source : candidates) {
                if (source == null) continue;
                if (source.episodeSids.contains(sid)
                        || CanonicalEpisodeService.findCanonical(title, source.id, sid) != null) {
                    bySid.add(source);
                }
            }
            if (bySid.size() == 1) return bySid.get(0);
        }
        return null;
    }

    /** A non-canonical, deterministic per-source ID required by the Stage II codec. */
    private static String legacyEpisodeId(AnimeSourceEntry source, DownloadItem item) {
        String sid = value(item.sid);
        return "legacy:" + value(source.id) + ":" + (sid.isEmpty() ? "ep" + item.epIndex : sid);
    }

    private AnimeEpisode findByConfirmedSourceIndex(String sourceEntryId, int sourceIndex) {
        AnimeEpisode found = null;
        for (AnimeSeason season : title.seasons) {
            if (season == null) continue;
            for (AnimeEpisode episode : season.episodes) {
                if (episode == null) continue;
                for (AnimeEpisodeRef ref : episode.sourceRefs) {
                    if (ref == null || !ref.confirmed || !sourceEntryId.equals(ref.sourceEntryId)
                            || ref.sourceIndex != sourceIndex) continue;
                    if (found != null && !found.id.equals(episode.id)) return null;
                    found = episode;
                }
            }
        }
        return found;
    }

    private static final class Binding {
        AnimeSourceEntry source;
        AnimeEpisode episode;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    /** Android-only intent adapter; not loaded by pure-JVM contract tests. */
    public static final class AndroidLauncher {
        private AndroidLauncher() {}

        public static boolean launch(MainActivity act, PlaybackPlan plan) {
            if (act == null || plan == null) return false;
            if (plan.mode == PlaybackMode.LOCAL && !value(plan.localPath).isEmpty()) {
                String title = plan.item == null ? "" : (!value(plan.item.titleName).isEmpty()
                        ? plan.item.titleName : plan.item.titleKey);
                PlayerActivity.launchLocal(act, plan.localPath, title);
                return true;
            }
            if (plan.mode == PlaybackMode.ONLINE && plan.online != null) {
                OnlineTarget target = plan.online;
                if (!value(target.webUrl).isEmpty()) {
                    PlayerActivity.launchAlt(act, target.url, target.webUrl, target.referer,
                            target.source, target.title, target.label);
                } else {
                    PlayerActivity.launch(act, target.url, target.sid, target.index,
                            target.label, target.player, target.title);
                }
                return true;
            }
            return false;
        }
    }
}
