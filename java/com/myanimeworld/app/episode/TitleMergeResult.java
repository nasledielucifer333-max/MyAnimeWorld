package com.myanimeworld.app.episode;

import com.myanimeworld.app.models.EpisodeUserState;

import java.util.ArrayList;
import java.util.List;

/**
 * Результат слияния тайтлов на уровне серий и прогресса (ЭТАП I.6).
 * Данные не теряются: все EpisodeUserState сохраняются per-source,
 * неподтверждённые watched refs попадают в unmappedWatched.
 */
public final class TitleMergeResult {
    public com.myanimeworld.app.models.AnimeTitle mergedTitle;
    public final List<EpisodeUserState> mergedStates = new ArrayList<EpisodeUserState>();
    /** Watched refs БЕЗ подтверждённого канонического mapping — сохранены, НЕ объединены. */
    public final List<EpisodeUserState> unmappedWatched = new ArrayList<EpisodeUserState>();
    public final List<String> warnings = new ArrayList<String>();
    /** true, если ни одного состояния/refs не потеряно. */
    public boolean dataLossFree = true;

    public TitleMergeResult(com.myanimeworld.app.models.AnimeTitle mergedTitle) {
        this.mergedTitle = mergedTitle;
    }
}
