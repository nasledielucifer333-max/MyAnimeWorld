package com.myanimeworld.app;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small HTML helpers (entity decoding, tag stripping, regex extraction). */
public final class Html {
    private Html() {}

    public static String decode(String s) {
        if (s == null) return "";
        if (s.indexOf('&') < 0) return s;
        StringBuilder out = new StringBuilder(s.length());
        int i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c == '&') {
                int semi = s.indexOf(';', i);
                if (semi > i && semi - i <= 12) {
                    String ent = s.substring(i + 1, semi);
                    String rep = entity(ent);
                    if (rep != null) {
                        out.append(rep);
                        i = semi + 1;
                        continue;
                    }
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static String entity(String ent) {
        if (ent.isEmpty()) return null;
        if (ent.charAt(0) == '#') {
            try {
                int cp;
                if (ent.length() > 1 && (ent.charAt(1) == 'x' || ent.charAt(1) == 'X')) {
                    cp = Integer.parseInt(ent.substring(2), 16);
                } else {
                    cp = Integer.parseInt(ent.substring(1));
                }
                if (cp > 0) return new String(Character.toChars(cp));
            } catch (Exception e) {
                return null;
            }
            return null;
        }
        switch (ent) {
            case "laquo": return "\u00AB";
            case "raquo": return "\u00BB";
            case "amp": return "&";
            case "lt": return "<";
            case "gt": return ">";
            case "quot": return "\"";
            case "apos": return "'";
            case "nbsp": return " ";
            case "mdash": return "\u2014";
            case "ndash": return "\u2013";
            case "hellip": return "\u2026";
            case "lsquo": return "\u2018";
            case "rsquo": return "\u2019";
            case "ldquo": return "\u201C";
            case "rdquo": return "\u201D";
            case "copy": return "\u00A9";
            case "deg": return "\u00B0";
            case "times": return "\u00D7";
            case "middot": return "\u00B7";
            case "bull": return "\u2022";
            case "trade": return "\u2122";
            case "reg": return "\u00AE";
            default: return null;
        }
    }

    public static String stripTags(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length());
        boolean inTag = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '<') {
                inTag = true;
            } else if (c == '>') {
                inTag = false;
                out.append(' ');
            } else if (!inTag) {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** Strip tags, decode entities, collapse whitespace. */
    public static String clean(String s) {
        if (s == null) return "";
        String t = decode(stripTags(s));
        StringBuilder sb = new StringBuilder(t.length());
        boolean ws = false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '\u00A0') c = ' ';
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                ws = true;
            } else {
                if (ws && sb.length() > 0) sb.append(' ');
                ws = false;
                sb.append(c);
            }
        }
        return sb.toString();
    }

    public static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return "";
        }
    }

    public static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    /** Turn "/path" or "//host/path" or absolute URL into an absolute https URL (site-relative by default). */
    public static String abs(String url) {
        if (url == null) return null;
        String u = url.trim();
        if (u.isEmpty()) return null;
        if (u.startsWith("//")) return "https:" + u;
        if (u.startsWith("http://") || u.startsWith("https://")) return u;
        if (u.startsWith("/")) return Http.BASE + u;
        return Http.BASE + "/" + u;
    }

    public static String quote(String s) {
        return Pattern.quote(s);
    }

    public static String first(String src, String regex, int group) {
        if (src == null) return null;
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(src);
        if (m.find()) return m.group(group);
        return null;
    }

    public static List<String> all(String src, String regex, int group) {
        List<String> out = new ArrayList<>();
        if (src == null) return out;
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(src);
        while (m.find()) out.add(m.group(group));
        return out;
    }

    public static int toInt(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }
}
