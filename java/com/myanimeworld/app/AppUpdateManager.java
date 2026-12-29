package com.myanimeworld.app;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/** Coordinates app self-update check/download/verify/install. Separate from anime downloads. */
public final class AppUpdateManager {
    public static final long CACHE_TTL_MS = 6L * 60L * 60L * 1000L;
    private static final long AUTO_ATTEMPT_GUARD_MS = 10L * 60L * 1000L;
    static final String ACTION_INSTALL_RESULT = "com.myanimeworld.app.action.APP_UPDATE_INSTALL_RESULT";

    public enum Status {
        IDLE,
        CHECKING,
        UP_TO_DATE,
        UPDATE_AVAILABLE,
        ERROR
    }

    public enum DownloadState {
        NONE,
        DOWNLOADING,
        READY,
        FAILED,
        CANCELLED
    }

    public interface Listener {
        void onAppUpdateChanged();
    }

    public static final class Snapshot {
        public final Status status;
        public final AppUpdateInfo update;
        public final String message;
        public final boolean fromCache;
        public final long lastCheckTs;
        public final DownloadState downloadState;
        public final int downloadProgress; // 0..100, -1 unknown
        public final long downloadedBytes;
        public final long totalBytes;
        public final String downloadMessage;
        public final File readyFile;

        Snapshot(Status status, AppUpdateInfo update, String message, boolean fromCache, long lastCheckTs,
                 DownloadState downloadState, int downloadProgress, long downloadedBytes, long totalBytes,
                 String downloadMessage, File readyFile) {
            this.status = status;
            this.update = update;
            this.message = message;
            this.fromCache = fromCache;
            this.lastCheckTs = lastCheckTs;
            this.downloadState = downloadState;
            this.downloadProgress = downloadProgress;
            this.downloadedBytes = downloadedBytes;
            this.totalBytes = totalBytes;
            this.downloadMessage = downloadMessage;
            this.readyFile = readyFile;
        }
    }

    private static final Object LOCK = new Object();
    private static AppUpdateManager inst;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<Listener>();

    private Status status = Status.IDLE;
    private AppUpdateInfo update;
    private String message = "";
    private boolean fromCache = false;
    private long lastCheckTs;

    private DownloadState downloadState = DownloadState.NONE;
    private int downloadProgress = -1;
    private long downloadedBytes;
    private long totalBytes;
    private String downloadMessage = "";
    private File readyFile;

    private boolean checking;
    private boolean checkQueued;
    private boolean queuedForce;
    private boolean queuedBypassTimeCache;
    private long lastAutoAttemptTs;
    private boolean downloadRunning;
    private volatile boolean downloadCancelRequested;
    private Thread downloadThread;
    private volatile HttpURLConnection downloadConn;
    private volatile InputStream downloadIn;
    private boolean installInProgress;
    private long installStartedTs;

    private AppUpdateManager(Context ctx) {
        this.app = ctx.getApplicationContext();
        this.lastCheckTs = Store.appUpdateCheckTs();
        loadCachedUpdate();
    }

    public static AppUpdateManager get(Context ctx) {
        synchronized (LOCK) {
            if (inst == null) inst = new AppUpdateManager(ctx.getApplicationContext());
            return inst;
        }
    }

    public void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }
    public void removeListener(Listener l) {
        if (l != null) listeners.remove(l);
    }

    public Snapshot snapshot() {
        synchronized (LOCK) {
            return new Snapshot(status, update, message, fromCache, lastCheckTs,
                    downloadState, downloadProgress, downloadedBytes, totalBytes, downloadMessage, readyFile);
        }
    }

    public AppUpdateInfo getUpdate() {
        synchronized (LOCK) { return update; }
    }

    /**
     * Auto-check on app open: always performs a real network request (bypasses 6h cache and 10-min guard),
     * but keeps conditional ETag (304) and coalescing.
     */
    public void requestAutoCheckOnOpen() {
        android.util.Log.i("MawUpdate", "auto update check requested on app open");
        requestCheckInternal(false, true);
    }

    /**
     * Legacy auto-check entry point (kept for compatibility): now delegates to open-check behavior.
     */
    public void ensureAutoCheck() {
        requestAutoCheckOnOpen();
    }

    public void requestCheck(boolean force) {
        requestCheckInternal(force, force);
    }

    /**
     * @param ignoreEtag        true = manual full refresh (no If-None-Match)
     * @param bypassTimeCache   true = skip local 6h cache and perform real network request
     */
    private void requestCheckInternal(final boolean ignoreEtag, final boolean bypassTimeCache) {
        synchronized (LOCK) {
            if (checking) {
                checkQueued = true;
                queuedForce = queuedForce || ignoreEtag;
                queuedBypassTimeCache = queuedBypassTimeCache || bypassTimeCache;
                return;
            }
            checking = true;
            lastAutoAttemptTs = System.currentTimeMillis();
            status = Status.CHECKING;
            message = "Проверка обновлений…";
        }
        notifyChanged();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    doCheck(ignoreEtag, bypassTimeCache);
                } catch (Throwable t) {
                    applyError("Не удалось проверить обновления");
                    finishCheck();
                }
            }
        }, "app-update-check").start();
    }

    private void doCheck(boolean force) {
        doCheck(force, force);
    }

    private void doCheck(boolean ignoreEtag, boolean bypassTimeCache) {
        final long now = System.currentTimeMillis();
        final int installedVc = installedVersionCode();
        // Manual check bypasses both the time cache and the conditional ETag cache.
        // Auto-check on open bypasses time cache but keeps ETag for a cheap 304.
        String etag = ignoreEtag ? "" : Store.appUpdateEtag();
        String cachedJson = Store.appUpdateCachedJson();
        AppUpdateInfo cached = parseCached(cachedJson);

        if (!bypassTimeCache) {
            // Use fresh cached result when appropriate.
            if (cached != null && Store.appUpdateCheckTs() > 0 && (now - Store.appUpdateCheckTs()) < CACHE_TTL_MS) {
                if (cached.versionCode > installedVc) {
                    applySuccess(cached, true, "Доступна новая версия");
                } else {
                    Store.clearAppUpdateCache();
                    applyUpToDate("Установлена последняя версия", true);
                }
                finishCheck();
                return;
            }
            if (cached == null && Store.appUpdateCheckTs() > 0 && (now - Store.appUpdateCheckTs()) < CACHE_TTL_MS) {
                // Recent "no update" cache.
                applyUpToDate("Установлена последняя версия", true);
                finishCheck();
                return;
            }
        } else {
            // Bypass local time cache: perform real network request.
        }

        if (!hasNetwork()) {
            // Do not claim "no updates" on network failure; keep a cached update visible if one exists.
            applyError("Нет подключения к интернету");
            finishCheck();
            return;
        }

        AppUpdateChecker.Result r = AppUpdateChecker.check(installedVc, etag);
        if (r.notModified) {
            // Actual request happened; use cached data.
            AppUpdateInfo use = cached;
            if (use != null && use.versionCode > installedVc) {
                Store.setAppUpdateCheckTs(now);
                if (r.etag != null) Store.setAppUpdateEtag(r.etag);
                applySuccess(use, false, "Доступна новая версия");
            } else {
                Store.setAppUpdateCheckTs(now);
                if (r.etag != null) Store.setAppUpdateEtag(r.etag);
                // no update known
                Store.setAppUpdateCachedJson("");
                applyUpToDate("Установлена последняя версия", false);
            }
            finishCheck();
            return;
        }

        if (!r.success) {
            // Keep the failure state and message even when a cached update is shown.
            applyError(r.error == null ? "Не удалось проверить обновления" : r.error);
            finishCheck();
            return;
        }

        Store.setAppUpdateCheckTs(now);
        if (r.etag != null) Store.setAppUpdateEtag(r.etag);
        if (r.hasUpdate && r.update != null) {
            Store.setAppUpdateCachedJson(r.update.toJson().toString());
            applySuccess(r.update, false, "Доступна новая версия");
        } else {
            Store.setAppUpdateCachedJson("");
            applyUpToDate("Установлена последняя версия", false);
        }
        finishCheck();
    }

    private void finishCheck() {
        boolean runAgain;
        boolean forceNext;
        boolean bypassNext;
        synchronized (LOCK) {
            checking = false;
            runAgain = checkQueued;
            forceNext = queuedForce;
            bypassNext = queuedBypassTimeCache;
            checkQueued = false;
            queuedForce = false;
            queuedBypassTimeCache = false;
        }
        notifyChanged();
        if (runAgain) requestCheckInternal(forceNext, bypassNext);
    }

    private void applySuccess(AppUpdateInfo info, boolean cached, String msg) {
        synchronized (LOCK) {
            status = Status.UPDATE_AVAILABLE;
            update = info;
            message = msg;
            fromCache = cached;
            lastCheckTs = Store.appUpdateCheckTs();
            reconcileReadyFileLocked(info);
        }
    }

    private void applyUpToDate(String msg, boolean cached) {
        synchronized (LOCK) {
            if (downloadState == DownloadState.DOWNLOADING) {
                downloadCancelRequested = true;
                if (downloadThread != null) downloadThread.interrupt();
            }
            status = Status.UP_TO_DATE;
            update = null;
            message = msg;
            fromCache = cached;
            lastCheckTs = Store.appUpdateCheckTs();
            clearDownloadLocked(false);
        }
    }

    private void applyError(String msg) {
        synchronized (LOCK) {
            if (update == null) {
                AppUpdateInfo cached = parseCached(Store.appUpdateCachedJson());
                if (cached != null && cached.versionCode > installedVersionCode()) {
                    update = cached;
                    fromCache = true;
                    reconcileReadyFileLocked(cached);
                }
            }
            status = Status.ERROR;
            if (update != null && update.versionCode > installedVersionCode()) {
                message = msg + ". Показана последняя сохранённая информация об обновлении " + update.versionName + ".";
                fromCache = true;
            } else {
                message = msg;
                fromCache = false;
            }
            lastCheckTs = Store.appUpdateCheckTs();
        }
    }

    private void loadCachedUpdate() {
        AppUpdateInfo cached = parseCached(Store.appUpdateCachedJson());
        synchronized (LOCK) {
            lastCheckTs = Store.appUpdateCheckTs();
            if (cached != null && cached.versionCode > installedVersionCode()) {
                update = cached;
                status = Status.UPDATE_AVAILABLE;
                message = "Доступна новая версия";
                fromCache = true;
                reconcileReadyFileLocked(cached);
            } else {
                if (cached != null) {
                    // Installed already; clear stale cache.
                    Store.setAppUpdateCachedJson("");
                }
                cleanupStaleFilesLocked(null);
                update = null;
                if (lastCheckTs > 0) {
                    status = Status.UP_TO_DATE;
                    message = "Установлена последняя версия";
                } else {
                    status = Status.IDLE;
                    message = "";
                }
            }
        }
    }

    private void reconcileReadyFileLocked(AppUpdateInfo info) {
        if (info == null) { clearDownloadLocked(false); return; }
        cleanupStaleFilesLocked(info);
        File f = apkFileFor(info);
        if (f.exists() && f.length() == info.apkSize) {
            downloadState = DownloadState.READY;
            downloadProgress = 100;
            downloadedBytes = f.length();
            totalBytes = info.apkSize;
            downloadMessage = "Файл загружен и готов к установке";
            readyFile = f;
        } else {
            if (downloadState != DownloadState.DOWNLOADING) {
                downloadState = DownloadState.NONE;
                downloadProgress = -1;
                downloadedBytes = 0;
                totalBytes = info.apkSize;
                downloadMessage = "";
                readyFile = null;
            }
        }
    }

    public void startDownload() {
        final AppUpdateInfo info;
        synchronized (LOCK) {
            info = update;
            if (info == null) {
                downloadState = DownloadState.FAILED;
                downloadMessage = "Нет данных об обновлении";
                notifyChangedLocked();
                return;
            }
            File ready = apkFileFor(info);
            if (ready.exists() && ready.length() == info.apkSize) {
                // File was fully downloaded before; full hash/signature verification runs before install.
                downloadState = DownloadState.READY;
                downloadProgress = 100;
                downloadedBytes = ready.length();
                totalBytes = info.apkSize;
                downloadMessage = "Файл уже загружен";
                readyFile = ready;
                notifyChangedLocked();
                return;
            }
            if (downloadRunning) return;
            downloadRunning = true;
            downloadCancelRequested = false;
            downloadState = DownloadState.DOWNLOADING;
            downloadProgress = 0;
            downloadedBytes = 0;
            totalBytes = info.apkSize;
            downloadMessage = "Подготовка к загрузке…";
            readyFile = null;
        }
        notifyChanged();
        final AppUpdateInfo infoFinal = info;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                doDownload(infoFinal);
            }
        }, "app-update-download");
        synchronized (LOCK) { downloadThread = t; }
        t.start();
    }

    public void cancelDownload() {
        final HttpURLConnection c;
        final InputStream in;
        synchronized (LOCK) {
            downloadCancelRequested = true;
            if (downloadThread != null) downloadThread.interrupt();
            c = downloadConn;
            in = downloadIn;
        }
        abortDownloadConnection(c, in);
    }

    private static void abortDownloadConnection(final HttpURLConnection c, final InputStream in) {
        if (c == null && in == null) return;
        try {
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    if (in != null) try { in.close(); } catch (Throwable ignored) {}
                    if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
                }
            }, "app-update-abort");
            t.setDaemon(true);
            t.start();
        } catch (Throwable ignored) {}
    }

    private void doDownload(AppUpdateInfo info) {
        File dir = updatesDir();
        if (!dir.exists()) dir.mkdirs();
        File part = partialFileFor(info);
        File out = apkFileFor(info);
        try {
            if (!hasNetwork()) throw new IOException("Нет подключения к интернету");
            // If a previous complete file exists but for some reason wasn't accepted, remove it.
            if (out.exists() && out.length() != info.apkSize) deleteQuietly(out);

            if (part.exists()) deleteQuietly(part); // no resume; always restart cleanly
            long usable = dir.getUsableSpace();
            if (usable > 0 && usable < info.apkSize + 8L * 1024L * 1024L) {
                throw new IOException("Недостаточно места для загрузки");
            }

            downloadToFile(info.apkDownloadUrl, part, info.apkSize);

            if (isCancelRequested()) {
                // Keep partial for future resume? No partial resume support in this simple downloader; remove partial.
                deleteQuietly(part);
                onDownloadCancelled();
                return;
            }

            // Verify file
            if (!part.exists()) throw new IOException("Файл загрузки не найден");
            long size = part.length();
            if (size != info.apkSize) {
                deleteQuietly(part);
                throw new IOException("Размер файла не совпадает с релизом");
            }
            String actualSha = sha256Hex(part);
            if (isCancelRequested()) {
                deleteQuietly(part);
                onDownloadCancelled();
                return;
            }
            if (!info.apkSha256.equalsIgnoreCase(actualSha)) {
                deleteQuietly(part);
                throw new IOException("Контрольная сумма SHA-256 не совпадает");
            }

            // Rename/move to final ready file atomically-ish.
            deleteQuietly(out);
            if (!part.renameTo(out)) {
                copyFile(part, out);
                deleteQuietly(part);
            }
            if (!out.exists() || out.length() != info.apkSize) {
                deleteQuietly(out);
                throw new IOException("Не удалось сохранить загруженный файл");
            }

            boolean stale = false;
            synchronized (LOCK) {
                downloadRunning = false;
                downloadCancelRequested = false;
                downloadThread = null;
                if (update == null || update.versionCode != info.versionCode
                        || !update.apkSha256.equalsIgnoreCase(info.apkSha256)) {
                    stale = true;
                    downloadState = DownloadState.NONE;
                    downloadProgress = -1;
                    readyFile = null;
                } else {
                    downloadState = DownloadState.READY;
                    downloadProgress = 100;
                    downloadedBytes = out.length();
                    totalBytes = info.apkSize;
                    downloadMessage = "Файл загружен и проверен";
                    readyFile = out;
                }
            }
            if (stale) deleteQuietly(out);
            notifyChanged();
        } catch (Exception e) {
            if (isCancelRequested()) {
                deleteQuietly(part);
                onDownloadCancelled();
                return;
            }
            deleteQuietly(part);
            String msg = friendlyDownloadError(e);
            synchronized (LOCK) {
                downloadRunning = false;
                downloadCancelRequested = false;
                downloadThread = null;
                downloadState = DownloadState.FAILED;
                downloadMessage = msg;
                downloadProgress = -1;
            }
            notifyChanged();
        }
    }

    private void onDownloadCancelled() {
        synchronized (LOCK) {
            downloadRunning = false;
            downloadCancelRequested = false;
            downloadThread = null;
            downloadState = DownloadState.CANCELLED;
            downloadMessage = "Загрузка отменена";
            downloadProgress = -1;
        }
        notifyChanged();
    }

    private boolean isCancelRequested() {
        synchronized (LOCK) { return downloadCancelRequested; }
    }

    private void downloadToFile(String url, File out, long expectedSize) throws IOException {
        if (url == null || !url.startsWith("https://")) throw new IOException("Разрешены только HTTPS-ссылки");
        if (!AppUpdateInfo.isSafeDownloadUrl(url)) throw new IOException("Недопустимый источник загрузки");

        int redirects = 0;
        String current = url;
        while (true) {
            if (isCancelRequested()) return;
            HttpURLConnection c = null;
            InputStream is = null;
            OutputStream os = null;
            try {
                c = (HttpURLConnection) new URL(current).openConnection();
                downloadConn = c;
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setInstanceFollowRedirects(false);
                c.setRequestMethod("GET");
                c.setRequestProperty("User-Agent", "AniWorld-UpdateDownloader/1.0");
                c.setRequestProperty("Accept", "application/octet-stream,*/*");
                int code = c.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null || loc.trim().isEmpty()) throw new IOException("Некорректное перенаправление");
                    URL next = new URL(new URL(current), loc);
                    String nextUrl = next.toString();
                    if (!nextUrl.startsWith("https://")) throw new IOException("Перенаправление на небезопасный URL");
                    // Allow GitHub redirect targets used by release assets.
                    String host = next.getHost() == null ? "" : next.getHost().toLowerCase(Locale.US);
                    boolean okHost = host.equals("github.com") || host.endsWith(".github.com")
                            || host.equals("githubusercontent.com") || host.endsWith(".githubusercontent.com")
                            || host.equals("objects.githubusercontent.com") || host.endsWith(".githubusercontent.com")
                            || host.endsWith(".github.com");
                    if (!okHost) throw new IOException("Перенаправление на недопустимый источник");
                    current = nextUrl;
                    redirects++;
                    if (redirects > 8) throw new IOException("Слишком много перенаправлений");
                    continue;
                }
                if (code >= 400) throw new IOException("HTTP " + code);
                if (code != 200) throw new IOException("Неожиданный ответ сервера: HTTP " + code);

                long total = c.getContentLengthLong();
                if (total <= 0) total = expectedSize;
                is = c.getInputStream();
                downloadIn = is;
                if (isCancelRequested()) return;
                os = new java.io.FileOutputStream(out, false);
                byte[] buf = new byte[16384];
                long done = 0;
                long lastEmit = 0;
                int n;
                while ((n = is.read(buf)) > 0) {
                    if (isCancelRequested()) {
                        try { os.close(); } catch (Throwable ignored) {}
                        os = null;
                        return;
                    }
                    os.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (now - lastEmit > 350 || (total > 0 && done >= total)) {
                        lastEmit = now;
                        publishProgress(done, total);
                    }
                }
                try { os.flush(); } catch (Throwable ignored) {}
                publishProgress(done, total > 0 ? total : done);
                return;
            } finally {
                downloadConn = null;
                downloadIn = null;
                if (os != null) try { os.close(); } catch (Throwable ignored) {}
                if (is != null) try { is.close(); } catch (Throwable ignored) {}
                if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }

    private void publishProgress(final long done, final long total) {
        synchronized (LOCK) {
            if (downloadState != DownloadState.DOWNLOADING) return;
            downloadedBytes = done;
            totalBytes = total;
            if (total > 0) {
                int p = (int) Math.max(0, Math.min(100, (done * 100L) / total));
                downloadProgress = p;
                downloadMessage = "Загрузка: " + p + "%";
            } else {
                downloadProgress = -1;
                downloadMessage = "Загрузка: " + formatBytes(done);
            }
        }
        notifyChanged();
    }

    public boolean canInstallPackages() {
        if (Build.VERSION.SDK_INT < 26) return true;
        try {
            return app.getPackageManager().canRequestPackageInstalls();
        } catch (Throwable t) {
            return false;
        }
    }

    public Intent unknownAppSourcesIntent() {
        Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
        i.setData(Uri.parse("package:" + app.getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    public void openUnknownAppSources(Context ctx) {
        try {
            Context c = ctx != null ? ctx : app;
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
            i.setData(Uri.parse("package:" + app.getPackageName()));
            if (!(c instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception e) {
            try {
                Intent i = new Intent(Settings.ACTION_SECURITY_SETTINGS);
                if (!(ctx instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                (ctx != null ? ctx : app).startActivity(i);
            } catch (Exception ignored) {}
        }
    }

    public static final class InstallStartResult {
        public final boolean started;
        public final String message;
        public InstallStartResult(boolean started, String message) {
            this.started = started;
            this.message = message;
        }
    }

    public InstallStartResult startInstall(final Context ctx) {
        final AppUpdateInfo info;
        final File file;
        synchronized (LOCK) {
            info = update;
            file = readyFile;
            if (info == null) return new InstallStartResult(false, "Нет данных об обновлении");
            if (file == null || !file.exists()) return new InstallStartResult(false, "Сначала скачайте обновление");
            if (downloadState != DownloadState.READY) return new InstallStartResult(false, "Файл обновления ещё не готов");
            if (installInProgress) {
                if (installStartedTs > 0 && (System.currentTimeMillis() - installStartedTs) > 5 * 60 * 1000L) {
                    installInProgress = false;
                    installStartedTs = 0;
                } else {
                    return new InstallStartResult(false, "Установка уже запускается");
                }
            }
            installInProgress = true;
            installStartedTs = System.currentTimeMillis();
        }

        if (!canInstallPackages()) {
            synchronized (LOCK) { installInProgress = false; installStartedTs = 0; }
            return new InstallStartResult(false, "Нужно разрешить установку из этого источника");
        }

        // Verify and start install off the UI thread (SHA-256 + package checks can be slow).
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    verifyReadyForInstall(file, info);
                } catch (Exception e) {
                    synchronized (LOCK) {
                        downloadState = DownloadState.FAILED;
                        downloadMessage = friendlyDownloadError(e);
                        readyFile = null;
                        installInProgress = false;
                    }
                    deleteQuietly(file);
                    notifyChanged();
                    postToast("Проверка APK не пройдена: " + friendlyDownloadError(e));
                    return;
                }
                try {
                    installApk(ctx != null ? ctx : app, file, info);
                    postToast("Откройте системное окно установки и подтвердите обновление");
                } catch (Exception e) {
                    synchronized (LOCK) { installInProgress = false; installStartedTs = 0; }
                    postToast(friendlyInstallError(e));
                }
            }
        }, "app-update-install").start();
        return new InstallStartResult(true, "Проверяем файл и запускаем установку…");
    }

    private void verifyReadyForInstall(File file, AppUpdateInfo info) throws Exception {
        if (file == null || !file.exists()) throw new IOException("Файл обновления не найден");
        if (file.length() != info.apkSize) throw new IOException("Размер файла не совпадает");
        String sha = sha256Hex(file);
        if (!info.apkSha256.equalsIgnoreCase(sha)) throw new IOException("Контрольная сумма не совпадает");

        PackageManager pm = app.getPackageManager();
        PackageInfo pi = pm.getPackageArchiveInfo(file.getAbsolutePath(), PackageManager.GET_META_DATA);
        if (pi == null || pi.applicationInfo == null) throw new IOException("APK повреждён или не читается");
        String pkg = pi.packageName;
        if (!"com.myanimeworld.app".equals(pkg)) {
            throw new IOException("APK относится к другому приложению");
        }
        int vc = getVersionCodeCompat(pi);
        if (vc != info.versionCode) {
            throw new IOException("versionCode APK не совпадает с релизом");
        }
        int installed = installedVersionCode();
        if (vc <= installed) {
            throw new IOException("Эта версия не новее установленной");
        }
    }

    private void installApk(Context ctx, File file, AppUpdateInfo info) throws Exception {
        PackageInstaller installer = app.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName("com.myanimeworld.app");
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
            } catch (Throwable ignored) {}
        }
        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = null;
        try {
            session = installer.openSession(sessionId);
            writeSessionFile(session, file);
            Intent statusIntent = new Intent(app, AppUpdateInstallReceiver.class);
            statusIntent.setAction(ACTION_INSTALL_RESULT);
            statusIntent.setPackage(app.getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pi = PendingIntent.getBroadcast(app, 2001, statusIntent, flags);
            session.commit(pi.getIntentSender());
            session.close();
            session = null;
        } catch (Exception e) {
            if (session != null) {
                try { session.abandon(); } catch (Throwable ignored) {}
            } else {
                try { installer.abandonSession(sessionId); } catch (Throwable ignored) {}
            }
            throw e;
        }
    }

    private void writeSessionFile(PackageInstaller.Session session, File file) throws Exception {
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(file);
            out = session.openWrite("app-update.apk", 0, file.length());
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            session.fsync(out);
            try { out.close(); } catch (Throwable ignored) {}
            out = null;
        } finally {
            if (out != null) try { out.close(); } catch (Throwable ignored) {}
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    public void handleInstallResult(Intent intent) {
        if (intent == null) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
            synchronized (LOCK) { installInProgress = false; installStartedTs = 0; }
        }
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION: {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        app.startActivity(confirm);
                    } catch (Throwable t) {
                        synchronized (LOCK) { installInProgress = false; installStartedTs = 0; }
                        postToast("Не удалось открыть окно установки");
                    }
                } else {
                    synchronized (LOCK) { installInProgress = false; installStartedTs = 0; }
                    postToast("Не удалось открыть окно установки");
                }
                break;
            }
            case PackageInstaller.STATUS_SUCCESS:
                postToast("Обновление установлено");
                synchronized (LOCK) {
                    // After successful install system will replace app; clear transient download state.
                    downloadMessage = "Обновление установлено";
                }
                notifyChanged();
                break;
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                postToast("Установка отменена");
                break;
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                postToast("Установка заблокирована системой");
                break;
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                postToast("Конфликт установки: подпись или версия не совместимы");
                break;
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                postToast("APK несовместим с этим устройством");
                break;
            case PackageInstaller.STATUS_FAILURE_INVALID:
                postToast("APK повреждён или некорректен");
                break;
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                postToast("Недостаточно места для установки");
                break;
            default:
                String detail = (msg == null || msg.trim().isEmpty()) ? "" : (": " + msg);
                postToast("Ошибка установки" + detail);
                break;
        }
    }

    private void postToast(final String text) {
        main.post(new Runnable() {
            @Override public void run() {
                try { android.widget.Toast.makeText(app, text, android.widget.Toast.LENGTH_LONG).show(); } catch (Throwable ignored) {}
            }
        });
    }

    private void notifyChanged() {
        final CopyOnWriteArrayList<Listener> ls = listeners;
        main.post(new Runnable() {
            @Override public void run() {
                for (Listener l : ls) {
                    try { l.onAppUpdateChanged(); } catch (Throwable ignored) {}
                }
            }
        });
    }
    private void notifyChangedLocked() {
        // call only when you want to notify after releasing lock externally? we just call notifyChanged().
        notifyChanged();
    }

    private void clearDownloadLocked(boolean keepReady) {
        if (!keepReady) {
            downloadState = DownloadState.NONE;
            downloadProgress = -1;
            downloadedBytes = 0;
            totalBytes = 0;
            downloadMessage = "";
            readyFile = null;
        }
    }

    private void cleanupStaleFilesLocked(AppUpdateInfo keep) {
        try {
            File dir = updatesDir();
            File[] files = dir.listFiles();
            if (files == null) return;
            String keepName = keep == null ? "" : apkFileFor(keep).getName();
            String keepPart = keep == null ? "" : partialFileFor(keep).getName();
            for (File f : files) {
                if (f == null || !f.isFile()) continue;
                String n = f.getName();
                if (!n.endsWith(".apk") && !n.endsWith(".part")) continue;
                if (downloadState == DownloadState.DOWNLOADING && (n.equals(keepName) || n.equals(keepPart))) continue;
                if (keep != null && (n.equals(keepName) || n.equals(keepPart))) continue;
                deleteQuietly(f);
            }
        } catch (Throwable ignored) {}
    }

    private File updatesDir() {
        File d = new File(app.getFilesDir(), "updates");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private File apkFileFor(AppUpdateInfo info) {
        String name = "AniWorld-" + info.versionCode + "-" + safeFileToken(info.apkSha256) + ".apk";
        return new File(updatesDir(), name);
    }

    private File partialFileFor(AppUpdateInfo info) {
        String name = "AniWorld-" + info.versionCode + "-" + safeFileToken(info.apkSha256) + ".part";
        return new File(updatesDir(), name);
    }

    private boolean isVerifiedReadyFile(File f, AppUpdateInfo info) {
        try {
            verifyReadyForInstall(f, info);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private int installedVersionCode() {
        try {
            PackageManager pm = app.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(app.getPackageName(), 0);
            return getVersionCodeCompat(pi);
        } catch (Throwable t) {
            return 0;
        }
    }

    @SuppressWarnings("deprecation")
    private static int getVersionCodeCompat(PackageInfo pi) {
        if (pi == null) return 0;
        if (Build.VERSION.SDK_INT >= 28) return (int) pi.getLongVersionCode();
        return pi.versionCode;
    }

    private static String safeFileToken(String s) {
        if (s == null) return "x";
        String t = s.trim().toLowerCase(Locale.US);
        if (t.length() > 16) t = t.substring(0, 16);
        if (t.isEmpty()) return "x";
        return t.replaceAll("[^a-z0-9]", "x");
    }

    private static AppUpdateInfo parseCached(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            return AppUpdateInfo.fromJson(new JSONObject(json));
        } catch (Throwable t) {
            return null;
        }
    }

    private boolean hasNetwork() {
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            if (Build.VERSION.SDK_INT >= 23) {
                android.net.Network n = cm.getActiveNetwork();
                if (n == null) return false;
                android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                return caps != null && (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                        || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
                        || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
                        || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN));
            } else {
                NetworkInfo ni = cm.getActiveNetworkInfo();
                return ni != null && ni.isConnected();
            }
        } catch (Throwable t) {
            return true; // don't block on check; request will fail naturally
        }
    }

    private static String sha256Hex(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
        byte[] dig = md.digest();
        StringBuilder sb = new StringBuilder(dig.length * 2);
        for (int i = 0; i < dig.length; i++) {
            int b = dig[i] & 0xff;
            if (b < 16) sb.append('0');
            sb.append(Integer.toHexString(b));
        }
        return sb.toString();
    }

    private static void copyFile(File src, File dst) throws Exception {
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(src);
            out = new java.io.FileOutputStream(dst, false);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            try { out.flush(); } catch (Throwable ignored) {}
        } finally {
            if (out != null) try { out.close(); } catch (Throwable ignored) {}
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static void deleteQuietly(File f) {
        try { if (f != null && f.exists()) f.delete(); } catch (Throwable ignored) {}
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " Б";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f КБ", bytes / 1024.0);
        return String.format(Locale.US, "%.1f МБ", bytes / (1024.0 * 1024.0));
    }

    private static String friendlyDownloadError(Exception e) {
        String raw = e == null ? null : e.getMessage();
        if (raw != null) {
            if (raw.startsWith("Контрольная сумма") || raw.startsWith("Размер файла")
                    || raw.startsWith("Недостаточно места") || raw.startsWith("Недопустимый")
                    || raw.startsWith("Некорректн") || raw.startsWith("Перенаправление")
                    || raw.startsWith("Слишком много") || raw.startsWith("Неожиданный")
                    || raw.startsWith("Не удалось сохранить") || raw.startsWith("Файл загрузки")
                    || raw.startsWith("Файл обновления") || raw.startsWith("APK ")
                    || raw.startsWith("versionCode") || raw.startsWith("Эта версия")
                    || raw.startsWith("Разрешены только") || raw.startsWith("Нет подключения")) {
                return raw;
            }
        }
        String m = Http.friendly(e);
        if (m == null || m.isEmpty()) m = "Ошибка загрузки";
        return m;
    }

    private static String friendlyInstallError(Exception e) {
        String m = e.getMessage();
        if (m == null || m.trim().isEmpty()) return "Не удалось запустить установку";
        return m;
    }
}
