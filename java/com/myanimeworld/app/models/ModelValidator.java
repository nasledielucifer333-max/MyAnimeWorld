package com.myanimeworld.app.models;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Валидация данных новой модели (ЭТАП I.1, доработка по аудиту Секретаря).
 * Методы возвращают список ошибок (пустой список = данные валидны).
 * Кодеки вызывают валидацию при десериализации.
 */
public final class ModelValidator {
    private ModelValidator() {}

    public static List<String> validateTitle(AnimeTitle t) {
        List<String> errors = new ArrayList<String>();
        if (t == null) {
            errors.add("title is null");
            return errors;
        }
        if (!ModelIds.isValidTitleId(t.id)) errors.add("invalid title id: '" + t.id + "'");
        if (t.canonicalTitle == null) errors.add("canonicalTitle is null");
        if (t.year < 0 || t.year > 2100) errors.add("year out of range: " + t.year);
        Set<String> seasonIds = new HashSet<String>();
        for (AnimeSeason s : t.seasons) {
            if (s == null) { errors.add("null season in title " + t.id); continue; }
            if (!ModelIds.isValidSeasonId(s.id, t.id)) errors.add("season id not belongs to title: " + s.id);
            if (!seasonIds.add(s.id)) errors.add("duplicate season id: " + s.id);
            if (!SeasonKind.isValid(s.kind)) errors.add("invalid season kind: '" + s.kind + "'");
            errors.addAll(validateSeason(s, t.id));
        }
        Set<String> entryIds = new HashSet<String>();
        Set<String> entryKeys = new HashSet<String>(); // (source, sectionKey) уникальны (дизайн 1.4)
        for (AnimeSourceEntry e : t.sourceEntries) {
            if (e == null) { errors.add("null sourceEntry in title " + t.id); continue; }
            if (!ModelIds.isValidSourceEntryId(e.id, t.id)) errors.add("sourceEntry id not belongs to title: " + e.id);
            if (!entryIds.add(e.id)) errors.add("duplicate sourceEntry id: " + e.id);
            if (!entryKeys.add(e.source + "|" + e.sectionKey)) {
                errors.add("duplicate (source,sectionKey) in title " + t.id + ": "
                        + e.source + "/" + e.sectionKey);
            }
            if (e.seasonId != null && !e.seasonId.isEmpty()
                    && !ModelIds.isValidSeasonId(e.seasonId, t.id)) {
                errors.add("sourceEntry seasonId not belongs to title: " + e.seasonId);
            }
            if (e.sectionKey == null) errors.add("sourceEntry sectionKey is null");
            if (e.url != null && !e.url.isEmpty()
                    && !(e.url.startsWith("http://") || e.url.startsWith("https://") || e.url.startsWith("/"))) {
                errors.add("sourceEntry url must be http(s) or legacy relative: '" + e.url + "'");
            }
        }
        if (t.userState != null) {
            if (!t.userState.titleId.equals(t.id)) errors.add("userState.titleId != title.id");
            errors.addAll(validateTitleUserState(t.userState));
        }
        return errors;
    }

    public static List<String> validateSeason(AnimeSeason s, String titleId) {
        List<String> errors = new ArrayList<String>();
        Set<String> episodeIds = new HashSet<String>();
        Set<Integer> numbers = new HashSet<Integer>();
        for (AnimeEpisode e : s.episodes) {
            if (e == null) { errors.add("null episode in season " + s.id); continue; }
            if (!ModelIds.isValidEpisodeId(e.id, s.id)) errors.add("episode id not belongs to season: " + e.id);
            if (!episodeIds.add(e.id)) errors.add("duplicate episode id: " + e.id);
            if (e.number > 0) {
                if (!numbers.add(e.number)) errors.add("duplicate episode number " + e.number + " in season " + s.id);
            }
            for (AnimeEpisodeRef r : e.sourceRefs) {
                if (r == null) { errors.add("null ref in episode " + e.id); continue; }
                if (r.sourceEntryId == null || r.sourceEntryId.isEmpty()) errors.add("empty sourceEntryId in ref of " + e.id);
            }
        }
        return errors;
    }

    public static List<String> validateTitleUserState(TitleUserState st) {
        List<String> errors = new ArrayList<String>();
        if (st == null) { errors.add("userState is null"); return errors; }
        if (!ModelIds.isValidTitleId(st.titleId)) errors.add("invalid userState titleId: '" + st.titleId + "'");
        if (st.rating < 0 || st.rating > 10) errors.add("rating out of range 0..10: " + st.rating);
        if (st.lastPositionMs < 0) errors.add("negative lastPositionMs");
        if (st.lastDurationMs < 0) errors.add("negative lastDurationMs");
        if (st.lastDurationMs > 0 && st.lastPositionMs > st.lastDurationMs) {
            errors.add("lastPositionMs > lastDurationMs");
        }
        Set<String> seen = new HashSet<String>();
        for (String ep : st.watchedEpisodeIds) {
            if (ep == null || ep.isEmpty()) errors.add("empty watched episode id");
            else if (!seen.add(ep)) errors.add("duplicate watched episode id: " + ep);
        }
        // конфликт (дизайн 1.5): флаг требует полей конфликта и сохранённых кандидатов
        if (st.conflict) {
            if (st.conflictFields.isEmpty()) errors.add("conflict=true but conflictFields empty");
            if (st.conflictFields.contains("watchStatus") && st.watchStatusCandidates.isEmpty()) {
                errors.add("conflict on watchStatus but no candidates preserved");
            }
            if (st.conflictFields.contains("rating") && st.ratingCandidates.isEmpty()) {
                errors.add("conflict on rating but no candidates preserved");
            }
        }
        for (String c : st.watchStatusCandidates) {
            if (!isValidWatchStatus(c) || c.isEmpty()) errors.add("invalid watchStatus candidate: '" + c + "'");
        }
        for (int c : st.ratingCandidates) {
            if (c <= 0 || c > 10) errors.add("rating candidate out of range 1..10: " + c);
        }
        return errors;
    }

    public static List<String> validateEpisodeUserState(EpisodeUserState st) {
        List<String> errors = new ArrayList<String>();
        if (st == null) { errors.add("episodeUserState is null"); return errors; }
        if (st.episodeId == null || st.episodeId.isEmpty()) errors.add("empty episodeId");
        if (st.sourceEntryId == null) errors.add("sourceEntryId is null");
        if (st.sid == null) errors.add("sid is null");
        if (st.positionMs < 0) errors.add("negative positionMs");
        if (st.durationMs < 0) errors.add("negative durationMs");
        if (st.durationMs > 0 && st.positionMs > st.durationMs) errors.add("positionMs > durationMs");
        return errors;
    }

    public static boolean isValidWatchStatus(String s) {
        return "".equals(s) || "watching".equals(s) || "planned".equals(s)
                || "completed".equals(s) || "on_hold".equals(s) || "dropped".equals(s);
    }
}
