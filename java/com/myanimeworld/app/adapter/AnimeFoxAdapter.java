package com.myanimeworld.app.adapter;

import com.myanimeworld.app.AltParser;
import com.myanimeworld.app.Html;
import com.myanimeworld.app.Models;
import com.myanimeworld.app.Source;

import java.util.ArrayList;
import java.util.List;

/**
 * Адаптер AnimeFox (animefox.org) — обёртка над AltParser (без изменений).
 * sid серии имеет композитный формат "afep:<postId>:<select>=<value>".
 * Прямые ссылки на скачивание источником НЕ предоставляются.
 */
public final class AnimeFoxAdapter implements SourceAdapter {
    private final SourceGateway gateway;
    private final String base = Source.baseFor(Source.ANIMEFOX);

    public AnimeFoxAdapter(SourceGateway gateway) {
        this.gateway = gateway;
    }

    @Override public String sourceId() {
        return Source.ANIMEFOX;
    }

    @Override public SourceCapabilities capabilities() {
        return new SourceCapabilities(Source.ANIMEFOX, true, true, true, false, false, false, false, false);
    }

    @Override public List<SourceTitleSnapshot> loadTitle(String url) throws AdapterException {
        try {
            String html = gateway.get(url, base + "/");
            Models.TitleInfo info = AltParser.parseAnimeFoxTitle(html, url);
            // hentai / JS-loaded player: iframe comes from iframePlayer AJAX (как в AltRepo.title)
            if (info.players.isEmpty()) {
                try {
                    String frameId = AltParser.parseAnimeFoxFrameId(html);
                    if (frameId != null && !frameId.isEmpty()) {
                        String ajax = base + "/index.php?controller=ajax&mod=iframePlayer";
                        String resp = gateway.postForm(ajax,
                                "post_id=" + Html.enc(frameId) + "&select=", url);
                        AltParser.parseAnimeFoxIframePlayer(info, resp, frameId);
                    }
                } catch (Exception ignored) {
                    // заголовок остаётся usable даже при сбое AJAX плеера
                }
            }
            List<SourceTitleSnapshot> out = new ArrayList<SourceTitleSnapshot>();
            out.add(SnapshotMapping.fromTitleInfo(info, Source.ANIMEFOX, base));
            return out;
        } catch (Exception e) {
            throw new AdapterException("animefox loadTitle failed: " + e.getMessage(), e);
        }
    }

    @Override public List<SourceTitleSnapshot> search(String query) throws AdapterException {
        try {
            String body = "do=search&subaction=search&story=" + Html.enc(query);
            String html = gateway.postForm(base + "/index.php", body, base + "/");
            return SnapshotMapping.fromAnimeList(
                    AltParser.parseAnimeFoxSearch(html), Source.ANIMEFOX, base);
        } catch (Exception e) {
            throw new AdapterException("animefox search failed: " + e.getMessage(), e);
        }
    }

    @Override public List<SourceTitleSnapshot> catalog(String section, int page) throws AdapterException {
        try {
            String sec = (section == null || section.isEmpty()) ? "/anime/" : section;
            String url = page > 1 ? (base + sec + "page/" + page + "/") : (base + sec);
            String html = gateway.get(url, base + "/");
            List<Models.Anime> list = AltParser.parseAnimeFoxCatalog(html);
            // fallback: некоторые mirrors используют ?page=N (как в AltRepo.catalog)
            if (list.isEmpty() && page > 1) {
                String html2 = gateway.get(base + sec + "?page=" + page, base + "/");
                list = AltParser.parseAnimeFoxCatalog(html2);
            }
            return SnapshotMapping.fromAnimeList(list, Source.ANIMEFOX, base);
        } catch (Exception e) {
            throw new AdapterException("animefox catalog failed: " + e.getMessage(), e);
        }
    }

    @Override public PlayerRef player(String ref, String sid) throws AdapterException {
        PlayerRef pr = new PlayerRef();
        pr.source = Source.ANIMEFOX;
        pr.ref = ref;
        pr.sid = sid;
        try {
            // sid: "afep:<postId>:<select>=<value>" -> post_id + select для iframePlayer AJAX
            String composite = sid == null ? "" : sid;
            if (composite.startsWith("afep:")) composite = composite.substring("afep:".length());
            int colon = composite.indexOf(':');
            if (colon <= 0) throw new AdapterException("animefox: malformed episode sid: " + sid);
            String postId = composite.substring(0, colon);
            String select = composite.substring(colon + 1);
            String ajax = base + "/index.php?controller=ajax&mod=iframePlayer";
            String resp = gateway.postForm(ajax,
                    "post_id=" + Html.enc(postId) + "&select=" + Html.enc(select), ref);
            Models.TitleInfo tmp = new Models.TitleInfo();
            AltParser.parseAnimeFoxIframePlayer(tmp, resp, postId);
            pr.success = true;
            pr.rawData = resp;
            int idx = 0;
            for (Models.Episode e : tmp.episodeList) {
                pr.episodes.add(new SourceTitleSnapshot.EpisodeInfo(e.sid, e.label, idx++));
            }
            for (Models.Player p : tmp.players) {
                pr.players.add(new SourceTitleSnapshot.PlayerInfo(
                        p.key, p.name, p.url, p.provider, p.translation, p.broken));
            }
            return pr;
        } catch (AdapterException e) {
            throw e;
        } catch (Exception e) {
            throw new AdapterException("animefox player failed: " + e.getMessage(), e);
        }
    }

    @Override public String downloadLink(String ref, String sid) throws AdapterException {
        throw new AdapterException("animefox does not provide direct download links");
    }
}
