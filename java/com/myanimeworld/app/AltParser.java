package com.myanimeworld.app;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parsers for alternative sources: animego.me and animefox.org. */
public final class AltParser {
    private AltParser() {}

    public static class ParseException extends Exception {
        public ParseException(String m) { super(m); }
    }

    // ------------------------------------------------------------- animego

    public static List<Models.Anime> parseAnimeGoSearch(String html) {
        List<Models.Anime> out = new ArrayList<Models.Anime>();
        if (html == null) return out;
        LinkedHashSet<String> seen = new LinkedHashSet<String>();
        // Split only on card starts: "ani-grid__item " (space) avoids nested ani-grid__item-body/title/picture/genres.
        String marker = "<div class=\"ani-grid__item ";
        int pos = html.indexOf(marker);
        while (pos >= 0) {
            int next = html.indexOf(marker, pos + marker.length());
            String b = next >= 0 ? html.substring(pos, next) : html.substring(pos);
            pos = next;
            String href = Html.first(b, "href=\\\"(/anime/[^\\\"#]+)\\\"", 1);
            if (href == null) continue;
            if (href.equals("/anime/random") || !href.matches(".+-\\d+/?$")) continue;
            String url = Source.resolve(Source.baseFor(Source.ANIMEGO), href);
            if (!seen.add(url)) continue;
            Models.Anime a = new Models.Anime();
            a.source = Source.ANIMEGO;
            a.url = url;
            a.title = Html.clean(Html.first(b, "class=\\\"ani-grid__item-title[^\\\"]*\\\"[^>]*>[\\s\\S]*?<a[^>]*title=\\\"([^\\\"]+)\\\"", 1));
            if (a.title.isEmpty()) a.title = Html.clean(Html.first(b, "class=\\\"ani-grid__item-title[^\\\"]*\\\"[^>]*>[\\s\\S]*?<a[^>]*>(.*?)</a>", 1));
            a.poster = Html.first(b, "<img[^>]*src=\\\"([^\\\"]+)\\\"", 1);
            if (a.poster != null) a.poster = Source.resolve(Source.baseFor(Source.ANIMEGO), a.poster); else a.poster = "";
            String rating = Html.clean(Html.first(b, "rating-badge[^>]*>\\s*([0-9]+(?:\\.[0-9]+)?)", 1));
            if (!rating.isEmpty()) {
                try {
                    float rv = Float.parseFloat(rating.replace(',', '.'));
                    a.siteRating = Math.round(rv);
                } catch (Exception ignored) {}
            }
            // genres line: "Сериал / 2023" or "Фильм / 2022"
            String genresLine = "";
            Matcher gl = Pattern.compile("ani-grid__item-genres__link\\\"[^>]*>(.*?)</span>", Pattern.DOTALL).matcher(b);
            while (gl.find()) {
                String part = Html.clean(gl.group(1));
                if (part.isEmpty()) continue;
                if (!genresLine.isEmpty()) genresLine += " / ";
                genresLine += part;
                String low = part.toLowerCase(Locale.ROOT);
                if (a.status.isEmpty()) {
                    if (low.contains("фильм")) a.status = "Film";
                    else if (low.contains("сериал") || low.contains("тв")) a.status = "ТВ";
                    else if (low.contains("ova") || low.contains("ова")) a.status = "OVA";
                }
                if (a.year == 0) {
                    Matcher ym = Pattern.compile("(19|20)\\d{2}").matcher(part);
                    if (ym.find()) try { a.year = Integer.parseInt(ym.group()); } catch (Exception ignored) {}
                }
            }
            if (a.year == 0) {
                Matcher ym = Pattern.compile("(19|20)\\d{2}").matcher(genresLine);
                if (ym.find()) try { a.year = Integer.parseInt(ym.group()); } catch (Exception ignored) {}
            }
            // store orig title hint in country field? no. keep clean.
            out.add(a);
        }
        return out;
    }

    public static Models.TitleInfo parseAnimeGoTitle(String html, String url) throws ParseException {
        if (html == null || html.indexOf("entity__title") < 0) throw new ParseException("Не удалось разобрать страницу AnimeGO");
        Models.TitleInfo t = new Models.TitleInfo();
        t.source = Source.ANIMEGO;
        t.url = url;
        t.title = Html.clean(Html.first(html, "<h1[^>]*>(.*?)</h1>", 1));
        // synonyms
        String synBlock = Html.first(html, "entity__title-synonyms[\\\"'][^>]*>(.*?)</div>", 1);
        if (synBlock != null) {
            List<String> syns = new ArrayList<String>();
            Matcher sm = Pattern.compile("<li[^>]*>(.*?)</li>", Pattern.DOTALL).matcher(synBlock);
            while (sm.find()) {
                String v = Html.clean(sm.group(1));
                if (!v.isEmpty()) syns.add(v);
            }
            if (!syns.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (String s : syns) { if (sb.length() > 0) sb.append(" / "); sb.append(s); }
                t.altNames = sb.toString();
            }
        }
        // description from ld+json
        String ld = Html.first(html, "<script[^>]*type=\\\"application/ld\\+json\\\"[^>]*>(.*?)</script>", 1);
        if (ld != null) {
            try {
                JSONObject o = new JSONObject(ld);
                if (t.title.isEmpty()) t.title = o.optString("name", t.title);
                if (t.altNames.isEmpty()) t.altNames = o.optString("alternateName", "");
                t.description = o.optString("description", "");
                String img = o.optString("image", "");
                if (!img.isEmpty()) t.fullPoster = Source.resolve(Source.baseFor(Source.ANIMEGO), img);
                String date = o.optString("datePublished", "");
                if (date.length() >= 4) try { t.year = Integer.parseInt(date.substring(0,4)); } catch (Exception ignored) {}
            } catch (Exception ignored) {}
        }
        // poster fallback
        String poster = Html.first(html, "fancybox-trigger-cover[^>]*data-src=\\\"([^\\\"]+)\\\"", 1);
        if (poster == null) poster = Html.first(html, "property=\\\"og:image\\\"[^>]*content=\\\"([^\\\"]+)\\\"", 1);
        if (poster == null) poster = Html.first(html, "content=\\\"([^\\\"]+)\\\"[^>]*property=\\\"og:image\\\"", 1);
        if (poster != null) {
            poster = Source.resolve(Source.baseFor(Source.ANIMEGO), poster);
            t.poster = poster;
            if (t.fullPoster.isEmpty()) t.fullPoster = poster;
        }
        // rating
        String rv = Html.clean(Html.first(html, "entity-rating__value[^>]*>(.*?)</div>", 1));
        if (!rv.isEmpty()) {
            try { t.siteRating = Math.round(Float.parseFloat(rv.replace(',', '.'))); } catch (Exception ignored) {}
        }

        // meta rows: <div class="g-col-5 ...">Label</div> <div class="g-col-7 ..." ...>Value</div>
        Pattern rowP = Pattern.compile("<div class=\\\"g-col-5[^\\\"]*\\\">(.*?)</div>\\s*<div class=\\\"g-col-7[^\\\"]*\\\"[^>]*>(.*?)</div>", Pattern.DOTALL);
        Matcher rm = rowP.matcher(html);
        while (rm.find()) {
            String label = Html.clean(rm.group(1));
            String valHtml = rm.group(2);
            String val = Html.clean(valHtml);
            if (label.isEmpty() || val.isEmpty()) continue;
            // normalize some labels
            String key = label;
            if (key.toLowerCase(Locale.ROOT).startsWith("эпиз")) key = "Эпизоды";
            if (key.toLowerCase(Locale.ROOT).startsWith("тип")) key = "Тип";
            if (key.toLowerCase(Locale.ROOT).startsWith("статус")) key = "Статус";
            if (key.toLowerCase(Locale.ROOT).startsWith("жанр")) key = "Жанры";
            if (key.toLowerCase(Locale.ROOT).startsWith("озвуч")) key = "Озвучка";
            if (key.toLowerCase(Locale.ROOT).startsWith("рейтинг mpaa") || key.toLowerCase(Locale.ROOT).equals("рейтинг")) key = "Возраст";
            if (key.toLowerCase(Locale.ROOT).startsWith("возраст")) key = "Возраст";
            if (key.toLowerCase(Locale.ROOT).startsWith("выпуск")) key = "Выпуск";
            if (key.toLowerCase(Locale.ROOT).startsWith("сезон")) key = "Сезон";
            if (key.toLowerCase(Locale.ROOT).startsWith("длитель")) key = "Длительность";
            if (key.toLowerCase(Locale.ROOT).startsWith("студ")) key = "Студия";
            t.meta.put(key, val);

            // genres
            if ("Жанры".equals(key)) {
                Matcher am = Pattern.compile("<a[^>]*href=\\\"(/anime/genre/[^\\\"]+)\\\"[^>]*>(.*?)</a>", Pattern.DOTALL).matcher(valHtml);
                while (am.find()) {
                    String slug = am.group(1);
                    int sl = slug.lastIndexOf('/');
                    if (sl >= 0) slug = slug.substring(sl + 1);
                    String name = Html.clean(am.group(2));
                    if (!name.isEmpty()) t.genres.add(new Models.Genre(slug, name));
                }
            }
        }

        t.status = t.metaValue("Статус");
        t.episodes = t.metaValue("Эпизоды");
        t.season = t.metaValue("Сезон");
        // year from meta (Сезон: Осень 2020 / Выпуск: с 3 октября 2020)
        if (t.year == 0) {
            String ysrc = t.metaValue("Выпуск") + " " + t.metaValue("Сезон");
            Matcher ym = Pattern.compile("(19|20)\\d{2}").matcher(ysrc);
            if (ym.find()) try { t.year = Integer.parseInt(ym.group()); } catch (Exception ignored) {}
        }

        if (t.title.isEmpty()) throw new ParseException("Не удалось разобрать страницу AnimeGO");
        return t;
    }

    public static String parseAnimeGoPlayerLoader(String html) {
        if (html == null) return null;
        String v = Html.first(html, "data-anime-player-loader-url-value=\\\"([^\\\"]+)\\\"", 1);
        if (v == null || v.isEmpty()) return null;
        return v;
    }

    /** Parse player content JSON (data.content HTML) into episodes + players. */
    public static void parseAnimeGoPlayerContent(Models.TitleInfo t, String contentHtml) {
        if (t == null || contentHtml == null) return;
        String html = Html.decode(contentHtml.replace("\\/", "/"));
        // episodes
        t.episodeList.clear();
        Pattern epP = Pattern.compile("<div[^>]*data-episode=\\\"(\\d+)\\\"[^>]*>", Pattern.DOTALL);
        Matcher em = epP.matcher(html);
        LinkedHashSet<String> seen = new LinkedHashSet<String>();
        while (em.find()) {
            String tag = em.group(0);
            String sid = firstAttr(tag, "data-episode");
            if (sid == null || !seen.add(sid)) continue;
            String num = firstAttr(tag, "data-episode-number");
            String label = num != null && !num.isEmpty() ? ("Серия " + num) : ("Серия " + (t.episodeList.size() + 1));
            t.episodeList.add(new Models.Episode(sid, label));
        }
        // players (provider buttons)
        t.players.clear();
        Pattern pP = Pattern.compile("<button[^>]*data-anime-player-target=\\\"provider\\\"[^>]*>(.*?)</button>", Pattern.DOTALL);
        Matcher pm = pP.matcher(html);
        while (pm.find()) {
            String tag = pm.group(0);
            String binner = pm.group(1);
            String pslug = firstAttr(tag, "data-provider-slug");
            String pname = firstAttr(tag, "data-provider-title");
            String tid = firstAttr(tag, "data-translation-id");
            if (tid == null || tid.isEmpty()) tid = firstAttr(tag, "data-ptranslation");
            String tname = firstAttr(tag, "data-translation-title");
            String purl = firstAttr(tag, "data-player");
            boolean broken = tag.contains("player-error");
            if (pname == null || pname.isEmpty()) pname = pslug == null ? "Плеер" : pslug;
            String key = "alt:" + (tid == null ? "" : tid) + ":" + (pslug == null ? pname : pslug);
            String label = (tname == null || tname.isEmpty() ? "Озвучка" : tname) + " · " + pname;
            if (broken) label = label + " (ошибка)";
            Models.Player p = new Models.Player(key, label, purl == null ? "" : purl, pslug == null ? "" : pslug, tid == null ? "" : tid, broken);
            t.players.add(p);
        }
        // if no provider buttons, try translation buttons to at least show something (rare)
        if (t.players.isEmpty()) {
            Pattern tP = Pattern.compile("<button[^>]*data-anime-player-target=\\\"translation\\\"[^>]*>(.*?)</button>", Pattern.DOTALL);
            Matcher tm = tP.matcher(html);
            while (tm.find()) {
                String tag = tm.group(0);
                String inner = tm.group(1);
                String tid = firstAttr(tag, "data-translation");
                String name = Html.clean(Html.first(inner, "<span[^>]*class=\\\"text-truncate\\\"[^>]*>(.*?)</span>", 1));
                if (name.isEmpty()) name = Html.clean(inner);
                boolean broken = inner.contains("error__player") && !inner.contains("d-none");
                String key = "alt:" + (tid == null ? "" : tid) + ":unknown";
                Models.Player p = new Models.Player(key, name + (broken ? " (ошибка)" : ""), "", "", tid == null ? "" : tid, broken);
                t.players.add(p);
            }
        }
    }

    private static String firstAttr(String tag, String attr) {
        if (tag == null) return null;
        Matcher m = Pattern.compile(Pattern.quote(attr) + "=\\\"([^\\\"]*)\\\"").matcher(tag);
        if (m.find()) return Html.decode(m.group(1));
        return null;
    }

    // ============================================================ AnimeGO Updates (home)
    // ============================================================

    /** Parse "Обновления аниме" block from AnimeGO home page. */
    public static java.util.List<Models.Anime> parseAnimeGoUpdates(String html) {
        java.util.ArrayList<Models.Anime> out = new java.util.ArrayList<Models.Anime>();
        if (html == null || html.isEmpty()) return out;
        int h = html.indexOf("Обновления аниме");
        if (h < 0) return out;
        String block = html.substring(h);
        // limit to this widget/card - cut before schedule or next major section
        int next = block.length();
        int sched = block.indexOf("Расписание аниме");
        if (sched > 0 && sched < next) next = sched;
        int sched2 = block.indexOf("data-controller=\"anime-schedule\"");
        if (sched2 > 0 && sched2 < next) next = sched2;
        int h3 = block.indexOf("<h3", 50);
        if (h3 > 0 && h3 < next) next = h3;
        String sec = block.substring(0, Math.min(block.length(), Math.max(next, 0)));
        java.util.regex.Pattern itemP = java.util.regex.Pattern.compile(
                "<a[^>]*class=\"[^\"]*aw-item[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>",
                java.util.regex.Pattern.CASE_INSENSITIVE);
        java.util.regex.Matcher im = itemP.matcher(sec);
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<String>();
        while (im.find()) {
            String href = im.group(1).trim();
            String ib = im.group(2);
            String title = Html.clean(Html.first(ib, "class=\"[^\"]*aw-name[^\"]*\"[^>]*>(.*?)</div>", 1));
            String poster = Html.first(ib, "<img[^>]*src=\"([^\"]+)\"", 1);
            if (poster == null) poster = Html.first(ib, "data-src=\"([^\"]+)\"", 1);
            String metaRaw = Html.first(ib, "class=\"[^\"]*aw-meta[^\"]*\"[^>]*>(.*?)</div>", 1);
            String epInfo = "";
            if (metaRaw != null) {
                String meta = Html.clean(metaRaw).replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
                // e.g. "Серии 8 · AniLiberty — Сегодня, 05:30"
                // keep compact: episode + time
                java.util.regex.Matcher epm = java.util.regex.Pattern.compile("(Сери[ия]\\s*\\d+[^—]*)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(meta);
                String ep = epm.find() ? epm.group(1).trim() : "";
                java.util.regex.Matcher tm = java.util.regex.Pattern.compile("(Сегодня[^$]*|Вчера[^$]*|\\d{1,2}:\\d{2})$", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(meta);
                // better extract time part after em dash
                String when = "";
                int dash = meta.lastIndexOf('—');
                if (dash < 0) dash = meta.lastIndexOf('-');
                if (dash >= 0 && dash + 1 < meta.length()) when = meta.substring(dash + 1).trim();
                if (ep.isEmpty()) ep = meta;
                if (!when.isEmpty() && !ep.toLowerCase(java.util.Locale.ROOT).contains(when.toLowerCase(java.util.Locale.ROOT))) {
                    epInfo = (ep + " · " + when).trim();
                } else {
                    epInfo = ep;
                }
                if (epInfo.length() > 60) epInfo = epInfo.substring(0, 60).trim();
            }
            if (title.isEmpty() || href.isEmpty()) continue;
            String url = Source.resolve("https://animego.me", href);
            // strip #player anchor for title page identity
            int hash = url.indexOf('#');
            if (hash > 0) url = url.substring(0, hash);
            if (!seen.add(url)) continue;
            Models.Anime a = new Models.Anime();
            a.source = Source.ANIMEGO;
            a.title = title;
            a.url = url;
            a.poster = poster == null ? "" : Source.resolve("https://animego.me", poster);
            // store update info in episodes field for display
            a.episodes = epInfo;
            out.add(a);
        }
        return out;
    }

    // ============================================================ AnimeGO Schedule
    // ============================================================

    /** Parse AnimeGO weekly schedule from the home page (https://animego.me/). */
    public static java.util.List<Models.ScheduleEntry> parseAnimeGoSchedule(String html) {
        java.util.ArrayList<Models.ScheduleEntry> out = new java.util.ArrayList<Models.ScheduleEntry>();
        if (html == null || html.isEmpty()) return out;
        int idx = html.indexOf("data-controller=\"anime-schedule\"");
        if (idx < 0) idx = html.toLowerCase(java.util.Locale.ROOT).indexOf("anime-schedule");
        String block = idx >= 0 ? html.substring(idx) : html;
        java.util.regex.Pattern dayP = java.util.regex.Pattern.compile(
                "<div class=\"aw-day[\\s\\S]*?<span class=\"schedule-day\">([^<]+)</span>[\\s\\S]*?<div class=\"d-grid gap-2\">([\\s\\S]*?)(?=<div class=\"aw-day|$)",
                java.util.regex.Pattern.CASE_INSENSITIVE);
        java.util.regex.Matcher dm = dayP.matcher(block);
        while (dm.find()) {
            String dayName = Html.clean(dm.group(1)).toLowerCase(java.util.Locale.ROOT);
            int day = animeGoDayNum(dayName);
            String body = dm.group(2);
            java.util.regex.Pattern itemP = java.util.regex.Pattern.compile(
                    "<a[^>]*class=\"[^\"]*aw-item[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>",
                    java.util.regex.Pattern.CASE_INSENSITIVE);
            java.util.regex.Matcher im = itemP.matcher(body);
            while (im.find()) {
                String href = im.group(1).trim();
                String ib = im.group(2);
                String title = Html.clean(Html.first(ib, "class=\"[^\"]*aw-name[^\"]*\"[^>]*>(.*?)</div>", 1));
                String poster = Html.first(ib, "<img[^>]*src=\"([^\"]+)\"", 1);
                if (poster == null) poster = Html.first(ib, "data-src=\"([^\"]+)\"", 1);
                String meta = Html.first(ib, "class=\"[^\"]*aw-meta[^\"]*\"[^>]*>(.*?)</div>", 1);
                String episode = "";
                String total = "";
                String time = "";
                if (meta != null) {
                    String metaClean = Html.clean(meta).replace('\u00A0', ' ').trim();
                    java.util.regex.Matcher epm = java.util.regex.Pattern.compile("Серия\\s*(\\d+)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(metaClean);
                    if (epm.find()) episode = "Серия " + epm.group(1);
                    java.util.regex.Matcher tot = java.util.regex.Pattern.compile("\\(из\\s*([^)]+)\\)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(metaClean);
                    if (tot.find()) total = tot.group(1).trim();
                    java.util.regex.Matcher tm = java.util.regex.Pattern.compile("(\\d{1,2}:\\d{2})").matcher(metaClean);
                    if (tm.find()) time = tm.group(1);
                }
                if (title.isEmpty() || href.isEmpty()) continue;
                Models.ScheduleEntry se = new Models.ScheduleEntry();
                se.day = day;
                se.episode = episode;
                se.when = time;
                se.anime = new Models.Anime();
                se.anime.title = title;
                se.anime.url = Source.resolve("https://animego.me", href);
                se.anime.poster = poster == null ? "" : Source.resolve("https://animego.me", poster);
                se.anime.source = Source.ANIMEGO;
                if (!total.isEmpty()) se.anime.episodes = total;
                out.add(se);
            }
        }
        return out;
    }

    private static int animeGoDayNum(String dayName) {
        if (dayName == null) return 1;
        String d = dayName.trim().toLowerCase(java.util.Locale.ROOT);
        if (d.startsWith("пон")) return 1;
        if (d.startsWith("вто")) return 2;
        if (d.startsWith("сре")) return 3;
        if (d.startsWith("чет")) return 4;
        if (d.startsWith("пят")) return 5;
        if (d.startsWith("суб")) return 6;
        if (d.startsWith("вос")) return 7;
        return 1;
    }

    public static List<Models.Anime> parseAnimeFoxCatalog(String html) {
        // catalog pages use the same <article class="short ..."> cards as search
        List<Models.Anime> list = parseAnimeFoxSearch(html);
        if (!list.isEmpty()) return list;
        return new ArrayList<Models.Anime>();
    }

    public static List<Models.Anime> parseAnimeGoCatalog(String html) {
        List<Models.Anime> out = new ArrayList<Models.Anime>();
        if (html == null) return out;
        LinkedHashSet<String> seen = new LinkedHashSet<String>();
        Pattern cardP = Pattern.compile("<div class=\\\"ani-list__item d-flex g-col-12[^\\\"]*\\\"(.*?)(?=<div class=\\\"ani-list__item d-flex g-col-12|<nav|<div class=\\\"container|<footer|$)", Pattern.DOTALL);
        Matcher m = cardP.matcher(html);
        while (m.find()) {
            String b = m.group(1);
            String href = Html.first(b, "href=\\\"(/anime/[^\\\"#]+)\\\"", 1);
            if (href == null) continue;
            if (href.equals("/anime/random") || !href.matches(".+-\\d+/?$")) continue;
            String url = Source.resolve(Source.baseFor(Source.ANIMEGO), href);
            if (!seen.add(url)) continue;
            Models.Anime a = new Models.Anime();
            a.source = Source.ANIMEGO;
            a.url = url;
            a.title = Html.clean(Html.first(b, "class=\\\"ani-list__item-title[^\\\"]*\\\"[^>]*>[\\s\\S]*?<a[^>]*title=\\\"([^\\\"]+)\\\"", 1));
            if (a.title.isEmpty()) a.title = Html.clean(Html.first(b, "class=\\\"ani-list__item-title[^\\\"]*\\\"[^>]*>[\\s\\S]*?<a[^>]*>(.*?)</a>", 1));
            String poster = Html.first(b, "<img[^>]*src=\\\"([^\\\"]+)\\\"", 1);
            if (poster != null && !poster.startsWith("data:")) a.poster = Source.resolve(Source.baseFor(Source.ANIMEGO), poster);
            Matcher gl = Pattern.compile("ani-list__item-genres__link[^>]*>(.*?)</a>", Pattern.DOTALL).matcher(b);
            while (gl.find()) {
                String part = Html.clean(gl.group(1));
                if (part.isEmpty()) continue;
                String low = part.toLowerCase(Locale.ROOT);
                if (a.status.isEmpty()) {
                    if (low.contains("фильм")) a.status = "Film";
                    else if (low.contains("тв")) a.status = "ТВ";
                    else if (low.contains("ova") || low.contains("ова") || low.contains("ona")) a.status = "OVA";
                }
                if (a.year == 0) {
                    Matcher ym = Pattern.compile("(19|20)\\d{2}").matcher(part);
                    if (ym.find()) try { a.year = Integer.parseInt(ym.group()); } catch (Exception ignored) {}
                }
            }
            if (a.year == 0) {
                Matcher ym = Pattern.compile(">(19|20)\\d{2}<").matcher(b);
                if (ym.find()) try { a.year = Integer.parseInt(ym.group().replaceAll("[^0-9]","")); } catch (Exception ignored) {}
            }
            out.add(a);
        }
        if (out.isEmpty()) return parseAnimeGoSearch(html);
        return out;
    }

    // ------------------------------------------------------------- animefox

    public static List<Models.Anime> parseAnimeFoxSearch(String html) {
        List<Models.Anime> out = new ArrayList<Models.Anime>();
        if (html == null) return out;
        LinkedHashSet<String> seen = new LinkedHashSet<String>();
        Pattern cardP = Pattern.compile("<article\\s+class=[\\\"']short[^\\\"']*[\\\"'][^>]*>(.*?)</article>", Pattern.DOTALL);
        Matcher m = cardP.matcher(html);
        while (m.find()) {
            String b = m.group(1);
            String href = Html.first(b, "data-innerlink=\\\"([^\\\"]+)\\\"", 1);
            if (href == null) href = Html.first(b, "data-innerlink='([^']+)'", 1);
            if (href == null) href = Html.first(b, "href=\\\"((?:https?://[^\\\"]+)?/[^\\\"]*\\d+-[^\\\"]+\\.html)\\\"", 1);
            if (href == null) href = Html.first(b, "href=\\\"((?:https?://[^\\\"]+)?/anime/[^\\\"]+)\\\"", 1);
            if (href == null) href = Html.first(b, "data-href=\\\"([^\"]+)\\\"", 1);
            if (href == null) continue;
            String url = Source.resolve(Source.baseFor(Source.ANIMEFOX), href);
            if (!seen.add(url)) continue;
            Models.Anime a = new Models.Anime();
            a.source = Source.ANIMEFOX;
            a.url = url;
            a.title = Html.clean(Html.first(b, "<h2[^>]*>(.*?)</h2>", 1));
            if (a.title.isEmpty()) a.title = Html.clean(Html.first(b, "title=\\\"Смотреть:([^\\\"]+)\\\"", 1));
            if (a.title.isEmpty()) a.title = Html.clean(Html.first(b, "title='Смотреть:([^']+)'", 1));
            String poster = Html.first(b, "<img[^>]*data-src=\\\"([^\\\"]+)\\\"", 1);
            if (poster == null) poster = Html.first(b, "<img[^>]*src=\\\"([^\\\"]+)\\\"", 1);
            if (poster != null && !poster.startsWith("data:")) a.poster = Source.resolve(Source.baseFor(Source.ANIMEFOX), poster);
            String rating = Html.clean(Html.first(b, "rate_nums\\\"[^>]*>(.*?)</div>", 1));
            if (!rating.isEmpty()) try { a.siteRating = Math.round(Float.parseFloat(rating.replace(',', '.'))); } catch (Exception ignored) {}
            String cat = Html.clean(Html.first(b, "short-cat\\\"[^>]*>(.*?)</div>", 1));
            if (!cat.isEmpty()) {
                String[] parts = cat.split(",");
                for (String p2 : parts) {
                    String t2 = p2.trim();
                    if (t2.isEmpty()) continue;
                    if (a.year == 0) {
                        Matcher ym = Pattern.compile("^(19|20)\\d{2}$").matcher(t2);
                        if (ym.find()) { try { a.year = Integer.parseInt(t2); } catch (Exception ignored) {} continue; }
                    }
                    String low = t2.toLowerCase(Locale.ROOT);
                    if (a.status.isEmpty()) {
                        if (low.equals("фильм") || low.equals("полнометражка")) a.status = "Film";
                        else if (low.equals("ova") || low.equals("она") || low.equals("ona")) a.status = "OVA";
                        else if (low.equals("тв-сериал") || low.equals("сериал")) a.status = "ТВ";
                    }
                }
            }
            String eps = Html.clean(Html.first(b, "series-badge\\\"[^>]*>(.*?)</div>", 1));
            if (!eps.isEmpty()) a.episodes = eps;
            out.add(a);
        }
        return out;
    }

    public static List<Models.Genre> parseAnimeGoGenres(String html) {
        List<Models.Genre> out = new ArrayList<Models.Genre>();
        if (html == null) return out;
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<String>();
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("<input[^>]*name=\"(genres_[0-9]+)\"[^>]*>");
        java.util.regex.Matcher m = p.matcher(html);
        while (m.find()) {
            String tag = m.group(0);
            if (tag.contains("data-indeterminate=\"true\"")) continue;
            String val = Html.first(tag, "value=\"([^\"]+)\"", 1);
            String name = Html.first(tag, "data-text=\"([^\"]+)\"", 1);
            if (val == null || val.isEmpty() || name == null || name.isEmpty()) continue;
            name = Html.clean(name);
            if (!seen.add(val)) continue;
            out.add(new Models.Genre(val, name));
        }
        return out;
    }

    /** Build AnimeGO filter query params for selected genre slugs using the randomized field names from the filter page. */
    public static String buildAnimeGoGenreQuery(String html, java.util.Set<String> selectedValues) {
        if (html == null || selectedValues == null || selectedValues.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("<input[^>]*name=\"(genres_[0-9]+)\"[^>]*>");
        java.util.regex.Matcher m = p.matcher(html);
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<String>();
        while (m.find()) {
            String tag = m.group(0);
            if (tag.contains("data-indeterminate=\"true\"")) continue;
            String val = Html.first(tag, "value=\"([^\"]+)\"", 1);
            String field = m.group(1);
            if (val == null || field == null) continue;
            if (!selectedValues.contains(val)) continue;
            if (!seen.add(val)) continue;
            sb.append("&").append(Html.enc(field)).append("=").append(Html.enc(val));
        }
        return sb.toString();
    }

    /** Extract data-frame / iframePlayer-<id> post id from AnimeFox page HTML. */
    public static String parseAnimeFoxFrameId(String html) {
        if (html == null) return null;
        String id = Html.first(html, "data-frame=\"(\\d+)\"", 1);
        if (id == null) id = Html.first(html, "id=\"iframePlayer-(\\d+)\"", 1);
        if (id == null) id = Html.first(html, "iframePlayer-(\\d+)", 1);
        return id;
    }

    /** Parse iframePlayer AJAX JSON response into players/episodes. */
    public static void parseAnimeFoxIframePlayer(Models.TitleInfo t, String jsonResp, String postId) {
        if (t == null || jsonResp == null) return;
        try {
            JSONObject o = new JSONObject(jsonResp);
            if (!o.optBoolean("success", false)) return;
            String playerHtml = o.optString("player", "");
            String selectorsHtml = o.optString("selectors", "");
            if (playerHtml != null && !playerHtml.isEmpty()) {
                String ph = Html.decode(playerHtml.replace("\\/", "/"));
                String src = Html.first(ph, "<iframe[^>]*src=\\\"([^\\\"]+)\\\"", 1);
                if (src == null) src = Html.first(ph, "src=\\\"([^\\\"]+)\\\"", 1);
                if (src == null) src = Html.first(ph, "<iframe[^>]*src='([^']+)'", 1);
                if (src == null) src = Html.first(ph, "data-video-src=\\\"([^\\\"]+)\\\"", 1);
                if (src == null) src = Html.first(ph, "data-src=\\\"([^\\\"]+)\\\"", 1);
                if (src != null && !src.isEmpty()) {
                    src = Source.resolve("https://www.animefox.org", Html.decode(src));
                    boolean exists = false;
                    for (Models.Player p : t.players) { if (p != null && src.equals(p.url)) { exists = true; break; } }
                    if (!exists) {
                        String pName = src.contains("tentacl.su") ? "Плеер (WebView)" : "Kodik (WebView)";
                        String pKey = src.contains("tentacl.su") ? "web:tentacl" : "web:kodik";
                        t.players.clear();
                        t.players.add(new Models.Player(pKey, pName, src, src.contains("tentacl.su") ? "tentacl" : "kodik", "", false));
                    }
                }
            }
            if (selectorsHtml != null && !selectorsHtml.isEmpty()) {
                String sh = Html.decode(selectorsHtml.replace("\\/", "/"));
                // detect select name (e.g. "series")
                String selName = Html.first(sh, "<select[^>]*name=\\\"([^\\\"]+)\\\"", 1);
                if (selName == null || selName.trim().isEmpty()) selName = "series";
                selName = selName.trim();
                java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<String>();
                java.util.ArrayList<Models.Episode> eps = new java.util.ArrayList<Models.Episode>();
                java.util.regex.Matcher om = java.util.regex.Pattern.compile("<option[^>]*value=\\\"([^\\\"]+)\\\"[^>]*>([^<]+)</option>", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(sh);
                while (om.find()) {
                    String val = om.group(1).trim();
                    String label = Html.clean(om.group(2));
                    if (val.isEmpty() || label.isEmpty()) continue;
                    if (!seen.add(val)) continue;
                    eps.add(new Models.Episode("afep:" + (postId == null ? "" : postId) + ":" + selName + "=" + val, label));
                }
                if (eps.isEmpty()) {
                    java.util.regex.Matcher lm = java.util.regex.Pattern.compile("<li[^>]*data-value=\\\"([^\\\"]+)\\\"[^>]*>([^<]+)</li>", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(sh);
                    while (lm.find()) {
                        String val = lm.group(1).trim();
                        String label = Html.clean(lm.group(2));
                        if (val.isEmpty() || label.isEmpty()) continue;
                        if (!seen.add(val)) continue;
                        eps.add(new Models.Episode("afep:" + (postId == null ? "" : postId) + ":" + selName + "=" + val, label));
                    }
                }
                if (!eps.isEmpty()) {
                    t.episodeList.clear();
                    t.episodeList.addAll(eps);
                }
            }
        } catch (Exception ignored) {}
    }

    public static Models.TitleInfo parseAnimeFoxTitle(String html, String url) throws ParseException {
        if (html == null || html.indexOf("full_poster") < 0 && html.indexOf("class=\"full\"") < 0 && html.indexOf("<h1") < 0) {
            throw new ParseException("Не удалось разобрать страницу AnimeFox");
        }
        Models.TitleInfo t = new Models.TitleInfo();
        t.source = Source.ANIMEFOX;
        t.url = url;
        String h1 = Html.clean(Html.first(html, "<h1[^>]*>(.*?)</h1>", 1));
        // split "Русское / Original"
        if (h1.contains(" / ")) {
            int k = h1.indexOf(" / ");
            t.title = h1.substring(0, k).trim();
            t.altNames = h1.substring(k + 3).trim();
        } else {
            t.title = h1;
        }
        String sub = Html.clean(Html.first(html, "<div class=\\\"subtitle\\\"[^>]*>(.*?)</div>", 1));
        if (t.altNames.isEmpty() && !sub.isEmpty() && !sub.equalsIgnoreCase(t.title)) t.altNames = sub;

        String poster = Html.first(html, "id=\\\"full_poster\\\"[\\s\\S]*?<img[^>]*src=\\\"([^\\\"]+)\\\"", 1);
        if (poster == null) poster = Html.first(html, "<img[^>]*src=\\\"([^\\\"]+)\\\"[^>]*class=\\\"[^\"]*poster", 1);
        if (poster != null && !poster.startsWith("data:")) {
            t.poster = Source.resolve(Source.baseFor(Source.ANIMEFOX), poster);
            t.fullPoster = t.poster;
        }
        // rating
        String rtxt = Html.clean(Html.first(html, "frate_nums\\\"[^>]*>(.*?)</div>", 1));
        // "0 / 10 Голосов: 0"
        Matcher rmRate = Pattern.compile("([0-9]+(?:[\\.,][0-9]+)?)").matcher(rtxt);
        if (rmRate.find()) {
            try { float rv = Float.parseFloat(rmRate.group(1).replace(',', '.')); if (rv > 0) t.siteRating = Math.round(rv); } catch (Exception ignored) {}
        }
        // description
        t.description = Html.clean(Html.first(html, "<p id=\\\"full_desc\\\"[^>]*>(.*?)</p>", 1));

        // meta list
        String ul = Html.first(html, "<ul class=\\\"full_list-col\\\">(.*?)</ul>", 1);
        if (ul != null) {
            Pattern liP = Pattern.compile("<li[^>]*>(.*?)</li>", Pattern.DOTALL);
            Matcher lm = liP.matcher(ul);
            while (lm.find()) {
                String li = lm.group(1);
                String label = Html.clean(Html.first(li, "<span[^>]*>(.*?)</span>", 1));
                String val = Html.clean(li);
                if (!label.isEmpty() && val.startsWith(label)) val = val.substring(label.length()).trim();
                if (val.startsWith(":")) val = val.substring(1).trim();
                if (label.isEmpty() || val.isEmpty()) continue;
                String key = label.replace(":", "").trim();
                String low = key.toLowerCase(Locale.ROOT);
                if (low.startsWith("категори")) {
                    // categories include type/year/genres etc
                    key = "Жанры";
                    // parse genres links
                    Matcher gm = Pattern.compile("<a[^>]*href=\\\"([^\\\"]+)\\\"[^>]*>(.*?)</a>", Pattern.DOTALL).matcher(li);
                    List<String> gnames = new ArrayList<String>();
                    while (gm.find()) {
                        String n = Html.clean(gm.group(2));
                        String lh = gm.group(1).toLowerCase(Locale.ROOT);
                        if (n.isEmpty()) continue;
                        if (lh.contains("/anime/") && n.matches("(19|20)\\d{2}")) { if (t.year==0) try{t.year=Integer.parseInt(n);}catch(Exception ignored){} continue; }
                        if (n.equalsIgnoreCase("Аниме") || n.equalsIgnoreCase("Озвучка") || n.equalsIgnoreCase("Субтитры")) continue;
                        if (lh.contains("/voice/")) continue;
                        // keep full href/path as slug so we can open the real genre page (anime/hentai/3d-hentai)
                        String slug = gm.group(1).trim();
                        gnames.add(n);
                        t.genres.add(new Models.Genre(slug, n));
                    }
                    // val as text
                    val = Html.clean(li).replaceFirst("^Категории:?\\s*", "");
                } else if (low.startsWith("озвуч")) key = "Озвучка";
                else if (low.startsWith("год")) { key = "Год"; if (t.year==0) { Matcher ym=Pattern.compile("(19|20)\\d{2}").matcher(val); if(ym.find()) try{t.year=Integer.parseInt(ym.group());}catch(Exception ignored){} } }
                else if (low.startsWith("тип")) key = "Тип";
                else if (low.startsWith("эпиз")) key = "Эпизоды";
                else if (low.startsWith("сезон")) key = "Сезон";
                else if (low.startsWith("выход")) key = "Выпуск";
                else if (low.startsWith("режисс")) key = "Режиссёр";
                else if (low.startsWith("студ")) key = "Студия";
                t.meta.put(key, val);
            }
        }
        t.episodes = t.metaValue("Эпизоды");
        t.season = t.metaValue("Сезон");
        t.status = t.metaValue("Тип");
        if (t.status.isEmpty()) t.status = t.metaValue("Статус");

        // player iframe (group 0: patterns have no capturing group)
        String iframe = Html.first(html, "id=\\\"cinema\\\"[\\s\\S]*?<iframe[^>]*class=\\\"[^\\\"]*iframePlayer[^\\\"]*\\\"[^>]*>", 0);
        if (iframe == null) iframe = Html.first(html, "<iframe[^>]*class=\\\"[^\\\"]*iframePlayer[^\\\"]*\\\"[^>]*>", 0);
        if (iframe == null) iframe = Html.first(html, "id=\\\"cinema\\\"[\\s\\S]*?<iframe[^>]*>", 0);
        if (iframe == null) iframe = Html.first(html, "<iframe[^>]*(?:kodik|aniboom|tentacl)[^>]*>", 0);
        // newer AnimeFox pages use a clickable facade div instead of an iframe
        if (iframe == null) iframe = Html.first(html, "id=\\\"cinema\\\"[\\s\\S]*?<(?:div|a)[^>]*class=\\\"[^\\\"]*iframePlayer[^\\\"]*\\\"[^>]*>", 0);
        if (iframe == null) iframe = Html.first(html, "<(?:div|a)[^>]*class=\\\"[^\\\"]*iframePlayer[^\\\"]*\\\"[^>]*>", 0);
        if (iframe != null) {
            String src = firstAttr(iframe, "src");
            if (src == null) src = firstAttr(iframe, "data-src");
            if (src == null) src = firstAttr(iframe, "data-video-src");
            if (src == null) src = Html.first(iframe, "src=\\\"([^\\\"]+)\\\"", 1);
            if (src == null) src = Html.first(iframe, "data-src=\\\"([^\\\"]+)\\\"", 1);
            if (src == null) src = Html.first(iframe, "data-video-src=\\\"([^\\\"]+)\\\"", 1);
            if (src != null && !src.isEmpty()) {
                src = Source.resolve("https://www.animefox.org", src);
                String pName = src.contains("tentacl.su") ? "Плеер (WebView)" : "Kodik (WebView)";
                String pKey = src.contains("tentacl.su") ? "web:tentacl" : "web:kodik";
                Models.Player p = new Models.Player(pKey, pName, src, src.contains("tentacl.su") ? "tentacl" : "kodik", "", false);
                t.players.clear();
                t.players.add(p);
                // animefox doesn't expose episode list; leave empty (honest)
            }
        }

        // chronology
        try {
            String chron = Html.first(html, "class=\\\"full_chronos[\\\"]?[\\s\\S]*?<div class=\\\"chronos_section\\\">(.*?)</div>\\s*(?:<br|</div>)", 1);
            if (chron != null) {
                Pattern cP = Pattern.compile("<div class=\\\"chronos clearfix\\\">(.*?)</div>\\s*</div>", Pattern.DOTALL);
                Matcher cm = cP.matcher(chron + "</div>");
                while (cm.find()) {
                    String cb = cm.group(1);
                    String chref = Html.first(cb, "href=\\\"([^\\\"]+)\\\"", 1);
                    String cname = Html.clean(Html.first(cb, "class=\\\"chronos_link\\\"[^>]*>(.*?)</a>", 1));
                    if (cname.isEmpty()) cname = Html.clean(Html.first(cb, "<span class=\\\"chronos_link\\\">(.*?)</span>", 1));
                    String cimg = Html.first(cb, "<img[^>]*src=\\\"([^\\\"]+)\\\"", 1);
                    if (cimg == null) cimg = Html.first(cb, "<img[^>]*data-src=\\\"([^\\\"]+)\\\"", 1);
                    if (chref == null || cname.isEmpty()) continue;
                    Models.Anime a = new Models.Anime();
                    a.source = Source.ANIMEFOX;
                    a.url = Source.resolve(Source.baseFor(Source.ANIMEFOX), chref);
                    a.title = cname;
                    if (cimg != null && !cimg.startsWith("data:")) a.poster = Source.resolve(Source.baseFor(Source.ANIMEFOX), cimg);
                    if (!a.url.equals(t.url)) t.seasonCards.add(a);
                }
            }
        } catch (Exception ignored) {}

        if (t.title.isEmpty()) throw new ParseException("Не удалось разобрать страницу AnimeFox");
        return t;
    }
}
