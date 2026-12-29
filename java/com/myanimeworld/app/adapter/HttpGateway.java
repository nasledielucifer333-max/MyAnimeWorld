package com.myanimeworld.app.adapter;

import com.myanimeworld.app.Http;

/** Production-шлюз: реальные запросы через Http (без изменений в Http). */
public final class HttpGateway implements SourceGateway {
    @Override public String get(String url, String referer) throws Exception {
        return referer == null ? Http.get(url) : Http.get(url, referer);
    }

    @Override public String postForm(String url, String body, String referer) throws Exception {
        return Http.postForm(url, body, referer);
    }
}
