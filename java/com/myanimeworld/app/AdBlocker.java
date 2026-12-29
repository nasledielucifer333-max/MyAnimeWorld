package com.myanimeworld.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Rule engine for network-level ad blocking inside WebView players.
 * Requests matching the rules are answered locally in
 * WebViewClient.shouldInterceptRequest (they never reach the network).
 */
public final class AdBlocker {
    private AdBlocker() {}

    /** Host suffix rules: the host itself or any of its subdomains is blocked. */
    public static final String[] BLOCK_HOSTS = {
            // Google ads / analytics
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
            "googletagservices.com", "googletagmanager.com", "google-analytics.com", "analytics.google.com",
            "2mdn.net", "serving-sys.com", "adsafeprotected.com", "moatads.com",
            // Yandex / VK / Mail ad systems and counters
            "adfox.ru", "adfox.net", "adfox.com", "an.yandex.ru", "yandexadexchange.net", "ad.mail.ru",
            "ads.vk.com", "ads.vk.ru", "top-fwz1.mail.ru", "adriver.ru", "mytarget.ru", "mediasniper.ru",
            "directadvert.ru", "sape.ru", "luckyads.pro", "otm-r.com", "acint.net", "mc.yandex.ru",
            "mc.yandex.com", "mc.yandex.by", "mc.yandex.kz",
            // Ad SDKs and popunder networks used on the source site
            "digitalcaramel.com", "vak345.com", "telecid.ru",
            // Well known ad networks
            "exoclick.com", "exosrv.com", "realsrv.com", "juicyads.com", "trafficjunky.net", "trafficjunky.com",
            "traficjunky.com", "popads.net", "popcash.net", "propellerads.com", "propellerclick.com",
            "onclickads.net", "hilltopads.net", "hilltopads.com", "adsterra.com", "adsterranet.com",
            "clickadu.com", "clickaine.com", "mgid.com", "adnxs.com", "adsrvr.org", "criteo.com", "criteo.net",
            "pubmatic.com", "rubiconproject.com", "openx.net", "taboola.com", "outbrain.com", "bidvertiser.com",
            "adcash.com", "adspyglass.com", "tsyndicate.com", "galaksion.com", "kadam.net", "bannerflare.com",
            "bidgear.com", "a-ads.com", "trafmag.com", "adlabs.ru", "adnetwork.media", "amazon-adsystem.com",
            "scorecardresearch.com", "quantserve.com", "yieldmo.com", "smartadserver.com", "teads.tv",
            "spotxchange.com", "springserve.com", "loopme.me", "flashtalking.com", "gizok.com", "shakes.pro",
            "pushame.com", "redtram.com", "smi2.ru", "relap.io", "lentainform.com", "clickio.com", "adrule.ru",
            "adpushup.com", "ezoic.net", "media.net", "revcontent.com", "plista.com", "zergnet.com",
            "dtscout.com", "exelator.com", "bluekai.com", "demdex.net", "adform.net", "tremorhub.com",
            "sharethrough.com", "teads.com", "vungle.com", "inmobi.com", "applovin.com", "chartboost.com",
            "startapp.com", "tapjoy.com", "supersonicads.com", "fyber.com", "adcolony.com"
    };

    /**
     * Host + path rules: only the listed ad endpoints are blocked on hosts that are
     * otherwise needed for playback (video CDN API, Yandex/VK front-ends).
     */
    public static final String[][] BLOCK_HOST_PATHS = {
            {"plapi.cdnvideohub.com", "/b.aspx"},
            {"plapi.cdnvideohub.com", "/a-teasers-1.js"},
            {"plapi.cdnvideohub.com", "/ad.html"},
            {"plapi.cdnvideohub.com", "/ea/fl.js"},
            {"plapi.cdnvideohub.com", "/t"},
            {"yandex.ru", "/ads/"},
            {"yandex.com", "/ads/"},
            {"yandex.by", "/ads/"},
            {"yandex.kz", "/ads/"},
            {"vk.com", "/ads/"},
            {"vk.ru", "/ads/"},
            {"linglongstrim.ru", "/ads/"}
    };

    /** Generic substrings (lower-case) that are always an ad request. */
    private static final String[] BLOCK_PATTERNS = {
            "popunder"
    };

    /**
     * Hosts that the player WebView may navigate to in the main frame.
     * Anything else in the main frame is treated as a popup / redirect and blocked.
     */
    public static final String[] ALLOWED_HOSTS = {
            "animakima.ru", "animakima.fun", "animakima.club", "animakima.online",
            "cdnvideohub.com", "linglongstrim.ru",
            "kodikplayer.com", "kodik.info", "kodik.biz", "kodik.cc",
            "thealloha.club", "alloha.club", "allohafilm.com",
            // alternative sources / their web players
            "animego.me", "animego.org",
            "animefox.org", "www.animefox.org",
            "aniboom.one", "moore.ya-low1.site", "boom-img.com",
            "kodik-storage.com", "aniqit.com",
            // kodik player CDNs / mirrors (embed may load video/assets from these)
            "kodikres.com", "solodcdn.com", "kodikapi.com", "kodik-cdn.com",
            // animefox hentai player
            "tentacl.su"
    };

    public static boolean isAllowedHost(String host) {
        if (host == null || host.isEmpty()) return false;
        for (String rule : ALLOWED_HOSTS) {
            if (hostMatches(host, rule)) return true;
        }
        return false;
    }

    public static int hostRuleCount() {
        return BLOCK_HOSTS.length;
    }

    public static int pathRuleCount() {
        return BLOCK_HOST_PATHS.length;
    }

    private static boolean hostMatches(String host, String rule) {
        return host.equals(rule) || host.endsWith("." + rule);
    }

    public static String hostOf(String url) {
        if (url == null) return "";
        String u = url.toLowerCase(Locale.US);
        int s = u.indexOf("://");
        if (s < 0) return "";
        String rest = u.substring(s + 3);
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        int colon = host.indexOf(':');
        if (colon >= 0) host = host.substring(0, colon);
        int at = host.indexOf('@');
        if (at >= 0) host = host.substring(at + 1);
        return host;
    }

    /** Pure rule check (does not look at the on/off setting). */
    public static boolean isBlockedByRules(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(Locale.US);
        int s = u.indexOf("://");
        if (s < 0) return false;
        String rest = u.substring(s + 3);
        int slash = rest.indexOf('/');
        String host = hostOf(url);
        if (host.isEmpty()) return false;
        String path = slash < 0 ? "/" : rest.substring(slash);
        int q = path.indexOf('?');
        String pathOnly = q < 0 ? path : path.substring(0, q);
        for (String rule : BLOCK_HOSTS) {
            if (hostMatches(host, rule)) return true;
        }
        for (String[] hp : BLOCK_HOST_PATHS) {
            if (hostMatches(host, hp[0])) {
                if (hp[1].equals("/t")) {
                    if (pathOnly.equals("/t")) return true;
                } else if (pathOnly.startsWith(hp[1])) {
                    return true;
                }
            }
        }
        for (String pat : BLOCK_PATTERNS) {
            if (u.contains(pat)) return true;
        }
        return false;
    }

    /** Rule check taking the user setting into account. */
    public static boolean isBlocked(String url) {
        return Store.adblockEnabled() && isBlockedByRules(url);
    }

    public static void noteBlocked(String url) {
        Store.addBlocked(1);
    }

    // ------------------------------------------------------------- self-test

    public static class TestCase {
        public final String label;
        public final String url;
        public final boolean expectBlocked;
        public final boolean allowedNow;
        public TestCase(String label, String url, boolean expectBlocked) {
            this.label = label;
            this.url = url;
            this.expectBlocked = expectBlocked;
            this.allowedNow = !isBlockedByRules(url);
        }
        public boolean passed() { return expectBlocked != allowedNow; }
    }

    public static List<TestCase> selfTest() {
        List<TestCase> list = new ArrayList<>();
        // must be blocked
        list.add(new TestCase("Google Ads (adsbygoogle.js)", "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", true));
        list.add(new TestCase("DoubleClick", "https://ad.doubleclick.net/ddm/activity/src=1", true));
        list.add(new TestCase("Yandex Ads", "https://yandex.ru/ads/system/context.js", true));
        list.add(new TestCase("DigitalCaramel", "https://cdn.digitalcaramel.com/caramel.sdk.js", true));
        list.add(new TestCase("VAK345 (popunder)", "https://vak345.com/s.js?v=3f3b", true));
        list.add(new TestCase("Яндекс.Метрика", "https://mc.yandex.ru/metrika/tag.js", true));
        list.add(new TestCase("CDN-плеер: рекламный баннер", "https://plapi.cdnvideohub.com/b.aspx?adid=1", true));
        list.add(new TestCase("CDN-плеер: ad.html", "https://plapi.cdnvideohub.com/ad.html?1", true));
        // must stay available
        list.add(new TestCase("Сайт animakima.ru", "https://animakima.ru/pages/ulitsa-demonov-4-tv-4/", false));
        list.add(new TestCase("API сайта", "https://animakima.ru/api/", false));
        list.add(new TestCase("CDN-плеер (скрипт)", "https://player.cdnvideohub.com/s2/stable/video-player.umd.js", false));
        list.add(new TestCase("CDN-плеер (API видео)", "https://plapi.cdnvideohub.com/api/v1/video/1", false));
        list.add(new TestCase("Видеопоток HLS", "https://edge05.cdn.linglongstrim.ru/s/sa1.k1.token/v/auto-v1/videos/8324/1/720/index.m3u8", false));
        list.add(new TestCase("Плеер Kodik", "https://kodikplayer.com/serial/80035/0c1e7cebc9be7699d1a3a577c7c4b69d/720p", false));
        list.add(new TestCase("Плеер Alloha", "https://abettor.thealloha.club/?token_movie=abc&token=def", false));
        return list;
    }
}
