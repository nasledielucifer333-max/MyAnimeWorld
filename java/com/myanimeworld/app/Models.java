package com.myanimeworld.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Plain data models. */
public final class Models {
    private Models() {}

    public static class Anime {
        public String url = "";
        public String title = "";
        public String poster = "";
        public String status = "";
        public String season = "";
        public String episodes = "";
        public String country = "";
        public String added = "";
        public int aid = 0;
        /** Source id: "animakima", "animego" or "animefox". Empty means animakima. */
        public String source = "";
        /** Release year parsed from the source card (0 = unknown). */
        public int year = 0;
        /** Source (site) rating 0..10 parsed from card stars (0 = unknown). Not the user's rating. */
        public int siteRating = 0;

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("url", url);
                o.put("title", title);
                o.put("poster", poster);
                o.put("status", status);
                o.put("season", season);
                o.put("episodes", episodes);
                o.put("country", country);
                o.put("added", added);
                o.put("aid", aid);
                if (source != null && !source.isEmpty()) o.put("source", source);
                if (year > 0) o.put("year", year);
                if (siteRating > 0) o.put("siteRating", siteRating);
            } catch (Exception ignored) {}
            return o;
        }

        public void fromJson(JSONObject o) {
            if (o == null) return;
            url = o.optString("url", "");
            title = o.optString("title", "");
            poster = o.optString("poster", "");
            status = o.optString("status", "");
            season = o.optString("season", "");
            episodes = o.optString("episodes", "");
            country = o.optString("country", "");
            added = o.optString("added", "");
            aid = o.optInt("aid", 0);
            source = o.optString("source", "");
            year = o.optInt("year", 0);
            siteRating = o.optInt("siteRating", 0);
        }

        /** Total episodes parsed from the "Эпизодов" field ("26 из 26", "12+", "0 из 12+"). 0 = unknown. */
        public int totalEpisodes() {
            String e = episodes == null ? "" : episodes;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)\\s*из\\s*(\\d+)").matcher(e);
            if (m.find()) {
                try { return Integer.parseInt(m.group(2)); } catch (Exception ignored) {}
            }
            m = java.util.regex.Pattern.compile("(\\d+)").matcher(e);
            int last = 0;
            while (m.find()) { try { last = Integer.parseInt(m.group(1)); } catch (Exception ignored) {} }
            return last;
        }

        /** Episodes actually available on the source right now (left number of "N из M"), or 0. */
        public int availableEpisodes() {
            String e = episodes == null ? "" : episodes;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)\\s*из\\s*(\\d+)").matcher(e);
            if (m.find()) {
                try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
            }
            return totalEpisodes();
        }

        /** Short subtitle like "Full • 26 из 26" for cards. */
        public String shortInfo() {
            StringBuilder sb = new StringBuilder();
            if (!status.isEmpty()) sb.append(statusLabel(status));
            if (!episodes.isEmpty()) {
                if (sb.length() > 0) sb.append(" \u2022 ");
                sb.append(episodes).append(" эп.");
            } else if (!season.isEmpty()) {
                if (sb.length() > 0) sb.append(" \u2022 ");
                sb.append("Сезон ").append(season);
            }
            if (sb.length() == 0 && !added.isEmpty()) sb.append(added);
            return sb.toString();
        }
    }

    public static String statusLabel(String s) {
        if (s == null) return "";
        switch (s.trim()) {
            case "Full": return "Завершён";
            case "Ongoing": return "Онгоинг";
            case "Film": return "Фильм";
            case "OVA": return "OVA";
            case "Announcement": return "Анонс";
            case "Anons": return "Анонс";
            default: return s.trim();
        }
    }

    public static class Episode {
        public String sid = "";
        public String label = "";
        public Episode() {}
        public Episode(String sid, String label) { this.sid = sid; this.label = label; }
    }

    public static class Genre {
        public String slug = "";
        public String name = "";
        public Genre() {}
        public Genre(String slug, String name) { this.slug = slug; this.name = name; }
        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try { o.put("slug", slug); o.put("name", name); } catch (Exception ignored) {}
            return o;
        }
        public static Genre fromJson(JSONObject o) {
            Genre g = new Genre();
            g.slug = o.optString("slug", "");
            g.name = o.optString("name", "");
            return g;
        }
    }

    public static class Player {
        public String key = "";
        public String name = "";
        /** Direct player URL (for external web players, e.g. Kodik iframe). */
        public String url = "";
        /** Provider id (e.g. "aniboom", "cvh", "kodik"). */
        public String provider = "";
        /** Translation id this player belongs to (animego). Empty for others. */
        public String translation = "";
        /** true if this player/translation is known to be broken (no working playback). */
        public boolean broken = false;
        public Player() {}
        public Player(String key, String name) { this.key = key; this.name = name; }
        public Player(String key, String name, String url, String provider, String translation, boolean broken) {
            this.key = key;
            this.name = name;
            this.url = url == null ? "" : url;
            this.provider = provider == null ? "" : provider;
            this.translation = translation == null ? "" : translation;
            this.broken = broken;
        }
    }

    public static class TitleInfo extends Anime {
        public String altNames = "";
        public String description = "";
        public String fullPoster = "";
        public List<Genre> genres = new ArrayList<>();
        public LinkedHashMap<String, String> meta = new LinkedHashMap<>();
        public List<Episode> episodeList = new ArrayList<>();
        public List<Player> players = new ArrayList<>();
        /** Other season/part cards from the site's "Порядок просмотра" (chronology) section. */
        public List<Models.Anime> seasonCards = new ArrayList<>();
        /** Site notice about licensing / regional availability ("Лицензировано…", "Недоступно в РФ и СНГ…"). */
        public String notice = "";
        /** External link from the notice (e.g. ivi / licensee), if any. */
        public String noticeUrl = "";
        /** Readable site name for the notice link (e.g. "иви" or host), if any. */
        public String noticeSite = "";

        public String metaValue(String key) {
            for (String k : meta.keySet()) {
                if (k.toLowerCase().startsWith(key.toLowerCase())) return meta.get(k);
            }
            return "";
        }

        public String year() { return metaValue("Год"); }
        public String age() { return metaValue("Возрастной"); }
        public String voice() { return metaValue("Озвучка"); }
        public String director() { return metaValue("Режисс"); }
        public String seasonNo() { return metaValue("Сезон"); }
        public String episodesTotal() { return metaValue("Эпизодов"); }

        public int episodeIndexBySid(String sid) {
            if (sid == null) return -1;
            for (int i = 0; i < episodeList.size(); i++) {
                if (sid.equals(episodeList.get(i).sid)) return i;
            }
            return -1;
        }
    }

    /** Item from compilations / ongoings hub (article cards) or a compilation tile on the home page. */
    public static class Compilation {
        public String url = "";
        public String title = "";
        public String poster = "";
        public String desc = "";
    }

    public static class HomeData {
        public List<Anime> releases = new ArrayList<>();
        public List<Anime> recommended = new ArrayList<>();
        public List<Compilation> compilations = new ArrayList<>();
    }

    /** One entry of the site's weekly release schedule (real data from /api/ action=get_schedule_list). */
    public static class ScheduleEntry {
        public Anime anime = new Anime();
        /** Episode label shown by the site, e.g. "25 серия". Empty for "нестабильно" entries. */
        public String episode = "";
        /** Date and time shown by the site, e.g. "22 Дек 16:00". May be empty. */
        public String when = "";
        /** Day bucket: 1..7 = Mon..Sun, 8 = "нестабильно" (unstable release). */
        public int day = 1;
    }

    public static class PageResult<T> {
        public List<T> items = new ArrayList<>();
        public boolean hasNext = false;
        public int page = 1;
        public int maxPage = 1;
    }

    public static class HistoryEntry extends Anime {
        public String sid = "";
        public String epLabel = "";
        public int epIndex = -1;
        public long ts = 0;
        public long posMs = 0;
        public long durMs = 0;

        /** Short inline summary (status / episodes) for list rows. */
        public String shortInfo() {
            StringBuilder sb = new StringBuilder();
            if (status != null && !status.isEmpty()) sb.append(statusLabel(status));
            if (episodes != null && !episodes.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append("Эп.: ").append(episodes);
            }
            return sb.toString();
        }

        public JSONObject toJson() {
            JSONObject o = toJsonBase();
            try {
                o.put("sid", sid);
                o.put("epLabel", epLabel);
                o.put("epIndex", epIndex);
                o.put("ts", ts);
                o.put("posMs", posMs);
                o.put("durMs", durMs);
            } catch (Exception ignored) {}
            return o;
        }

        private JSONObject toJsonBase() {
            JSONObject o = new JSONObject();
            try {
                o.put("url", url);
                o.put("title", title);
                o.put("poster", poster);
                o.put("status", status);
                o.put("season", season);
                o.put("episodes", episodes);
                o.put("country", country);
                o.put("added", added);
                if (source != null && !source.isEmpty()) o.put("source", source);
            } catch (Exception ignored) {}
            return o;
        }

        public void fromJson(JSONObject o) {
            if (o == null) return;
            url = o.optString("url", "");
            title = o.optString("title", "");
            poster = o.optString("poster", "");
            status = o.optString("status", "");
            season = o.optString("season", "");
            episodes = o.optString("episodes", "");
            country = o.optString("country", "");
            added = o.optString("added", "");
            source = o.optString("source", "");
            sid = o.optString("sid", "");
            epLabel = o.optString("epLabel", "");
            epIndex = o.optInt("epIndex", -1);
            ts = o.optLong("ts", 0);
            posMs = o.optLong("posMs", 0);
            durMs = o.optLong("durMs", 0);
        }
    }

    public static class Quality {
        public String label = "";
        public String url = "";
        public Quality() {}
        public Quality(String label, String url) { this.label = label; this.url = url; }
    }

    public static class PlayerView {
        public boolean success = false;
        public String message = "";
        public String data = "";
        public String player = "";
        public boolean combined = false;
        public String cuid = "";
        public List<Quality> qualities = new ArrayList<>();
    }

    public static String joinTitles(List<? extends Anime> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (Anime a : list) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(a.title);
        }
        return sb.toString();
    }

    public static JSONArray toJsonArray(List<? extends Anime> list) {
        JSONArray arr = new JSONArray();
        for (Anime a : list) arr.put(a.toJson());
        return arr;
    }

    // ------------------------------------------------------------ watch status

    public static final class WatchStatus {
        public static final String NONE = "";
        public static final String WATCHING = "watching";
        public static final String PLANNED = "planned";
        public static final String COMPLETED = "completed";
        public static final String ON_HOLD = "on_hold";
        public static final String DROPPED = "dropped";
        private WatchStatus() {}

        public static String label(String s) {
            if (WATCHING.equals(s)) return "Смотрю";
            if (PLANNED.equals(s)) return "Запланировано";
            if (COMPLETED.equals(s)) return "Просмотрено";
            if (ON_HOLD.equals(s)) return "Отложено";
            if (DROPPED.equals(s)) return "Брошено";
            return "Без статуса";
        }

        public static String[] values() {
            return new String[] { WATCHING, PLANNED, COMPLETED, ON_HOLD, DROPPED, NONE };
        }

        public static String[] labels() {
            return new String[] { "Смотрю", "Запланировано", "Просмотрено", "Отложено", "Брошено", "Без статуса" };
        }
    }

    /** One user-library entry (status + progress + rating). */
    public static class LibraryEntry extends Anime {
        public String watchStatus = WatchStatus.NONE; // watching/planned/completed/on_hold/dropped/""
        public int rating = 0; // 0 = none, 1..10
        public int watchedCount = 0;
        public String lastSid = "";
        public String lastEpLabel = "";
        public int lastEpIndex = -1;
        public long lastPosMs = 0;
        public long lastDurMs = 0;
        public long lastWatchTs = 0;
        public long addedTs = 0;
        public long updatedTs = 0;
        public int totalEpisodesKnown = 0;
        public ArrayList<String> watchedSids = new ArrayList<String>();
        public ArrayList<Integer> watchedIdx = new ArrayList<Integer>(); // 0-based indexes

        public JSONObject toJson() {
            JSONObject o = super.toJson();
            try {
                o.put("watchStatus", watchStatus);
                o.put("rating", rating);
                o.put("watchedCount", watchedCount);
                o.put("lastSid", lastSid);
                o.put("lastEpLabel", lastEpLabel);
                o.put("lastEpIndex", lastEpIndex);
                o.put("lastPosMs", lastPosMs);
                o.put("lastDurMs", lastDurMs);
                o.put("lastWatchTs", lastWatchTs);
                o.put("addedTs", addedTs);
                o.put("updatedTs", updatedTs);
                o.put("totalEpisodesKnown", totalEpisodesKnown);
                JSONArray ws = new JSONArray();
                for (String s : watchedSids) ws.put(s);
                o.put("watchedSids", ws);
                JSONArray wi = new JSONArray();
                for (Integer i : watchedIdx) wi.put(i == null ? -1 : i.intValue());
                o.put("watchedIdx", wi);
            } catch (Exception ignored) {}
            return o;
        }

        public void fromJson(JSONObject o) {
            super.fromJson(o);
            if (o == null) return;
            // read watchStatus only; "status" belongs to Anime release status
            watchStatus = o.optString("watchStatus", WatchStatus.NONE);
            rating = o.optInt("rating", 0);
            watchedCount = o.optInt("watchedCount", 0);
            lastSid = o.optString("lastSid", "");
            lastEpLabel = o.optString("lastEpLabel", "");
            lastEpIndex = o.optInt("lastEpIndex", -1);
            lastPosMs = o.optLong("lastPosMs", 0);
            lastDurMs = o.optLong("lastDurMs", 0);
            lastWatchTs = o.optLong("lastWatchTs", 0);
            addedTs = o.optLong("addedTs", 0);
            updatedTs = o.optLong("updatedTs", 0);
            totalEpisodesKnown = o.optInt("totalEpisodesKnown", 0);
            watchedSids = new ArrayList<String>();
            JSONArray ws = o.optJSONArray("watchedSids");
            if (ws != null) for (int i = 0; i < ws.length(); i++) {
                String v = ws.optString(i, "");
                if (!v.isEmpty()) watchedSids.add(v);
            }
            watchedIdx = new ArrayList<Integer>();
            JSONArray wi = o.optJSONArray("watchedIdx");
            if (wi != null) for (int i = 0; i < wi.length(); i++) watchedIdx.add(Integer.valueOf(wi.optInt(i, -1)));
            if (watchedCount <= 0) watchedCount = Math.max(watchedSids.size(), watchedIdx.size());
        }

        public boolean isWatched(String sid, int idx) {
            if (sid != null && !sid.isEmpty()) {
                for (String s : watchedSids) if (sid.equals(s)) return true;
            }
            if (idx >= 0) {
                for (Integer i : watchedIdx) if (i != null && i.intValue() == idx) return true;
            }
            return false;
        }

        public void markWatched(String sid, int idx, boolean watched) {
            if (watched) {
                if (sid != null && !sid.isEmpty() && !watchedSids.contains(sid)) watchedSids.add(sid);
                if (idx >= 0 && !watchedIdx.contains(Integer.valueOf(idx))) watchedIdx.add(Integer.valueOf(idx));
            } else {
                if (sid != null) {
                    for (int i = watchedSids.size() - 1; i >= 0; i--) if (sid.equals(watchedSids.get(i))) watchedSids.remove(i);
                }
                if (idx >= 0) {
                    for (int i = watchedIdx.size() - 1; i >= 0; i--) {
                        Integer v = watchedIdx.get(i);
                        if (v != null && v.intValue() == idx) watchedIdx.remove(i);
                    }
                }
            }
            watchedCount = Math.max(watchedSids.size(), watchedIdx.size());
        }

        public int progressPercent() {
            int total = totalEpisodesKnown;
            if (total <= 0) {
                // try parse "12 из 12" / "26"
                String e = episodes == null ? "" : episodes;
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(e);
                int last = 0; while (m.find()) { try { last = Integer.parseInt(m.group(1)); } catch (Exception ignored) {} }
                total = last;
            }
            if (total <= 0) return 0;
            int p = (int) Math.round(100.0 * Math.min(watchedCount, total) / total);
            return Math.max(0, Math.min(100, p));
        }
    }
}
