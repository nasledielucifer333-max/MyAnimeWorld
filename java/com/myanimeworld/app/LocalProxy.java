package com.myanimeworld.app;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLDecoder;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Tiny localhost HTTP proxy used by the native player.
 * Adds required headers (UA/Referer/Accept) to every request (manifest, segments, keys),
 * follows redirects, and rewrites HLS playlists so nested URIs also go through the proxy.
 */
public class LocalProxy {
    private ServerSocket server;
    private ExecutorService exec;
    private int port;
    private volatile String referer;

    public synchronized void start(String referer) throws IOException {
        this.referer = referer == null ? "" : referer;
        if (server != null && !server.isClosed()) return;
        server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        port = server.getLocalPort();
        exec = Executors.newFixedThreadPool(4);
        final ServerSocket ss = server;
        exec.execute(new Runnable() {
            @Override public void run() {
                while (!ss.isClosed()) {
                    try {
                        final Socket s = ss.accept();
                        exec.execute(new Runnable() { @Override public void run() { handle(s); } });
                    } catch (IOException ignored) {
                        break;
                    }
                }
            }
        });
    }

    public synchronized void stop() {
        try { if (server != null) server.close(); } catch (Exception ignored) {}
        server = null;
        if (exec != null) { try { exec.shutdownNow(); } catch (Exception ignored) {} exec = null; }
    }

    public String proxify(String url) {
        if (url == null) return null;
        if (server == null || server.isClosed()) return url;
        return "http://127.0.0.1:" + port + "/?u=" + Html.enc(url) + "&r=" + Html.enc(referer == null ? "" : referer);
    }

    private void handle(Socket socket) {
        try {
            socket.setSoTimeout(20000);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            String reqLine = readLine(in);
            if (reqLine == null) { closeQuiet(socket); return; }
            String[] parts = reqLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";
            String target = parts.length > 1 ? parts[1] : "/";
            // read headers
            String range = null;
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int c = line.indexOf(':');
                if (c > 0) {
                    String k = line.substring(0, c).trim().toLowerCase(Locale.ROOT);
                    String v = line.substring(c + 1).trim();
                    if ("range".equals(k)) range = v;
                }
            }
            if (!"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method)) {
                writeSimple(socket, 405, "Method Not Allowed");
                return;
            }
            String url = queryParam(target, "u");
            String ref = queryParam(target, "r");
            if (url == null || url.isEmpty()) { writeSimple(socket, 400, "Bad Request"); return; }
            if (ref == null || ref.isEmpty()) ref = referer;
            proxy(socket, url, ref, range, "GET".equalsIgnoreCase(method));
        } catch (Exception ignored) {
        } finally {
            closeQuiet(socket);
        }
    }

    private void proxy(Socket socket, String url, String ref, String range, boolean sendBody) throws IOException {
        HttpURLConnection conn = null;
        OutputStream out = null;
        try {
            conn = openUpstream(url, ref, range, 0);
            int code = conn.getResponseCode();
            String contentType = conn.getContentType();
            String contentRange = conn.getHeaderField("Content-Range");
            String acceptRanges = conn.getHeaderField("Accept-Ranges");
            int contentLength = conn.getContentLength();
            InputStream upstream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (upstream == null) {
                writeSimple(socket, code > 0 ? code : 502, "Bad Gateway");
                return;
            }
            boolean isM3u8 = isM3u8(url, contentType);
            if (isM3u8 && code >= 200 && code < 300) {
                byte[] body = readAll(upstream, 2 * 1024 * 1024);
                String text = new String(body, "UTF-8");
                String rewritten = rewriteM3u8(text, url);
                byte[] outBytes = rewritten.getBytes("UTF-8");
                out = new BufferedOutputStream(socket.getOutputStream());
                writeStatus(out, code);
                writeHeader(out, "Content-Type", "application/vnd.apple.mpegurl");
                writeHeader(out, "Content-Length", String.valueOf(outBytes.length));
                writeHeader(out, "Access-Control-Allow-Origin", "*");
                writeHeader(out, "Connection", "close");
                out.write("\r\n".getBytes("UTF-8"));
                if (sendBody) out.write(outBytes);
                out.flush();
                return;
            }

            out = new BufferedOutputStream(socket.getOutputStream());
            writeStatus(out, code);
            if (contentType != null) writeHeader(out, "Content-Type", contentType);
            if (contentLength >= 0) writeHeader(out, "Content-Length", String.valueOf(contentLength));
            if (contentRange != null) writeHeader(out, "Content-Range", contentRange);
            if (acceptRanges != null) writeHeader(out, "Accept-Ranges", acceptRanges);
            writeHeader(out, "Access-Control-Allow-Origin", "*");
            writeHeader(out, "Connection", "close");
            out.write("\r\n".getBytes("UTF-8"));
            if (sendBody) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = upstream.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
            }
            out.flush();
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Exception ignored) {}
        }
    }

    private HttpURLConnection openUpstream(String url, String ref, String range, int redirects) throws IOException {
        if (redirects > 5) throw new IOException("Too many redirects");
        String safeUrl = validateHttpUrl(url);
        HttpURLConnection conn = (HttpURLConnection) new URL(safeUrl).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setRequestMethod("GET");
        conn.setRequestProperty("User-Agent", Http.UA);
        conn.setRequestProperty("Accept", "*/*");
        conn.setRequestProperty("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.8");
        conn.setRequestProperty("Connection", "close");
        if (ref != null && !ref.isEmpty()) {
            conn.setRequestProperty("Referer", ref);
            try {
                URL u = new URL(ref);
                String origin = u.getProtocol() + "://" + u.getHost() + (u.getPort() > 0 && u.getPort() != u.getDefaultPort() ? ":" + u.getPort() : "");
                conn.setRequestProperty("Origin", origin);
            } catch (Exception ignored) {}
        }
        if (range != null && !range.isEmpty()) conn.setRequestProperty("Range", range);
        int code = conn.getResponseCode();
        if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
            String loc = conn.getHeaderField("Location");
            conn.disconnect();
            if (loc == null || loc.isEmpty()) throw new IOException("Redirect without location");
            String next = Source.resolve(safeUrl, loc);
            validateHttpUrl(next); // validate redirect target before next connect
            return openUpstream(next, ref, range, redirects + 1);
        }
        return conn;
    }

    static String validateHttpUrl(String raw) throws IOException {
        if (raw == null) throw new IOException("Bad URL");
        String s = raw.trim();
        if (s.isEmpty()) throw new IOException("Bad URL");
        URL u;
        try {
            u = new URL(s);
        } catch (Exception e) {
            throw new IOException("Bad URL");
        }
        String scheme = u.getProtocol() == null ? "" : u.getProtocol().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IOException("Unsupported URL scheme");
        }
        if (u.getUserInfo() != null && !u.getUserInfo().isEmpty()) {
            throw new IOException("URL userinfo not allowed");
        }
        String host = u.getHost();
        if (host == null || host.trim().isEmpty()) throw new IOException("Bad host");
        host = host.trim().toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        if (host.isEmpty() || host.contains("..") || host.contains(" ") || host.contains("%")) {
            throw new IOException("Bad host");
        }
        if ("localhost".equals(host) || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) {
            throw new IOException("Blocked host");
        }
        int port = u.getPort();
        if (port < 0) port = u.getDefaultPort();
        if (port != 80 && port != 443) {
            throw new IOException("Blocked port");
        }
        // Reject numeric IP literals and resolved addresses in private/internal ranges.
        validateHostAddresses(host);
        // Normalize by rebuilding URL from validated parts.
        try {
            URL clean = new URL(scheme, host, port, u.getFile());
            return clean.toString();
        } catch (Exception e) {
            throw new IOException("Bad URL");
        }
    }

    private static void validateHostAddresses(String host) throws IOException {
        // Direct numeric literal checks (including decimal/octal-like forms rejected above by %/format; InetAddress will parse some)
        InetAddress[] addrs;
        try {
            addrs = InetAddress.getAllByName(host);
        } catch (Exception e) {
            throw new IOException("Host resolve failed");
        }
        if (addrs == null || addrs.length == 0) throw new IOException("Host resolve failed");
        for (InetAddress a : addrs) {
            if (isBlockedAddress(a)) throw new IOException("Blocked address");
        }
        // Extra guard: raw IPv4 dotted literal with unusual formatting should not appear here; block if host is pure numeric dotted.
        if (isSuspiciousIpv4Literal(host)) {
            // allow only canonical dotted-quad that resolves to same public address class already checked
            // if not canonical, reject
            if (!isCanonicalIpv4(host)) throw new IOException("Bad IP literal");
        }
    }

    private static boolean isBlockedAddress(InetAddress a) {
        if (a == null) return true;
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) return true;
        byte[] b = a.getAddress();
        if (b == null) return true;
        if (b.length == 4) {
            int b0 = b[0] & 0xff;
            int b1 = b[1] & 0xff;
            if (b0 == 0) return true; // 0.0.0.0/8
            if (b0 == 10) return true; // 10/8
            if (b0 == 100 && b1 >= 64 && b1 <= 127) return true; // 100.64/10 CGNAT
            if (b0 == 127) return true; // loopback
            if (b0 == 169 && b1 == 254) return true; // link-local
            if (b0 == 172 && b1 >= 16 && b1 <= 31) return true; // 172.16/12
            if (b0 == 192 && b1 == 168) return true; // 192.168/16
            if (b0 == 192 && b1 == 0 && (b[2] & 0xff) == 0) return true; // 192.0.0/24
            if (b0 == 192 && b1 == 0 && (b[2] & 0xff) == 2) return true; // 192.0.2/24 TEST-NET-1
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return true; // 198.18/15 benchmark
            if (b0 == 198 && b1 == 51 && (b[2] & 0xff) == 100) return true; // 198.51.100/24
            if (b0 == 203 && b1 == 0 && (b[2] & 0xff) == 113) return true; // 203.0.113/24
            if (b0 >= 224) return true; // multicast/reserved
            return false;
        }
        if (b.length == 16) {
            // IPv4-mapped IPv6
            boolean mapped = true;
            for (int i = 0; i < 10; i++) { if (b[i] != 0) { mapped = false; break; } }
            if (mapped && b[10] == (byte) 0xff && b[11] == (byte) 0xff) {
                try {
                    InetAddress v4 = InetAddress.getByAddress(new byte[]{b[12], b[13], b[14], b[15]});
                    return isBlockedAddress(v4);
                } catch (Exception ignored) { return true; }
            }
            int b0 = b[0] & 0xff;
            int b1 = b[1] & 0xff;
            if (b0 == 0 && b1 == 0) return true; // ::/128, ::1 etc covered by loopback check but keep
            if ((b0 & 0xfe) == 0xfc) return true; // fc00::/7 ULA
            if (b0 == 0xfe && (b1 & 0xc0) == 0x80) return true; // fe80::/10 link-local
            if (b0 == 0xff) return true; // multicast
            return false;
        }
        return true;
    }

    private static boolean isSuspiciousIpv4Literal(String host) {
        if (host == null) return false;
        boolean hasDigit = false;
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            if (c == '.' || (c >= '0' && c <= '9')) { hasDigit = true; continue; }
            return false;
        }
        return hasDigit;
    }

    private static boolean isCanonicalIpv4(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String p : parts) {
            if (p == null || p.isEmpty() || p.length() > 3) return false;
            if (p.length() > 1 && p.charAt(0) == '0') return false;
            for (int i = 0; i < p.length(); i++) if (p.charAt(i) < '0' || p.charAt(i) > '9') return false;
            try {
                int v = Integer.parseInt(p);
                if (v < 0 || v > 255) return false;
            } catch (Exception e) { return false; }
        }
        return true;
    }

    /**
     * Resolve a URI from an HLS playlist against the playlist URL.
     * Unlike Source.resolve, relative segment names must be resolved against the
     * playlist's directory (e.g. base ".../360/index.m3u8" + "index0.ts" -> ".../360/index0.ts").
     */
    private static String hlsResolve(String base, String rel) {
        if (rel == null || rel.isEmpty()) return rel;
        String r = rel.trim();
        if (r.isEmpty()) return r;
        if (r.startsWith("http://") || r.startsWith("https://")) return r;
        try {
            if (r.startsWith("//")) {
                URL b = new URL(base);
                return b.getProtocol() + ":" + r;
            }
            if (r.startsWith("/")) {
                URL b = new URL(base);
                String origin = b.getProtocol() + "://" + b.getHost() + (b.getPort() != -1 ? ":" + b.getPort() : "");
                return origin + r;
            }
            URL b = new URL(base);
            return new URL(b, r).toString();
        } catch (Exception e) {
            // Fallback to previous behavior
            if (r.startsWith("//")) return "https:" + r;
            if (r.startsWith("/")) {
                int slash = base.indexOf('/', base.indexOf("://") + 3);
                if (slash > 0) return base.substring(0, slash) + r;
                return base + r;
            }
            int q = base.indexOf('?');
            String clean = q >= 0 ? base.substring(0, q) : base;
            int slash = clean.lastIndexOf('/');
            if (slash < 0) return base + "/" + r;
            return clean.substring(0, slash + 1) + r;
        }
    }

    private String rewriteM3u8(String text, String baseUrl) {
        StringBuilder out = new StringBuilder();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.isEmpty()) { out.append(line); if (i < lines.length - 1) out.append('\n'); continue; }
            if (trimmed.startsWith("#")) {
                out.append(rewriteTagLine(line, baseUrl));
            } else {
                // URI line
                String abs = hlsResolve(baseUrl, trimmed);
                out.append(proxify(abs));
            }
            if (i < lines.length - 1) out.append('\n');
        }
        return out.toString();
    }

    private String rewriteTagLine(String line, String baseUrl) {
        // Rewrite URI="..." inside tags like EXT-X-KEY, EXT-X-MAP, EXT-X-MEDIA
        String s = line;
        String marker = "URI=\"";
        int start = 0;
        StringBuilder out = new StringBuilder();
        boolean changed = false;
        while (true) {
            int idx = s.indexOf(marker, start);
            if (idx < 0) break;
            int valStart = idx + marker.length();
            int valEnd = s.indexOf('"', valStart);
            if (valEnd < 0) break;
            String uri = s.substring(valStart, valEnd);
            String abs = hlsResolve(baseUrl, uri);
            out.append(s, start, valStart);
            out.append(proxify(abs));
            start = valEnd;
            changed = true;
        }
        if (!changed) return line;
        out.append(s.substring(start));
        return out.toString();
    }

    private static boolean isM3u8(String url, String contentType) {
        String u = url == null ? "" : url.toLowerCase(Locale.ROOT);
        String ct = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (u.contains(".m3u8") || u.contains(".m3u")) return true;
        if (ct.contains("mpegurl") || ct.contains("application/vnd.apple.mpegurl") || ct.contains("audio/mpegurl")) return true;
        // sometimes served as text/plain
        return false;
    }

    private static String queryParam(String target, String name) {
        int q = target.indexOf('?');
        if (q < 0) return null;
        String qs = target.substring(q + 1);
        String[] pairs = qs.split("&");
        for (String p : pairs) {
            int eq = p.indexOf('=');
            String k = eq >= 0 ? p.substring(0, eq) : p;
            if (!name.equals(k)) continue;
            String v = eq >= 0 ? p.substring(eq + 1) : "";
            try { return URLDecoder.decode(v, "UTF-8"); } catch (Exception e) { return v; }
        }
        return null;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(128);
        int b;
        boolean got = false;
        while ((b = in.read()) != -1) {
            got = true;
            if (b == '\n') break;
            if (b != '\r') bos.write(b);
        }
        if (!got) return null;
        return bos.toString("UTF-8");
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        int total = 0;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > max) throw new IOException("Response too large");
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private static void writeStatus(OutputStream out, int code) throws IOException {
        out.write(("HTTP/1.1 " + code + " " + reason(code) + "\r\n").getBytes("UTF-8"));
    }

    private static void writeHeader(OutputStream out, String k, String v) throws IOException {
        out.write((k + ": " + v + "\r\n").getBytes("UTF-8"));
    }

    private static void writeSimple(Socket socket, int code, String msg) throws IOException {
        OutputStream out = new BufferedOutputStream(socket.getOutputStream());
        byte[] body = msg.getBytes("UTF-8");
        writeStatus(out, code);
        writeHeader(out, "Content-Type", "text/plain; charset=utf-8");
        writeHeader(out, "Content-Length", String.valueOf(body.length));
        writeHeader(out, "Connection", "close");
        out.write("\r\n".getBytes("UTF-8"));
        out.write(body);
        out.flush();
    }

    private static String reason(int code) {
        switch (code) {
            case 200: return "OK";
            case 206: return "Partial Content";
            case 301: return "Moved Permanently";
            case 302: return "Found";
            case 304: return "Not Modified";
            case 400: return "Bad Request";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 500: return "Internal Server Error";
            case 502: return "Bad Gateway";
            default: return "OK";
        }
    }

    private static void closeQuiet(Closeable c) {
        try { if (c != null) c.close(); } catch (Exception ignored) {}
    }
}
