package com.myanimeworld.app.models;

/**
 * Тип сезонного блока (дизайн Stage I, hard gate: разные kind НЕ объединяются
 * автоматически — фильм/OVA никогда не сливаются с TV сезоном).
 * Строковые константы в стиле Models.WatchStatus.
 */
public final class SeasonKind {
    public static final String SEASON = "season";    // обычный TV сезон
    public static final String FILM = "film";        // фильм
    public static final String OVA = "ova";          // OVA
    public static final String SPECIAL = "special";  // специальный выпуск
    public static final String UNKNOWN = "unknown";  // тип неизвестен

    private SeasonKind() {}

    public static boolean isValid(String k) {
        return SEASON.equals(k) || FILM.equals(k) || OVA.equals(k)
                || SPECIAL.equals(k) || UNKNOWN.equals(k);
    }

    public static String[] values() {
        return new String[] { SEASON, FILM, OVA, SPECIAL, UNKNOWN };
    }
}
