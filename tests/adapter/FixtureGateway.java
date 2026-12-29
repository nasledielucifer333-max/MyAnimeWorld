package com.myanimeworld.app.adapter;

import java.io.File;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * Test-шлюз: возвращает сохранённые фикстуры вместо live-сайтов.
 * GET — по точному URL, POST — по URL + "|" + body.
 */
public final class FixtureGateway implements SourceGateway {
    private final File root;
    private final Map<String, String> gets = new HashMap<String, String>();
    private final Map<String, String> posts = new HashMap<String, String>();
    private boolean failAll = false;

    public FixtureGateway(File root) {
        this.root = root;
    }

    public void onGet(String url, String fixtureName) {
        gets.put(url, fixtureName);
    }

    public void onPost(String url, String body, String fixtureName) {
        posts.put(url + "|" + body, fixtureName);
    }

    public void setFailAll(boolean failAll) {
        this.failAll = failAll;
    }

    @Override public String get(String url, String referer) throws Exception {
        if (failAll) throw new Exception("simulated network error");
        String f = gets.get(url);
        if (f == null) throw new Exception("no fixture for GET " + url);
        return read(f);
    }

    @Override public String postForm(String url, String body, String referer) throws Exception {
        if (failAll) throw new Exception("simulated network error");
        String f = posts.get(url + "|" + body);
        if (f == null) throw new Exception("no fixture for POST " + url + " body=" + body);
        return read(f);
    }

    private String read(String name) throws Exception {
        return new String(Files.readAllBytes(new File(root, name).toPath()), "UTF-8");
    }
}
