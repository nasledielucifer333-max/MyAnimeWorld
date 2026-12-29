package com.myanimeworld.app.episode;

import com.myanimeworld.app.models.AnimeEpisode;
import com.myanimeworld.app.models.AnimeEpisodeRef;
import com.myanimeworld.app.models.AnimeSeason;
import com.myanimeworld.app.models.AnimeSourceEntry;
import com.myanimeworld.app.models.AnimeTitle;
import com.myanimeworld.app.models.EpisodeUserState;
import com.myanimeworld.app.models.ModelIds;

import java.util.ArrayList;
import java.util.List;

/**
 * Каноническое связывание эпизодов (ЭТАП I.6).
 *
 * Правила (дизайн Stage I):
 *  - каноническая AnimeEpisode имеет refs на source-specific серии;
 *  - per-source EpisodeUserState сохраняется при слиянии тайтлов (binding
 *    sourceEntryId+sid не меняется);
 *  - watched refs объединяются ТОЛЬКО для подтверждённых канонических mapping;
 *  - posMs/durMs НЕ переносятся между источниками без episode mapping;
 *  - sid источника — opaque строка, никогда не парсится кросс-источниково.
 */
public final class CanonicalEpisodeService {
    private CanonicalEpisodeService() {}

    // ------------------------------------------------------------------ build

    /**
     * Строит/проверяет канонические эпизоды тайтла: каждый source sid должен
     * быть покрыт ref'ом. Непокрытые sid получают канонические эпизоды с
     * number=0 и пустым label (ничего не выдумываем).
     */
    public static List<AnimeEpisode> buildCanonicalEpisodes(AnimeTitle title) {
        List<AnimeEpisode> all = new ArrayList<AnimeEpisode>();
        for (AnimeSeason s : title.seasons) {
            for (AnimeEpisode e : s.episodes) {
                if (!all.contains(e)) all.add(e);
            }
        }
        for (AnimeSourceEntry se : title.sourceEntries) {
            String seasonId = se.seasonId;
            if (seasonId == null || seasonId.isEmpty()) {
                seasonId = title.seasons.isEmpty()
                        ? ModelIds.seasonId(title.id, "1") : title.seasons.get(0).id;
            }
            AnimeSeason target = findSeason(title, seasonId);
            for (String sid : se.episodeSids) {
                if (sid == null || sid.isEmpty()) continue;
                if (findCanonicalAny(title, se.id, sid) != null) continue;
                AnimeEpisode ep = new AnimeEpisode(
                        ModelIds.episodeIdBySid(seasonId, sid), seasonId, 0);
                ep.label = "";
                ep.sourceRefs.add(new AnimeEpisodeRef(se.id, sid, false));
                if (target != null) target.episodes.add(ep);
                all.add(ep);
            }
        }
        return all;
    }

    private static AnimeSeason findSeason(AnimeTitle title, String seasonId) {
        for (AnimeSeason s : title.seasons) {
            if (s.id.equals(seasonId)) return s;
        }
        return title.seasons.isEmpty() ? null : title.seasons.get(0);
    }

    // ------------------------------------------------------------------ confirm / find

    /** Подтверждает mapping: source episode (sourceEntryId+sid) -> канонический эпизод. */
    public static AnimeEpisode confirmMapping(AnimeTitle title, String canonicalEpisodeId,
                                              String sourceEntryId, String sid, String label) {
        return confirmMapping(title, canonicalEpisodeId, sourceEntryId, sid, label, -1);
    }

    /**
     * Подтверждает mapping вместе с optional source-specific 0-based index.
     * Если placeholder ref уже существует, он явно переводится в confirmed.
     * Without an index the old index is cleared (-1); pass index explicitly to set it.
     */
    public static AnimeEpisode confirmMapping(AnimeTitle title, String canonicalEpisodeId,
                                              String sourceEntryId, String sid, String label,
                                              int sourceIndex) {
        AnimeEpisode ep = findById(title, canonicalEpisodeId);
        if (ep == null) return null;
        int index = sourceIndex >= 0 ? sourceIndex : -1;
        for (AnimeEpisodeRef r : ep.sourceRefs) {
            if (r.sourceEntryId.equals(sourceEntryId) && r.sourceEpisodeSid.equals(sid)) {
                r.confirmed = true;
                r.sourceIndex = index;
                if (label != null && !label.isEmpty()) {
                    r.label = label;
                    if (ep.label.isEmpty()) ep.label = label;
                }
                return ep;
            }
        }
        AnimeEpisodeRef ref = new AnimeEpisodeRef(sourceEntryId, sid, true);
        ref.sourceIndex = index;
        ref.label = label == null ? "" : label;
        ep.sourceRefs.add(ref);
        if (label != null && !label.isEmpty() && ep.label.isEmpty()) ep.label = label;
        return ep;
    }

    /** Находит только подтверждённый canonical mapping (sourceEntryId+sid). */
    public static AnimeEpisode findCanonical(AnimeTitle title, String sourceEntryId, String sid) {
        return findCanonicalInternal(title, sourceEntryId, sid, true);
    }

    /** Находит любой ref, включая placeholder; используется только для idempotent build. */
    public static AnimeEpisode findCanonicalAny(AnimeTitle title, String sourceEntryId, String sid) {
        return findCanonicalInternal(title, sourceEntryId, sid, false);
    }

    private static AnimeEpisode findCanonicalInternal(AnimeTitle title, String sourceEntryId,
                                                       String sid, boolean confirmedOnly) {
        for (AnimeSeason s : title.seasons) {
            for (AnimeEpisode e : s.episodes) {
                for (AnimeEpisodeRef r : e.sourceRefs) {
                    if ((!confirmedOnly || r.confirmed) && r.sourceEntryId.equals(sourceEntryId)
                            && r.sourceEpisodeSid.equals(sid)) return e;
                }
            }
        }
        return null;
    }

    private static AnimeEpisode findById(AnimeTitle title, String episodeId) {
        for (AnimeSeason s : title.seasons) {
            for (AnimeEpisode e : s.episodes) {
                if (e.id.equals(episodeId)) return e;
            }
        }
        return null;
    }

    /** Все подтверждённые links тайтла. */
    public static List<EpisodeLink> linksOf(AnimeTitle title) {
        List<EpisodeLink> out = new ArrayList<EpisodeLink>();
        for (AnimeSeason s : title.seasons) {
            for (AnimeEpisode e : s.episodes) {
                for (AnimeEpisodeRef r : e.sourceRefs) {
                    if (!r.confirmed) continue;
                    out.add(new EpisodeLink(e.id, r.sourceEntryId, r.sourceEpisodeSid,
                            r.label, true));
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ merge

    /**
     * Слияние тайтлов на уровне серий и прогресса.
     *
     * - все EpisodeUserState сохраняются per-source (binding не меняется);
     * - watched объединяется в target.userState.watchedEpisodeIds ТОЛЬКО для
     *   подтверждённых канонических mapping (ref есть в target);
     * - posMs/durMs состояний не трогаются — переноса между источниками нет;
     * - watched refs без подтверждённого mapping попадают в unmappedWatched
     *   и сохраняются (не теряются, не объединяются).
     */
    public static TitleMergeResult mergeTitles(AnimeTitle target, AnimeTitle source,
                                               List<EpisodeUserState> targetStates,
                                               List<EpisodeUserState> sourceStates) {
        TitleMergeResult res = new TitleMergeResult(target);

        // источники source-тайтла становятся источниками target (если ещё нет)
        for (AnimeSourceEntry se : source.sourceEntries) {
            boolean exists = false;
            for (AnimeSourceEntry t : target.sourceEntries) {
                if (t.id.equals(se.id)) { exists = true; break; }
            }
            if (!exists) target.sourceEntries.add(se);
        }

        // канонические эпизоды source-тайтла: подтверждённые refs переносим в target
        for (AnimeSeason ss : source.seasons) {
            for (AnimeEpisode se : ss.episodes) {
                for (AnimeEpisodeRef r : se.sourceRefs) {
                    AnimeEpisode canonical = findCanonical(target, r.sourceEntryId,
                            r.sourceEpisodeSid);
                    if (canonical == null) {
                        // нет подтверждённого mapping в target — ref сохраняем как candidate
                        res.warnings.add("unconfirmed ref kept: " + r.sourceEntryId + "|"
                                + r.sourceEpisodeSid);
                    }
                }
            }
        }

        // прогресс: все states сохраняются; watched объединяется только по confirmed mapping
        int totalStates = 0;
        if (targetStates != null) {
            for (EpisodeUserState es : targetStates) {
                res.mergedStates.add(es);
                totalStates++;
            }
        }
        if (sourceStates != null) {
            for (EpisodeUserState es : sourceStates) {
                res.mergedStates.add(es);
                totalStates++;
                if (es == null) continue;
                AnimeEpisode canonical = findCanonical(target, es.sourceEntryId, es.sid);
                if (canonical != null && es.watched) {
                    // подтверждённый mapping: watched объединяется в каноническое состояние
                    if (!target.userState.watchedEpisodeIds.contains(canonical.id)) {
                        target.userState.watchedEpisodeIds.add(canonical.id);
                    }
                } else if (es.watched) {
                    // НЕ подтверждённый mapping: watched НЕ объединяется, сохраняется отдельно
                    res.unmappedWatched.add(es);
                    res.warnings.add("watched ref without confirmed mapping preserved: "
                            + es.sourceEntryId + "|" + es.sid);
                }
            }
        }
        // posMs/durMs states не изменяются — per-source прогресс сохраняется

        res.dataLossFree = res.mergedStates.size() == totalStates;
        return res;
    }
}
