package com.myanimeworld.app;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parsers for animakima.ru HTML pages. All methods are pure and thread-safe. */
public final class Parser {
    private Parser() {}

    public static class ParseException extends Exception {
        public ParseException(String m) { super(m); }
    }

    // ------------------------------------------------------------------ cards

    /** Parse anime cards (catalog / search / home sections). */
    public static List<Models.Anime> parseCards(String html) {
        List<Models.Anime> out = new ArrayList<>();
        if (html == null) return out;
        int pos = 0;
        while (true) {
            int s = html.indexOf("<card-title", pos);
            if (s < 0) break;
            int e = html.indexOf("</card-title>", s);
            if (e < 0) break;
            pos = e + 13;
            String blk = html.substring(s, pos);
            if (blk.contains("card--compilation")) continue;
            Models.Anime a = parseCardBlock(blk);
            if (a != null && a.url != null && a.url.startsWith("/pages/")) out.add(a);
        }
        return out;
    }

    private static Models.Anime parseCardBlock(String blk) {
        Models.Anime a = new Models.Anime();
        String poster = Html.first(blk, "class=['\"]card-image['\"][^>]*?src=['\"]([^'\"]+)['\"]", 1);
        if (poster == null) poster = Html.first(blk, "src=['\"](/public/images/[^'\"]+)['\"]", 1);
        a.poster = poster == null ? "" : poster;
        String url = Html.first(blk, "class=['\"]card-link['\"][^>]*?href=['\"]([^'\"]+)['\"]", 1);
        if (url == null) url = Html.first(blk, "href=['\"](/pages/[^'\"]+)['\"]", 1);
        a.url = url == null ? "" : url;
        a.title = Html.clean(Html.first(blk, "class=['\"]card-link['\"][^>]*?>(.*?)</a>", 1));
        Map<String, String> meta = parseMetaLines(blk);
        a.status = value(meta, "Статус");
        a.season = value(meta, "Сезон");
        a.episodes = value(meta, "Эпизодов");
        a.country = value(meta, "Страна");
        a.added = Html.clean(Html.first(blk, "<p class=['\"]card-date['\"]>(.*?)</p>", 1));
        a.aid = Html.toInt(Html.first(blk, "titleid=['\"](\\d+)['\"]", 1), 0);
        // Year is present in the card's meta list (sometimes inside an HTML comment).
        String yr = Html.first(blk, "<dt>\\s*Год:?\\s*</dt>\\s*<dd>\\s*(\\d{4})\\s*</dd>", 1);
        a.year = Html.toInt(yr, 0);
        // Site rating: 5 stars, inactive ones carry "star-non-active".
        int stars = countOccurrences(blk, "icon--icon-star");
        if (stars > 0) {
            int inactive = countOccurrences(blk, "star-non-active");
            int active = Math.max(0, Math.min(stars, stars - inactive));
            a.siteRating = active * 2; // 5-star scale -> 10-point scale
        }
        return a;
    }

    private static int countOccurrences(String s, String sub) {
        if (s == null || sub == null || sub.isEmpty()) return 0;
        int n = 0, pos = 0;
        while (true) {
            int i = s.indexOf(sub, pos);
            if (i < 0) break;
            n++;
            pos = i + sub.length();
        }
        return n;
    }

    private static String value(Map<String, String> m, String key) {
        String v = m.get(key);
        return v == null ? "" : v;
    }

    /** Parse &lt;dt&gt;Key:&lt;/dt&gt;...&lt;dd&gt;Value&lt;/dd&gt; pairs. */
    public static LinkedHashMap<String, String> parseMetaLines(String s) {
        LinkedHashMap<String, String> m = new LinkedHashMap<>();
        if (s == null) return m;
        Matcher mt = Pattern.compile("<dt>(.*?)</dt>\\s*<dd>(.*?)</dd>", Pattern.DOTALL).matcher(s);
        while (mt.find()) {
            String k = Html.clean(mt.group(1)).replace(":", "").trim();
            String v = Html.clean(mt.group(2));
            if (!k.isEmpty() && !v.isEmpty() && !m.containsKey(k)) m.put(k, v);
        }
        return m;
    }

    /** Pagination: maximum page number found in the page. */
    public static int maxPage(String html) {
        int max = 1;
        if (html == null) return max;
        Matcher m = Pattern.compile("class=['\"]btn btn--pagination['\"]>(\\d+)</a>").matcher(html);
        while (m.find()) {
            int p = Html.toInt(m.group(1), 1);
            if (p > max) max = p;
        }
        Matcher cur = Pattern.compile("btn--pagination--current['\"]>(\\d+)<").matcher(html);
        while (cur.find()) {
            int p = Html.toInt(cur.group(1), 1);
            if (p > max) max = p;
        }
        return max;
    }

    public static boolean hasNext(String html, int page, int maxPage) {
        if (html == null) return false;
        if (html.contains("btn--pagination--next")) return true;
        return maxPage > page;
    }

    // -------------------------------------------------- compilation cards

    /** Article-style cards used on ongoings hub and compilation pages. */
    public static List<Models.Compilation> parseArticleCards(String html) {
        List<Models.Compilation> out = new ArrayList<>();
        if (html == null) return out;
        int pos = 0;
        while (true) {
            int s = html.indexOf("compilation-card-link", pos);
            if (s < 0) break;
            int aStart = html.lastIndexOf("<a ", s);
            int aEnd = html.indexOf("</a>", s);
            if (aStart < 0 || aEnd < 0) break;
            pos = aEnd + 4;
            String blk = html.substring(aStart, aEnd);
            String url = Html.first(blk, "href=['\"]([^'\"]+)['\"]", 1);
            if (url == null || !url.startsWith("/pages/")) continue;
            Models.Compilation c = new Models.Compilation();
            c.url = url;
            String poster = Html.first(blk, "src=['\"]([^'\"]+)['\"]", 1);
            c.poster = poster == null ? "" : poster;
            c.title = Html.clean(Html.first(blk, "<h3[^>]*>(.*?)</h3>", 1));
            c.desc = Html.clean(Html.first(blk, "<p[^>]*>(.*?)</p>", 1));
            if (!c.title.isEmpty()) out.add(c);
        }
        return out;
    }

    /** Compilation tiles (home page "Популярные подборки"). */
    public static List<Models.Compilation> parseCompilationTiles(String html) {
        List<Models.Compilation> out = new ArrayList<>();
        if (html == null) return out;
        int pos = 0;
        while (true) {
            int s = html.indexOf("<card-title", pos);
            if (s < 0) break;
            int e = html.indexOf("</card-title>", s);
            if (e < 0) break;
            pos = e + 13;
            String blk = html.substring(s, pos);
            if (!blk.contains("card--compilation")) continue;
            String url = Html.first(blk, "class=['\"]card-link['\"][^>]*?href=['\"]([^'\"]+)['\"]", 1);
            if (url == null) continue;
            Models.Compilation c = new Models.Compilation();
            c.url = url;
            String poster = Html.first(blk, "class=['\"]card-image['\"][^>]*?src=['\"]([^'\"]+)['\"]", 1);
            c.poster = poster == null ? "" : poster;
            c.title = Html.clean(Html.first(blk, "class=['\"]card-link['\"][^>]*?>(.*?)</a>", 1));
            out.add(c);
        }
        return out;
    }

    // ------------------------------------------------------------ home page

    private static String section(String html, String marker) {
        int i = html.indexOf(marker);
        if (i < 0) return "";
        int s = html.lastIndexOf("<section", i);
        int e = html.indexOf("</section>", i);
        if (s < 0) s = i;
        return e > 0 ? html.substring(s, e) : html.substring(s);
    }

    public static Models.HomeData parseHome(String html) throws ParseException {
        if (html == null || !html.contains("class=\"releases")) {
            throw new ParseException("Не удалось разобрать главную страницу");
        }
        Models.HomeData h = new Models.HomeData();
        String rel = section(html, "class=\"releases layout\"");
        if (rel.isEmpty()) rel = section(html, "class='releases layout'");
        h.releases = parseCards(rel);
        String rec = section(html, "class=\"recomended layout\"");
        if (rec.isEmpty()) rec = section(html, "class='recomended layout'");
        h.recommended = parseCards(rec);
        String comp = section(html, "class=\"compilations layout\"");
        if (comp.isEmpty()) comp = section(html, "class='compilations layout'");
        h.compilations = parseCompilationTiles(comp);
        return h;
    }

    /** Cards returned by the get_releases API (day / week / month). */
    public static List<Models.Anime> parseReleases(String html) throws ParseException {
        if (html == null || !html.contains("<card-title")) {
            throw new ParseException("Не удалось загрузить обновления");
        }
        return parseCards(html);
    }

    // ------------------------------------------------------------- schedule

    /**
     * Weekly schedule from the get_schedule_list API. Each card is a usual title card plus
     * a &lt;p class='card-date'&gt; block with episode label and date/time:
     * &lt;span&gt;25 серия&lt;/span&gt;&lt;span&gt;22 Дек 16:00&lt;/span&gt;. "Нестабильно" (day 8) cards have no card-date.
     * The same title may appear in several day buckets — that reflects the site's data as is.
     */
    public static List<Models.ScheduleEntry> parseSchedule(String html, int day) {
        List<Models.ScheduleEntry> out = new ArrayList<>();
        if (html == null) return out;
        int pos = 0;
        while (true) {
            int s = html.indexOf("<card-title", pos);
            if (s < 0) break;
            int e = html.indexOf("</card-title>", s);
            if (e < 0) break;
            pos = e + 13;
            String blk = html.substring(s, pos);
            if (blk.contains("card--compilation")) continue;
            Models.Anime a = parseCardBlock(blk);
            if (a == null || a.url == null || !a.url.startsWith("/pages/")) continue;
            Models.ScheduleEntry se = new Models.ScheduleEntry();
            se.anime = a;
            se.day = day;
            String dateBlk = Html.first(blk, "<p class=['\"]card-date['\"]>(.*?)</p>", 1);
            if (dateBlk != null) {
                List<String> spans = new ArrayList<>();
                Matcher m = Pattern.compile("<span>(.*?)</span>", Pattern.DOTALL).matcher(dateBlk);
                while (m.find()) spans.add(Html.clean(m.group(1)));
                if (spans.size() >= 1) se.episode = spans.get(0);
                if (spans.size() >= 2) se.when = spans.get(1);
            }
            out.add(se);
        }
        return out;
    }

    // --------------------------------------------------------------- genres

    public static List<Models.Genre> parseGenres(String html) {
        LinkedHashMap<String, Models.Genre> m = new LinkedHashMap<>();
        if (html == null) return new ArrayList<>();
        Matcher mt = Pattern.compile("href=['\"]/genres/([a-z0-9-]+)/['\"][^>]*>(.*?)</a>", Pattern.DOTALL).matcher(html);
        while (mt.find()) {
            String slug = mt.group(1);
            String name = Html.clean(mt.group(2));
            if (name.isEmpty() || name.length() > 40 || name.contains("{")) continue;
            if (!m.containsKey(slug)) m.put(slug, new Models.Genre(slug, name));
        }
        return new ArrayList<>(m.values());
    }

    // ------------------------------------------------------------ title page

    private static final Pattern TITLE_TIMER = Pattern.compile(
            "(?is)<title-timer\\b[^>]*\\bends\\s*=\\s*['\"]([^'\"]+)['\"]");

    /**
     * Epoch millis of the next-episode countdown from the title page
     * ({@code <title-timer ends='2027-01-03 18:00:00'>}), or 0 when absent/unparseable.
     * The site's script parses the wall-clock value in the local timezone; we do the same.
     */
    public static long parseTitleTimerEnd(String html) {
        return parseTitleTimerEnd(html, TimeZone.getDefault());
    }

    /** Timezone-explicit variant used by tests. */
    public static long parseTitleTimerEnd(String html, TimeZone zone) {
        if (html == null) return 0L;
        Matcher matcher = TITLE_TIMER.matcher(html);
        if (!matcher.find()) return 0L;
        String raw = matcher.group(1).trim();
        String[] formats = {"yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss"};
        for (String format : formats) {
            try {
                SimpleDateFormat parser = new SimpleDateFormat(format, Locale.US);
                parser.setLenient(false);
                if (zone != null) parser.setTimeZone(zone);
                Date parsed = parser.parse(raw);
                if (parsed != null && parsed.getTime() > 0) return parsed.getTime();
            } catch (Exception ignored) {
                // try the next supported format
            }
        }
        return 0L;
    }

    /** Inner HTML of the first &lt;div&gt; whose opening tag matches openTagRegex; nested divs are balanced. */
    private static String innerOfFirstDiv(String html, String openTagRegex) {
        if (html == null) return null;
        Matcher open = Pattern.compile(openTagRegex, Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        if (!open.find()) return null;
        int start = open.end();
        int depth = 1;
        Matcher tags = Pattern.compile("<(/?)div\\b[^>]*>", Pattern.CASE_INSENSITIVE).matcher(html);
        tags.region(start, html.length());
        while (tags.find()) {
            if (tags.group(1).length() > 0) depth--; else depth++;
            if (depth == 0) return html.substring(start, tags.start());
        }
        return null;
    }

    public static Models.TitleInfo parseTitle(String html, String url) throws ParseException {
        if (html == null || (!html.contains("title-card") && !html.contains("title-player"))) {
            throw new ParseException("Не удалось разобрать страницу аниме");
        }
        Models.TitleInfo t = new Models.TitleInfo();
        t.url = url;
        int tc = html.indexOf("class=\"title-card\"");
        int tcStart = html.lastIndexOf("<div", tc);
        int pd = html.indexOf("<div class='player-discription'>");
        if (pd < 0) pd = html.indexOf("<div class=\"player-discription\">");
        if (pd < 0) pd = html.indexOf("<title-player");
        if (tcStart < 0) tcStart = 0;
        if (pd < tc) pd = html.length();
        String card = html.substring(tcStart, pd);

        t.aid = Html.toInt(Html.first(card, "data-aid=\"(\\d+)\"", 1), 0);
        if (t.aid == 0) t.aid = Html.toInt(Html.first(html, "<title-player[^>]*aid=\"(\\d+)\"", 1), 0);

        t.title = Html.clean(Html.first(card, "heading--title[^>]*>\\s*<h1>(.*?)</h1>", 1));
        if (t.title.isEmpty()) t.title = Html.clean(Html.first(html, "<h1>(.*?)</h1>", 1));

        t.altNames = Html.clean(Html.first(card, "itemprop=\"alternativeHeadline\">(.*?)<", 1));

        String poster = Html.first(card, "srcset=\"(/public/images/pages/282-414/[^\" ]+)", 1);
        if (poster == null) poster = Html.first(card, "content=\"(/public/images/pages/[^\"]+)\"", 1);
        if (poster == null) poster = Html.first(card, "<img[^>]*srcset=\"([^\" ]+)", 1);
        if (poster == null || poster.isEmpty()) {
            String p = Html.first(card, "href=\"(/public/images/pages/[^\"]+)\"", 1);
            if (p != null) poster = p.replace("/pages/", "/pages/178-256/");
        }
        t.poster = poster == null ? "" : poster;
        String full = Html.first(card, "href=\"(/public/images/pages/[^\"]+)\"", 1);
        t.fullPoster = full == null ? "" : full;

        // genres
        String tags = between(card, "<ul class=\"tag-list\">", "</ul>");
        Matcher gm = Pattern.compile("class=['\"]tag-link['\"][^>]*>(.*?)</a>", Pattern.DOTALL).matcher(tags);
        Matcher gh = Pattern.compile("href=['\"]/genres/([a-z0-9-]+)/['\"]").matcher(tags);
        List<String> gNames = new ArrayList<>();
        while (gm.find()) gNames.add(Html.clean(gm.group(1)));
        List<String> gSlugs = new ArrayList<>();
        while (gh.find()) gSlugs.add(gh.group(1));
        for (int i = 0; i < Math.min(gNames.size(), gSlugs.size()); i++) {
            if (!gNames.get(i).isEmpty()) t.genres.add(new Models.Genre(gSlugs.get(i), gNames.get(i)));
        }

        // Description: the site's title page has a dedicated expanded-area block
        // (<div class='expanded-area seo' itemprop='description'>). Prefer it so comments
        // or other later blocks can never leak into the description when the page has
        // no <title-player> sentinel (the old meta-block heuristic then scanned the
        // whole rest of the document).
        String explicitDesc = innerOfFirstDiv(html, "<div\\b[^>]*\\bitemprop\\s*=\\s*[\"']description[\"'][^>]*>");
        if (explicitDesc != null) {
            t.description = Html.clean(explicitDesc);
        }

        // meta
        int mb = card.indexOf("<div class=\"meta-block\">");
        if (mb < 0) mb = card.indexOf("<div class='meta-block'>");
        if (mb >= 0) {
            int lastDl = card.lastIndexOf("</dl>");
            if (lastDl > mb) {
                t.meta = parseMetaLines(card.substring(mb, lastDl + 5));
                if (t.description.isEmpty()) {
                    int descStart = lastDl + 5;
                    int closeMeta = card.indexOf("</div>", descStart);
                    if (closeMeta >= 0) descStart = closeMeta + 6;
                    // try to end before known blocks
                    int contentEnd = card.length();
                    String[] ends = new String[] {"<div class=\"chapters", "<div class='chapters", "<div class=\"player", "<div class='player", "<div class=\"screenshots", "<div class='screenshots"};
                    for (String e : ends) {
                        int p = card.indexOf(e, descStart);
                        if (p > descStart && p < contentEnd) contentEnd = p;
                    }
                    if (contentEnd == card.length()) {
                        int last = card.lastIndexOf("</div>");
                        if (last > descStart) contentEnd = last;
                    }
                    if (contentEnd > descStart) {
                        t.description = Html.clean(card.substring(descStart, contentEnd));
                    }
                }
            }
        }
        if (t.description.isEmpty()) {
            String d = Html.first(html, "(?is)<div[^>]*(?:id=\"full_desc\"|class=\"[^\"]*(?:content-desc|full-desc|title-desc|anime-desc|description)[^\"]*\")[^>]*>(.*?)</div>", 1);
            if (d == null) d = Html.first(html, "(?is)<p[^>]*(?:id=\"full_desc\"|class=\"[^\"]*(?:content-desc|full-desc|description)[^\"]*\")[^>]*>(.*?)</p>", 1);
            if (d == null) d = Html.first(html, "(?is)<meta[^>]*itemprop=\"description\"[^>]*content=\"([^\"]+)\"", 1);
            if (d == null) d = Html.first(html, "(?is)<div class='content plot'>\\s*(.*?)\\s*</div>", 1);
            if (d != null) t.description = Html.clean(d);
        }
        if (t.description.startsWith("Описание:")) {
            t.description = t.description.substring("Описание:".length()).trim();
        }
        t.status = statusFromMeta(t);
        t.episodes = t.metaValue("Эпизодов");
        t.season = t.metaValue("Сезон");
        t.country = t.metaValue("Страна");

        // episodes
        int cs = html.indexOf("class='chapters-select-list'");
        if (cs < 0) cs = html.indexOf("class=\"chapters-select-list\"");
        if (cs > 0) {
            int csEnd = html.indexOf("</div>", cs);
            if (csEnd > cs) {
                String seg = html.substring(cs, csEnd);
                Matcher em = Pattern.compile("<button[^>]*data-sid=['\"](\\d+)['\"][^>]*>(.*?)</button>", Pattern.DOTALL).matcher(seg);
                while (em.find()) {
                    String label = Html.clean(em.group(2));
                    if (label.isEmpty()) label = "Серия";
                    t.episodeList.add(new Models.Episode(em.group(1), label));
                }
            }
        }
        // players
        int ps = html.indexOf("class=\"player-select\"");
        if (ps < 0) ps = html.indexOf("class='player-select'");
        if (ps >= 0) {
            int pe = html.indexOf("</div>", ps);
            if (pe > ps) {
                String seg = html.substring(ps, pe);
                Matcher pm = Pattern.compile("data-player=['\"]([a-z0-9_]+)['\"][^>]*>(.*?)</button>", Pattern.DOTALL).matcher(seg);
                while (pm.find()) {
                    String key = pm.group(1);
                    String nm = Html.clean(Html.first(pm.group(2), "<span>(.*?)</span>", 1));
                    if (nm.isEmpty()) nm = Html.clean(pm.group(2));
                    t.players.add(new Models.Player(key, nm));
                }
            }
        }
        // site notice about licensing / regional restrictions (page-level "infoblock admin-notes")
        try {
            int npos = 0;
            while (true) {
                int nb = html.indexOf("infoblock admin-notes", npos);
                if (nb < 0) break;
                npos = nb + 20;
                int divStart = html.lastIndexOf("<div", nb);
                int divEnd = html.indexOf("</div>", nb);
                if (divStart < 0 || divEnd < 0 || divEnd <= divStart) continue;
                String openTag = html.substring(divStart, Math.min(nb + 80, divEnd));
                if (openTag.contains("admin-notes--player")) continue;
                String blk = html.substring(divStart, divEnd);
                String txt = Html.clean(Html.first(blk, "<p class=['\"]infoblock-text['\"][^>]*>(.*?)</p>", 1));
                if (txt.isEmpty()) txt = Html.clean(Html.first(blk, "<p[^>]*>(.*?)</p>", 1));
                if (txt.isEmpty()) continue;
                String low = txt.toLowerCase();
                boolean relevant = low.contains("лиценз") || low.contains("недоступ")
                        || low.contains("правообладател") || low.contains("заблокир");
                if (!relevant) continue;
                String href = Html.first(blk, "href=['\"](https?://[^'\"]+)['\"]", 1);
                String site = "";
                if (href != null && !href.isEmpty()) {
                    try {
                        String host = new java.net.URI(href).getHost();
                        if (host != null) {
                            host = host.toLowerCase();
                            if (host.startsWith("www.")) host = host.substring(4);
                            if (host.contains("ivi.ru")) site = "иви";
                            else site = host;
                        }
                    } catch (Exception ignored) {}
                    if (!site.isEmpty()) {
                        if (txt.endsWith("только на") || txt.endsWith(" на") || txt.endsWith("ресурсе")) {
                            txt = txt + " " + site;
                        }
                    }
                }
                t.notice = txt;
                t.noticeUrl = href == null ? "" : href;
                t.noticeSite = site;
                break;
            }
        } catch (Exception ignored) {}

        // other season/part cards from the "Порядок просмотра" (chronology) section
        try {
            String chron = null;
            for (String tag : new String[]{"<section class='chronology'>", "<section class=\"chronology\">"}) {
                int ci = html.indexOf(tag);
                if (ci >= 0) {
                    int ce = html.indexOf("</section>", ci);
                    if (ce >= 0) { chron = html.substring(ci, ce + "</section>".length()); break; }
                }
            }
            if (chron != null) {
                for (Models.Anime a : parseCards(chron)) {
                    if (a != null && a.url != null && !a.url.equals(t.url) && !t.seasonCards.contains(a)) {
                        t.seasonCards.add(a);
                    }
                }
            }
        } catch (Exception ignored) {}

        if (t.title.isEmpty()) throw new ParseException("Не удалось разобрать страницу аниме");
        return t;
    }

    private static String statusFromMeta(Models.TitleInfo t) {
        String s = t.metaValue("Статус");
        if (!s.isEmpty()) return s;
        String eps = t.metaValue("Эпизодов");
        String year = t.metaValue("Год");
        String type = t.metaValue("Тип");
        if (type.toLowerCase().contains("фильм")) return "Film";
        return "";
    }

    private static String between(String s, String start, String end) {
        if (s == null) return "";
        int a = s.indexOf(start);
        if (a < 0) return "";
        a += start.length();
        int b = s.indexOf(end, a);
        if (b < 0) return "";
        return s.substring(a, b);
    }

    // ---------------------------------------------------------------- search

    public static List<Models.Anime> parseSearchApi(String html) {
        List<Models.Anime> out = new ArrayList<>();
        if (html == null) return out;
        String[] parts = html.split("<div class='card card--search-result'>");
        if (parts.length <= 1) parts = html.split("<div class=\"card card--search-result\">");
        for (int i = 1; i < parts.length; i++) {
            String blk = parts[i];
            int end = blk.indexOf("<div class='card card--search-result'>");
            if (end > 0) blk = blk.substring(0, end);
            Models.Anime a = new Models.Anime();
            String poster = Html.first(blk, "class=['\"]card-image['\"][^>]*?src=['\"]([^'\"]+)['\"]", 1);
            a.poster = poster == null ? "" : poster;
            String url = Html.first(blk, "class=['\"]card-link['\"][^>]*?href=['\"]([^'\"]+)['\"]", 1);
            a.url = url == null ? "" : url;
            a.title = Html.clean(Html.first(blk, "class=['\"]card-link['\"][^>]*?>(.*?)</a>", 1));
            a.status = Html.clean(Html.first(blk, "class=['\"]card-name['\"]>(.*?)</p>", 1));
            if (!a.title.isEmpty() && a.url.startsWith("/pages/")) out.add(a);
        }
        return out;
    }

    public static List<Models.Anime> parseSearchPage(String html) throws ParseException {
        if (html == null || !html.contains("heading--search")) {
            throw new ParseException("Не удалось выполнить поиск");
        }
        int s = html.indexOf("<div class='title-list layout'>");
        if (s < 0) s = html.indexOf("<div class=\"title-list layout\">");
        if (s >= 0) {
            int e = html.indexOf("</main>", s);
            return parseCards(e > s ? html.substring(s, e) : html.substring(s));
        }
        return parseCards(html);
    }
}
