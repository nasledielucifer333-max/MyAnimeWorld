package com.myanimeworld.app.models;

import java.util.ArrayList;
import java.util.List;

/**
 * Произведение (AnimeTitle) — корень общей модели (уровень 1).
 * Содержит общие метаданные, сезоны, записи источников и общее пользовательское состояние.
 * ID тайтла стабилен и детерминирован (ModelIds.legacyTitleId для legacy данных).
 */
public class AnimeTitle {
    public String id = "";
    public String canonicalTitle = "";
    public List<String> altNames = new ArrayList<String>();
    public int year = 0;                   // 0 = неизвестен
    public String poster = "";
    public String description = "";
    public List<AnimeSeason> seasons = new ArrayList<AnimeSeason>();
    public List<AnimeSourceEntry> sourceEntries = new ArrayList<AnimeSourceEntry>();
    public TitleUserState userState = new TitleUserState();

    public AnimeTitle() {}

    public AnimeTitle(String id, String canonicalTitle) {
        this.id = id;
        this.canonicalTitle = canonicalTitle == null ? "" : canonicalTitle;
        this.userState = new TitleUserState(id);
    }

    public AnimeSeason findSeason(String seasonId) {
        for (AnimeSeason s : seasons) {
            if (s.id.equals(seasonId)) return s;
        }
        return null;
    }

    /** Ищет запись источника по (source, sectionKey) — сезонные блоки одной страницы различаются. */
    public AnimeSourceEntry findSourceEntry(String source, String sectionKey) {
        String src = source == null || source.isEmpty() ? "animakima" : source;
        String sec = sectionKey == null ? "" : sectionKey;
        for (AnimeSourceEntry e : sourceEntries) {
            if (e.source.equals(src) && e.sectionKey.equals(sec)) return e;
        }
        return null;
    }

    public AnimeSourceEntry findSourceEntryById(String sourceEntryId) {
        for (AnimeSourceEntry e : sourceEntries) {
            if (e.id.equals(sourceEntryId)) return e;
        }
        return null;
    }

    /**
     * Добавляет источник или обновляет существующий. Идентификация записи —
     * пара (source, sectionKey), НЕ source alone: разные сезонные блоки одной
     * страницы не сливаются (дизайн 1.4).
     * Детерминированное обновление: available — ИЛИ, пустые sourceKey/url/externalId
     * заполняем при непустых, episodeSids — объединение, lastCheckedTs — максимум.
     */
    public AnimeSourceEntry addOrUpdateSourceEntry(AnimeSourceEntry entry) {
        AnimeSourceEntry existing = findSourceEntry(entry.source, entry.sectionKey);
        if (existing == null) {
            sourceEntries.add(entry);
            return entry;
        }
        existing.available = existing.available || entry.available;
        if (existing.sourceKey.isEmpty()) existing.sourceKey = entry.sourceKey;
        if (existing.externalId.isEmpty()) existing.externalId = entry.externalId;
        if (existing.url.isEmpty()) existing.url = entry.url;
        if (existing.seasonId.isEmpty()) existing.seasonId = entry.seasonId;
        for (String sid : entry.episodeSids) {
            if (!existing.episodeSids.contains(sid)) existing.episodeSids.add(sid);
        }
        existing.lastCheckedTs = Math.max(existing.lastCheckedTs, entry.lastCheckedTs);
        return existing;
    }
}
