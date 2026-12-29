package com.myanimeworld.app.models;

import java.security.MessageDigest;

/**
 * Стабильные внутренние ID новой модели (ЭТАП I.1).
 *
 * ID детерминированны: одинаковые входные данные всегда дают одинаковый ID,
 * в т.ч. для legacy-данных (пара source+url из старых ключей Store).
 * Форматы:
 *   title:        t<24 hex>                       — sha256(source + "\n" + url)
 *   season:       <titleId>:s<seasonKey>          — seasonKey = номер сезона или "1"
 *   episode:      <seasonId>:e<num>               — по номеру серии
 *   episode(~sid):<seasonId>:e~<8 hex>            — если номера нет, по legacy sid
 *   sourceEntry:  <titleId>:src:<source>          — источник внутри тайтла
 */
public final class ModelIds {
    private ModelIds() {}

    /** Детерминированный ID тайтла для legacy пары (source, url). source "" означает animakima. */
    public static String legacyTitleId(String source, String url) {
        String src = source == null || source.isEmpty() ? "animakima" : source;
        String u = url == null ? "" : url;
        return "t" + sha256Hex(src + "\n" + u).substring(0, 24);
    }

    public static String seasonId(String titleId, String seasonKey) {
        String key = seasonKey == null || seasonKey.trim().isEmpty() ? "1" : seasonKey.trim();
        return titleId + ":s" + key;
    }

    public static String seasonId(String titleId, int seasonNumber) {
        return seasonId(titleId, seasonNumber <= 0 ? "1" : String.valueOf(seasonNumber));
    }

    public static String episodeId(String seasonId, int episodeNumber) {
        return seasonId + ":e" + episodeNumber;
    }

    /** ID серии, если известен только legacy sid источника (номер серии неизвестен). */
    public static String episodeIdBySid(String seasonId, String legacySid) {
        String sid = legacySid == null ? "" : legacySid;
        return seasonId + ":e~" + sha256Hex(sid).substring(0, 8);
    }

    public static String sourceEntryId(String titleId, String source) {
        return sourceEntryId(titleId, source, "");
    }

    /**
     * ID записи источника. sectionKey различает сезонные блоки на ОДНОЙ странице
     * источника (дизайн 1.4: source + sourceKey + sectionKey уникален внутри источника).
     * "" означает «вся страница».
     */
    public static String sourceEntryId(String titleId, String source, String sectionKey) {
        String src = source == null || source.isEmpty() ? "animakima" : source;
        String sec = sectionKey == null ? "" : sectionKey;
        return titleId + ":src:" + src + (sec.isEmpty() ? "" : ":" + sec);
    }

    public static boolean isValidTitleId(String id) {
        if (id == null || !id.startsWith("t") || id.length() != 25) return false;
        for (int i = 1; i < id.length(); i++) {
            char c = id.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) return false;
        }
        return true;
    }

    public static boolean isValidSeasonId(String seasonId, String titleId) {
        return seasonId != null && titleId != null && seasonId.startsWith(titleId + ":s");
    }

    public static boolean isValidEpisodeId(String episodeId, String seasonId) {
        return episodeId != null && seasonId != null && episodeId.startsWith(seasonId + ":e");
    }

    public static boolean isValidSourceEntryId(String id, String titleId) {
        return id != null && titleId != null && id.startsWith(titleId + ":src:");
    }

    public static String sha256Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
