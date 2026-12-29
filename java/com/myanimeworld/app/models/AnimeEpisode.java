package com.myanimeworld.app.models;

import java.util.ArrayList;
import java.util.List;

/**
 * Серия внутри сезона (общая модель, уровень 2).
 * Номер серии — общий для всех источников; ссылки на конкретные серии
 * источников хранятся в sourceRefs (AnimeEpisodeRef).
 */
public class AnimeEpisode {
    public String id = "";
    public String seasonId = "";
    public int number = 0;                 // 0 = номер неизвестен
    public String label = "";              // отображаемая метка ("Серия 5" и т.п.)
    public List<AnimeEpisodeRef> sourceRefs = new ArrayList<AnimeEpisodeRef>();

    public AnimeEpisode() {}

    public AnimeEpisode(String id, String seasonId, int number) {
        this.id = id;
        this.seasonId = seasonId;
        this.number = number;
    }

    public AnimeEpisodeRef findRef(String sourceEntryId) {
        for (AnimeEpisodeRef r : sourceRefs) {
            if (r.sourceEntryId.equals(sourceEntryId)) return r;
        }
        return null;
    }
}
