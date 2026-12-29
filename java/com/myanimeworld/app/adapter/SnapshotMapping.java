package com.myanimeworld.app.adapter;

import com.myanimeworld.app.Models;
import com.myanimeworld.app.Source;
import com.myanimeworld.app.models.SeasonKind;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Общие преобразования парсерных моделей в SourceTitleSnapshot.
 * Только обёртка над данными парсеров: ничего не выдумывается,
 * отсутствующие значения остаются пустыми/null.
 */
final class SnapshotMapping {
    private SnapshotMapping() {}

    /**
     * kind из типа/статуса источника (ru+en). Статусы релиза (Full/Ongoing/Завершён
     * и т.п.) НЕ являются kind — они не дают kind (UNKNOWN), чтобы не угадывать.
     * Неизвестный тип -> UNKNOWN (не выдумываем).
     */
    static String kindFromStatus(String typeOrStatus) {
        String s = typeOrStatus == null ? "" : typeOrStatus.toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return SeasonKind.UNKNOWN;
        if (s.contains("фильм") || s.contains("film") || s.contains("полнометраж")) return SeasonKind.FILM;
        if (s.contains("ova") || s.contains("ова") || s.contains("она") || s.contains("ona")) return SeasonKind.OVA;
        if (s.contains("спец") || s.contains("special")) return SeasonKind.SPECIAL;
        if (s.contains("сериал") || s.contains("тв") || s.contains("tv")) return SeasonKind.SEASON;
        return SeasonKind.UNKNOWN;
    }

    static boolean isComplete(String status) {
        if (status == null) return false;
        String s = status.trim();
        return "Full".equalsIgnoreCase(s) || "Завершён".equalsIgnoreCase(s) || "Завершен".equalsIgnoreCase(s);
    }

    static Integer toYear(int year) {
        return year > 0 ? Integer.valueOf(year) : null;
    }

    static Integer toSeasonNumber(String seasonKey) {
        if (seasonKey == null) return null;
        String s = seasonKey.trim();
        try {
            return Integer.valueOf(s);
        } catch (NumberFormatException e) {
            return null; // "Осень 2020" и т.п. — номер сезона не выдумываем
        }
    }

    static List<String> splitAltNames(String altNames) {
        List<String> out = new ArrayList<String>();
        if (altNames == null || altNames.trim().isEmpty()) return out;
        for (String part : altNames.split(" / ")) {
            String p = part.trim();
            if (!p.isEmpty()) out.add(p);
        }
        return out;
    }

    /** Карточка поиска/каталога (Models.Anime) -> snapshot. */
    static SourceTitleSnapshot fromAnime(Models.Anime a, String sourceId, String baseUrl) {
        SourceTitleSnapshot s = new SourceTitleSnapshot();
        s.source = sourceId;
        s.originalUrl = a.url == null ? "" : a.url;
        s.canonicalUrl = Source.resolve(baseUrl, s.originalUrl);
        s.sourceKey = a.aid > 0 ? String.valueOf(a.aid) : ""; // "" если источник не даёт ID
        s.title = a.title == null ? "" : a.title;
        s.year = toYear(a.year);
        s.seasonKey = a.season == null ? "" : a.season;
        s.seasonNumber = toSeasonNumber(s.seasonKey);
        s.episodesAvailable = a.availableEpisodes();
        s.episodesTotal = a.totalEpisodes();
        s.status = a.status == null ? "" : a.status;
        s.kind = kindFromStatus(s.status);
        s.poster = a.poster == null ? "" : a.poster;
        s.complete = isComplete(s.status);
        return s;
    }

    /** Страница тайтла (Models.TitleInfo) -> snapshot. */
    static SourceTitleSnapshot fromTitleInfo(Models.TitleInfo t, String sourceId, String baseUrl) {
        SourceTitleSnapshot s = new SourceTitleSnapshot();
        s.source = sourceId;
        s.originalUrl = t.url == null ? "" : t.url;
        s.canonicalUrl = Source.resolve(baseUrl, s.originalUrl);
        s.sourceKey = t.aid > 0 ? String.valueOf(t.aid) : ""; // animakima aid; alt-источники не дают aid
        s.title = t.title == null ? "" : t.title;
        s.altNames = splitAltNames(t.altNames);
        // year: TitleInfo.year может быть не заполнен парсером страницы — тогда берём из meta "Год"
        // (это данные источника, как в TitleInfo.year(), а не выдуманное значение)
        int yearVal = t.year;
        if (yearVal <= 0) {
            java.util.regex.Matcher ym = java.util.regex.Pattern.compile("(19|20)\\d{2}")
                    .matcher(t.metaValue("Год"));
            if (ym.find()) {
                try { yearVal = Integer.parseInt(ym.group()); } catch (NumberFormatException ignored) {}
            }
        }
        s.year = toYear(yearVal);
        s.seasonKey = t.season == null ? "" : t.season;
        s.seasonNumber = toSeasonNumber(s.seasonKey);
        s.episodesAvailable = t.availableEpisodes();
        s.episodesTotal = t.totalEpisodes();
        s.status = t.status == null ? "" : t.status;
        // kind: сначала явный Тип из meta, затем статус
        String type = t.metaValue("Тип");
        s.kind = kindFromStatus(type.isEmpty() ? s.status : type);
        s.poster = t.poster == null ? "" : t.poster;
        s.description = t.description == null ? "" : t.description;
        s.complete = isComplete(s.status);
        int idx = 0;
        for (Models.Episode e : t.episodeList) {
            s.episodes.add(new SourceTitleSnapshot.EpisodeInfo(e.sid, e.label, idx++));
        }
        for (Models.Player p : t.players) {
            s.players.add(new SourceTitleSnapshot.PlayerInfo(
                    p.key, p.name, p.url, p.provider, p.translation, p.broken));
        }
        for (Models.Anime card : t.seasonCards) {
            if (card.url != null && !card.url.isEmpty()) s.relatedSeasonUrls.add(card.url);
        }
        return s;
    }

    static List<SourceTitleSnapshot> fromAnimeList(List<Models.Anime> list, String sourceId, String baseUrl) {
        List<SourceTitleSnapshot> out = new ArrayList<SourceTitleSnapshot>();
        for (Models.Anime a : list) out.add(fromAnime(a, sourceId, baseUrl));
        return out;
    }
}
