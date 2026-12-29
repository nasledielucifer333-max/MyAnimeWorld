package com.myanimeworld.app;

import org.json.JSONObject;

/** Parsed and validated info about an available app update from GitHub Releases. */
public final class AppUpdateInfo {
    public static final String IMPORTANCE_IMPORTANT = "important";
    public static final String IMPORTANCE_NORMAL = "normal";

    public final String versionName;
    public final int versionCode;
    public final String importance;
    public final String releaseNotes;
    public final String apkAssetName;
    public final String apkSha256;
    public final String apkDownloadUrl;
    public final long apkSize;
    public final String releaseTag;
    public final String releaseName;
    public final String htmlUrl;

    public AppUpdateInfo(String versionName, int versionCode, String importance,
                         String releaseNotes, String apkAssetName, String apkSha256,
                         String apkDownloadUrl, long apkSize,
                         String releaseTag, String releaseName, String htmlUrl) {
        this.versionName = versionName == null ? "" : versionName.trim();
        this.versionCode = versionCode;
        this.importance = IMPORTANCE_IMPORTANT.equalsIgnoreCase(importance) ? IMPORTANCE_IMPORTANT : IMPORTANCE_NORMAL;
        this.releaseNotes = releaseNotes == null ? "" : releaseNotes.trim();
        this.apkAssetName = apkAssetName == null ? "" : apkAssetName.trim();
        this.apkSha256 = normalizeSha(apkSha256);
        this.apkDownloadUrl = apkDownloadUrl == null ? "" : apkDownloadUrl.trim();
        this.apkSize = apkSize;
        this.releaseTag = releaseTag == null ? "" : releaseTag.trim();
        this.releaseName = releaseName == null ? "" : releaseName.trim();
        this.htmlUrl = htmlUrl == null ? "" : htmlUrl.trim();
    }

    public boolean isImportant() { return IMPORTANCE_IMPORTANT.equals(importance); }

    public String importanceLabel() {
        return isImportant() ? "Важное обновление" : "Обычное обновление";
    }

    public JSONObject toJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("versionName", versionName);
            o.put("versionCode", versionCode);
            o.put("importance", importance);
            o.put("releaseNotes", releaseNotes);
            o.put("apkAssetName", apkAssetName);
            o.put("apkSha256", apkSha256);
            o.put("apkDownloadUrl", apkDownloadUrl);
            o.put("apkSize", apkSize);
            o.put("releaseTag", releaseTag);
            o.put("releaseName", releaseName);
            o.put("htmlUrl", htmlUrl);
            return o;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    public static AppUpdateInfo fromJson(JSONObject o) {
        if (o == null) return null;
        try {
            String vn = optStr(o, "versionName");
            int vc = o.optInt("versionCode", -1);
            String imp = optStr(o, "importance");
            String notes = optStr(o, "releaseNotes");
            String asset = optStr(o, "apkAssetName");
            String sha = optStr(o, "apkSha256");
            String url = optStr(o, "apkDownloadUrl");
            long size = o.optLong("apkSize", -1L);
            String tag = optStr(o, "releaseTag");
            String name = optStr(o, "releaseName");
            String html = optStr(o, "htmlUrl");
            AppUpdateInfo info = new AppUpdateInfo(vn, vc, imp, notes, asset, sha, url, size, tag, name, html);
            return info.isValid() ? info : null;
        } catch (Exception e) {
            return null;
        }
    }

    public boolean isValid() {
        if (versionName.isEmpty()) return false;
        if (versionCode <= 0) return false;
        if (!IMPORTANCE_IMPORTANT.equals(importance) && !IMPORTANCE_NORMAL.equals(importance)) return false;
        if (apkAssetName.isEmpty()) return false;
        if (apkSha256.length() != 64) return false;
        if (!isSafeDownloadUrl(apkDownloadUrl)) return false;
        if (apkSize <= 0) return false;
        return true;
    }

    public static boolean isSafeDownloadUrl(String url) {
        if (url == null) return false;
        String u = url.trim();
        if (!u.startsWith("https://")) return false;
        String l = u.toLowerCase(java.util.Locale.US);
        String owner = AppUpdateChecker.OWNER.toLowerCase(java.util.Locale.US);
        String repo = AppUpdateChecker.REPO.toLowerCase(java.util.Locale.US);
        // Only this repository's GitHub release asset URLs (or GitHub's asset CDN) are accepted.
        return l.startsWith("https://github.com/" + owner + "/" + repo + "/releases/download/")
                || l.startsWith("https://api.github.com/repos/" + owner + "/" + repo + "/releases/assets/")
                || l.startsWith("https://objects.githubusercontent.com/")
                || l.startsWith("https://release-assets.githubusercontent.com/");
    }

    public static String normalizeSha(String sha) {
        if (sha == null) return "";
        String s = sha.trim();
        if (s.length() != 64) return "";
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) return "";
        }
        return s.toLowerCase(java.util.Locale.US);
    }

    private static String optStr(JSONObject o, String key) {
        if (o == null || key == null) return "";
        String v = o.optString(key, "");
        return v == null ? "" : v.trim();
    }
}
