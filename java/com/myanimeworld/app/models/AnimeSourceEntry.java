package com.myanimeworld.app.models;

import java.util.ArrayList;
import java.util.List;

/**
 * Запись конкретного источника внутри тайтла (СОСТОЯНИЕ ИСТОЧНИКА, уровень 2).
 * Принадлежит источнику: доступность страницы, внешний ID сайта, URL,
 * техническая информация. НЕ содержит пользовательских статусов/оценок/прогресса.
 *
 * seasonId + sectionKey различают сезонные блоки на ОДНОЙ странице источника
 * (дизайн 1.4): если на странице несколько сезонных блоков, адаптер создаёт
 * несколько записей с разным sectionKey, но с одинаковым URL.
 *
 * source: "animakima" | "animego" | "animefox" ("" означает animakima — как в Source.java).
 * sourceKey: стабильный ID тайтла внутри источника (aid animakima, id animego, postId animefox).
 * externalId: дополнительный внешний ID (legacy aid и т.п.).
 */
public class AnimeSourceEntry {
    public String id = "";
    public String titleId = "";
    public String seasonId = "";           // сезон, к которому относится блок ("" если не привязан)
    public String source = "animakima";
    public String sourceKey = "";          // стабильный source-specific ID тайтла
    public String sectionKey = "";         // сезонный блок внутри страницы; "" = вся страница
    public String url = "";                // исходный URL страницы тайтла на источнике
    public String externalId = "";         // дополнительный внешний ID сайта
    public boolean available = true;       // страница доступна сейчас
    public long lastCheckedTs = 0;         // последняя успешная проверка доступности
    public List<String> episodeSids = new ArrayList<String>(); // sid серий, доступных на источнике

    public AnimeSourceEntry() {}

    public AnimeSourceEntry(String id, String titleId, String source, String url) {
        this(id, titleId, "", source, "", url);
    }

    public AnimeSourceEntry(String id, String titleId, String seasonId,
                            String source, String sectionKey, String url) {
        this.id = id;
        this.titleId = titleId;
        this.seasonId = seasonId == null ? "" : seasonId;
        this.source = source == null || source.isEmpty() ? "animakima" : source;
        this.sectionKey = sectionKey == null ? "" : sectionKey;
        this.url = url == null ? "" : url;
    }

    public boolean hasEpisodeSid(String sid) {
        return episodeSids.contains(sid);
    }
}
