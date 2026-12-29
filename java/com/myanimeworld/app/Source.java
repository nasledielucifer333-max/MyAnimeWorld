package com.myanimeworld.app;

import java.util.Locale;

/** Source ids and helpers: which site (source) a URL belongs to. */
public final class Source {
    public static final String ANIMAKIMA = "animakima";
    public static final String ANIMEGO = "animego";
    public static final String ANIMEFOX = "animefox";
    public static final String ALL = "all";
    public static final String[] IDS = {ANIMAKIMA, ANIMEGO, ANIMEFOX, ALL};

    private Source() {}

    /** Source id for a URL (empty/unknown -> animakima). */
    public static String idForUrl(String url) {
        if (url == null || url.trim().isEmpty()) return ANIMAKIMA;
        String host = hostOf(url);
        if (host.isEmpty()) return ANIMAKIMA;
        if (host.equals("animego.me")) return ANIMEGO;
        if (host.equals("www.animefox.org") || host.equals("animefox.org")) return ANIMEFOX;
        if (host.endsWith(".animakima.ru") || host.endsWith(".animakima.fun")
                || host.endsWith(".animakima.club") || host.endsWith(".animakima.online")) return ANIMAKIMA;
        if (host.equals("animakima.ru") || host.equals("animakima.fun")
                || host.equals("animakima.club") || host.equals("animakima.online")) return ANIMAKIMA;
        return ANIMAKIMA;
    }

    /** Whether the source is not the built-in one (animego / animefox). */
    public static boolean isAlt(String id) {
        return ANIMEGO.equals(id) || ANIMEFOX.equals(id);
    }

    /** Base URL for a source id. */
    public static String baseFor(String id) {
        if (ANIMEGO.equals(id)) return "https://animego.me";
        if (ANIMEFOX.equals(id)) return "https://www.animefox.org";
        return Http.BASE;
    }

    /** Make a possibly relative/protocol-relative URL absolute against the source base. */
    public static String resolve(String base, String url) {
        if (url == null || url.trim().isEmpty()) return url;
        String u = url.trim();
        if (u.startsWith("http://") || u.startsWith("https://")) return u;
        if (u.startsWith("//")) return "https:" + u;
        if (u.startsWith("/")) return base + u;
        return base + "/" + u;
    }

    /** Normalize a title URL to a site-relative path, dropping query and fragment. */
    public static String titlePath(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) return "";
        int query = value.indexOf('?');
        if (query >= 0) value = value.substring(0, query);
        int fragment = value.indexOf('#');
        if (fragment >= 0) value = value.substring(0, fragment);
        if (value.startsWith("http://") || value.startsWith("https://")) {
            int scheme = value.indexOf("://");
            int slash = value.indexOf('/', scheme + 3);
            value = slash >= 0 ? value.substring(slash) : "/";
        } else if (value.startsWith("//")) {
            int slash = value.indexOf('/', 2);
            value = slash >= 0 ? value.substring(slash) : "/";
        }
        if (!value.startsWith("/")) value = "/" + value;
        return value;
    }

    /** Human label of a source id. */
    public static String label(String id) {
        if (ANIMEGO.equals(id)) return "AnimeGO";
        if (ANIMEFOX.equals(id)) return "AnimeFox";
        if (ALL.equals(id)) return "Все";
        return "Animakima";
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
        if (host.startsWith("www.")) host = host.substring(4);
        return host;
    }
}
