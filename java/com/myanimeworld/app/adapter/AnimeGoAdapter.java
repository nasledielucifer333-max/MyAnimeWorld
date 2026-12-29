package com.myanimeworld.app.adapter;

import com.myanimeworld.app.AltParser;
import com.myanimeworld.app.Html;
import com.myanimeworld.app.Models;
import com.myanimeworld.app.RepoHelpers;
import com.myanimeworld.app.Source;

import java.util.ArrayList;
import java.util.List;

/**
 * Адаптер AnimeGO (animego.me) — обёртка над AltParser (без изменений).
 * Прямые ссылки на скачивание источником НЕ предоставляются
 * (capabilities.supportsDownload=false) — downloadLink бросает AdapterException.
 */
public final class AnimeGoAdapter implements SourceAdapter {
    private final SourceGateway gateway;
    private final String base = Source.baseFor(Source.ANIMEGO);

    public AnimeGoAdapter(SourceGateway gateway) {
        this.gateway = gateway;
    }

    @Override public String sourceId() {
        return Source.ANIMEGO;
    }

    @Override public SourceCapabilities capabilities() {
        // genreFilter=false в I.3: двухшаговый flow filter-страницы пока не обёрнут
        return new SourceCapabilities(Source.ANIMEGO, true, true, true, false, true, true, false, false);
    }

    @Override public List<SourceTitleSnapshot> loadTitle(String url) throws AdapterException {
        try {
            String html = gateway.get(url, base + "/");
            Models.TitleInfo info = AltParser.parseAnimeGoTitle(html, url);
            // best-effort загрузка контента плеера (episodes + providers), как в AltRepo.title
            try {
                String loader = AltParser.parseAnimeGoPlayerLoader(html);
                if (loader != null && !loader.isEmpty()) {
                    String purl = Source.resolve(base, loader);
                    String resp = gateway.get(purl, url);
                    String content = RepoHelpers.extractContent(resp);
                    if (content != null) AltParser.parseAnimeGoPlayerContent(info, content);
                }
            } catch (Exception ignored) {
                // заголовок остаётся usable даже при сбое endpoint плеера
            }
            List<SourceTitleSnapshot> out = new ArrayList<SourceTitleSnapshot>();
            out.add(SnapshotMapping.fromTitleInfo(info, Source.ANIMEGO, base));
            return out;
        } catch (Exception e) {
            throw new AdapterException("animego loadTitle failed: " + e.getMessage(), e);
        }
    }

    @Override public List<SourceTitleSnapshot> search(String query) throws AdapterException {
        try {
            String html = gateway.get(base + "/search/all?q=" + Html.enc(query), base + "/");
            return SnapshotMapping.fromAnimeList(
                    AltParser.parseAnimeGoSearch(html), Source.ANIMEGO, base);
        } catch (Exception e) {
            throw new AdapterException("animego search failed: " + e.getMessage(), e);
        }
    }

    @Override public List<SourceTitleSnapshot> catalog(String section, int page) throws AdapterException {
        try {
            String base2 = section == null || section.isEmpty() ? "/anime" : section;
            String url = page > 1
                    ? (base + base2 + "/" + page + "?sort=createdAt&direction=desc")
                    : (base + base2 + "?sort=createdAt&direction=desc");
            String html = gateway.get(url, base + "/anime");
            return SnapshotMapping.fromAnimeList(
                    AltParser.parseAnimeGoCatalog(html), Source.ANIMEGO, base);
        } catch (Exception e) {
            throw new AdapterException("animego catalog failed: " + e.getMessage(), e);
        }
    }

    @Override public PlayerRef player(String ref, String sid) throws AdapterException {
        // sid — episodeId AnimeGO (data-episode из snapshot episodes)
        PlayerRef pr = new PlayerRef();
        pr.source = Source.ANIMEGO;
        pr.ref = ref;
        pr.sid = sid;
        try {
            String resp = gateway.get(base + "/player/videos/" + Html.enc(sid == null ? "" : sid), ref);
            String content = RepoHelpers.extractContent(resp);
            pr.success = content != null;
            pr.rawData = content == null ? "" : content;
            if (content != null) {
                Models.TitleInfo tmp = new Models.TitleInfo();
                AltParser.parseAnimeGoPlayerContent(tmp, content);
                int idx = 0;
                for (Models.Episode e : tmp.episodeList) {
                    pr.episodes.add(new SourceTitleSnapshot.EpisodeInfo(e.sid, e.label, idx++));
                }
                for (Models.Player p : tmp.players) {
                    pr.players.add(new SourceTitleSnapshot.PlayerInfo(
                            p.key, p.name, p.url, p.provider, p.translation, p.broken));
                }
            }
            return pr;
        } catch (Exception e) {
            throw new AdapterException("animego player failed: " + e.getMessage(), e);
        }
    }

    @Override public String downloadLink(String ref, String sid) throws AdapterException {
        throw new AdapterException("animego does not provide direct download links");
    }

    /** extractContent вынесен в RepoHelpers (общие утилиты, I.4). */
}
