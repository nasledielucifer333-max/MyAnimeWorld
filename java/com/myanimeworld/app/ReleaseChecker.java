package com.myanimeworld.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import com.myanimeworld.app.adapter.HttpGateway;
import com.myanimeworld.app.adapter.SourceRegistry;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/**
 * Checks library titles in "Смотрю" for newly published episodes using only real data:
 * it re-reads each title page and compares the episode buttons (data-sid) count with the saved baseline.
 * No guessed schedules / fake calendar entries are produced.
 */
public final class ReleaseChecker {
    public interface Callback {
        /** Called on the main thread after the check finishes. */
        void done(String summary, boolean error);
    }

    public static final String CHANNEL_ID = "maw_new";
    private static final int NOTIF_BASE = 5100;
    private static final long MIN_INTERVAL_MS = 30L * 60L * 1000L;
    private static final long NON_MANUAL_THROTTLE_MS = 3L * 60L * 1000L;
    private static final int MAX_TARGETS = 60;
    private static final int MAX_SEEN = 400;
    private static final String TAG = "MawRelease";

    private static final Object LOCK = new Object();
    private static boolean running = false;

    private ReleaseChecker() {}

    /** Called when the app starts: runs a check if notifications are enabled and the last one is older than 6h. */
    public static void maybeAutoCheck(Context ctx) {
        if (!Store.newEpisodeNotifications()) return;
        long last = Store.releaseCheckTs();
        if (System.currentTimeMillis() - last < MIN_INTERVAL_MS) return;
        check(ctx.getApplicationContext(), false, null);
    }

    public static boolean isRunning() {
        synchronized (LOCK) { return running; }
    }

    public static void check(final Context ctx, final boolean manual, final Callback cb) {
        final Context app = ctx.getApplicationContext();
        synchronized (LOCK) {
            if (running) {
                if (cb != null) cb.done("Проверка уже выполняется — подождите немного.", false);
                return;
            }
            if (!manual) {
                long last = Store.releaseCheckTs();
                if (System.currentTimeMillis() - last < NON_MANUAL_THROTTLE_MS) {
                    Log.i(TAG, "skip non-manual release check: throttled");
                    if (cb != null) cb.done("Проверка недавно уже выполнялась.", false);
                    return;
                }
            }
            running = true;
        }
        Log.i(TAG, "release check start manual=" + manual);
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                String summary;
                boolean err = false;
                try {
                    summary = doCheck(app);
                } catch (Throwable e) {
                    summary = "Не удалось проверить серии: " + Http.friendly(e);
                    err = true;
                } finally {
                    synchronized (LOCK) { running = false; }
                }
                if (cb != null) {
                    final String s = summary;
                    final boolean er = err;
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        @Override public void run() { cb.done(s, er); }
                    });
                }
            }
        }, "release-check");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static final class Pending {
        Models.LibraryEntry entry;
        int avail;
        String latestSid = "";
        String latestLabel = "";
        ReleaseLogic.Event event;
    }

    private static ReleaseLogic.Prev readPrev(JSONObject o) {
        if (o == null || !o.has("avail")) return null;
        // avail == 0 is a valid baseline for a title whose page has no published episodes yet
        int avail = Math.max(0, o.optInt("avail", 0));
        return ReleaseLogic.prev(avail, o.optString("latestSid", ""), o.optString("latestLabel", ""));
    }

    private static SourceRegistry releaseRegistry() {
        return SourceRegistry.createDefault(new HttpGateway());
    }

    private static String doCheck(Context ctx) {
        boolean enabled = Store.newEpisodeNotifications();
        JSONObject state = Store.releaseState();
        SourceRegistry registry = releaseRegistry();
        List<Models.LibraryEntry> targets = new ArrayList<Models.LibraryEntry>();
        for (Models.LibraryEntry e : Store.library()) {
            if (!Models.WatchStatus.WATCHING.equals(e.watchStatus)) continue;
            if (!ReleaseCheckPolicy.supports(registry, e)) continue;
            if (Store.isNotifyMuted(e.url)) continue;
            targets.add(e);
        }

        int checkedCount = 0;
        int failed = 0;
        int newTitles = 0;
        int baseline = 0;
        int noEpisodes = 0;
        int notifyFailed = 0;
        List<String> seen = Store.seenReleaseEvents();
        HashSet<String> seenSet = new HashSet<String>(seen);
        List<Pending> pending = new ArrayList<Pending>();
        int limit = Math.min(targets.size(), MAX_TARGETS);
        long now = System.currentTimeMillis();

        for (int i = 0; i < limit; i++) {
            Models.LibraryEntry e = targets.get(i);
            try {
                ReleaseCheckPolicy.Snapshot snapshot = ReleaseCheckPolicy.load(registry, e);
                if (snapshot == null) continue; // capability disappeared between filter and load
                int avail = snapshot.available;
                checkedCount++;
                if (avail <= 0) {
                    // Page parsed fine, but the source has no published episodes for this title yet.
                    // Save a zero baseline so the first released episode can be reported later.
                    noEpisodes++;
                    ReleaseLogic.Prev prev0 = readPrev(state.optJSONObject(e.url));
                    if (prev0 == null || prev0.avail != 0) {
                        JSONObject st = new JSONObject();
                        st.put("avail", 0);
                        st.put("latestSid", "");
                        st.put("latestLabel", "");
                        st.put("ts", now);
                        state.put(e.url, st);
                    }
                    continue;
                }
                String latestSid = snapshot.latestSid;
                String latestLabel = snapshot.latestLabel;
                ReleaseLogic.Prev prev = readPrev(state.optJSONObject(e.url));
                ReleaseLogic.Event ev = ReleaseLogic.evaluate(prev, avail, latestSid, latestLabel);
                boolean notifyCandidate = false;
                String eventId = null;
                if (prev == null) {
                    baseline++;
                } else if (ev.notify) {
                    eventId = e.url + "|" + ev.key;
                    if (!seenSet.contains(eventId)) {
                        notifyCandidate = true;
                        Pending p = new Pending();
                        p.entry = e;
                        p.avail = avail;
                        p.latestSid = latestSid;
                        p.latestLabel = latestLabel;
                        p.event = ev;
                        pending.add(p);
                        newTitles++;
                    }
                }

                boolean changed = prev == null || ev.added > 0
                        || avail != prev.avail || !latestSid.equals(prev.latestSid);

                if (notifyCandidate && enabled) {
                    // Do not advance state / mark seen yet: only after successful notification.
                } else {
                    if (notifyCandidate && !enabled) {
                        // Notifications disabled: record baseline without showing, as before.
                        if (eventId != null && !seenSet.contains(eventId)) {
                            seenSet.add(eventId);
                            seen.add(eventId);
                        }
                    }
                    if (changed) {
                        JSONObject st = new JSONObject();
                        st.put("avail", avail);
                        st.put("latestSid", latestSid);
                        st.put("latestLabel", latestLabel);
                        st.put("ts", now);
                        state.put(e.url, st);
                    }
                }

                // keep the library entry's known total in sync when the site shows more episodes
                if (avail > e.totalEpisodesKnown) {
                    Store.setTotalEpisodesKnown(e.url, avail);
                }
            } catch (Throwable t) {
                failed++;
            }
        }

        boolean postedAny = false;
        if (!pending.isEmpty() && enabled) {
            for (Pending p : pending) {
                boolean ok = notifyOne(ctx, p);
                String eventId = (p.entry == null ? "" : p.entry.url) + "|" + (p.event == null ? "" : p.event.key);
                if (ok) {
                    postedAny = true;
                    Log.i(TAG, "notification posted for " + eventId);
                    if (!seenSet.contains(eventId)) {
                        seenSet.add(eventId);
                        seen.add(eventId);
                    }
                    try {
                        JSONObject st = new JSONObject();
                        st.put("avail", p.avail);
                        st.put("latestSid", p.latestSid == null ? "" : p.latestSid);
                        st.put("latestLabel", p.latestLabel == null ? "" : p.latestLabel);
                        st.put("ts", now);
                        state.put(p.entry.url, st);
                    } catch (Throwable ignored) {}
                } else {
                    notifyFailed++;
                    Log.w(TAG, "notification failed for " + eventId + " (will retry on next run)");
                    // keep previous baseline and do not mark seen -> retry next run
                }
            }
        }

        while (seen.size() > MAX_SEEN) seen.remove(0);
        Store.saveSeenReleaseEvents(seen);
        Store.saveReleaseState(state);
        Store.setReleaseCheckTs(now);

        StringBuilder sb = new StringBuilder();
        if (targets.isEmpty()) {
            sb.append("В библиотеке нет тайтлов со статусом «Смотрю» с включёнными уведомлениями.");
        } else {
            sb.append("Проверено тайтлов: ").append(checkedCount);
            if (noEpisodes > 0) sb.append(" (без вышедших серий: ").append(noEpisodes).append(")");
            if (failed > 0) sb.append(", не удалось: ").append(failed);
            sb.append(". ");
            int notifiedCount = newTitles - notifyFailed;
            if (newTitles > 0) {
                sb.append("Новых серий: ").append(newTitles).append(".");
                if (!enabled) sb.append(" Уведомления выключены — изменения сохранены без показа.");
                else if (!postedAny) sb.append(" Разрешите уведомления в настройках Android, чтобы видеть оповещения.");
                else if (notifyFailed > 0) sb.append(" Часть уведомлений не показана, повторим позже.");
                if (notifiedCount > 0 && enabled && postedAny) { /* ok */ }
            } else if (baseline > 0) {
                sb.append("Список серий сохранён как базовый — уведомим, когда выйдут новые.");
            } else if (noEpisodes > 0 && noEpisodes == checkedCount) {
                sb.append("На сайте у этих тайтлов пока нет вышедших серий.");
            } else {
                sb.append("Новых серий нет.");
            }
        }
        return sb.toString();
    }

    private static boolean notifyOne(Context ctx, Pending p) {
        try {
            if (p == null || p.entry == null || p.event == null) return false;
            if (Build.VERSION.SDK_INT >= 33
                    && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Новые серии", NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("Уведомления о новых сериях в тайтлах из статуса «Смотрю»");
                nm.createNotificationChannel(ch);
            }
            Intent i = new Intent(ctx, MainActivity.class);
            i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            i.putExtra("open_tab", 2);
            int req = Math.abs((p.entry.url == null ? "x" : p.entry.url).hashCode());
            PendingIntent pi = PendingIntent.getActivity(ctx, req, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            String name = p.entry.title == null || p.entry.title.isEmpty() ? "аниме" : p.entry.title;
            String title = "Новая серия: " + name;
            String text = p.event.message + " · всего " + p.avail + " эп.";
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(ctx, CHANNEL_ID)
                    : new Notification.Builder(ctx);
            b.setSmallIcon(R.drawable.ic_notifications)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(NOTIF_BASE + (req % 100000), b.build());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
