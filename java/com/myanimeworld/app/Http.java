package com.myanimeworld.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/** Minimal HTTP client on top of HttpURLConnection (no external libraries). */
public final class Http {
    private Http() {}

    public static final String BASE = "https://animakima.ru";
    public static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";

    private static final int CONNECT_TIMEOUT = 15000;
    private static final int READ_TIMEOUT = 25000;
    // Fallback for download reads: abort() normally unblocks read() quickly by closing the
    // stream/connection; if a platform read still refuses to unblock, this timeout is the
    // last resort that lets the owning worker close its own resources and exit.
    private static final int DOWNLOAD_READ_TIMEOUT = 60000;

    /** Process-wide cookie jar, kept per host (the site sets anti-bot cookies that must be sent back on later requests). */
    private static final Map<String, Map<String, String>> COOKIES = new ConcurrentHashMap<String, Map<String, String>>();

    private static void storeCookies(HttpURLConnection c) {
        try {
            String host = hostOf(c.getURL().toString());
            for (Map.Entry<String, List<String>> e : c.getHeaderFields().entrySet()) {
                String key = e.getKey();
                if (key == null || !key.equalsIgnoreCase("Set-Cookie") || e.getValue() == null) continue;
                for (String v : e.getValue()) {
                    if (v == null) continue;
                    int semi = v.indexOf(';');
                    String nv = semi >= 0 ? v.substring(0, semi) : v;
                    int eq = nv.indexOf('=');
                    if (eq > 0) {
                        String name = nv.substring(0, eq).trim();
                        String val = nv.substring(eq + 1).trim();
                        if (!name.isEmpty()) {
                            Map<String, String> byName = COOKIES.get(host);
                            if (byName == null) {
                                byName = new ConcurrentHashMap<String, String>();
                                COOKIES.put(host, byName);
                            }
                            byName.put(name, val);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void addCookies(HttpURLConnection c) {
        try {
            String host = hostOf(c.getURL().toString());
            Map<String, String> byName = COOKIES.get(host);
            if (byName == null || byName.isEmpty()) return;
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : byName.entrySet()) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            c.setRequestProperty("Cookie", sb.toString());
        } catch (Throwable ignored) {}
    }

    /** Cookies known for a host as a "name=value; ..." header value ("" when none). */
    public static String cookieHeader(String host) {
        try {
            Map<String, String> byName = COOKIES.get(host);
            if (byName == null || byName.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : byName.entrySet()) {
                if (e.getKey() == null || e.getKey().isEmpty()) continue;
                if (sb.length() > 0) sb.append("; ");
                sb.append(e.getKey()).append('=').append(e.getValue() == null ? "" : e.getValue());
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Import a "name=value; name2=value2" cookie header (e.g. taken from the WebView's CookieManager)
     * into the process-wide jar, so network requests and the WebView share the same anti-bot session.
     */
    public static void importCookieHeader(String host, String header) {
        if (host == null || host.isEmpty() || header == null || header.isEmpty()) return;
        try {
            Map<String, String> byName = COOKIES.get(host);
            if (byName == null) {
                byName = new ConcurrentHashMap<String, String>();
                COOKIES.put(host, byName);
            }
            for (String part : header.split(";")) {
                if (part == null) continue;
                String nv = part.trim();
                int eq = nv.indexOf('=');
                if (eq <= 0) continue;
                String name = nv.substring(0, eq).trim();
                String val = nv.substring(eq + 1).trim();
                if (!name.isEmpty() && !val.isEmpty()) byName.put(name, val);
            }
        } catch (Throwable ignored) {}
    }

    /** True when the jar already holds cookies for the site (a solved browser check usually leaves some). */
    public static boolean hasCookies(String host) {
        Map<String, String> byName = COOKIES.get(host);
        return byName != null && !byName.isEmpty();
    }

    /** Host of an absolute URL ("" if it cannot be parsed). */
    public static String hostOf(String url) {
        if (url == null) return "";
        String u = url.trim().toLowerCase(java.util.Locale.US);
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

    /**
     * Some requests are answered by the site's browser check page (DDoS-Guard / BunkerWeb proof-of-work).
     * It is the same SHA-256 puzzle the site's own JavaScript solves for every visitor: find a number so that
     * sha256(prefix + number) starts with the required zeroes, then POST it to /challenge.
     *
     * The page markup and the puzzle helper names change from time to time (e.g. digestMessage() was replaced
     * by hex() + substring()), so detection and parsing below are kept generic: only the quoted prefix and the
     * required hash prefix are read, whatever the surrounding function is called.
     */
    static boolean looksLikeChallenge(String body) {
        if (body == null || body.length() > 80000) return false;
        if (body.contains("action=\"/challenge\"") || body.contains("action='/challenge'")) return true;
        boolean marker = body.contains("Bot Detection") || body.contains("bunkerweb") || body.contains("bwantibot");
        if (!marker) return false;
        return body.contains("/challenge") || body.contains("name=\"challenge\"") || body.contains("name='challenge'");
    }

    /** Serialises challenge solving: several background threads must not burn CPU on the same puzzle. */
    private static final Object CHALLENGE_LOCK = new Object();

    private static boolean solveChallenge(String html, String pageUrl) throws IOException {
        synchronized (CHALLENGE_LOCK) {
            try {
                String prefix = firstGroup(html, "\"([^\"]{1,80})\"\\s*\\+\\s*a\\.toString\\(\\)");
                if (prefix == null) prefix = firstGroup(html, "'([^']{1,80})'\\s*\\+\\s*a\\.toString\\(\\)");
                if (prefix == null) return false;
                String target = firstGroup(html, "startsWith\\(\\s*\"([0-9a-fA-F]{1,16})\"\\s*\\)");
                if (target == null) target = firstGroup(html, "startsWith\\(\\s*'([0-9a-fA-F]{1,16})'\\s*\\)");
                if (target == null) {
                    target = firstGroup(html, "substring\\(\\s*0\\s*,\\s*\\d+\\s*\\)\\s*[!=]==?\\s*\"([0-9a-fA-F]{1,16})\"");
                }
                if (target == null) {
                    target = firstGroup(html, "substring\\(\\s*0\\s*,\\s*\\d+\\s*\\)\\s*[!=]==?\\s*'([0-9a-fA-F]{1,16})'");
                }
                if (target == null) return false;
                target = target.toLowerCase(java.util.Locale.US);
                // How many attempts are needed on average: 16^len; allow a wide margin, but stop on a time budget.
                long limit = 40000000L;
                if (target.length() <= 6) limit = Math.min(limit, (long) Math.pow(16, target.length()) * 64L + 1000L);
                MessageDigest sha = MessageDigest.getInstance("SHA-256");
                byte[] prefixBytes = prefix.getBytes("UTF-8");
                long nonce = -1;
                long deadline = System.currentTimeMillis() + 8000L;
                for (long i = 0; i < limit; i++) {
                    if ((i & 0xFFF) == 0 && System.currentTimeMillis() > deadline) break;
                    sha.reset();
                    sha.update(prefixBytes);
                    byte[] h = sha.digest(Long.toString(i).getBytes("UTF-8"));
                    if (hexStartsWith(h, target)) { nonce = i; break; }
                }
                if (nonce < 0) return false;
                exec0("POST", BASE + "/challenge", "challenge=" + nonce, pageUrl);
                return true;
            } catch (IOException e) {
                // Do not hide a failed challenge POST behind a misleading page/parse error.
                throw e;
            } catch (Exception e) {
                return false;
            }
        }
    }

    private static String firstGroup(String s, String regex) {
        try {
            Matcher m = Pattern.compile(regex).matcher(s);
            if (m.find()) return m.group(1);
        } catch (Throwable ignored) {}
        return null;
    }

    private static boolean hexStartsWith(byte[] hash, String hexPrefix) {
        if (hexPrefix == null) return true;
        for (int i = 0; i < hexPrefix.length(); i++) {
            int byteIdx = i / 2;
            if (byteIdx >= hash.length) return false;
            int nibble = (hash[byteIdx] >> ((i % 2 == 0) ? 4 : 0)) & 0xF;
            int want = Character.digit(hexPrefix.charAt(i), 16);
            if (want < 0 || nibble != want) return false;
        }
        return true;
    }

    private static String exec(String method, String url, String body, String referer) throws IOException {
        return exec(method, url, body, referer, null);
    }

    private static String exec(String method, String url, String body, String referer, Map<String, String> headers) throws IOException {
        String out = exec0(method, url, body, referer, headers);
        // The bot check may answer GET pages and API POST requests alike; solve it and retry.
        for (int attempt = 0; attempt < 3; attempt++) {
            if (!looksLikeChallenge(out) || !url.startsWith(BASE)) break;
            if (!solveChallenge(out, referer != null ? referer : url)) break;
            out = exec0(method, url, body, referer, headers);
        }
        return out;
    }

    private static String exec0(String method, String url, String body, String referer) throws IOException {
        return exec0(method, url, body, referer, null);
    }

    private static String exec0(String method, String url, String body, String referer, Map<String, String> headers) throws IOException {
        String curUrl = url;
        String curMethod = method;
        String curBody = body;
        String curReferer = referer;
        for (int hop = 0; hop < 7; hop++) {
            if (curUrl == null || !(curUrl.startsWith("http://") || curUrl.startsWith("https://"))) {
                throw new IOException("Некорректный адрес запроса");
            }
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(curUrl).openConnection();
                c.setConnectTimeout(CONNECT_TIMEOUT);
                c.setReadTimeout(READ_TIMEOUT);
                // redirects are followed manually so Set-Cookie headers of every hop (anti-bot cookies) are kept
                c.setInstanceFollowRedirects(false);
                c.setRequestMethod(curMethod);
                c.setRequestProperty("User-Agent", UA);
                c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8");
                c.setRequestProperty("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.6");
                c.setRequestProperty("Accept-Encoding", "gzip");
                if (headers != null) {
                    for (Map.Entry<String, String> e : headers.entrySet()) {
                        if (e.getKey() != null && e.getKey().length() > 0 && e.getValue() != null) {
                            c.setRequestProperty(e.getKey(), e.getValue());
                        }
                    }
                }
                addCookies(c);
                if (curReferer != null) c.setRequestProperty("Referer", curReferer);
                if (curBody != null) {
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                    byte[] b = curBody.getBytes("UTF-8");
                    c.setFixedLengthStreamingMode(b.length);
                    OutputStream os = c.getOutputStream();
                    os.write(b);
                    os.flush();
                    os.close();
                }
                int code = c.getResponseCode();
                storeCookies(c);
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    if (loc != null && !loc.isEmpty()) {
                        curUrl = new URL(new URL(curUrl), loc).toString();
                        if (code == 303 || (code != 307 && code != 308 && "POST".equals(curMethod))) {
                            curMethod = "GET";
                            curBody = null;
                        }
                        curReferer = url;
                        continue;
                    }
                }
                InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
                if (is == null) throw new IOException("HTTP " + code);
                String enc = c.getContentEncoding();
                if (enc != null && enc.toLowerCase().contains("gzip")) {
                    is = new GZIPInputStream(is);
                }
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                is.close();
                if (code >= 400) throw new IOException("Сервер вернул ошибку " + code);
                if (code >= 300 && code < 400) throw new IOException("Перенаправление не поддерживается");
                return new String(bo.toByteArray(), "UTF-8");
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw new IOException("Слишком много перенаправлений");
    }

    public static String get(String url) throws IOException {
        return get(url, null);
    }

    public static String get(String url, String referer) throws IOException {
        return get(url, referer, null);
    }

    /** GET with extra request headers (e.g. XHR mode for JSON endpoints). */
    public static String get(String url, String referer, Map<String, String> headers) throws IOException {
        try {
            return exec("GET", url, null, referer, headers);
        } catch (SocketTimeoutException e) {
            // one retry on a transient timeout
            return exec("GET", url, null, referer, headers);
        }
    }

    /** XHR-style GET: JSON is expected, the request carries the XHR marker. */
    public static String getXhr(String url, String referer) throws IOException {
        Map<String, String> h = new java.util.HashMap<String, String>();
        h.put("Accept", "application/json");
        h.put("X-Requested-With", "XMLHttpRequest");
        return get(url, referer, h);
    }

    /** Binary GET for images. Enforces a size limit to protect memory. */
    public static byte[] getBytes(String url, String referer, int maxBytes) throws IOException {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            throw new IOException("Некорректный адрес");
        }
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(CONNECT_TIMEOUT);
            c.setReadTimeout(READ_TIMEOUT);
            c.setInstanceFollowRedirects(true);
            c.setRequestMethod("GET");
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "image/webp,image/apng,image/*,*/*;q=0.8");
            addCookies(c);
            if (referer != null) c.setRequestProperty("Referer", referer);
            int code = c.getResponseCode();
            storeCookies(c);
            if (code != 200) throw new IOException("HTTP " + code);
            InputStream is = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n, total = 0;
            while ((n = is.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) throw new IOException("Файл слишком большой");
                bo.write(buf, 0, n);
            }
            is.close();
            return bo.toByteArray();
        } finally {
            if (c != null) c.disconnect();
        }
    }

    public static String postForm(String url, String body, String referer) throws IOException {
        return postForm(url, body, referer, null);
    }

    /** POST with extra request headers. */
    public static String postForm(String url, String body, String referer, Map<String, String> headers) throws IOException {
        try {
            return exec("POST", url, body, referer, headers);
        } catch (SocketTimeoutException e) {
            return exec("POST", url, body, referer, headers);
        }
    }

    /** XHR-style POST: JSON is expected, the request carries the XHR marker. */
    public static String postFormXhr(String url, String body, String referer) throws IOException {
        Map<String, String> h = new java.util.HashMap<String, String>();
        h.put("Accept", "application/json");
        h.put("X-Requested-With", "XMLHttpRequest");
        return postForm(url, body, referer, h);
    }

    /** Progress callback for stream downloads: bytes = total received so far, total = expected total (or -1). */
    public interface OnProgress {
        void onProgress(long bytes, long total);
    }

    /** Expected size of a URL in bytes, or -1 if unknown. Uses a Range: bytes=0-0 request. */
    public static long contentLength(String url) throws IOException {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            throw new IOException("Некорректный адрес запроса");
        }
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(CONNECT_TIMEOUT);
            c.setReadTimeout(READ_TIMEOUT);
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("GET");
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Range", "bytes=0-0");
            addCookies(c);
            int code = c.getResponseCode();
            storeCookies(c);
            if (code == 206) {
                String cr = c.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) {
                    int slash = cr.lastIndexOf('/');
                    if (slash > 0 && slash < cr.length() - 1) {
                        try { return Long.parseLong(cr.substring(slash + 1).trim()); } catch (NumberFormatException ignored) {}
                    }
                }
            } else if (code == 200) {
                String len = c.getHeaderField("Content-Length");
                if (len != null) {
                    try { return Long.parseLong(len.trim()); } catch (NumberFormatException ignored) {}
                }
            }
            return -1;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Pause check for stream downloads (used to support pause/resume). */
    public interface PauseCheck {
        boolean shouldContinue();
    }

    /**
     * Per-attempt abort handle. abort() may be called from any thread: it only closes the
     * network input stream and disconnects the connection. It never touches the output file;
     * the worker thread that owns the FileOutputStream closes it in its own finally block.
     */
    public static final class TransferControl {
        private final Object lock = new Object();
        private volatile boolean aborted = false;
        private HttpURLConnection conn;
        private InputStream in;

        public boolean isAborted() { return aborted; }

        public void abort() {
            aborted = true;
            InputStream i;
            HttpURLConnection c;
            synchronized (lock) {
                i = in;
                c = conn;
                in = null;
            }
            // Closing an InputStream/HttpURLConnection can block on some platform
            // implementations while read() is stuck. abort() may be called from the main
            // thread (onStopJob, service callbacks), so the actual close/disconnect runs on
            // a daemon thread; the worker's READ_TIMEOUT remains the hard fallback ceiling.
            closeNetworkAsync(i, c);
        }

        private void attachConn(HttpURLConnection c) {
            boolean a;
            synchronized (lock) {
                conn = c;
                a = aborted;
            }
            if (a) closeNetworkAsync(null, c);
        }

        private void attachIn(InputStream i) {
            boolean a;
            synchronized (lock) {
                in = i;
                a = aborted;
            }
            if (a) closeNetworkAsync(i, null);
        }

        private void detach(HttpURLConnection c, InputStream i) {
            synchronized (lock) {
                if (c != null && conn == c) conn = null;
                if (i != null && in == i) in = null;
            }
        }
    }

    private static void closeNetworkAsync(final InputStream i, final HttpURLConnection c) {
        if (i == null && c == null) return;
        try {
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    if (i != null) try { i.close(); } catch (Throwable ignored) {}
                    if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
                }
            }, "maw-http-abort");
            t.setDaemon(true);
            t.start();
        } catch (Throwable ignored) {}
    }

    /**
     * Stream a URL to a file, reporting progress. Does not load the whole file into memory.
     * If the file already exists its length is used as the resume offset (Range: bytes=N-).
     */
    public static void download(String url, File out, OnProgress cb, PauseCheck pauseCheck) throws IOException {
        download(url, out, cb, pauseCheck, null);
    }

    public static void download(String url, File out, OnProgress cb, PauseCheck pauseCheck,
                                TransferControl control) throws IOException {
        downloadInternal(url, out, cb, pauseCheck, control, false);
    }

    private static void checkAborted(TransferControl control) throws IOException {
        if (control != null && control.isAborted()) throw new IOException("Загрузка остановлена");
    }

    private static void downloadInternal(String url, File out, OnProgress cb, PauseCheck pauseCheck,
                                         TransferControl control, boolean restartedAfter416) throws IOException {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            throw new IOException("Некорректный адрес запроса");
        }
        HttpURLConnection c = null;
        InputStream is = null;
        FileOutputStream fos = null;
        try {
            checkAborted(control);
            long start = out.exists() ? out.length() : 0;
            c = (HttpURLConnection) new URL(url).openConnection();
            if (control != null) control.attachConn(c);
            checkAborted(control);
            c.setConnectTimeout(CONNECT_TIMEOUT);
            c.setReadTimeout(DOWNLOAD_READ_TIMEOUT);
            c.setInstanceFollowRedirects(true);
            c.setRequestMethod("GET");
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Referer", "https://animakima.ru/");
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setRequestProperty("Connection", "keep-alive");
            addCookies(c);
            if (start > 0) c.setRequestProperty("Range", "bytes=" + start + "-");
            int code = c.getResponseCode();
            storeCookies(c);
            checkAborted(control);
            if (code == 416 && start > 0) {
                long remoteTotal = parseContentRangeTotal(c.getHeaderField("Content-Range"));
                // 416 means requested range is not satisfiable. Confirm integrity before success.
                if (remoteTotal > 0) {
                    if (start == remoteTotal) {
                        if (cb != null) cb.onProgress(start, start);
                        return;
                    }
                    // Mismatch: local partial is incomplete/corrupt relative to remote size.
                    if (restartedAfter416) throw new IOException("Размер файла не совпадает после перекачки");
                    deleteOutFile(out);
                    if (cb != null) cb.onProgress(0, remoteTotal);
                    // Close current connection before retry.
                    if (control != null) control.detach(c, null);
                    try { c.disconnect(); } catch (Throwable ignored) {}
                    c = null;
                    downloadInternal(url, out, cb, pauseCheck, control, true);
                    return;
                }
                // No total in 416. Try one safe full restart; do not claim success blindly.
                if (restartedAfter416) throw new IOException("Не удалось подтвердить размер файла (HTTP 416)");
                deleteOutFile(out);
                if (cb != null) cb.onProgress(0, -1);
                if (control != null) control.detach(c, null);
                try { c.disconnect(); } catch (Throwable ignored) {}
                c = null;
                downloadInternal(url, out, cb, pauseCheck, control, true);
                return;
            }
            if (code >= 400) throw new IOException("HTTP " + code);

            boolean partial = (code == 206 && start > 0);
            long written = partial ? start : 0;
            long total = -1;
            String cr = c.getHeaderField("Content-Range");
            if (partial) {
                total = parseContentRangeTotal(cr);
            }
            if (total < 0) {
                String cl = c.getHeaderField("Content-Length");
                if (cl != null) {
                    try {
                        long len = Long.parseLong(cl.trim());
                        if (len >= 0) total = partial ? (start + len) : len;
                    } catch (NumberFormatException ignored) {}
                }
            }
            // If server ignored Range and returned 200, restart from scratch to avoid corrupt append.
            if (start > 0 && !partial) {
                deleteOutFile(out);
                written = 0;
            }

            checkAborted(control);
            is = c.getInputStream();
            if (control != null) control.attachIn(is);
            checkAborted(control);
            fos = new FileOutputStream(out, partial);
            byte[] buf = new byte[65536];
            int n;
            long lastCb = 0;
            while ((n = is.read(buf)) > 0) {
                if (control != null && control.isAborted()) break;
                fos.write(buf, 0, n);
                written += n;
                long now = System.currentTimeMillis();
                if (cb != null && (control == null || !control.isAborted()) && (now - lastCb > 400 || n < 0)) {
                    lastCb = now;
                    cb.onProgress(written, total);
                }
                if (pauseCheck != null && !pauseCheck.shouldContinue()) break;
                if (control != null && control.isAborted()) break;
            }
            try { fos.flush(); } catch (Throwable ignored) {}
            if (cb != null && (control == null || !control.isAborted())) cb.onProgress(written, total);

            // If download completed (not paused/cancelled/aborted by caller), verify known total.
            boolean paused = pauseCheck != null && !pauseCheck.shouldContinue();
            boolean aborted = control != null && control.isAborted();
            if (!paused && !aborted && total > 0 && written != total) {
                throw new IOException("Неполная загрузка: получено " + written + " из " + total);
            }
        } finally {
            if (control != null) control.detach(c, is);
            // The worker thread that owns this attempt is the only one that closes FileOutputStream.
            if (fos != null) try { fos.close(); } catch (Throwable ignored) {}
            if (is != null) try { is.close(); } catch (Throwable ignored) {}
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private static long parseContentRangeTotal(String cr) {
        if (cr == null) return -1;
        String v = cr.trim();
        // e.g. "bytes 0-0/12345" or "bytes */12345"
        int slash = v.lastIndexOf('/');
        if (slash < 0 || slash >= v.length() - 1) return -1;
        String totalStr = v.substring(slash + 1).trim();
        if (totalStr.isEmpty() || "*".equals(totalStr)) return -1;
        try {
            long total = Long.parseLong(totalStr);
            return total >= 0 ? total : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static void deleteOutFile(File out) {
        try {
            if (out != null && out.exists()) out.delete();
        } catch (Throwable ignored) {}
    }

    public static String friendly(Throwable t) {
        if (t == null) return "Неизвестная ошибка";
        if (t instanceof UnknownHostException) return "Нет подключения к интернету";
        if (t instanceof SocketTimeoutException) return "Сайт не отвечает. Проверьте соединение";
        String m = t.getMessage();
        if (m == null || m.isEmpty()) return "Ошибка сети";
        if (m.contains("Unable to resolve host") || m.contains("UnknownHost")) return "Нет подключения к интернету";
        if (m.contains("timeout") || m.contains("timed out")) return "Сайт не отвечает. Проверьте соединение";
        if (m.contains("HTTP")) return "Ошибка сети (" + m + ")";
        return "Ошибка сети: " + m;
    }
}
