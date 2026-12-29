package com.myanimeworld.app;

import android.graphics.Bitmap;
import android.net.http.SslError;
import android.os.Build;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * WebViewClient performing real network-level ad blocking:
 * matching requests are answered locally from shouldInterceptRequest and never reach the network.
 * Also blocks popups, auto-redirects and navigation away from the player hosts.
 */
public class AdBlockWebViewClient extends WebViewClient {
    public interface Callback {
        void onPlayerPageFinished();
        void onPlayerMainFrameError(String message);
        void onAdBlocked(int sessionBlocked);
    }

    private final Callback callback;
    private final AtomicInteger blocked = new AtomicInteger(0);

    public AdBlockWebViewClient(Callback callback) {
        this.callback = callback;
    }

    public int blockedCount() {
        return blocked.get();
    }

    private WebResourceResponse emptyResponse(String url) {
        String lower = url.toLowerCase(Locale.US);
        String path = lower;
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        String mime = "text/plain";
        if (path.endsWith(".js")) mime = "application/javascript";
        else if (path.endsWith(".css")) mime = "text/css";
        else if (path.endsWith(".html") || path.endsWith(".htm")) mime = "text/html";
        else if (path.endsWith(".json")) mime = "application/json";
        else if (path.endsWith(".png") || path.endsWith(".gif") || path.endsWith(".jpg") || path.endsWith(".webp")) mime = "image/png";
        Map<String, String> headers = new HashMap<>();
        headers.put("Access-Control-Allow-Origin", "*");
        headers.put("Cache-Control", "no-store, no-cache, must-revalidate");
        headers.put("Content-Length", "0");
        return new WebResourceResponse(mime, "utf-8", 200, "OK", headers, new ByteArrayInputStream(new byte[0]));
    }

    private WebResourceResponse intercept(String url) {
        if (url == null) return null;
        if (!AdBlocker.isBlocked(url)) return null;
        int n = blocked.incrementAndGet();
        AdBlocker.noteBlocked(url);
        if (callback != null) callback.onAdBlocked(n);
        return emptyResponse(url);
    }

    @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
        try {
            if (request != null && request.getUrl() != null) {
                return intercept(request.getUrl().toString());
            }
        } catch (Throwable ignored) {}
        return null;
    }

    @SuppressWarnings("deprecation")
    @Override public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
        return intercept(url);
    }

    private boolean handleNavigation(boolean mainFrame, String url) {
        if (url == null || url.isEmpty()) return false;
        String u = url.toLowerCase(Locale.US);
        if (u.startsWith("about:") || u.startsWith("data:") || u.startsWith("blob:") || u.startsWith("javascript:")) {
            return false;
        }
        if (!(u.startsWith("http://") || u.startsWith("https://"))) {
            return true; // intents, market, custom schemes -> block
        }
        if (AdBlocker.isBlocked(url)) {
            int n = blocked.incrementAndGet();
            AdBlocker.noteBlocked(url);
            if (callback != null) callback.onAdBlocked(n);
            return true;
        }
        if (mainFrame) {
            String host = AdBlocker.hostOf(url);
            if (!AdBlocker.isAllowedHost(host)) {
                // popup / auto-redirect / ad landing page in the main frame
                int n = blocked.incrementAndGet();
                AdBlocker.noteBlocked(url);
                if (callback != null) callback.onAdBlocked(n);
                return true;
            }
        }
        return false;
    }

    @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        try {
            if (request != null && request.getUrl() != null) {
                return handleNavigation(request.isForMainFrame(), request.getUrl().toString());
            }
        } catch (Throwable ignored) {}
        return true;
    }

    @SuppressWarnings("deprecation")
    @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
        return handleNavigation(true, url);
    }

    @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
        super.onPageStarted(view, url, favicon);
    }

    @Override public void onPageFinished(WebView view, String url) {
        super.onPageFinished(view, url);
        if (callback != null) callback.onPlayerPageFinished();
    }

    @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
        super.onReceivedError(view, request, error);
        if (Build.VERSION.SDK_INT >= 23 && request != null && request.isForMainFrame()) {
            CharSequence d = error == null ? null : error.getDescription();
            if (callback != null) callback.onPlayerMainFrameError(d == null ? "" : d.toString());
        }
    }

    @SuppressWarnings("deprecation")
    @Override public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
        if (Build.VERSION.SDK_INT < 23) {
            if (callback != null) callback.onPlayerMainFrameError(description == null ? "" : description);
        }
    }

    @Override public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
        // Never ignore certificate errors.
        handler.cancel();
        if (callback != null) callback.onPlayerMainFrameError("Ошибка защищённого соединения (SSL)");
    }
}
