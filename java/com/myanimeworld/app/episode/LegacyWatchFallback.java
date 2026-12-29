package com.myanimeworld.app.episode;

import com.myanimeworld.app.Models;

import java.util.ArrayList;
import java.util.List;

/**
 * Legacy fallback для watchedSids/watchedIdx (ЭТАП I.6, требование 7).
 * Legacy поля LibraryEntry сохраняются как fallback, когда каноническое
 * mapping отсутствует: они читаются как есть и никуда не пишутся.
 */
public final class LegacyWatchFallback {
    private LegacyWatchFallback() {}

    /** Legacy watchedSids записи (fallback, если canonical mapping отсутствует). */
    public static List<String> watchedSidsOf(Models.LibraryEntry e) {
        if (e == null || e.watchedSids == null) return new ArrayList<String>();
        return new ArrayList<String>(e.watchedSids);
    }

    /** Legacy watchedIdx записи (fallback). */
    public static List<Integer> watchedIdxOf(Models.LibraryEntry e) {
        if (e == null || e.watchedIdx == null) return new ArrayList<Integer>();
        return new ArrayList<Integer>(e.watchedIdx);
    }

    /**
     * Fallback watched refs: legacy watchedSids, которым НЕ соответствует
     * подтверждённый canonical mapping — сохраняются как есть.
     */
    public static List<String> unmappedLegacySids(Models.LibraryEntry e,
                                                  com.myanimeworld.app.models.AnimeTitle title) {
        List<String> out = new ArrayList<String>();
        for (String sid : watchedSidsOf(e)) {
            if (title == null) {
                out.add(sid);
                continue;
            }
            // fallback: если sid не имеет confirmed ref ни в одном source entry тайтла
            boolean mapped = false;
            for (com.myanimeworld.app.models.AnimeSourceEntry se : title.sourceEntries) {
                if (CanonicalEpisodeService.findCanonical(title, se.id, sid) != null) {
                    mapped = true;
                    break;
                }
            }
            if (!mapped) out.add(sid);
        }
        return out;
    }
}
