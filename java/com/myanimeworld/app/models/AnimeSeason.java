package com.myanimeworld.app.models;

import java.util.ArrayList;
import java.util.List;

/**
 * Сезонный блок внутри тайтла (уровень 2 общей модели).
 * kind отделяет TV сезон от фильма/OVA/спецвыпуска — разные kind НЕ объединяются
 * автоматически (hard gate дизайна 2.3).
 * seasonKey — legacy строка сезона из источника ("1", "2", "film"...).
 */
public class AnimeSeason {
    public String id = "";
    public String titleId = "";
    public String kind = SeasonKind.UNKNOWN;
    public String seasonKey = "1";
    public int number = 0;                 // 0 = неизвестен
    public String title = "";              // название блока, если есть
    public List<AnimeEpisode> episodes = new ArrayList<AnimeEpisode>();

    public AnimeSeason() {}

    public AnimeSeason(String id, String titleId, String seasonKey) {
        this(id, titleId, SeasonKind.UNKNOWN, seasonKey);
    }

    public AnimeSeason(String id, String titleId, String kind, String seasonKey) {
        this.id = id;
        this.titleId = titleId;
        this.kind = kind == null || !SeasonKind.isValid(kind) ? SeasonKind.UNKNOWN : kind;
        this.seasonKey = seasonKey == null || seasonKey.isEmpty() ? "1" : seasonKey;
    }

    public AnimeEpisode findEpisodeByNumber(int number) {
        for (AnimeEpisode e : episodes) {
            if (e.number == number) return e;
        }
        return null;
    }

    public AnimeEpisode findEpisodeById(String episodeId) {
        for (AnimeEpisode e : episodes) {
            if (e.id.equals(episodeId)) return e;
        }
        return null;
    }
}
