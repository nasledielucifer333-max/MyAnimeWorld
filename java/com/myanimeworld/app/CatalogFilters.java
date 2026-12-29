package com.myanimeworld.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;

/**
 * Catalog/search filter state.
 *
 * Server-side (supported by animakima.ru catalog pages): genres, year range, age rating, type, "high rating".
 * Client-side (applied to loaded results, since the site has no such query params): min episodes, min site
 * rating, available episodes, downloaded only, library status, and sorting of the loaded page(s).
 */
public final class CatalogFilters {
    // server-side
    public final LinkedHashSet<String> genres = new LinkedHashSet<String>();
    public final LinkedHashSet<String> ages = new LinkedHashSet<String>();
    public final LinkedHashSet<String> types = new LinkedHashSet<String>();
    public int yearFrom = 0;
    public int yearTo = 0;
    public boolean highRating = false;
    // client-side
    public int minEpisodes = 0;
    public int minRating = 0;
    public boolean onlyAvailable = false;
    public boolean onlyDownloaded = false;
    public String libraryStatus = "";
    public String sort = "default";

    public static final String[] AGE_KEYS = {"G", "PG", "PG-13", "R", "R-17"};
    public static final String[] TYPE_KEYS = {"Full", "Film", "OVA", "Ongoing"};
    public static final int[] MIN_EP_VALUES = {0, 12, 24, 50, 100};
    public static final String[] MIN_EP_LABELS = {"Любое", "12+", "24+", "50+", "100+"};
    public static final int[] MIN_RATING_VALUES = {0, 6, 7, 8, 9};
    public static final String[] MIN_RATING_LABELS = {"Любой", "6+", "7+", "8+", "9+"};
    public static final String[] TYPE_LABELS = {"ТВ сериал", "Фильм", "OVA", "Онгоинг"};
    public static final String[] SORT_KEYS = {"default", "title", "year", "rating", "episodes"};
    public static final String[] SORT_LABELS = {"По умолчанию (сайт)", "По названию (А–Я)", "По году (новые)", "По рейтингу сайта", "По количеству эпизодов"};
    public static final String[] LIB_KEYS = {"", "fav", "watching", "planned", "completed", "on_hold", "dropped", "__none__"};
    public static final String[] LIB_LABELS = {"Любой", "В избранном", "Смотрю", "Запланировано", "Просмотрено", "Отложено", "Брошено", "Без статуса"};

    public CatalogFilters copy() {
        CatalogFilters f = new CatalogFilters();
        f.genres.addAll(genres);
        f.ages.addAll(ages);
        f.types.addAll(types);
        f.yearFrom = yearFrom;
        f.yearTo = yearTo;
        f.highRating = highRating;
        f.minEpisodes = minEpisodes;
        f.minRating = minRating;
        f.onlyAvailable = onlyAvailable;
        f.onlyDownloaded = onlyDownloaded;
        f.libraryStatus = libraryStatus == null ? "" : libraryStatus;
        f.sort = sort == null ? "default" : sort;
        return f;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("genres", new JSONArray(genres));
            o.put("ages", new JSONArray(ages));
            o.put("types", new JSONArray(types));
            o.put("yearFrom", yearFrom);
            o.put("yearTo", yearTo);
            o.put("highRating", highRating);
            o.put("minEpisodes", minEpisodes);
            o.put("minRating", minRating);
            o.put("onlyAvailable", onlyAvailable);
            o.put("onlyDownloaded", onlyDownloaded);
            o.put("libraryStatus", libraryStatus == null ? "" : libraryStatus);
            o.put("sort", sort == null ? "default" : sort);
        } catch (Exception ignored) {}
        return o;
    }

    public String serialize() { return toJson().toString(); }

    public static CatalogFilters fromJson(String json) {
        CatalogFilters f = new CatalogFilters();
        if (json == null || json.trim().isEmpty()) return f;
        try {
            JSONObject o = new JSONObject(json);
            readSet(o.optJSONArray("genres"), f.genres);
            readSet(o.optJSONArray("ages"), f.ages);
            readSet(o.optJSONArray("types"), f.types);
            f.yearFrom = o.optInt("yearFrom", 0);
            f.yearTo = o.optInt("yearTo", 0);
            f.highRating = o.optBoolean("highRating", false);
            f.minEpisodes = o.optInt("minEpisodes", 0);
            f.minRating = o.optInt("minRating", 0);
            f.onlyAvailable = o.optBoolean("onlyAvailable", false);
            f.onlyDownloaded = o.optBoolean("onlyDownloaded", false);
            f.libraryStatus = o.optString("libraryStatus", "");
            f.sort = o.optString("sort", "default");
        } catch (Exception ignored) {}
        return f;
    }

    private static void readSet(JSONArray a, Set<String> out) {
        if (a == null) return;
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i, "");
            if (s != null && !s.isEmpty()) out.add(s);
        }
    }

    public void reset() {
        genres.clear(); ages.clear(); types.clear();
        yearFrom = 0; yearTo = 0; highRating = false;
        minEpisodes = 0; minRating = 0; onlyAvailable = false; onlyDownloaded = false;
        libraryStatus = ""; sort = "default";
    }

    public boolean hasServerFilters() {
        return !genres.isEmpty() || !ages.isEmpty() || !types.isEmpty()
                || yearFrom > 0 || yearTo > 0 || highRating;
    }

    public int activeServerCount() {
        int n = 0;
        if (!genres.isEmpty()) n++;
        if (!ages.isEmpty()) n++;
        if (!types.isEmpty()) n++;
        if (yearFrom > 0 || yearTo > 0) n++;
        if (highRating) n++;
        return n;
    }

    public int activeClientCount() {
        int n = 0;
        if (minEpisodes > 0) n++;
        if (minRating > 0) n++;
        if (onlyAvailable) n++;
        if (onlyDownloaded) n++;
        if (libraryStatus != null && !libraryStatus.isEmpty()) n++;
        return n;
    }

    public int activeCount() { return activeServerCount() + activeClientCount(); }

    /** Extra query string (starting with '&') for the catalog URL. Only real site parameters. */
    public String serverQuery() {
        StringBuilder sb = new StringBuilder();
        for (String g : genres) sb.append("&sfilter_genre%5B%5D=").append(Html.enc(g));
        if (yearFrom > 0 || yearTo > 0) {
            int from = yearFrom > 0 ? yearFrom : 1969;
            int to = yearTo > 0 ? yearTo : Calendar.getInstance().get(Calendar.YEAR);
            if (from > to) { int t = from; from = to; to = t; }
            sb.append("&start-year=").append(from).append("&end-year=").append(to);
        }
        for (String a : ages) sb.append("&sfilter_rating%5B%5D=").append(Html.enc(a));
        for (String t : types) sb.append("&sfilter_type%5B%5D=").append(Html.enc(t));
        if (highRating) sb.append("&high-rating=on");
        return sb.toString();
    }

    public String serverCacheKey() {
        StringBuilder sb = new StringBuilder();
        sb.append("g=");
        for (String g : genres) sb.append(g).append(',');
        sb.append("|a=");
        for (String a : ages) sb.append(a).append(',');
        sb.append("|t=");
        for (String t : types) sb.append(t).append(',');
        sb.append("|y=").append(yearFrom).append('-').append(yearTo);
        sb.append("|h=").append(highRating);
        return sb.toString();
    }

    public static String sortLabel(String key) {
        for (int i = 0; i < SORT_KEYS.length; i++) if (SORT_KEYS[i].equals(key)) return SORT_LABELS[i];
        return SORT_LABELS[0];
    }

    public static String libLabel(String key) {
        for (int i = 0; i < LIB_KEYS.length; i++) if (LIB_KEYS[i].equals(key)) return LIB_LABELS[i];
        return LIB_LABELS[0];
    }

    public Comparator<Models.Anime> comparator() {
        final String s = sort == null ? "default" : sort;
        if ("default".equals(s)) return null;
        return new Comparator<Models.Anime>() {
            @Override public int compare(Models.Anime a, Models.Anime b) {
                String ta = a.title == null ? "" : a.title;
                String tb = b.title == null ? "" : b.title;
                if ("title".equals(s)) return ta.compareToIgnoreCase(tb);
                if ("year".equals(s)) {
                    int c = Integer.compare(b.year, a.year);
                    return c != 0 ? c : ta.compareToIgnoreCase(tb);
                }
                if ("rating".equals(s)) {
                    int c = Integer.compare(b.siteRating, a.siteRating);
                    return c != 0 ? c : ta.compareToIgnoreCase(tb);
                }
                if ("episodes".equals(s)) {
                    int c = Integer.compare(b.totalEpisodes(), a.totalEpisodes());
                    return c != 0 ? c : ta.compareToIgnoreCase(tb);
                }
                return 0;
            }
        };
    }

    private static boolean matchesType(Models.Anime a, Set<String> types) {
        String st = (a.status == null ? "" : a.status).toLowerCase(java.util.Locale.ROOT);
        for (String want : types) {
            if (want == null) continue;
            if ("Film".equals(want)) {
                if (st.contains("film") || st.contains("фильм") || st.contains("movie")) return true;
            } else if ("OVA".equals(want)) {
                if (st.contains("ova") || st.contains("она") || st.contains("ona") || st.contains("special") || st.contains("спеш")) return true;
            } else if ("Ongoing".equals(want)) {
                if (st.contains("ongoing") || st.contains("онгоинг")) return true;
            } else if ("Full".equals(want)) {
                if (st.contains("тв") || st.contains("tv") || st.contains("сериал") || st.equals("full")) return true;
            }
        }
        return false;
    }

    /** Apply client-side filters and sorting. Returns a new list. */
    public List<Models.Anime> apply(Context ctx, List<Models.Anime> input) {
        List<Models.Anime> out = new ArrayList<Models.Anime>();
        if (input == null) return out;
        boolean needClient = activeClientCount() > 0 || !"default".equals(sort);
        if (!needClient) { out.addAll(input); return out; }

        Map<String, Models.LibraryEntry> lib = new HashMap<String, Models.LibraryEntry>();
        boolean needLib = libraryStatus != null && !libraryStatus.isEmpty();
        if (needLib) {
            for (Models.LibraryEntry e : Store.library()) lib.put(e.url, e);
        }
        Set<String> favs = null;
        if ("fav".equals(libraryStatus)) {
            favs = new HashSet<String>();
            for (Models.Anime a : Store.favorites()) favs.add(a.url);
        }
        Set<String> downloaded = null;
        if (onlyDownloaded && ctx != null) {
            downloaded = new HashSet<String>();
            for (DownloadItem it : DownloadQueue.get(ctx).snapshot()) {
                if (it.state == DownloadItem.FINISHED) downloaded.add(it.titleKey);
            }
        }
        for (Models.Anime a : input) {
            if (a == null) continue;
            if (minEpisodes > 0 && a.totalEpisodes() < minEpisodes) continue;
            if (minRating > 0 && a.siteRating < minRating) continue;
            if (onlyAvailable && a.availableEpisodes() <= 0) continue;
            if (onlyDownloaded && (downloaded == null || !downloaded.contains(a.url))) continue;
            if (yearFrom > 0 && a.year > 0 && a.year < yearFrom) continue;
            if (yearTo > 0 && a.year > 0 && a.year > yearTo) continue;
            String src = a.source == null ? "" : a.source;
            boolean isAnimakima = src.isEmpty() || Source.ANIMAKIMA.equals(src);
            if (!types.isEmpty() && !isAnimakima && !matchesType(a, types)) continue;
            if (needLib) {
                Models.LibraryEntry e = lib.get(a.url);
                String st = e == null || e.watchStatus == null ? "" : e.watchStatus;
                if ("fav".equals(libraryStatus)) {
                    if (favs == null || !favs.contains(a.url)) continue;
                } else if ("__none__".equals(libraryStatus)) {
                    if (!st.isEmpty()) continue;
                } else {
                    if (!libraryStatus.equals(st)) continue;
                }
            }
            out.add(a);
        }
        Comparator<Models.Anime> cmp = comparator();
        if (cmp != null) Collections.sort(out, cmp); // stable: equal keys keep site order
        return out;
    }
}
