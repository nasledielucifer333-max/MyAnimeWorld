package com.myanimeworld.app;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Helpers for download links: Animakima sid links and best-effort direct media extraction for alt sources. */
public final class DownloadUtil {
    private DownloadUtil() {}

    /** Resolve the download URL for one Animakima episode sid. ok(null) if the site has no link. */
    public static void linkFor(final String sid, final Repo.Cb<String> cb) {
        if (sid == null || sid.isEmpty()) {
            cb.ok(null, false);
            return;
        }
        Repo.downloadLink(sid, new Repo.Cb<String>() {
            @Override public void ok(String url, boolean stale) { cb.ok(url, stale); }
            @Override public void fail(String message) { cb.ok(null, false); }
        });
    }

    /** Resolve links for all sids; result list has one entry per sid (null if unavailable), in the same order. */
    public static void linksFor(final List<String> sids, final Repo.Cb<List<String>> cb) {
        if (sids == null || sids.isEmpty()) {
            cb.ok(new ArrayList<String>(), false);
            return;
        }
        final String[] out = new String[sids.size()];
        final int[] left = new int[] { sids.size() };
        for (int i = 0; i < sids.size(); i++) {
            final int idx = i;
            linkFor(sids.get(i), new Repo.Cb<String>() {
                @Override public void ok(String url, boolean stale) { finish(idx, url); }
                @Override public void fail(String message) { finish(idx, null); }
                private void finish(int pos, String url) {
                    boolean done = false;
                    synchronized (out) {
                        out[pos] = url;
                        left[0]--;
                        done = left[0] == 0;
                    }
                    if (done) {
                        ArrayList<String> list = new ArrayList<String>(out.length);
                        for (int j = 0; j < out.length; j++) list.add(out[j]);
                        cb.ok(list, false);
                    }
                }
            });
        }
    }

    public static boolean isDirectMediaUrl(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase(java.util.Locale.US);
        if (u.isEmpty()) return false;
        int q = u.indexOf('?');
        String p = q >= 0 ? u.substring(0, q) : u;
        return p.endsWith(".mp4") || p.endsWith(".m3u8") || p.endsWith(".mpd")
                || p.endsWith(".webm") || p.endsWith(".mkv") || p.endsWith(".ts");
    }

    public static boolean looksLikeKodik(String url) {
        if (url == null) return false;
        String h = Http.hostOf(url);
        String u = url.toLowerCase(java.util.Locale.US);
        return h.contains("kodik") || h.contains("aniqit") || h.contains("anivod")
                || h.contains("seriahd") || h.contains("kodikdb") || h.contains("aniq")
                || u.contains("kodik") || u.contains("aniqit");
    }

    /** Best-effort: resolve a direct downloadable media URL from an embed/player URL. */
    public static void resolveDirectMediaUrl(final String pageUrl, final String embedUrl, final Repo.Cb<String> cb) {
        final String in = embedUrl == null ? "" : embedUrl.trim();
        if (in.isEmpty()) { cb.fail("Нет ссылки плеера для скачивания"); return; }
        final String abs = Source.resolve(pageUrl == null || pageUrl.isEmpty() ? Source.baseFor(Source.ANIMEGO) : pageUrl, in);
        if (isDirectMediaUrl(abs)) { cb.ok(abs, false); return; }

        Repo.bg(new Runnable() {
            @Override public void run() {
                try {
                    String direct = extractFromEmbed(pageUrl, abs);
                    if (direct != null && !direct.isEmpty()) {
                        final String out = Source.resolve(abs, direct);
                        Repo.ui(new Runnable() { @Override public void run() { cb.ok(out, false); } });
                        return;
                    }
                    final String msg = looksLikeKodik(abs)
                            ? "Не удалось извлечь прямую ссылку Kodik. Этот плеер часто защищён; попробуйте другой плеер/перевод или скачайте через Animakima, если серия там доступна."
                            : "Не удалось найти прямую ссылку на видео в этом плеере. Попробуйте другой плеер/перевод.";
                    Repo.ui(new Runnable() { @Override public void run() { cb.fail(msg); } });
                } catch (final Exception e) {
                    Repo.ui(new Runnable() { @Override public void run() { cb.fail("Не удалось извлечь ссылку: " + (e.getMessage() == null ? "ошибка сети" : e.getMessage())); } });
                }
            }
        });
    }

    private static String extractFromEmbed(String pageUrl, String embedUrl) throws Exception {
        String html = Http.get(embedUrl, pageUrl);
        if (html == null || html.isEmpty()) return null;

        // 1) direct URLs in page
        String found = findMediaUrl(html);
        if (found != null) return found;

        // 2) source/file attributes
        found = firstGroup(html, "(?is)<source[^>]+src=[\"']([^\"']+)[\"']");
        if (isUsableMediaCandidate(found)) return Html.decode(found);
        found = firstGroup(html, "(?is)file\\s*[:=]\\s*[\"']([^\"']+)[\"']");
        if (isUsableMediaCandidate(found)) return Html.decode(found);
        found = firstGroup(html, "(?is)src\\s*[:=]\\s*[\"']([^\"']+(?:\\.mp4|\\.m3u8|\\.mpd)[^\"']*)[\"']");
        if (isUsableMediaCandidate(found)) return Html.decode(found);

        // 3) Kodik best-effort: try to decode base64-packed sources (common "dXNlci..." / :base64 strings)
        if (looksLikeKodik(embedUrl)) {
            String k = extractKodikBestEffort(embedUrl, pageUrl, html);
            if (k != null) return k;
        }

        // 4) iframe inside embed
        String iframe = firstGroup(html, "(?is)<iframe[^>]+src=[\"']([^\"']+)[\"']");
        if (iframe != null && !iframe.trim().isEmpty()) {
            String iframeUrl = Source.resolve(embedUrl, Html.decode(iframe.trim()));
            if (!iframeUrl.equals(embedUrl)) {
                String inner = Http.get(iframeUrl, embedUrl);
                if (inner != null) {
                    String m = findMediaUrl(inner);
                    if (m != null) return m;
                    if (looksLikeKodik(iframeUrl)) {
                        String k = extractKodikBestEffort(iframeUrl, embedUrl, inner);
                        if (k != null) return k;
                    }
                }
            }
        }

        return null;
    }

    private static boolean isUsableMediaCandidate(String url) {
        if (url == null) return false;
        String u = Html.decode(url.trim());
        if (u.isEmpty()) return false;
        if (u.startsWith("blob:")) return false;
        if (!(u.startsWith("http://") || u.startsWith("https://") || u.startsWith("//") || u.startsWith("/"))) return false;
        String l = u.toLowerCase(java.util.Locale.US);
        return l.contains(".mp4") || l.contains(".m3u8") || l.contains(".mpd") || l.contains(".webm");
    }

    private static String findMediaUrl(String text) {
        if (text == null) return null;
        // prefer mp4 (downloadable) over m3u8 when both present
        String mp4 = firstGroup(text, "(?is)(https?://[^\"'\\s<>]+?\\.mp4[^\"'\\s<>]*)");
        if (mp4 != null) return Html.decode(mp4);
        String mp4rel = firstGroup(text, "(?is)(//[^\"'\\s<>]+?\\.mp4[^\"'\\s<>]*)");
        if (mp4rel != null) return "https:" + Html.decode(mp4rel);
        String m3u8 = firstGroup(text, "(?is)(https?://[^\"'\\s<>]+?\\.m3u8[^\"'\\s<>]*)");
        if (m3u8 != null) return Html.decode(m3u8);
        String m3u8rel = firstGroup(text, "(?is)(//[^\"'\\s<>]+?\\.m3u8[^\"'\\s<>]*)");
        if (m3u8rel != null) return "https:" + Html.decode(m3u8rel);
        String mpd = firstGroup(text, "(?is)(https?://[^\"'\\s<>]+?\\.mpd[^\"'\\s<>]*)");
        if (mpd != null) return Html.decode(mpd);
        return null;
    }

    private static String firstGroup(String text, String regex) {
        if (text == null) return null;
        try {
            Matcher m = Pattern.compile(regex).matcher(text);
            if (m.find()) return m.group(1);
        } catch (Exception ignored) {}
        return null;
    }

    private static String extractKodikBestEffort(String embedUrl, String pageUrl, String html) {
        try {
            // 1) Try full Kodik flow (urlParams + video hash/id/type + script post link).
            String full = extractKodikByApi(embedUrl, pageUrl, html);
            if (full != null && !full.isEmpty()) return full;

            // 2) Fallback: decode any base64 src links found directly in page/response.
            Pattern p = Pattern.compile("\"src\"\\s*:\\s*\"([A-Za-z0-9+/=]{20,})\"");
            Matcher m = p.matcher(html == null ? "" : html);
            String best = null;
            while (m.find()) {
                String dec = tryDecodeKodikSrc(m.group(1));
                if (dec != null) {
                    String media = findMediaUrl(dec);
                    if (media != null) return media;
                    if (isUsableMediaCandidate(dec)) return dec;
                    if (best == null && (dec.startsWith("http://") || dec.startsWith("https://") || dec.startsWith("//"))) best = dec;
                }
            }
            return best;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Kodik extraction based on the known player flow:
     * - read urlParams/type/hash/id from embed page
     * - find player JS script, extract $.ajax endpoint (base64) from it
     * - POST params to endpoint and decode returned src links (base64 with caesar rotation)
     */
    private static String extractKodikByApi(String embedUrl, String pageUrl, String html) {
        try {
            if (html == null || html.isEmpty()) return null;

            // Prefer specific player vars (reference: .type = '...' etc.). Avoid matching HTML attributes like type="text/javascript".
            String type = firstGroup(html, "(?is)\\.type\\s*=\\s*['\"]([^'\"]+)['\"]");
            String hash = firstGroup(html, "(?is)\\.hash\\s*=\\s*['\"]([^'\"]+)['\"]");
            String id = firstGroup(html, "(?is)\\.id\\s*=\\s*['\"]([^'\"]+)['\"]");
            if (type == null) type = firstGroup(html, "(?is)\\btype\\s*:\\s*['\"]([^'\"]+)['\"]");
            if (hash == null) hash = firstGroup(html, "(?is)\\bhash\\s*:\\s*['\"]([^'\"]+)['\"]");
            if (id == null) id = firstGroup(html, "(?is)\\bid\\s*:\\s*['\"]([^'\"]+)['\"]");
            if (type == null) type = firstGroup(html, "(?is)data-type=[\"']([^\"']+)[\"']");
            if (hash == null) hash = firstGroup(html, "(?is)data-hash=[\"']([^\"']+)[\"']");
            if (id == null) id = firstGroup(html, "(?is)data-id=[\"']([^\"']+)[\"']");
            // last resort: very loose, but reject obvious garbage
            if (type == null) type = firstGroup(html, "(?is)[\"']type[\"']\\s*[=:]\\s*[\"']([^\"']+)[\"']");
            if (hash == null) hash = firstGroup(html, "(?is)[\"']hash[\"']\\s*[=:]\\s*[\"']([^\"']+)[\"']");
            if (id == null) id = firstGroup(html, "(?is)[\"']id[\"']\\s*[=:]\\s*[\"']([^\"']+)[\"']");
            if (!isKodikTypeValue(type)) type = null;
            if (hash != null && (hash.length() < 8 || hash.contains("/") || hash.contains("<"))) hash = null;
            if (id != null && !id.matches("\\d+")) id = null;

            String urlParamsJson = extractUrlParamsJson(html);
            String postPath = extractKodikPostPath(html, embedUrl);
            if (urlParamsJson == null || postPath == null || postPath.isEmpty() || type == null || hash == null || id == null) {
                return null;
            }

            StringBuilder body = new StringBuilder();
            appendKodikParams(body, urlParamsJson);
            // Ensure required fields exist / override with actual video info.
            setParam(body, "type", type);
            setParam(body, "hash", hash);
            setParam(body, "id", id);
            if (body.indexOf("bad_user=") < 0) appendParam(body, "bad_user", "true");
            if (body.indexOf("cdn_is_working=") < 0) appendParam(body, "cdn_is_working", "true");
            if (body.indexOf("ref=") < 0) appendParam(body, "ref", "");

            String endpoint = Source.resolve(embedUrl, postPath);
            java.util.Map<String, String> hdr = new java.util.HashMap<String, String>();
            hdr.put("X-Requested-With", "XMLHttpRequest");
            hdr.put("Accept", "application/json, text/javascript, */*; q=0.01");
            try {
                java.net.URI eu = java.net.URI.create(endpoint);
                if (eu.getScheme() != null && eu.getHost() != null) {
                    hdr.put("Origin", eu.getScheme() + "://" + eu.getHost());
                }
            } catch (Exception ignored) {}
            String resp = null;
            try {
                resp = Http.postForm(endpoint, body.toString(), embedUrl, hdr);
            } catch (Exception e) {
                // retry with bad_user false
                StringBuilder body2 = new StringBuilder();
                appendKodikParams(body2, urlParamsJson);
                setParam(body2, "type", type);
                setParam(body2, "hash", hash);
                setParam(body2, "id", id);
                setParam(body2, "bad_user", "false");
                if (body2.indexOf("cdn_is_working=") < 0) appendParam(body2, "cdn_is_working", "true");
                if (body2.indexOf("ref=") < 0) appendParam(body2, "ref", "");
                resp = Http.postForm(Source.resolve(embedUrl, postPath), body2.toString(), embedUrl, hdr);
            }
            if (resp == null || resp.isEmpty()) return null;

            // Response is JSON with links: { "links": { "360": [ {"src":"..."} ], ... } }
            String media = pickBestKodikLinkFromResponse(resp);
            if (media != null) return media;

            // Sometimes response itself contains a direct URL
            media = findMediaUrl(resp);
            if (media != null) return media;
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String extractUrlParamsJson(String html) {
        if (html == null) return null;
        // var urlParams = '{"d":"...","d_sign":"..."}';
        String v = firstGroup(html, "(?is)var\\s+urlParams\\s*=\\s*'([^']+)'");
        if (v == null) v = firstGroup(html, "(?is)var\\s+urlParams\\s*=\\s*\"([^\"]+)\"");
        if (v == null) v = firstGroup(html, "(?is)urlParams\\s*=\\s*'([^']+)'");
        if (v == null) v = firstGroup(html, "(?is)urlParams\\s*=\\s*\"([^\"]+)\"");
        if (v == null) {
            // maybe raw object assigned
            v = firstGroup(html, "(?is)var\\s+urlParams\\s*=\\s*(\\{.*?\\})\\s*;");
        }
        if (v == null) return null;
        v = Html.decode(v.trim());
        // Sometimes it's escaped JSON string
        if (v.startsWith("{") && v.contains("\"d\"")) return v;
        if (v.contains("\\\"d\\\"")) {
            v = v.replace("\\\"", "\"");
        }
        return v;
    }

    private static String extractKodikPostPath(String html, String embedUrl) {
        try {
            // Find script urls in page
            Pattern sp = Pattern.compile("(?is)<script[^>]+src=[\"']([^\"']+)[\"']");
            Matcher sm = sp.matcher(html == null ? "" : html);
            String scriptUrl = null;
            while (sm.find()) {
                String src = Html.decode(sm.group(1).trim());
                if (src.isEmpty()) continue;
                String low = src.toLowerCase(java.util.Locale.US);
                // usually /assets/js/app.player_single... or similar
                if (low.contains("player") || low.contains("app.") || low.contains("kodik")) {
                    scriptUrl = src;
                    // prefer player_single/app
                    if (low.contains("player_single") || low.contains("app.player")) break;
                }
            }
            if (scriptUrl == null) {
                // fallback: second script
                sm = sp.matcher(html == null ? "" : html);
                int n = 0;
                while (sm.find()) {
                    n++;
                    String src = Html.decode(sm.group(1).trim());
                    if (n == 2 && !src.isEmpty()) { scriptUrl = src; break; }
                }
            }
            if (scriptUrl == null || scriptUrl.isEmpty()) return null;
            scriptUrl = Source.resolve(embedUrl, scriptUrl);
            String js = Http.get(scriptUrl, embedUrl);
            if (js == null || js.isEmpty()) return null;

            // Pattern from known implementation: $.ajax ... url base64 between $.ajax+30 and cache:!1 - 3
            int ajax = js.indexOf("$.ajax");
            if (ajax >= 0) {
                int cache = js.indexOf("cache:!1", ajax);
                if (cache > ajax + 30) {
                    int start = ajax + 30;
                    int end = cache - 3;
                    if (end > start && end <= js.length()) {
                        String b64 = js.substring(start, end).trim();
                        b64 = b64.replace("'", "").replace("\"", "").trim();
                        String decoded = decodeBase64Utf8(b64);
                        if (decoded != null && decoded.startsWith("/")) return decoded;
                        // sometimes it's not clean base64
                        decoded = decodeBase64Utf8(cleanBase64(b64));
                        if (decoded != null && decoded.startsWith("/")) return decoded;
                    }
                }
            }

            // Fallback: look for common endpoint patterns in JS
            String p = firstGroup(js, "(?is)['\"](/(?:ftor|getVideo|gvi|video-info/[^'\"]+))['\"]");
            if (p != null) return p;

            // Fallback: base64 strings that decode to /...
            Pattern b64p = Pattern.compile("['\"]([A-Za-z0-9+/=]{12,120})['\"]");
            Matcher bm = b64p.matcher(js);
            int checked = 0;
            while (bm.find() && checked < 200) {
                checked++;
                String cand = bm.group(1);
                String dec = decodeBase64Utf8(cand);
                if (dec != null && dec.startsWith("/") && dec.length() < 120 && (dec.contains("gvi") || dec.contains("ftor") || dec.contains("video") || dec.contains("seria") || dec.contains("movie"))) {
                    return dec;
                }
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String cleanBase64(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '+' || c == '/' || c == '=') sb.append(c);
        }
        return sb.toString();
    }

    private static String decodeBase64Utf8(String b64) {
        if (b64 == null) return null;
        try {
            byte[] b = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
            if (b == null || b.length == 0) return null;
            return new String(b, "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    private static String pickBestKodikLinkFromResponse(String resp) {
        if (resp == null) return null;
        // Prefer highest quality mp4, then hls.
        // Example: {"links":{"360":[{"src":"...","type":"video/mp4"}],"480":[...],"720":[...]}}
        String bestMp4 = null; int bestMp4Q = -1;
        String bestHls = null; int bestHlsQ = -1;
        Pattern qp = Pattern.compile("\"(\\d{3,4})\"\\s*:\\s*\\[(.*?)\\]", Pattern.DOTALL);
        Matcher qm = qp.matcher(resp);
        while (qm.find()) {
            int q = 0;
            try { q = Integer.parseInt(qm.group(1)); } catch (Exception ignored) {}
            String arr = qm.group(2);
            Pattern sp = Pattern.compile("\"src\"\\s*:\\s*\"([^\"]+)\"");
            Matcher sm = sp.matcher(arr);
            while (sm.find()) {
                String raw = sm.group(1);
                String dec = tryDecodeKodikSrc(raw);
                if (dec == null) dec = Html.decode(raw);
                if (dec == null) continue;
                dec = dec.trim();
                String low = dec.toLowerCase(java.util.Locale.US);
                // If we got a base URL (ends with / or :timestamp/), build quality mp4.
                if ((low.startsWith("http://") || low.startsWith("https://") || low.startsWith("//")) && !low.contains(".mp4") && !low.contains(".m3u8") && !low.contains(".mpd")) {
                    String base = dec;
                    if (!base.endsWith("/")) base = base + "/";
                    String mp4 = base + q + ".mp4";
                    if (q >= bestMp4Q) { bestMp4Q = q; bestMp4 = mp4; }
                    continue;
                }
                // Convert hls manifest to direct mp4 when possible.
                if (low.contains(".mp4:hls:manifest")) {
                    String mp4 = dec.replace(":hls:manifest.m3u8", "").replace(":hls:manifest", "");
                    if (!mp4.toLowerCase(java.util.Locale.US).endsWith(".mp4")) {
                        // keep as-is, may still be playable/downloadable
                    }
                    if (mp4.toLowerCase(java.util.Locale.US).contains(".mp4")) {
                        if (q >= bestMp4Q) { bestMp4Q = q; bestMp4 = mp4; }
                    } else {
                        if (q >= bestHlsQ) { bestHlsQ = q; bestHls = dec; }
                    }
                    continue;
                }
                String media = findMediaUrl(dec);
                if (media == null && isUsableMediaCandidate(dec)) media = dec;
                if (media == null) continue;
                String lowM = media.toLowerCase(java.util.Locale.US);
                if (lowM.contains(".mp4") && !lowM.contains("manifest.m3u8")) {
                    if (q >= bestMp4Q) { bestMp4Q = q; bestMp4 = media; }
                } else {
                    if (q >= bestHlsQ) { bestHlsQ = q; bestHls = media; }
                }
            }
        }
        if (bestMp4 != null) return normalizeMediaUrl(bestMp4);
        if (bestHls != null) return normalizeMediaUrl(bestHls);

        // fallback: any src in response
        Pattern sp2 = Pattern.compile("\"src\"\\s*:\\s*\"([^\"]+)\"");
        Matcher sm2 = sp2.matcher(resp);
        while (sm2.find()) {
            String dec = tryDecodeKodikSrc(sm2.group(1));
            if (dec == null) dec = Html.decode(sm2.group(1));
            String media = dec == null ? null : findMediaUrl(dec);
            if (media != null) return normalizeMediaUrl(media);
            if (isUsableMediaCandidate(dec)) return normalizeMediaUrl(dec);
        }
        return null;
    }

    private static String normalizeMediaUrl(String url) {
        if (url == null) return null;
        String u = url.trim();
        if (u.startsWith("//")) u = "https:" + u;
        // Sometimes url is durlencoded
        if (u.indexOf("\\/") >= 0) u = u.replace("\\/", "/");
        return u;
    }

    private static void appendKodikParams(StringBuilder body, String jsonish) {
        if (jsonish == null) return;
        // very small extractor for "key":"value" pairs
        Pattern p = Pattern.compile("\"([a-zA-Z0-9_]+)\"\\s*:\\s*\"([^\"]*)\"");
        Matcher m = p.matcher(jsonish);
        while (m.find()) {
            appendParam(body, m.group(1), m.group(2));
        }
    }

    private static void setParam(StringBuilder body, String k, String v) {
        if (body == null || k == null || k.isEmpty()) return;
        String s = body.toString();
        String prefix = k + "=";
        // remove existing param occurrences (simple, good enough for small bodies)
        if (s.indexOf(prefix) >= 0 || s.indexOf("&" + k + "=") >= 0) {
            StringBuilder nb = new StringBuilder();
            String[] parts = s.split("&");
            for (int i = 0; i < parts.length; i++) {
                String p = parts[i];
                if (p.startsWith(prefix) || p.isEmpty()) continue;
                if (nb.length() > 0) nb.append('&');
                nb.append(p);
            }
            body.setLength(0);
            body.append(nb.toString());
        }
        appendParam(body, k, v);
    }

    private static void appendParam(StringBuilder body, String k, String v) {
        if (k == null || k.isEmpty()) return;
        if (body.length() > 0) body.append('&');
        body.append(Html.enc(k)).append('=').append(Html.enc(normalizeKodikParamValue(v)));
    }

    private static String normalizeKodikParamValue(String v) {
        if (v == null) return "";
        String s = v.trim();
        // urlParams values like ref may already be percent-encoded; decode once then let Html.enc encode once.
        if (s.indexOf('%') >= 0) {
            try {
                String dec = java.net.URLDecoder.decode(s, "UTF-8");
                // Only use decoded form when it looks plausible (avoid breaking '+' semantics badly, but ref/signs are fine).
                if (dec != null) return dec;
            } catch (Exception ignored) {}
        }
        return s;
    }

    private static boolean isKodikTypeValue(String type) {
        if (type == null) return false;
        String t = type.trim().toLowerCase(java.util.Locale.US);
        if (t.isEmpty()) return false;
        if (t.equals("text/javascript") || t.equals("application/javascript") || t.equals("module")) return false;
        // common kodik types: seria, serial, movie, video, episode, anime, anime-serial
        return t.matches("[a-z0-9._-]{2,40}");
    }

    private static String tryDecodeKodikSrc(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.length() < 8) return null;
        // Fast path: already a URL
        if (s.startsWith("http://") || s.startsWith("https://") || s.startsWith("//")) return s;

        // Reference logic: try caesar rotations over alphabet and base64-decode; accept when it yields a media URL.
        String best = null;
        for (int rot = 0; rot < 26; rot++) {
            String cand = rot == 0 ? s : rotAlpha(s, rot);
            String dec = decodeBase64PaddedUtf8(cand);
            if (dec == null) continue;
            dec = dec.trim();
            if (dec.isEmpty()) continue;
            String low = dec.toLowerCase(java.util.Locale.US);
            if (low.startsWith("http://") || low.startsWith("https://") || low.startsWith("//")) {
                if (low.contains("mp4:hls:manifest") || low.contains(".mp4") || low.contains(".m3u8") || low.contains(".mpd")) return dec;
                if (best == null) best = dec;
            }
        }
        // Some variants are plain base64 without rotation but not a direct URL.
        String plain = decodeBase64PaddedUtf8(s);
        if (plain != null) {
            plain = plain.trim();
            String low = plain.toLowerCase(java.util.Locale.US);
            if (low.startsWith("http://") || low.startsWith("https://") || low.startsWith("//")) return plain;
        }
        return best;
    }

    private static String rotAlpha(String s, int rot) {
        char[] out = s.toCharArray();
        for (int i = 0; i < out.length; i++) {
            char ch = out[i];
            if (ch >= 'A' && ch <= 'Z') out[i] = (char) ('A' + ((ch - 'A' + rot) % 26));
            else if (ch >= 'a' && ch <= 'z') out[i] = (char) ('a' + ((ch - 'a' + rot) % 26));
        }
        return new String(out);
    }

    private static String decodeBase64PaddedUtf8(String b64) {
        if (b64 == null) return null;
        try {
            String c = cleanBase64(b64);
            if (c.isEmpty()) return null;
            int mod = c.length() % 4;
            if (mod != 0) {
                StringBuilder sb = new StringBuilder(c);
                for (int i = mod; i < 4; i++) sb.append('=');
                c = sb.toString();
            }
            byte[] b = android.util.Base64.decode(c, android.util.Base64.DEFAULT);
            if (b == null || b.length == 0) return null;
            return new String(b, "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }
}
