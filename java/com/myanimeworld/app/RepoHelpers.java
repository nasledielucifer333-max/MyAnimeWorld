package com.myanimeworld.app;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Общие хелперы потока Repo/AltRepo, вынесенные из android-зависимых Repo/AltRepo
 * (ЭТАП I.4, опциональный рефакторинг I.3): чтобы адаптеры (plain-JVM тестируемые)
 * и Repo не дублировали одну логику. Реализация 1:1 с оригиналами в Repo/AltRepo;
 * сами Repo/AltRepo не изменяются.
 */
public final class RepoHelpers {
    private RepoHelpers() {}

    /** Repo.extractData: success/data обёртка API-ответа. */
    public static String extractData(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        boolean ok = o.optBoolean("success", false) || "true".equals(o.optString("success"));
        if (!ok) throw new Exception("Сайт отклонил запрос");
        return o.optString("data", "");
    }

    /** AltRepo.extractContent: content из data.content/data или верхнего content. */
    public static String extractContent(String resp) throws Exception {
        if (resp == null) return null;
        JSONObject o = new JSONObject(resp);
        JSONObject d = o.optJSONObject("data");
        if (d == null) return o.optString("content", null);
        String c = d.optString("content", null);
        if (c == null || c.isEmpty()) c = d.optString("data", null);
        return c;
    }

    /** Repo.validDownloadUrl: строго https://download.animehubadmin.ru/videos/<aid>/<n>.mp4, n>0. */
    public static String validDownloadUrl(String url) {
        if (url == null || !url.matches("https://download\\.animehubadmin\\.ru/videos/[0-9]+/([0-9]+)\\.mp4")) {
            return null;
        }
        Matcher m = Pattern.compile("videos/([0-9]+)/([0-9]+)\\.mp4").matcher(url);
        if (m.find()) {
            try {
                if (Long.parseLong(m.group(2)) <= 0) return null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return url;
    }

    public static int qualityNumber(String label) {
        if (label == null) return 0;
        String digits = label.replaceAll("[^0-9]", "");
        return Html.toInt(digits, 0);
    }

    /** Repo.parseQualities: "[720p]url , [1080p]url" -> отсортированный список качеств. */
    public static List<Models.Quality> parseQualities(String data) {
        List<Models.Quality> out = new ArrayList<Models.Quality>();
        if (data == null) return out;
        Matcher m = Pattern.compile("\\[(\\d{3,4}p)\\](https?://[^,\\s]+)").matcher(data);
        while (m.find()) out.add(new Models.Quality(m.group(1), m.group(2)));
        if (out.isEmpty()) {
            Matcher m2 = Pattern.compile("https?://[^\\s,\"'<>\\\\]+").matcher(data);
            if (m2.find()) out.add(new Models.Quality("Авто", m2.group()));
        }
        Collections.sort(out, new Comparator<Models.Quality>() {
            @Override public int compare(Models.Quality a, Models.Quality b) {
                return Integer.compare(qualityNumber(a.label), qualityNumber(b.label));
            }
        });
        return out;
    }
}
