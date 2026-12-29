package com.myanimeworld.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/** Checks GitHub Releases for a newer AniWorld APK. No GitHub secrets, HTTPS only. */
public final class AppUpdateChecker {
    public static final String OWNER = "nasledielucifer333-max";
    public static final String REPO = "MyAnimeWorld";
    public static final String RELEASES_LATEST_API =
            "https://api.github.com/repos/" + OWNER + "/" + REPO + "/releases/latest";

    private static final int CONNECT_TIMEOUT = 15000;
    private static final int READ_TIMEOUT = 20000;
    private static final int MAX_JSON_BYTES = 512 * 1024;
    private static final int MAX_UPDATE_JSON_BYTES = 64 * 1024;

    public static final class Result {
        public final boolean success;
        public final boolean notModified;
        public final AppUpdateInfo update; // null when no update / not modified / failure
        public final String error; // non-null on failure
        public final String etag; // may be null
        public final boolean hasUpdate;

        private Result(boolean success, boolean notModified, AppUpdateInfo update, String error, String etag, boolean hasUpdate) {
            this.success = success;
            this.notModified = notModified;
            this.update = update;
            this.error = error;
            this.etag = etag;
            this.hasUpdate = hasUpdate;
        }

        public static Result success(AppUpdateInfo update, String etag) {
            return new Result(true, false, update, null, etag, update != null);
        }
        public static Result notModified(String etag) {
            return new Result(true, true, null, null, etag, false);
        }
        public static Result failure(String error) {
            return new Result(false, false, null, error, null, false);
        }
    }

    private AppUpdateChecker() {}

    public static Result check(int installedVersionCode, String etag) {
        HttpURLConnection c = null;
        try {
            c = open(RELEASES_LATEST_API, etag, true);
            int code = c.getResponseCode();
            String newEtag = header(c, "ETag");
            if (code == 304) {
                return Result.notModified(newEtag != null ? newEtag : etag);
            }
            if (code == 404) {
                return Result.failure("Опубликованных релизов не найдено");
            }
            if (code >= 400) {
                String msg = httpErrorMessage(code, c);
                return Result.failure(msg);
            }
            byte[] body = readBytes(c.getInputStream(), MAX_JSON_BYTES);
            JSONObject release;
            try {
                release = new JSONObject(new String(body, "UTF-8"));
            } catch (Exception pe) {
                return Result.failure("Некорректный релиз: GitHub вернул некорректный JSON");
            }

            if (release.optBoolean("draft", false) || release.optBoolean("prerelease", false)) {
                return Result.failure("Некорректный релиз: последний релиз не является опубликованной стабильной версией");
            }

            String releaseTag = optStr(release, "tag_name");
            String releaseName = optStr(release, "name");
            String htmlUrl = optStr(release, "html_url");

            JSONArray assets = release.optJSONArray("assets");
            if (assets == null) return Result.failure("Некорректный релиз: в релизе нет файлов (assets)");

            JSONObject apkAsset = null;
            JSONObject updateAsset = null;
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.optJSONObject(i);
                if (a == null) continue;
                String name = optStr(a, "name");
                if (name.isEmpty()) continue;
                String lower = name.toLowerCase(Locale.US);
                if (updateAsset == null && "update.json".equals(lower)) {
                    updateAsset = a;
                } else if (apkAsset == null && lower.endsWith(".apk")) {
                    apkAsset = a;
                }
            }

            if (updateAsset == null) return Result.failure("Некорректный релиз: отсутствует update.json");
            if (apkAsset == null) return Result.failure("Некорректный релиз: отсутствует APK-файл");

            String updateUrl = optStr(updateAsset, "browser_download_url");
            if (!AppUpdateInfo.isSafeDownloadUrl(updateUrl)) {
                // Fallback to API asset URL is not public-download safe without auth; require public URL.
                return Result.failure("Некорректный релиз: недопустимая ссылка на update.json");
            }

            JSONObject manifest = downloadJson(updateUrl, MAX_UPDATE_JSON_BYTES);
            if (manifest == null) return Result.failure("Некорректный релиз: не удалось прочитать update.json");

            // Required fields
            if (!manifest.has("versionName") || !manifest.has("versionCode")
                    || !manifest.has("importance") || !manifest.has("releaseNotes")
                    || !manifest.has("apkAssetName") || !manifest.has("apkSha256")) {
                return Result.failure("Некорректный релиз: update.json имеет неполный формат");
            }

            String versionName = optStr(manifest, "versionName");
            Object rawVc = manifest.opt("versionCode");
            int versionCode;
            if (rawVc instanceof Integer || rawVc instanceof Long) {
                long lv = ((Number) rawVc).longValue();
                if (lv < 1L || lv > Integer.MAX_VALUE) {
                    return Result.failure("Некорректный релиз: versionCode в update.json вне допустимого диапазона");
                }
                versionCode = (int) lv;
            } else {
                return Result.failure("Некорректный релиз: versionCode в update.json должен быть целым числом");
            }
            String importance = optStr(manifest, "importance");
            String releaseNotes = optStr(manifest, "releaseNotes");
            String apkAssetName = optStr(manifest, "apkAssetName");
            String apkSha256 = optStr(manifest, "apkSha256");

            if (versionName.isEmpty() || versionCode <= 0) {
                return Result.failure("Некорректный релиз: неверная версия в update.json");
            }
            String impNorm = importance.toLowerCase(Locale.US).trim();
            if (!"important".equals(impNorm) && !"normal".equals(impNorm)) {
                return Result.failure("Некорректный релиз: неверная важность обновления в update.json");
            }
            if (releaseNotes.isEmpty()) {
                return Result.failure("Некорректный релиз: в update.json отсутствует описание изменений");
            }
            if (apkAssetName.isEmpty()) {
                return Result.failure("Некорректный релиз: в update.json отсутствует имя APK");
            }
            String shaNorm = AppUpdateInfo.normalizeSha(apkSha256);
            if (shaNorm.length() != 64) {
                return Result.failure("Некорректный релиз: неверный SHA-256 в update.json");
            }
            if (!apkAssetName.toLowerCase(Locale.US).endsWith(".apk")) {
                return Result.failure("Некорректный релиз: apkAssetName должен указывать на APK-файл");
            }

            // Manifest must point to an APK asset that actually exists in the same release.
            String apkNameActual = optStr(apkAsset, "name");
            if (!apkAssetName.equals(apkNameActual)) {
                // Allow case-insensitive match only if unique? No, require exact name for safety.
                // But also try to find asset by manifest name.
                JSONObject byName = findAssetByName(assets, apkAssetName);
                if (byName == null) {
                    return Result.failure("Некорректный релиз: APK из update.json не найден в релизе");
                }
                apkAsset = byName;
                apkNameActual = optStr(apkAsset, "name");
            }

            String apkUrl = optStr(apkAsset, "browser_download_url");
            if (!AppUpdateInfo.isSafeDownloadUrl(apkUrl)) {
                return Result.failure("Некорректный релиз: недопустимая ссылка на APK");
            }
            long apkSize = apkAsset.optLong("size", -1L);
            if (apkSize <= 0) {
                return Result.failure("Некорректный релиз: неверный размер APK");
            }

            // Cross-check: if tag contains versionCode or versionName, do not hard-fail on mismatch,
            // but the manifest versionCode is the source of truth for comparison.
            // Reject if manifest versionCode is not greater than installed.
            if (versionCode <= installedVersionCode) {
                return Result.success(null, newEtag);
            }

            // Optional consistency: if manifest carries packageName, it must match.
            if (manifest.has("packageName")) {
                String pkg = optStr(manifest, "packageName");
                if (!pkg.isEmpty() && !"com.myanimeworld.app".equals(pkg)) {
                    return Result.failure("Некорректный релиз: update.json относится к другому приложению");
                }
            }
            // Optional consistency: if manifest carries minVersionCode etc - ignore unknown extras.

            AppUpdateInfo info = new AppUpdateInfo(versionName, versionCode, impNorm, releaseNotes,
                    apkNameActual, shaNorm, apkUrl, apkSize, releaseTag, releaseName, htmlUrl);
            if (!info.isValid()) {
                return Result.failure("Некорректный релиз: неполные данные обновления");
            }
            return Result.success(info, newEtag);
        } catch (Exception e) {
            return Result.failure(friendlyError(e));
        } finally {
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private static JSONObject findAssetByName(JSONArray assets, String name) {
        if (assets == null || name == null) return null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a == null) continue;
            if (name.equals(optStr(a, "name"))) return a;
        }
        return null;
    }

    private static JSONObject downloadJson(String url, int maxBytes) throws IOException {
        HttpURLConnection c = null;
        try {
            String current = url;
            int redirects = 0;
            while (true) {
                c = open(current, null, false);
                int code = c.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    try { c.disconnect(); } catch (Throwable ignored) {}
                    c = null;
                    if (loc == null || loc.trim().isEmpty()) throw new IOException("Некорректное перенаправление");
                    URL next = new URL(new URL(current), loc);
                    String nextUrl = next.toString();
                    if (!nextUrl.startsWith("https://")) throw new IOException("Перенаправление на небезопасный URL");
                    String host = next.getHost() == null ? "" : next.getHost().toLowerCase(Locale.US);
                    if (!isAllowedHost(host)) throw new IOException("Перенаправление на недопустимый источник");
                    current = nextUrl;
                    redirects++;
                    if (redirects > 6) throw new IOException("Слишком много перенаправлений");
                    continue;
                }
                if (code >= 400) throw new IOException("Некорректный релиз: update.json недоступен (HTTP " + code + ")");
                if (code != 200) throw new IOException("Некорректный релиз: неожиданный ответ при загрузке update.json (HTTP " + code + ")");
                byte[] bytes = readBytes(c.getInputStream(), maxBytes);
                try {
                    return new JSONObject(new String(bytes, "UTF-8"));
                } catch (Exception pe) {
                    throw new IOException("Некорректный релиз: update.json не является корректным JSON");
                }
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Некорректный релиз: не удалось прочитать update.json");
        } finally {
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private static boolean isAllowedHost(String host) {
        if (host == null) return false;
        return host.equals("github.com") || host.equals("api.github.com")
                || host.equals("githubusercontent.com") || host.endsWith(".githubusercontent.com");
    }

    private static HttpURLConnection open(String url, String etag, boolean followRedirects) throws IOException {
        if (url == null || !url.startsWith("https://")) {
            throw new IOException("Разрешены только HTTPS-запросы");
        }
        URL u = new URL(url);
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.US);
        if (!isAllowedHost(host)) {
            throw new IOException("Недопустимый источник: " + host);
        }
        HttpURLConnection c = (HttpURLConnection) u.openConnection();
        c.setConnectTimeout(CONNECT_TIMEOUT);
        c.setReadTimeout(READ_TIMEOUT);
        c.setInstanceFollowRedirects(followRedirects);
        c.setRequestMethod("GET");
        c.setRequestProperty("Accept", "application/vnd.github+json, application/json, */*");
        c.setRequestProperty("User-Agent", "AniWorld-UpdateChecker/1.0 (+https://github.com/" + OWNER + "/" + REPO + ")");
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        if (etag != null && !etag.trim().isEmpty()) {
            c.setRequestProperty("If-None-Match", etag.trim());
        }
        return c;
    }

    private static byte[] readBytes(InputStream is, int maxBytes) throws IOException {
        if (is == null) throw new IOException("Пустой ответ сервера");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        int total = 0;
        try {
            while ((n = is.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) throw new IOException("Ответ сервера слишком большой");
                bo.write(buf, 0, n);
            }
        } finally {
            try { is.close(); } catch (Throwable ignored) {}
        }
        return bo.toByteArray();
    }

    private static String header(HttpURLConnection c, String name) {
        try {
            String v = c.getHeaderField(name);
            return v == null ? null : v.trim();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String httpErrorMessage(int code, HttpURLConnection c) {
        if (code == 403) {
            String remaining = header(c, "X-RateLimit-Remaining");
            if ("0".equals(remaining)) return "Лимит GitHub API исчерпан. Попробуйте позже";
            return "Доступ к GitHub запрещён (HTTP 403)";
        }
        if (code == 404) return "Опубликованных релизов не найдено";
        if (code == 429) return "Слишком много запросов к GitHub. Попробуйте позже";
        if (code >= 500) return "Сервер GitHub временно недоступен (HTTP " + code + ")";
        return "Ошибка GitHub API (HTTP " + code + ")";
    }

    private static String friendlyError(Exception e) {
        String raw = e == null ? null : e.getMessage();
        if (raw != null && (raw.startsWith("Некорректный релиз") || raw.startsWith("Разрешены только")
                || raw.startsWith("Недопустимый") || raw.startsWith("Перенаправление")
                || raw.startsWith("Слишком много") || raw.startsWith("Ответ сервера слишком большой"))) {
            return raw;
        }
        String m = Http.friendly(e);
        if (m == null || m.trim().isEmpty()) return "Не удалось проверить обновления";
        return m;
    }

    private static String optStr(JSONObject o, String key) {
        if (o == null || key == null) return "";
        String v = o.optString(key, "");
        return v == null ? "" : v.trim();
    }
}
