package com.myanimeworld.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Data repository: network + memory/disk caches for animakima.ru. */
public final class Repo {
    private Repo() {}

    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Context app;
    private static File cacheDir;

    private static final long TTL_HOME = 10 * 60 * 1000L;
    private static final long TTL_LIST = 20 * 60 * 1000L;
    private static final long TTL_TITLE = 20 * 60 * 1000L;
    private static final long TTL_GENRES = 24 * 60 * 60 * 1000L;
    private static final long TTL_SCHEDULE = 20 * 60 * 1000L;

    public interface Cb<T> {
        void ok(T value, boolean stale);
        void fail(String message);
    }

    public static synchronized void init(Context c) {
        if (app != null) return;
        app = c.getApplicationContext();
        cacheDir = new File(app.getCacheDir(), "api");
        if (!cacheDir.exists()) cacheDir.mkdirs();
        bg(new Runnable() {
            @Override public void run() { trimCache(); }
        });
    }

    public static Context app() { return app; }

    public static void bg(Runnable r) {
        POOL.execute(r);
    }

    public static void ui(Runnable r) {
        MAIN.post(r);
    }

    public static File cacheRoot() { return cacheDir; }

    private static class Entry {
        final String body;
        final long ts;
        Entry(String b, long t) { body = b; ts = t; }
    }

    private static class Fetched {
        final String body;
        final boolean stale;
        Fetched(String b, boolean s) { body = b; stale = s; }
    }

    private static final Map<String, Entry> MEM = new ConcurrentHashMap<>();

    private static Fetched fetch(String key, String url, String referer, String postBody, long ttlMs, boolean force) throws IOException {
        long now = System.currentTimeMillis();
        if (!force) {
            Entry e = MEM.get(key);
            if (e != null && now - e.ts < ttlMs) return new Fetched(e.body, false);
        }
        File f = new File(cacheDir, Html.md5(key));
        try {
            String body = postBody == null ? Http.get(url, referer) : Http.postForm(url, postBody, referer);
            // Never cache the anti-bot challenge page: it would be served as "content" and fail to parse.
            if (Http.looksLikeChallenge(body)) throw new IOException("Сайт запросил проверку браузера");
            writeFile(f, body);
            MEM.put(key, new Entry(body, now));
            return new Fetched(body, false);
        } catch (IOException e) {
            Entry me = MEM.get(key);
            if (me != null && !Http.looksLikeChallenge(me.body)) return new Fetched(me.body, true);
            if (f.exists() && f.length() > 0) {
                String b = readFile(f);
                if (!b.isEmpty() && !Http.looksLikeChallenge(b)) {
                    MEM.put(key, new Entry(b, now));
                    return new Fetched(b, true);
                }
            }
            throw e;
        }
    }

    private static String msg(Throwable t) {
        if (t instanceof Parser.ParseException) return t.getMessage();
        if (t instanceof IOException) return Http.friendly(t);
        String m = t.getMessage();
        return m == null || m.isEmpty() ? "Неизвестная ошибка" : ("Ошибка: " + m);
    }

    private static String readFile(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private static void writeFile(File f, String body) {
        try {
            FileOutputStream out = new FileOutputStream(f);
            out.write(body.getBytes("UTF-8"));
            out.close();
        } catch (Exception ignored) {}
    }

    private static void trimCache() {
        try {
            File[] fs = cacheDir.listFiles();
            if (fs == null || fs.length <= 500) return;
            Arrays.sort(fs, new Comparator<File>() {
                @Override public int compare(File a, File b) { return Long.compare(a.lastModified(), b.lastModified()); }
            });
            int toDelete = fs.length - 300;
            for (int i = 0; i < toDelete; i++) fs[i].delete();
        } catch (Exception ignored) {}
    }

    /** Total disk cache size (API + images). */
    public static long cacheSize() {
        long total = 0;
        File img = new File(app.getCacheDir(), "img");
        total += dirSize(cacheDir);
        total += dirSize(img);
        return total;
    }

    public static void clearCache() {
        MEM.clear();
        deleteChildren(cacheDir);
        deleteChildren(new File(app.getCacheDir(), "img"));
        ImageLoader.clearMemory();
    }

    private static long dirSize(File d) {
        if (d == null || !d.exists()) return 0;
        long s = 0;
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) if (f.isFile()) s += f.length();
        return s;
    }

    private static void deleteChildren(File d) {
        if (d == null || !d.exists()) return;
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) if (f.isFile()) f.delete();
    }

    // ------------------------------------------------------------------ home

    public static void home(final boolean force, final Cb<Models.HomeData> cb) {
        bg(new Runnable() {
            @Override public void run() {
                try {
                    Fetched f = fetch("home", Http.BASE + "/", null, null, TTL_HOME, force);
                    final Models.HomeData h = Parser.parseHome(f.body);
                    final boolean stale = f.stale;
                    ui(new Runnable() { @Override public void run() { cb.ok(h, stale); } });
                } catch (final Exception e) {
                    ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    public static void releases(final String date, final boolean force, final Cb<List<Models.Anime>> cb) {
        bg(new Runnable() {
            @Override public void run() {
                try {
                    Fetched f = fetch("releases:" + date, Http.BASE + "/api/", Http.BASE + "/",
                            "action=get_releases&date=" + Html.enc(date), TTL_HOME, force);
                    String data = extractData(f.body);
                    final List<Models.Anime> list = Parser.parseReleases(data);
                    final boolean stale = f.stale;
                    ui(new Runnable() { @Override public void run() { cb.ok(list, stale); } });
                } catch (final Exception e) {
                    ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    private static String extractData(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        boolean ok = o.optBoolean("success", false) || "true".equals(o.optString("success"));
        if (!ok) throw new IOException("Сайт отклонил запрос");
        return o.optString("data", "");
    }

    // -------------------------------------------------------------- schedule

    /**
     * Real weekly schedule from the site: POST /api/ action=get_schedule_list&date=N
     * (N = 1..7 for Mon..Sun, 8 = "нестабильно"). Returns the cards for that day bucket.
     */
    public static void schedule(final int day, final boolean force, final Cb<List<Models.ScheduleEntry>> cb) {
        bg(new Runnable() {
            @Override public void run() {
                try {
                    Fetched f = fetch("schedule:" + day, Http.BASE + "/api/", Http.BASE + "/schedule/",
                            "action=get_schedule_list&date=" + day, TTL_SCHEDULE, force);
                    String data = extractData(f.body);
                    final List<Models.ScheduleEntry> list = Parser.parseSchedule(data, day);
                    final boolean stale = f.stale;
                    ui(new Runnable() { @Override public void run() { cb.ok(list, stale); } });
                } catch (final Exception e) {
                    ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    // ---------------------------------------------------------------- genres

    public static void genres(final boolean force, final Cb<List<Models.Genre>> cb) {
        bg(new Runnable() {
            @Override public void run() {
                try {
                    Fetched f = fetch("genres", Http.BASE + "/genres/", null, null, TTL_GENRES, force);
                    final List<Models.Genre> list = Parser.parseGenres(f.body);
                    if (list.isEmpty()) throw new Parser.ParseException("Не удалось загрузить список жанров");
                    final boolean stale = f.stale;
                    ui(new Runnable() { @Override public void run() { cb.ok(list, stale); } });
                } catch (final Exception e) {
                    ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    // --------------------------------------------------------------- catalog

    public static String buildCatalogUrl(String baseUrl, List<String> genreNames, int page) {
        CatalogFilters f = new CatalogFilters();
        if (genreNames != null) f.genres.addAll(genreNames);
        return buildCatalogUrl(baseUrl, f, page);
    }

    public static String buildCatalogUrl(String baseUrl, CatalogFilters filters, int page) {
        StringBuilder url = new StringBuilder(Http.BASE).append(baseUrl).append("?p=").append(page);
        if (filters != null) url.append(filters.serverQuery());
        return url.toString();
    }

    public static void catalog(final String baseUrl, final List<String> genreNames, final int page,
                               final boolean force, final Cb<Models.PageResult<Models.Anime>> cb) {
        CatalogFilters f = new CatalogFilters();
        if (genreNames != null) f.genres.addAll(genreNames);
        catalog(baseUrl, f, page, force, cb);
    }

    public static void catalog(final String baseUrl, final CatalogFilters filters, final int page,
                               final boolean force, final Cb<Models.PageResult<Models.Anime>> cb) {
        final CatalogFilters ff = filters == null ? new CatalogFilters() : filters;
        bg(new Runnable() {
            @Override public void run() {
                try {
                    String url = buildCatalogUrl(baseUrl, ff, page);
                    String key = "cat2:" + baseUrl + ":" + ff.serverCacheKey() + ":" + page;
                    Fetched f = fetch(key, url, null, null, TTL_LIST, force);
                    String body = f.body;
                    if (!body.contains("title-list") && !body.contains("pagination") && !body.contains("<card-title")) {
                        throw new Parser.ParseException("Не удалось загрузить каталог");
                    }
                    final Models.PageResult<Models.Anime> r = new Models.PageResult<>();
                    r.page = page;
                    r.maxPage = Parser.maxPage(body);
                    r.items = Parser.parseCards(body);
                    r.hasNext = Parser.hasNext(body, page, r.maxPage) && !r.items.isEmpty();
                    final boolean stale = f.stale;
                    ui(new Runnable() { @Override public void run() { cb.ok(r, stale); } });
                } catch (final Exception e) {
                    ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    /** Generic article-style listing (compilations) with pagination. */
    public static void compilation(final String urlPath, final int page, final boolean force,
                                   final Cb<Models.PageResult<Models.Compilation>> cb) {
        bg(new Runnable() {
            @Override public void run() {
                try {
                    String url = Http.BASE + urlPath + (urlPath.contains("?") ? "&" : "?") + "p=" + page;
                    Fetched f = fetch("comp:" + urlPath + ":" + page, url, null, null, TTL_LIST, force);
                    String body = f.body;
                    final Models.PageResult<Models.Compilation> r = new Models.PageResult<>();
                    r.page = page;
                    r.maxPage = Parser.maxPage(body);
                    r.items = Parser.parseArticleCards(body);
                    r.hasNext = Parser.hasNext(body, page, r.maxPage) && !r.items.isEmpty();
                    if (r.items.isEmpty() && page == 1 && !body.contains("pagination")) {
                        throw new Parser.ParseException("Не удалось загрузить подборку");
                    }
                    final boolean stale = f.stale;
                    ui(new Runnable() { @Override public void run() { cb.ok(r, stale); } });
                } catch (final Exception e) {
                    ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    /** Ongoing titles from the /ongoings/ hub (article cards with description). */
    public static void ongoings(final boolean force, final Cb<List<Models.Compilation>> cb) {
        bg(new Runnable() {
            @Override public void run() {
                try {
                    Fetched f = fetch("ongoings", Http.BASE + "/ongoings/", null, null, TTL_LIST, force);
                    String body = f.body;
                    int s = body.indexOf("<main");
                    if (s > 0) body = body.substring(s);
                    final List<Models.Compilation> list = Parser.parseArticleCards(body);
                    if (list.isEmpty()) throw new Parser.ParseException("Не удалось загрузить онгоинги");
                    final boolean stale = f.stale;
                    ui(new Runnable() { @Override public void run() { cb.ok(list, stale); } });
                } catch (final Exception e) {
                    ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    // ---------------------------------------------------------------- search

    public static void search(final String query, final Cb<List<Models.Anime>> cb) {
        bg(new Runnable() {
            @Override public void run() {
                try {
                    String url = Http.BASE + "/search/?q=" + Html.enc(query);
                    Fetched f = fetch("search:" + query, url, null, null, 10 * 60 * 1000L, false);
                    List<Models.Anime> list;
                    try {
                        list = Parser.parseSearchPage(f.body);
                    } catch (Parser.ParseException pe) {
                        // The HTML search page changed: fall back to the site's JSON search endpoint.
                        list = apiSearch(query);
                        if (list.isEmpty()) throw pe;
                    }
                    final List<Models.Anime> flist = list;
                    final boolean stale = f.stale;
                    ui(new Runnable() { @Override public void run() { cb.ok(flist, stale); } });
                } catch (final Exception e) {
                    ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    /** Site JSON search (action=get_search_results); used as a fallback when the HTML page cannot be parsed. */
    private static List<Models.Anime> apiSearch(String query) {
        try {
            String resp = Http.postForm(Http.BASE + "/api/",
                    "action=get_search_results&string=" + Html.enc(query), Http.BASE + "/");
            return Parser.parseSearchApi(extractData(resp));
        } catch (Exception e) {
            return new ArrayList<Models.Anime>();
        }
    }

    public static void searchSuggest(final String query, final Cb<List<Models.Anime>> cb) {
        bg(new Runnable() {
            @Override public void run() {
                try {
                    String resp = Http.postForm(Http.BASE + "/api/",
                            "action=get_search_results&string=" + Html.enc(query), Http.BASE + "/");
                    String data = extractData(resp);
                    final List<Models.Anime> list = Parser.parseSearchApi(data);
                    ui(new Runnable() { @Override public void run() { cb.ok(list, false); } });
                } catch (final Exception e) {
                    ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    // ---------------------------------------------------------------- downloads

    /** Validate a download link returned by the site: https://download.animehubadmin.ru/videos/<aid>/<n>.mp4 */
    public static String validDownloadUrl(String url) {
        if (url == null || !url.matches("https://download\\.animehubadmin\\.ru/videos/[0-9]+/([0-9]+)\\.mp4")) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("videos/([0-9]+)/([0-9]+)\\.mp4").matcher(url);
        if (m.find()) {
            try {
                if (Long.parseLong(m.group(2)) <= 0) return null;
            } catch (NumberFormatException ignored) { return null; }
        }
        return url;
    }

    /** Ask the site for the direct download link of one episode (by sid). cb.ok(url) or cb.ok(null). */
    public static void downloadLink(final String sid, final Cb<String> cb) {
        bg(new Runnable() {
            @Override public void run() {
                try {
                    String resp = Http.postForm(Http.BASE + "/api/",
                            "action=get_download_link&sid=" + Html.enc(sid), Http.BASE + "/");
                    String url = null;
                    try {
                        url = validDownloadUrl(extractData(resp));
                    } catch (Exception ignored) { }
                    final String furl = url;
                    ui(new Runnable() { @Override public void run() { cb.ok(furl, false); } });
                } catch (final Exception e) {
                    ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    // ----------------------------------------------------------------- title

    public static void title(final String urlPath, final boolean force, final Cb<Models.TitleInfo> cb) {
        bg(new Runnable() {
            @Override public void run() {
                try {
                    final String path = Source.titlePath(urlPath);
                    if (path.isEmpty()) {
                        ui(new Runnable() { @Override public void run() { cb.fail("Некорректный адрес тайтла"); } });
                        return;
                    }
                    Fetched f = fetch("title:" + path, Http.BASE + path, null, null, TTL_TITLE, force);
                    final Models.TitleInfo t = Parser.parseTitle(f.body, path);
                    final boolean stale = f.stale;
                    ui(new Runnable() { @Override public void run() { cb.ok(t, stale); } });
                } catch (final Exception e) {
                    ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    /**
     * Next-episode countdown end from the title page timer
     * ({@code <title-timer ends='...'>}), in epoch millis; 0 when there is no timer.
     * Reuses the normal title-page memory/disk cache; never throws.
     */
    public static long titleTimerEnd(String urlPath, boolean force) {
        String path = Source.titlePath(urlPath);
        if (path.isEmpty()) return 0L;
        try {
            Fetched f = fetch("title:" + path, Http.BASE + path, null, null, TTL_TITLE, force);
            return Parser.parseTitleTimerEnd(f.body);
        } catch (Exception ignored) {
            return 0L;
        }
    }

    /**
     * Loads title-page timers for several paths in parallel (bounded to 4 workers)
     * and calls back on the UI thread with path -> epoch millis (0 = no timer).
     */
    public static void titleTimers(final List<String> urlPaths, final boolean force,
                                   final Cb<Map<String, Long>> cb) {
        if (cb == null) return;
        bg(new Runnable() {
            @Override public void run() {
                final Map<String, Long> out = new ConcurrentHashMap<String, Long>();
                final List<String> unique = new ArrayList<String>();
                if (urlPaths != null) {
                    for (String raw : urlPaths) {
                        String path = Source.titlePath(raw);
                        if (!path.isEmpty() && !unique.contains(path)) unique.add(path);
                    }
                }
                if (!unique.isEmpty()) {
                    ExecutorService pool = Executors.newFixedThreadPool(Math.min(4, unique.size()));
                    final CountDownLatch latch = new CountDownLatch(unique.size());
                    for (final String path : unique) {
                        pool.execute(new Runnable() {
                            @Override public void run() {
                                try {
                                    out.put(path, titleTimerEnd(path, force));
                                } catch (Throwable ignored) {
                                    out.put(path, 0L);
                                } finally {
                                    latch.countDown();
                                }
                            }
                        });
                    }
                    pool.shutdown();
                    try {
                        latch.await(25, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    pool.shutdownNow();
                }
                final Map<String, Long> result = new ConcurrentHashMap<String, Long>(out);
                ui(new Runnable() {
                    @Override public void run() { cb.ok(result, false); }
                });
            }
        });
    }

    /** Read title metadata only from the existing memory/disk cache; never performs network I/O. */
    public static Models.TitleInfo cachedTitle(String urlPath) {
        String path = Source.titlePath(urlPath);
        if (path.isEmpty() || cacheDir == null) return null;
        String key = "title:" + path;
        Entry entry = MEM.get(key);
        String body = entry == null ? null : entry.body;
        if (body == null) {
            File file = new File(cacheDir, Html.md5(key));
            if (file.exists() && file.length() > 0) body = readFile(file);
        }
        if (body == null || body.isEmpty() || Http.looksLikeChallenge(body)) return null;
        try {
            return Parser.parseTitle(body, path);
        } catch (Exception ignored) {
            return null;
        }
    }

    // ---------------------------------------------------------------- player

    public static void playerView(final int aid, final String type, final String sid, final String pagePath,
                                  final Cb<Models.PlayerView> cb) {
        bg(new Runnable() {
            @Override public void run() {
                try {
                    String body = "action=get_player_view&aid=" + aid + "&type=" + Html.enc(type)
                            + "&sid=" + Html.enc(sid == null ? "" : sid);
                    String referer = Http.BASE + (pagePath == null ? "/" : pagePath);
                    String resp = Http.postForm(Http.BASE + "/api/", body, referer);
                    JSONObject o = new JSONObject(resp);
                    boolean ok = o.optBoolean("success", false) || "true".equals(o.optString("success"));
                    final Models.PlayerView pv = new Models.PlayerView();
                    pv.success = ok;
                    pv.message = o.optString("message", "");
                    pv.data = o.optString("data", "");
                    pv.player = o.optString("player", type);
                    pv.combined = o.optBoolean("combined", false);
                    pv.cuid = o.optString("cuid", "");
                    if (ok && "main".equals(type)) {
                        pv.qualities = parseQualities(pv.data);
                        // Don't fail when no direct qualities: Animakima "Наш плеер" may be a web embed.
                        // Native player will use qualities if present; otherwise caller falls back to web.
                    }
                    if (!ok && pv.message != null && pv.message.length() > 200) pv.message = pv.message.substring(0, 200);
                    ui(new Runnable() { @Override public void run() { cb.ok(pv, false); } });
                } catch (final Exception e) {
                    ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    public static void playerFallback(final int aid, final String sid, final String pagePath, final Cb<List<Models.Quality>> cb) {
        bg(new Runnable() {
            @Override public void run() {
                try {
                    String body = "action=get_player_fallback&aid=" + aid + "&sid=" + Html.enc(sid == null ? "" : sid);
                    String referer = Http.BASE + (pagePath == null ? "/" : pagePath);
                    String resp = Http.postForm(Http.BASE + "/api/", body, referer);
                    JSONObject o = new JSONObject(resp);
                    boolean ok = o.optBoolean("success", false) || "true".equals(o.optString("success"));
                    final List<Models.Quality> q = ok ? parseQualities(o.optString("data", "")) : new ArrayList<Models.Quality>();
                    if (q.isEmpty()) throw new IOException("Резервный поток недоступен");
                    ui(new Runnable() { @Override public void run() { cb.ok(q, false); } });
                } catch (final Exception e) {
                    ui(new Runnable() { @Override public void run() { cb.fail(msg(e)); } });
                }
            }
        });
    }

    /** Parse "[720p]https://... , [1080p]https://..." (or a single URL) into quality items sorted ascending. */
    public static List<Models.Quality> parseQualities(String data) {
        List<Models.Quality> out = new ArrayList<>();
        if (data == null) return out;
        Matcher m = Pattern.compile("\\[(\\d{3,4}p)\\](https?://[^,\\s]+)").matcher(data);
        while (m.find()) out.add(new Models.Quality(m.group(1), m.group(2)));
        if (out.isEmpty()) {
            Matcher m2 = Pattern.compile("https?://[^\\s,\"'<>\\\\]+").matcher(data);
            if (m2.find()) out.add(new Models.Quality("Авто", m2.group()));
        }
        java.util.Collections.sort(out, new Comparator<Models.Quality>() {
            @Override public int compare(Models.Quality a, Models.Quality b) {
                return Integer.compare(qualityNumber(a.label), qualityNumber(b.label));
            }
        });
        return out;
    }

    public static int qualityNumber(String label) {
        if (label == null) return 0;
        String digits = label.replaceAll("[^0-9]", "");
        return Html.toInt(digits, 0);
    }

    /** Pick a quality index for the preferred setting ("auto", "1080p", "720p", "360p"). */
    public static int pickQuality(List<Models.Quality> list, String pref) {
        if (list == null || list.isEmpty()) return 0;
        String p = pref == null ? "auto" : pref.toLowerCase(Locale.US);
        if (!p.equals("auto")) {
            int want = qualityNumber(p);
            for (int i = 0; i < list.size(); i++) {
                int q = qualityNumber(list.get(i).label);
                if (want > 0 && q == want) return i;
                if ("original".equals(p) && q == 0) return i;
            }
        }
        // auto: best up to 720p (saves traffic), otherwise the closest available
        int best = -1;
        for (int i = 0; i < list.size(); i++) {
            int q = qualityNumber(list.get(i).label);
            if (q > 0 && q <= 720 && (best < 0 || q > qualityNumber(list.get(best).label))) best = i;
        }
        if (best >= 0) return best;
        if (list.size() == 1) return 0;
        // all above 720p: choose the lowest of them
        int low = 0;
        for (int i = 1; i < list.size(); i++) {
            int qa = qualityNumber(list.get(i).label);
            int qb = qualityNumber(list.get(low).label);
            if (qa > 0 && (qb == 0 || qa < qb)) low = i;
        }
        return low;
    }
}
