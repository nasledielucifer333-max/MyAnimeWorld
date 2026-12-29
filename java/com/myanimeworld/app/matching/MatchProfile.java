package com.myanimeworld.app.matching;

import com.myanimeworld.app.adapter.SourceTitleSnapshot;
import com.myanimeworld.app.models.SeasonKind;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Профиль для сопоставления (дизайн Stage I, раздел 2.1) — чистые данные,
 * извлечённые из snapshot источника. Ничего не выдумывается: неизвестные
 * поля остаются null/pustymi и НЕ дают evidence (дизайн 3.5).
 */
public class MatchProfile {
    public String sourceEntryId = "";
    public String source = "";                 // animakima / animego / animefox
    public String sourceKey = "";              // стабильный ID внутри источника ("" если неизвестен)
    public String sectionKey = "";             // "" = вся страница
    public String primaryAlias = "";           // нормализованное основное название
    public final Set<String> normalizedAliases = new LinkedHashSet<String>(); // incl. транслитерации
    public final List<String> altNames = new ArrayList<String>();               // raw alternative names
    public Integer year = null;                // null = неизвестен
    public String kind = SeasonKind.UNKNOWN;   // season/film/ova/special/unknown
    public String seasonKey = "";              // нормализованный ключ сезона
    public Integer seasonNumber = null;        // null = неизвестен
    public String posterKey = "";              // точный нормализованный URL постера
    public String episodeSignature = "";       // count + упорядоченные нормализованные labels
    public boolean complete = true;
    public boolean stale = false;
    public final Set<String> relatedSeasonKeys = new LinkedHashSet<String>(); // chronology (слабый сигнал)
    public boolean userExcluded = false;       // явный user exclude
    public boolean hasUnresolvedConflict = false; // unresolved conflict

    // ------------------------------------------------------------------ normalization

    /** NFKC + lowercase ROOT + удаление пунктуации/управляющих; числа и годы сохраняются. */
    public static String normalize(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        n = n.replace('ё', 'е');
        StringBuilder sb = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.isLetterOrDigit(c)) sb.append(c);
            else sb.append(' ');
        }
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    /** Транслитерация кириллицы -> латиница (для совпадения «Наруто» / «Naruto»). */
    public static String transliterate(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case 'а': sb.append('a'); break;
                case 'б': sb.append('b'); break;
                case 'в': sb.append('v'); break;
                case 'г': sb.append('g'); break;
                case 'д': sb.append('d'); break;
                case 'е': sb.append('e'); break;
                case 'ж': sb.append("zh"); break;
                case 'з': sb.append('z'); break;
                case 'и': sb.append('i'); break;
                case 'й': sb.append('y'); break;
                case 'к': sb.append('k'); break;
                case 'л': sb.append('l'); break;
                case 'м': sb.append('m'); break;
                case 'н': sb.append('n'); break;
                case 'о': sb.append('o'); break;
                case 'п': sb.append('p'); break;
                case 'р': sb.append('r'); break;
                case 'с': sb.append('s'); break;
                case 'т': sb.append('t'); break;
                case 'у': sb.append('u'); break;
                case 'ф': sb.append('f'); break;
                case 'х': sb.append("kh"); break;
                case 'ц': sb.append("ts"); break;
                case 'ч': sb.append("ch"); break;
                case 'ш': sb.append("sh"); break;
                case 'щ': sb.append("sch"); break;
                case 'ы': sb.append('y'); break;
                case 'э': sb.append('e'); break;
                case 'ю': sb.append("yu"); break;
                case 'я': sb.append("ya"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Добавляет нормализованное название и его транслитерацию в aliases. */
    public static void addAlias(MatchProfile p, String raw) {
        String n = normalize(raw);
        if (n.isEmpty()) return;
        p.normalizedAliases.add(n);
        String t = transliterate(n);
        if (!t.equals(n)) p.normalizedAliases.add(t);
    }

    /** Levenshtein ratio 0..1 (чистый Java, только для candidate generation и PROBABLE). */
    public static double levenshteinRatio(String a, String b) {
        if (a == null || b == null) return 0;
        if (a.equals(b)) return 1.0;
        int la = a.length(), lb = b.length();
        if (la == 0 || lb == 0) return 0;
        int[] prev = new int[lb + 1];
        int[] cur = new int[lb + 1];
        for (int j = 0; j <= lb; j++) prev[j] = j;
        for (int i = 1; i <= la; i++) {
            cur[0] = i;
            for (int j = 1; j <= lb; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev; prev = cur; cur = tmp;
        }
        int dist = prev[lb];
        return 1.0 - (double) dist / Math.max(la, lb);
    }

    // ------------------------------------------------------------------ factories

    /** Построение профиля из snapshot адаптера (I.3). sourceEntryId — детерминированный суррогат. */
    public static MatchProfile fromSnapshot(SourceTitleSnapshot s) {
        MatchProfile p = new MatchProfile();
        p.source = s.source;
        p.sourceKey = s.sourceKey == null ? "" : s.sourceKey;
        p.sectionKey = s.sectionKey == null ? "" : s.sectionKey;
        p.sourceEntryId = s.source + "|" + s.canonicalUrl + "|" + p.sectionKey;
        p.primaryAlias = normalize(s.title);
        addAlias(p, s.title);
        for (String alt : s.altNames) {
            p.altNames.add(alt);
            addAlias(p, alt);
        }
        p.year = s.year;
        p.kind = s.kind == null || s.kind.isEmpty() ? SeasonKind.UNKNOWN : s.kind;
        p.seasonKey = normalize(s.seasonKey);
        p.seasonNumber = s.seasonNumber;
        p.posterKey = posterKeyOf(s.poster);
        p.episodeSignature = episodeSignatureOf(s.episodes);
        p.complete = s.complete;
        p.stale = s.stale;
        for (String u : s.relatedSeasonUrls) {
            String k = normalize(u);
            if (!k.isEmpty()) p.relatedSeasonKeys.add(k);
        }
        return p;
    }

    /** Ключ постера: нормализованный URL (exact match только для идентичных URL). */
    public static String posterKeyOf(String url) {
        if (url == null) return "";
        return url.trim().toLowerCase(Locale.ROOT);
    }

    /** Сигнатура серий: count + упорядоченные нормализованные labels/номера. */
    public static String episodeSignatureOf(List<SourceTitleSnapshot.EpisodeInfo> episodes) {
        if (episodes == null || episodes.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        sb.append(episodes.size()).append(':');
        for (int i = 0; i < episodes.size(); i++) {
            if (i > 0) sb.append(',');
            SourceTitleSnapshot.EpisodeInfo e = episodes.get(i);
            String label = e.label == null || e.label.isEmpty()
                    ? (e.index >= 0 ? String.valueOf(e.index + 1) : "")
                    : e.label;
            sb.append(normalize(label));
        }
        return sb.toString();
    }

    public static boolean knownKind(MatchProfile p) {
        return p.kind != null && !p.kind.isEmpty() && !SeasonKind.UNKNOWN.equals(p.kind);
    }

    public static boolean knownSeason(MatchProfile p) {
        return (p.seasonNumber != null) || (p.seasonKey != null && !p.seasonKey.isEmpty());
    }
}
