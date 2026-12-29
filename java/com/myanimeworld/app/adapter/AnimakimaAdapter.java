package com.myanimeworld.app.adapter;

import com.myanimeworld.app.Html;
import com.myanimeworld.app.Http;
import com.myanimeworld.app.Models;
import com.myanimeworld.app.Parser;
import com.myanimeworld.app.RepoHelpers;
import com.myanimeworld.app.Source;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Адаптер Animakima — обёртка над Parser (без изменений в парсере).
 * Сеть идёт через SourceGateway (production — Http, тесты — фикстуры).
 * ref в player/downloadLink — aid тайтла (sourceKey snapshot).
 */
public final class AnimakimaAdapter implements SourceAdapter {
    private final SourceGateway gateway;

    public AnimakimaAdapter(SourceGateway gateway) {
        this.gateway = gateway;
    }

    @Override public String sourceId() {
        return Source.ANIMAKIMA;
    }

    @Override public SourceCapabilities capabilities() {
        return new SourceCapabilities(Source.ANIMAKIMA, true, true, true, true, true, true, true, true);
    }

    @Override public List<SourceTitleSnapshot> loadTitle(String url) throws AdapterException {
        try {
            String fullUrl = Source.resolve(Http.BASE, url);
            String html = gateway.get(fullUrl, Http.BASE + "/");
            Models.TitleInfo t = Parser.parseTitle(html, url);
            List<SourceTitleSnapshot> out = new ArrayList<SourceTitleSnapshot>();
            // текущий парсер возвращает один блок на страницу (sectionKey = "")
            out.add(SnapshotMapping.fromTitleInfo(t, Source.ANIMAKIMA, Http.BASE));
            return out;
        } catch (Exception e) {
            throw new AdapterException("animakima loadTitle failed: " + e.getMessage(), e);
        }
    }

    @Override public List<SourceTitleSnapshot> search(String query) throws AdapterException {
        try {
            String resp = gateway.postForm(Http.BASE + "/api/",
                    "action=get_search_results&string=" + Html.enc(query), Http.BASE + "/");
            List<Models.Anime> list = Parser.parseSearchApi(RepoHelpers.extractData(resp));
            if (list.isEmpty()) {
                // fallback: страница поиска (как в Repo.search)
                String html = gateway.get(Http.BASE + "/search/?q=" + Html.enc(query), Http.BASE + "/");
                list = Parser.parseSearchPage(html);
            }
            return SnapshotMapping.fromAnimeList(list, Source.ANIMAKIMA, Http.BASE);
        } catch (Exception e) {
            throw new AdapterException("animakima search failed: " + e.getMessage(), e);
        }
    }

    @Override public List<SourceTitleSnapshot> catalog(String section, int page) throws AdapterException {
        try {
            String base = section == null || section.isEmpty() ? "/catalog/" : section;
            String url = Http.BASE + base + (base.contains("?") ? "&" : "?") + "p=" + page;
            String html = gateway.get(url, Http.BASE + "/");
            return SnapshotMapping.fromAnimeList(Parser.parseCards(html), Source.ANIMAKIMA, Http.BASE);
        } catch (Exception e) {
            throw new AdapterException("animakima catalog failed: " + e.getMessage(), e);
        }
    }

    @Override public PlayerRef player(String ref, String sid) throws AdapterException {
        PlayerRef pr = new PlayerRef();
        pr.source = Source.ANIMAKIMA;
        pr.ref = ref;
        pr.sid = sid;
        try {
            String body = "action=get_player_view&aid=" + Html.enc(ref == null ? "" : ref)
                    + "&type=main&sid=" + Html.enc(sid == null ? "" : sid);
            String resp = gateway.postForm(Http.BASE + "/api/", body, Http.BASE + "/");
            JSONObject o = new JSONObject(resp);
            boolean ok = o.optBoolean("success", false) || "true".equals(o.optString("success"));
            pr.success = ok;
            pr.message = o.optString("message", "");
            pr.player = o.optString("player", "main");
            pr.rawData = o.optString("data", "");
            if (ok) {
                for (Models.Quality q : RepoHelpers.parseQualities(pr.rawData)) {
                    pr.qualities.add(new PlayerRef.QualityInfo(q.label, q.url));
                }
            }
            return pr;
        } catch (Exception e) {
            throw new AdapterException("animakima player failed: " + e.getMessage(), e);
        }
    }

    @Override public String downloadLink(String ref, String sid) throws AdapterException {
        try {
            String resp = gateway.postForm(Http.BASE + "/api/",
                    "action=get_download_link&sid=" + Html.enc(sid == null ? "" : sid), Http.BASE + "/");
            String data = RepoHelpers.extractData(resp);
            String url = RepoHelpers.validDownloadUrl(data);
            if (url == null) throw new AdapterException("animakima: invalid download url from source");
            return url;
        } catch (AdapterException e) {
            throw e;
        } catch (Exception e) {
            throw new AdapterException("animakima downloadLink failed: " + e.getMessage(), e);
        }
    }

    // Хелперы потока Repo вынесены в RepoHelpers (общие утилиты, I.4).
}
