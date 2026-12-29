package com.myanimeworld.app;

import org.json.JSONObject;

import java.io.IOException;
import java.util.List;

/** Network access for alternative sources (animego.me, animefox.org). */
public final class AltRepo {
    private AltRepo() {}

    public static String resolveUrl(String url) {
        if (url == null) return null;
        String u = url.trim();
        if (u.isEmpty()) return u;
        if (u.startsWith("//")) return "https:" + u;
        if (u.startsWith("http://") || u.startsWith("https://")) return u;
        // relative: guess by prefix
        if (u.startsWith("/anime/") || u.startsWith("/search/")) return Source.baseFor(Source.ANIMEGO) + u;
        return u;
    }

    public static void search(final String source, final String query, final Repo.Cb<List<Models.Anime>> cb) {
        Repo.bg(new Runnable() {
            @Override public void run() {
                try {
                    final List<Models.Anime> list;
                    if (Source.ANIMEFOX.equals(source)) {
                        String body = "do=search&subaction=search&story=" + Html.enc(query);
                        String html = Http.postForm(Source.baseFor(Source.ANIMEFOX) + "/index.php", body, Source.baseFor(Source.ANIMEFOX) + "/");
                        list = AltParser.parseAnimeFoxSearch(html);
                    } else {
                        String url = Source.baseFor(Source.ANIMEGO) + "/search/all?q=" + Html.enc(query);
                        String html = Http.get(url, Source.baseFor(Source.ANIMEGO) + "/");
                        list = AltParser.parseAnimeGoSearch(html);
                    }
                    Repo.ui(new Runnable() { @Override public void run() { cb.ok(list, false); } });
                } catch (final Exception e) {
                    Repo.ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    public static void title(final String url, final Repo.Cb<Models.TitleInfo> cb) {
        Repo.bg(new Runnable() {
            @Override public void run() {
                try {
                    final String source = Source.idForUrl(url);
                    final Models.TitleInfo info;
                    if (Source.ANIMEFOX.equals(source)) {
                        String html = Http.get(url, Source.baseFor(Source.ANIMEFOX) + "/");
                        info = AltParser.parseAnimeFoxTitle(html, url);
                        // hentai / JS-loaded player: iframe comes from iframePlayer AJAX
                        if (info.players.isEmpty()) {
                            try {
                                String frameId = AltParser.parseAnimeFoxFrameId(html);
                                if (frameId != null && !frameId.isEmpty()) {
                                    String ajax = Source.baseFor(Source.ANIMEFOX) + "/index.php?controller=ajax&mod=iframePlayer";
                                    String resp = Http.postFormXhr(ajax, "post_id=" + Html.enc(frameId) + "&select=", url);
                                    AltParser.parseAnimeFoxIframePlayer(info, resp, frameId);
                                }
                            } catch (Exception ignored) {}
                        }
                    } else {
                        String html = Http.get(url, Source.baseFor(Source.ANIMEGO) + "/");
                        info = AltParser.parseAnimeGoTitle(html, url);
                        // load player content (episodes + providers) best-effort
                        try {
                            String loader = AltParser.parseAnimeGoPlayerLoader(html);
                            if (loader != null) {
                                String purl = Source.resolve(Source.baseFor(Source.ANIMEGO), loader);
                                String resp = Http.getXhr(purl, url);
                                String content = extractContent(resp);
                                if (content != null) AltParser.parseAnimeGoPlayerContent(info, content);
                            }
                        } catch (Exception ignored) {
                            // keep title usable even if player endpoint fails
                        }
                    }
                    Repo.ui(new Runnable() { @Override public void run() { cb.ok(info, false); } });
                } catch (final Exception e) {
                    Repo.ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    /** Load providers for a specific animego episode (GET /player/videos/<episodeId>). */
    public static void animeGoEpisodePlayers(final String pageUrl, final String episodeId, final Repo.Cb<String> cb) {
        Repo.bg(new Runnable() {
            @Override public void run() {
                try {
                    String purl = Source.baseFor(Source.ANIMEGO) + "/player/videos/" + Html.enc(episodeId);
                    String resp = Http.getXhr(purl, pageUrl);
                    final String content = extractContent(resp);
                    Repo.ui(new Runnable() { @Override public void run() { cb.ok(content == null ? "" : content, false); } });
                } catch (final Exception e) {
                    Repo.ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    private static String extractContent(String resp) throws Exception {
        if (resp == null) return null;
        JSONObject o = new JSONObject(resp);
        JSONObject d = o.optJSONObject("data");
        if (d == null) return o.optString("content", null);
        String c = d.optString("content", null);
        if (c == null || c.isEmpty()) c = d.optString("data", null);
        return c;
    }

    public static void animeGoGenres(final Repo.Cb<List<Models.Genre>> cb) {
        Repo.bg(new Runnable() {
            @Override public void run() {
                try {
                    String base = Source.baseFor(Source.ANIMEGO);
                    String html = Http.get(base + "/anime", base + "/");
                    final List<Models.Genre> list = AltParser.parseAnimeGoGenres(html);
                    Repo.ui(new Runnable() { @Override public void run() { cb.ok(list, false); } });
                } catch (final Exception e) {
                    Repo.ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    public static void catalog(final String source, final int page, final Repo.Cb<List<Models.Anime>> cb) {
        catalog(source, "/anime/", page, null, cb);
    }

    public static void catalog(final String source, final String animeFoxSection, final int page, final Repo.Cb<List<Models.Anime>> cb) {
        catalog(source, animeFoxSection, page, null, cb);
    }

    public static void catalog(final String source, final String animeFoxSection, final int page,
                               final java.util.Set<String> animeGoGenres, final Repo.Cb<List<Models.Anime>> cb) {
        Repo.bg(new Runnable() {
            @Override public void run() {
                try {
                    final List<Models.Anime> list;
                    if (Source.ANIMEFOX.equals(source)) {
                        String section = (animeFoxSection == null || animeFoxSection.isEmpty()) ? "/anime/" : animeFoxSection;
                        String base = Source.baseFor(Source.ANIMEFOX) + section;
                        String url = page > 1 ? (base + "page/" + page + "/") : base;
                        String html = Http.get(url, Source.baseFor(Source.ANIMEFOX) + "/");
                        list = AltParser.parseAnimeFoxCatalog(html);
                        // fallback: some mirrors use ?page=N
                        if (list.isEmpty() && page > 1) {
                            String html2 = Http.get(base + "?page=" + page, Source.baseFor(Source.ANIMEFOX) + "/");
                            List<Models.Anime> list2 = AltParser.parseAnimeFoxCatalog(html2);
                            list.clear(); list.addAll(list2);
                        }
                    } else if (Source.ANIMEGO.equals(source)) {
                        String base = Source.baseFor(Source.ANIMEGO);
                        String url;
                        String html;
                        if (animeGoGenres != null && !animeGoGenres.isEmpty()) {
                            // Need randomized field names from filter page
                            String filterPage = Http.get(base + "/anime", base + "/");
                            String genreQuery = AltParser.buildAnimeGoGenreQuery(filterPage, animeGoGenres);
                            StringBuilder sb = new StringBuilder();
                            sb.append(base).append("/anime/filter?sort=createdAt&direction=desc");
                            sb.append(genreQuery);
                            if (page > 1) sb.append("&page=").append(page);
                            url = sb.toString();
                            html = Http.get(url, base + "/anime");
                        } else {
                            url = page > 1
                                    ? (base + "/anime/" + page + "?sort=createdAt&direction=desc")
                                    : (base + "/anime?sort=createdAt&direction=desc");
                            html = Http.get(url, base + "/anime");
                        }
                        list = AltParser.parseAnimeGoCatalog(html);
                    } else {
                        list = new java.util.ArrayList<Models.Anime>();
                    }
                    Repo.ui(new Runnable() { @Override public void run() { cb.ok(list, false); } });
                } catch (final Exception e) {
                    Repo.ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    /** AnimeGO latest updates (parsed from home page "Обновления аниме"). */
    public static void animeGoUpdates(final Repo.Cb<List<Models.Anime>> cb) {
        Repo.bg(new Runnable() {
            @Override public void run() {
                try {
                    String base = Source.baseFor(Source.ANIMEGO);
                    String html = Http.get(base + "/", base + "/");
                    final List<Models.Anime> list = AltParser.parseAnimeGoUpdates(html);
                    Repo.ui(new Runnable() { @Override public void run() { cb.ok(list, false); } });
                } catch (final Exception e) {
                    Repo.ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    /** AnimeGO weekly schedule (parsed from home page). Returns all days. */
    public static void animeGoSchedule(final Repo.Cb<List<Models.ScheduleEntry>> cb) {
        Repo.bg(new Runnable() {
            @Override public void run() {
                try {
                    String base = Source.baseFor(Source.ANIMEGO);
                    String html = Http.get(base + "/", base + "/");
                    final List<Models.ScheduleEntry> list = AltParser.parseAnimeGoSchedule(html);
                    Repo.ui(new Runnable() { @Override public void run() { cb.ok(list, false); } });
                } catch (final Exception e) {
                    Repo.ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    /** Load a genre/listing page URL (animefox or animego) as catalog cards. */
    public static void catalogByUrl(final String source, final String rawUrl, final int page, final Repo.Cb<List<Models.Anime>> cb) {
        Repo.bg(new Runnable() {
            @Override public void run() {
                try {
                    final List<Models.Anime> list;
                    String base = Source.baseFor(source);
                    if (Source.ANIMEFOX.equals(source)) {
                        String p = rawUrl == null ? "" : rawUrl.trim();
                        if (p.startsWith("http://") || p.startsWith("https://")) {
                            // keep as full url but normalize to base+path for pagination
                            int q = p.indexOf('?'); if (q >= 0) p = p.substring(0, q);
                        } else {
                            if (!p.startsWith("/")) p = "/" + p;
                        }
                        // ensure trailing slash for animefox sections
                        String pathOnly = p;
                        if (pathOnly.startsWith("http")) {
                            // extract path
                            try { java.net.URI u = java.net.URI.create(pathOnly); pathOnly = u.getPath(); if (pathOnly == null || pathOnly.isEmpty()) pathOnly = "/"; } catch (Exception ignored) {}
                        }
                        if (!pathOnly.endsWith("/")) pathOnly = pathOnly + "/";
                        String url = base + pathOnly;
                        if (page > 1) url = url + "page/" + page + "/";
                        String html = Http.get(url, base + "/");
                        list = AltParser.parseAnimeFoxCatalog(html);
                        if (list.isEmpty() && page > 1) {
                            String html2 = Http.get(base + pathOnly + "?page=" + page, base + "/");
                            List<Models.Anime> list2 = AltParser.parseAnimeFoxCatalog(html2);
                            list.clear(); list.addAll(list2);
                        }
                    } else if (Source.ANIMEGO.equals(source)) {
                        String p = rawUrl == null ? "" : rawUrl.trim();
                        if (p.startsWith("http://") || p.startsWith("https://")) {
                            try { java.net.URI u = java.net.URI.create(p); p = u.getPath(); if (p == null) p = "/anime"; } catch (Exception ignored) {}
                        }
                        if (!p.startsWith("/")) p = "/" + p;
                        if (p.endsWith("/")) p = p.substring(0, p.length()-1);
                        String url;
                        if (page > 1) {
                            url = base + p + "?page=" + page + "&sort=createdAt&direction=desc";
                        } else {
                            url = base + p + "?sort=createdAt&direction=desc";
                        }
                        String html = Http.get(url, base + "/");
                        list = AltParser.parseAnimeGoCatalog(html);
                        // fallback page format
                        if (list.isEmpty() && page > 1) {
                            String html2 = Http.get(base + p + "/page/" + page + "?sort=createdAt&direction=desc", base + "/");
                            List<Models.Anime> list2 = AltParser.parseAnimeGoCatalog(html2);
                            list.clear(); list.addAll(list2);
                        }
                    } else {
                        list = new java.util.ArrayList<Models.Anime>();
                    }
                    Repo.ui(new Runnable() { @Override public void run() { cb.ok(list, false); } });
                } catch (final Exception e) {
                    Repo.ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    /** Load AnimeFox iframePlayer for a specific episode (select value). */
    public static void animeFoxEpisodePlayer(final String pageUrl, final String postId, final String select, final Repo.Cb<String> cb) {
        Repo.bg(new Runnable() {
            @Override public void run() {
                try {
                    String ajax = Source.baseFor(Source.ANIMEFOX) + "/index.php?controller=ajax&mod=iframePlayer";
                    String resp = Http.postFormXhr(ajax, "post_id=" + Html.enc(postId) + "&select=" + Html.enc(select), pageUrl);
                    JSONObject o = new JSONObject(resp);
                    String playerHtml = o.optString("player", "");
                    String ph = Html.decode(playerHtml.replace("\\/", "/"));
                    String src = Html.first(ph, "<iframe[^>]*src=\\\"([^\\\"]+)\\\"", 1);
                    if (src == null) src = Html.first(ph, "src=\\\"([^\\\"]+)\\\"", 1);
                    if (src == null) src = Html.first(ph, "<iframe[^>]*src='([^']+)'", 1);
                    final String out = src == null ? "" : Source.resolve(Source.baseFor(Source.ANIMEFOX), Html.decode(src));
                    Repo.ui(new Runnable() { @Override public void run() { cb.ok(out, false); } });
                } catch (final Exception e) {
                    Repo.ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    private static String msg(Throwable t) {
        if (t instanceof AltParser.ParseException) return t.getMessage();
        if (t instanceof IOException) return Http.friendly(t);
        String m = t.getMessage();
        return m == null || m.isEmpty() ? "Неизвестная ошибка" : ("Ошибка: " + m);
    }
}
