package com.myanimeworld.app.adapter;

import java.util.ArrayList;
import java.util.List;

/**
 * DTO результата адаптера: чистые данные, возвращаемые парсером/адаптером источника
 * (дизайн Stage I, SourceTitleSnapshot). Адаптер НЕ решает об объединении тайтлов —
 * это задача matching service (I.5).
 *
 * Правила честности данных:
 *  - year/seasonNumber — Integer, null если источник не дал значения (ничего не выдумываем);
 *  - episode counts — 0 означает «неизвестно» (как в Models.Anime);
 *  - sourceKey — стабильный ID внутри источника, "" если источник его не exposes;
 *  - sectionKey — сезонный блок внутри одной страницы; "" = вся страница. Текущие
 *    парсеры возвращают один блок на страницу, но тип списка в loadTitle позволяет
 *    несколько snapshots с разными sectionKey.
 */
public class SourceTitleSnapshot {
    public String source = "";
    public String sourceKey = "";          // ID тайтла внутри источника ("" если неизвестен)
    public String sectionKey = "";         // сезонный блок внутри страницы; "" = вся страница
    public String originalUrl = "";        // URL как получен от источника
    public String canonicalUrl = "";       // абсолютный URL
    public String title = "";
    public List<String> altNames = new ArrayList<String>();
    public Integer year = null;            // null = неизвестен
    public String kind = "";               // SeasonKind: season/film/ova/special/unknown
    public String seasonKey = "";          //legacy строка сезона
    public Integer seasonNumber = null;    // null = неизвестен
    public int episodesAvailable = 0;      // 0 = неизвестно
    public int episodesTotal = 0;          // 0 = неизвестно
    public String status = "";             // сырой статус релиза от источника
    public String poster = "";
    public String description = "";
    public boolean complete = false;       // выводится из status (Full/Завершён)
    public boolean stale = false;          // адаптер не имеет информации о кэше — всегда false
    public List<EpisodeInfo> episodes = new ArrayList<EpisodeInfo>();
    public List<PlayerInfo> players = new ArrayList<PlayerInfo>();
    public List<String> relatedSeasonUrls = new ArrayList<String>(); // seasonCards других сезонов

    /** Серия внутри snapshot (sid источникаverbatim). */
    public static class EpisodeInfo {
        public String sid = "";
        public String label = "";
        public int index = -1;             // 0-based позиция в списке источника

        public EpisodeInfo() {}

        public EpisodeInfo(String sid, String label, int index) {
            this.sid = sid;
            this.label = label;
            this.index = index;
        }
    }

    /** Плеер/провайдер внутри snapshot (поля Models.Player verbatim). */
    public static class PlayerInfo {
        public String key = "";
        public String name = "";
        public String url = "";
        public String provider = "";
        public String translation = "";
        public boolean broken = false;

        public PlayerInfo() {}

        public PlayerInfo(String key, String name, String url, String provider,
                          String translation, boolean broken) {
            this.key = key;
            this.name = name;
            this.url = url;
            this.provider = provider;
            this.translation = translation;
            this.broken = broken;
        }
    }
}
