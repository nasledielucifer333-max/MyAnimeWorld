package com.myanimeworld.app.player;

import com.myanimeworld.app.Source;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.TitleUserState;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic fallback over confirmed playback options.
 * It reuses PlayerIntegration and SourceSwitchService; no second storage or
 * automatic title/episode matching is introduced.
 */
public final class PlaybackFallback {
    public static final String ERROR_INVALID_CONTEXT = "INVALID_CONTEXT";
    public static final String ERROR_NO_AVAILABLE_FALLBACK = "NO_AVAILABLE_FALLBACK";
    public static final String ERROR_FALLBACK_FAILED = "FALLBACK_FAILED";

    private PlaybackFallback() {}

    public static final class Result {
        public boolean success = false;
        public boolean fallbackUsed = false;
        public boolean contextPreserved = true;
        public String error = "";
        public String userMessage = "";
        public PlaybackOption selectedOption;
        public SourceSwitchResult switchResult;
        public PlaybackErrorHandler.ErrorInfo errorInfo;
        public String canonicalEpisodeId = "";
        public String fromSourceEntryId = "";
        public String fromSid = "";
        public String toSourceEntryId = "";
        public long positionMs = 0;
        public long durationMs = 0;
        public boolean positionRestored = false;
        public final List<String> errors = new ArrayList<String>();
    }

    /** Available alternatives in resolver order; unavailable entries never abort the list. */
    public static List<PlaybackOption> availableAlternatives(PlayerIntegration.Context context,
                                                              String failedSourceEntryId) {
        List<PlaybackOption> out = new ArrayList<PlaybackOption>();
        if (context == null) return out;
        List<PlaybackOption> options = resolveOptionsIsolated(context);
        String failed = value(failedSourceEntryId);
        for (PlaybackOption option : options) {
            if (option == null || !option.available) continue;
            if (!failed.isEmpty() && failed.equals(value(option.sourceEntryId))) continue;
            if (Source.isAlt(option.source) && value(option.playerUrl).isEmpty()) continue;
            out.add(option);
        }
        return out;
    }

    /** Resolve each source independently so one malformed entry cannot hide the others. */
    private static List<PlaybackOption> resolveOptionsIsolated(PlayerIntegration.Context context) {
        List<PlaybackOption> out = new ArrayList<PlaybackOption>();
        if (context.title == null || context.title.sourceEntries == null) return out;
        for (AnimeSourceEntry entry : context.title.sourceEntries) {
            if (entry == null) continue;
            AnimeTitle single = new AnimeTitle(context.title.id, context.title.canonicalTitle);
            if (context.title.seasons != null) single.seasons.addAll(context.title.seasons);
            single.sourceEntries.add(entry);
            single.userState = context.title.userState;
            PlayerIntegration.Context one = new PlayerIntegration.Context();
            one.title = single;
            one.episode = context.episode;
            one.fromEntry = entry;
            one.fromSid = context.fromSid;
            one.snapshots = context.snapshots;
            one.timestampMs = context.timestampMs;
            try {
                out.addAll(PlayerIntegration.options(one));
            } catch (Exception ignored) {
                // Keep resolving the remaining source entries.
            }
        }
        return out;
    }

    /** First deterministic available alternative, or null when none exists. */
    public static PlaybackOption findCandidate(PlayerIntegration.Context context,
                                                String failedSourceEntryId) {
        List<PlaybackOption> alternatives = availableAlternatives(context, failedSourceEntryId);
        return alternatives.isEmpty() ? null : alternatives.get(0);
    }

    /**
     * Try alternatives until one switch succeeds. A failed candidate never prevents
     * trying the next one. The original title user state is restored after failures.
     */
    public static Result fallback(SourceSwitchService service, PlayerIntegration.Context context,
                                  String failedSourceEntryId, PlaybackErrorHandler.ErrorInfo error) {
        Result out = new Result();
        if (service == null || context == null || context.title == null || context.episode == null
                || context.fromEntry == null || value(failedSourceEntryId).isEmpty()) {
            out.error = ERROR_INVALID_CONTEXT;
            out.userMessage = "Недостаточно контекста для fallback: invalid context";
            out.contextPreserved = false;
            return out;
        }
        out.errorInfo = error == null
                ? PlaybackErrorHandler.classify(failedSourceEntryId, "unknown error") : error;
        out.canonicalEpisodeId = value(context.episode.id);
        out.fromSourceEntryId = value(context.fromEntry.id);
        out.fromSid = value(context.fromSid);
        String originalEpisodeId = out.canonicalEpisodeId;
        String originalFromSid = out.fromSid;
        TitleUserState originalUserState = context.title.userState == null
                ? null : TitleUserState.copyOf(context.title.userState);

        List<PlaybackOption> alternatives = availableAlternatives(context, failedSourceEntryId);
        if (alternatives.isEmpty()) {
            out.error = ERROR_NO_AVAILABLE_FALLBACK;
            out.userMessage = prefix(out.errorInfo)
                    + " Нет доступного альтернативного источника для этого эпизода.";
            return out;
        }

        for (PlaybackOption option : alternatives) {
            if (Source.isAlt(option.source) && value(option.playerUrl).isEmpty()) {
                out.errors.add(value(option.sourceEntryId) + ": PLAYER_DATA_MISSING");
                continue;
            }
            try {
                SourceSwitchResult switched = PlayerIntegration.switchSource(service, context, option);
                out.switchResult = switched;
                if (switched != null && switched.success) {
                    out.success = true;
                    out.fallbackUsed = true;
                    out.selectedOption = option;
                    out.toSourceEntryId = value(switched.toSourceEntryId);
                    out.positionRestored = switched.positionRestored;
                    out.positionMs = switched.positionMs;
                    out.durationMs = switched.durationMs;
                    out.contextPreserved = originalEpisodeId.equals(value(context.episode.id))
                            && originalFromSid.equals(value(context.fromSid));
                    out.userMessage = "Альтернативный источник выбран. Канонический эпизод и per-source контекст сохранены."
                            + (switched.positionRestored ? "" : " Позиция целевого источника не восстановлена.");
                    return out;
                }
                if (switched != null) {
                    out.errors.add(value(option.sourceEntryId) + ": " + value(switched.error));
                }
            } catch (Exception exception) {
                out.errors.add(value(option.sourceEntryId) + ": "
                        + (exception.getMessage() == null ? exception.getClass().getSimpleName()
                        : exception.getMessage()));
            }
            restoreUserState(context, originalUserState);
        }

        restoreUserState(context, originalUserState);
        out.error = ERROR_FALLBACK_FAILED;
        out.contextPreserved = originalEpisodeId.equals(value(context.episode.id))
                && originalFromSid.equals(value(context.fromSid));
        out.userMessage = prefix(out.errorInfo)
                + " Не удалось восстановить воспроизведение на альтернативном источнике."
                + (out.errors.isEmpty() ? "" : " Ошибки: " + join(out.errors));
        return out;
    }

    private static void restoreUserState(PlayerIntegration.Context context,
                                         TitleUserState originalUserState) {
        if (context != null && context.title != null && originalUserState != null) {
            context.title.userState = TitleUserState.copyOf(originalUserState);
        }
    }

    private static String prefix(PlaybackErrorHandler.ErrorInfo error) {
        return error == null ? "" : error.userMessage() + " ";
    }

    private static String join(List<String> values) {
        StringBuilder out = new StringBuilder();
        for (String value : values) {
            if (out.length() > 0) out.append("; ");
            out.append(value);
        }
        return out.toString();
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }
}
