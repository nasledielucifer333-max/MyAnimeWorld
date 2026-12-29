package com.myanimeworld.app.adapter;

/** Возможности источника (что адаптер реально умеет — без выдуманных capabilities). */
public final class SourceCapabilities {
    public final String sourceId;
    public final boolean supportsSearch;
    public final boolean supportsCatalog;
    public final boolean supportsPlayer;
    public final boolean supportsDownload;      // прямые mp4-ссылки
    public final boolean supportsSchedule;
    public final boolean supportsGenres;
    public final boolean supportsGenreFilter;   // фильтрация каталога по жанрам
    public final boolean releaseCheck;          // можно проверять новые серии через адаптер

    public SourceCapabilities(String sourceId, boolean search, boolean catalog, boolean player,
                              boolean download, boolean schedule, boolean genres, boolean genreFilter) {
        this(sourceId, search, catalog, player, download, schedule, genres, genreFilter, false);
    }

    public SourceCapabilities(String sourceId, boolean search, boolean catalog, boolean player,
                              boolean download, boolean schedule, boolean genres, boolean genreFilter,
                              boolean releaseCheck) {
        this.sourceId = sourceId;
        this.supportsSearch = search;
        this.supportsCatalog = catalog;
        this.supportsPlayer = player;
        this.supportsDownload = download;
        this.supportsSchedule = schedule;
        this.supportsGenres = genres;
        this.supportsGenreFilter = genreFilter;
        this.releaseCheck = releaseCheck;
    }
}
