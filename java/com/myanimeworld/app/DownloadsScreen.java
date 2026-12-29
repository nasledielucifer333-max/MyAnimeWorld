package com.myanimeworld.app;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.myanimeworld.app.ui.Theme;

import java.util.ArrayList;
import java.util.List;

/** Downloads tab: queue status, progress and per-item actions. */
public class DownloadsScreen extends BaseScreen {
    private LinearLayout content;
    private TextView subtitle;
    private DownloadQueue q;
    private boolean listenerAdded = false;
    private TextView pauseBtn;
    private TextView resumeBtn;
    private TextView cancelAllBtn;
    private TextView folderBtn;

    public DownloadsScreen(MainActivity act) {
        super(act);
    }

    @Override protected View build() {
        LinearLayout root = Theme.linear(act, LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.COLOR_BG);
        LinearLayout header = Theme.linear(act, LinearLayout.VERTICAL);
        header.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 14), Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 6));
        header.addView(Theme.title(act, "Загрузки", Theme.TEXT_HEADLINE));
        subtitle = Theme.text(act, "", Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        subtitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout.LayoutParams slp = Theme.match();
        slp.topMargin = Theme.dp(act, 2);
        header.addView(subtitle, slp);
        LinearLayout topRow = Theme.linear(act, LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_LG), 0);
        folderBtn = Theme.text(act, "Показать папку", Theme.TEXT_BODY_SMALL, Theme.COLOR_PRIMARY, true);
        folderBtn.setPadding(Theme.dp(act, 10), Theme.dp(act, 6), Theme.dp(act, Theme.SPACING_XS), Theme.dp(act, 6));
        folderBtn.setContentDescription("Показать папку загрузок");
        folderBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openFolder(); }
        });
        topRow.addView(folderBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pauseBtn = Theme.text(act, "Пауза очереди", Theme.TEXT_BODY_SMALL, Theme.COLOR_PRIMARY, true);
        pauseBtn.setPadding(Theme.dp(act, 10), Theme.dp(act, 6), Theme.dp(act, Theme.SPACING_XS), Theme.dp(act, 6));
        pauseBtn.setContentDescription("Пауза очереди");
        pauseBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                q.setPaused(!q.isPaused());
                refresh();
                Ui.toast(act, q.isPaused() ? "Очередь приостановлена" : "Очередь возобновлена");
            }
        });
        topRow.addView(pauseBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        resumeBtn = Theme.text(act, "Продолжить загрузки", Theme.TEXT_BODY_SMALL, Theme.COLOR_PRIMARY, true);
        resumeBtn.setPadding(Theme.dp(act, 10), Theme.dp(act, 6), Theme.dp(act, Theme.SPACING_XS), Theme.dp(act, 6));
        resumeBtn.setContentDescription("Продолжить загрузки");
        resumeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                q.resumeAll();
                refresh();
                Ui.toast(act, "Загрузки продолжаются");
            }
        });
        resumeBtn.setVisibility(View.GONE);
        cancelAllBtn = Theme.text(act, "Отменить все", Theme.TEXT_BODY_SMALL, Theme.COLOR_ON_SURFACE_VARIANT, true);
        cancelAllBtn.setPadding(Theme.dp(act, 10), Theme.dp(act, 6), Theme.dp(act, Theme.SPACING_XS), Theme.dp(act, 6));
        cancelAllBtn.setContentDescription("Отменить все загрузки");
        cancelAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Ui.confirm(act, "Отменить очередь?", "Все незавершённые загрузки будут отменены.", "Отменить", new Runnable() {
                    @Override public void run() {
                    q.cancelAll();
                    refresh();
                    Ui.toast(act, "Очередь отменена");
                }
                });
            }
        });
        topRow.addView(cancelAllBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(header);
        root.addView(topRow);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.leftMargin = Theme.dp(act, Theme.SPACING_LG);
        rlp.topMargin = Theme.dp(act, 2);
        root.addView(resumeBtn, rlp);

        ScrollView sv = new ScrollView(act);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        content = Theme.linear(act, LinearLayout.VERTICAL);
        content.setPadding(0, Theme.dp(act, 6), 0, Theme.dp(act, Theme.SPACING_XL));
        sv.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    @Override public void onShow() {
        if (q == null) q = DownloadQueue.get(act);
        if (!listenerAdded) {
            listenerAdded = true;
            q.addListener(new Runnable() {
                @Override public void run() {
                    act.runOnUiThread(new Runnable() {
                        @Override public void run() { refresh(); }
                    });
                }
            });
        }
        refresh();
    }

    private void refresh() {
        if (content == null) return;
        List<DownloadItem> list = q.snapshot();
        subtitle.setText(list.isEmpty() ? "Скачанные серии появятся здесь" : "Загрузок: " + list.size());
        boolean hasItems = !list.isEmpty();
        boolean hasActive = false;
        for (DownloadItem it : list) {
            if (it != null && (it.state == DownloadItem.DOWNLOADING || it.state == DownloadItem.WAITING || it.state == DownloadItem.PAUSED || it.state == DownloadItem.ERROR)) { hasActive = true; break; }
        }
        if (pauseBtn != null) {
            pauseBtn.setVisibility(hasActive ? View.VISIBLE : View.GONE);
            pauseBtn.setText(q.isPaused() ? "Возобновить очередь" : "Пауза очереди");
        }
        if (cancelAllBtn != null) cancelAllBtn.setVisibility(hasActive ? View.VISIBLE : View.GONE);
        if (folderBtn != null) folderBtn.setVisibility(hasItems ? View.VISIBLE : View.GONE);
        if (resumeBtn != null) {
            // Explicit resume is required after restore/process death/force-stop; no auto-start.
            boolean show = q.hasResumableWork() && !q.hasHostBusy() && !q.isPaused();
            resumeBtn.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        content.removeAllViews();
        if (list.isEmpty()) {
            content.addView(Theme.emptyState(act, R.drawable.ic_download, "Пока нет загрузок",
                    "Откройте аниме и нажмите «Скачать». Когда появятся загрузки, здесь будут кнопки управления."));
            return;
        }
        for (final DownloadItem it : list) addItem(it);
    }

    private void addItem(final DownloadItem it) {
        LinearLayout row = Theme.linear(act, LinearLayout.VERTICAL);
        row.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 10), Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 10));
        row.setBackground(Theme.rounded(Theme.COLOR_SURFACE, Theme.RADIUS_BTN, act));
        LinearLayout inner = Theme.linear(act, LinearLayout.HORIZONTAL);
        inner.setGravity(Gravity.CENTER_VERTICAL);
        int pw = Theme.dp(act, 54);
        int ph = Theme.dp(act, 76);
        ImageView iv = new ImageView(act);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, 10, act));
        iv.setClipToOutline(true);
        ImageLoader.load(iv, it.poster, pw);
        LinearLayout.LayoutParams ivlp = new LinearLayout.LayoutParams(pw, ph);
        inner.addView(iv, ivlp);
        LinearLayout col = Theme.linear(act, LinearLayout.VERTICAL);
        TextView t = Theme.text(act, it.titleName.isEmpty() ? "Тайтл" : it.titleName, Theme.TEXT_BODY, Theme.COLOR_ON_BG, true);
        TextView s = Theme.text(act, "Серия " + it.epIndex + (it.epLabel.isEmpty() ? "" : " · " + it.epLabel), Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        col.addView(t, Theme.match());
        col.addView(s, Theme.match());
        col.addView(Theme.text(act, "Статус: " + it.stateLabel() + (it.error != null && !it.error.isEmpty() && it.state == DownloadItem.ERROR ? " · " + it.error : ""), Theme.TEXT_LABEL,
                it.state == DownloadItem.ERROR ? Theme.COLOR_ERROR : Theme.COLOR_ON_SURFACE_VARIANT, false), Theme.match());
        String prog = "";
        String sizes = "";
        if (it.total > 0) {
            int pct = (int) Math.round(100.0 * it.downloaded / it.total);
            prog = pct + "%";
            sizes = fmtBytes(it.downloaded) + " / " + fmtBytes(it.total);
        } else if (it.downloaded > 0) {
            sizes = fmtBytes(it.downloaded) + " / ?";
        } else {
            sizes = "—";
        }
        String speedStr = (it.state == DownloadItem.DOWNLOADING && it.speed > 0) ? (" · " + fmtSpeed(it.speed)) : "";
        col.addView(Theme.text(act, (prog.isEmpty() ? "" : prog + " · ") + sizes + speedStr, Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false), Theme.match());
        LinearLayout.LayoutParams cvp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cvp.leftMargin = Theme.dp(act, 10);
        inner.addView(col, cvp);
        row.addView(inner, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ProgressBar pb = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        int shown = 0;
        if (it.total > 0) shown = (int) Math.min(100, Math.round(100.0 * it.downloaded / it.total));
        else if (it.state == DownloadItem.FINISHED) shown = 100;
        pb.setProgress(shown);
        pb.setProgressTintList(android.content.res.ColorStateList.valueOf(
                it.state == DownloadItem.ERROR ? Theme.COLOR_ERROR : Theme.COLOR_PRIMARY));
        pb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Theme.COLOR_SURFACE_3));
        pb.setContentDescription("Прогресс загрузки: " + shown + "%");
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(act, 6));
        pblp.topMargin = Theme.dp(act, Theme.SPACING_SM);
        row.addView(pb, pblp);
        LinearLayout ab = Theme.linear(act, LinearLayout.HORIZONTAL);
        ab.setPadding(Theme.dp(act, 0), Theme.dp(act, 6), 0, Theme.dp(act, 0));
        final DownloadItem fin = it;
        if (it.state == DownloadItem.DOWNLOADING) {
            TextView b1 = small(act, "Приостановить", new View.OnClickListener() {
                @Override public void onClick(View v) { q.pauseItem(fin.id); refresh(); }
            });
            ab.addView(b1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView b2 = small(act, "Отменить", new View.OnClickListener() {
                @Override public void onClick(View v) { q.cancel(fin.id); refresh(); }
            });
            ab.addView(b2, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView b3 = small(act, "Удалить", new View.OnClickListener() {
                @Override public void onClick(View v) { q.cancel(fin.id); refresh(); }
            });
            ab.addView(b3, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else if (it.state == DownloadItem.PAUSED) {
            TextView b1 = small(act, "Продолжить", new View.OnClickListener() {
                @Override public void onClick(View v) { q.resumeItem(fin.id); refresh(); }
            });
            ab.addView(b1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView b2 = small(act, "Отменить", new View.OnClickListener() {
                @Override public void onClick(View v) { q.cancel(fin.id); refresh(); }
            });
            ab.addView(b2, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView b3 = small(act, "Удалить", new View.OnClickListener() {
                @Override public void onClick(View v) { q.cancel(fin.id); refresh(); }
            });
            ab.addView(b3, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else if (it.state == DownloadItem.WAITING) {
            TextView b1 = small(act, "Приостановить", new View.OnClickListener() {
                @Override public void onClick(View v) { q.pauseItem(fin.id); refresh(); }
            });
            ab.addView(b1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView b2 = small(act, "Отменить", new View.OnClickListener() {
                @Override public void onClick(View v) { q.cancel(fin.id); refresh(); }
            });
            ab.addView(b2, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView b3 = small(act, "Удалить", new View.OnClickListener() {
                @Override public void onClick(View v) { q.cancel(fin.id); refresh(); }
            });
            ab.addView(b3, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else if (it.state == DownloadItem.ERROR) {
            TextView b1 = small(act, "Повторить", new View.OnClickListener() {
                @Override public void onClick(View v) { q.retry(fin.id); refresh(); }
            });
            ab.addView(b1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView b2 = small(act, "Отменить", new View.OnClickListener() {
                @Override public void onClick(View v) { q.cancel(fin.id); refresh(); }
            });
            ab.addView(b2, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView b3 = small(act, "Удалить", new View.OnClickListener() {
                @Override public void onClick(View v) { q.cancel(fin.id); refresh(); }
            });
            ab.addView(b3, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else if (it.state == DownloadItem.FINISHED) {
            TextView b1 = small(act, "Смотреть", new View.OnClickListener() {
                @Override public void onClick(View v) { playItem(fin); }
            });
            ab.addView(b1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView b2 = small(act, "Удалить", new View.OnClickListener() {
                @Override public void onClick(View v) { q.remove(fin.id); refresh(); }
            });
            ab.addView(b2, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        if (ab.getChildCount() > 0) {
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.topMargin = Theme.dp(act, 6);
            row.addView(ab, alp);
        }
        content.addView(row, Theme.match());
    }

    private TextView small(Context c, String label, View.OnClickListener click) {
        TextView b = Theme.text(c, label, Theme.TEXT_LABEL, Theme.COLOR_PRIMARY, true);
        b.setPadding(Theme.dp(c, 10), Theme.dp(c, 5), Theme.dp(c, 4), Theme.dp(c, 5));
        b.setContentDescription(label);
        b.setOnClickListener(click);
        return b;
    }

    private void playItem(final DownloadItem it) {
        try {
            String path = DownloadQueue.fileFor(act, it.titleKey, it.epIndex).getAbsolutePath();
            PlayerActivity.launchLocal(act, path, it.titleName);
        } catch (Exception ignored) {}
    }

    private void openFolder() {
        final String path = DownloadQueue.dir(act).getAbsolutePath();
        try {
            android.app.AlertDialog.Builder b = Theme.dialogBuilder(act);
            b.setTitle("Папка загрузок");
            b.setMessage("Файлы хранятся во внутренней памяти приложения:\n\n" + path);
            b.setPositiveButton("Закрыть", null);
            b.setNeutralButton("Скопировать путь", new android.content.DialogInterface.OnClickListener() {
                @Override public void onClick(android.content.DialogInterface d, int w) {
                    try {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("path", path));
                        android.widget.Toast.makeText(act, "Путь скопирован", android.widget.Toast.LENGTH_SHORT).show();
                    } catch (Exception ignored) {}
                }
            });
            b.show();
        } catch (Exception e) {
            android.widget.Toast.makeText(act, path, android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private static String fmtBytes(long b) {
        if (b < 0) return "?";
        if (b < 1024) return b + " Б";
        if (b < 1024 * 1024) return String.format(java.util.Locale.US, "%.1f КБ", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format(java.util.Locale.US, "%.1f МБ", b / (1024.0 * 1024.0));
        return String.format(java.util.Locale.US, "%.2f ГБ", b / (1024.0 * 1024.0 * 1024.0));
    }

    private static String fmtSpeed(double bytesPerSec) {
        if (bytesPerSec <= 0) return "";
        if (bytesPerSec < 1024 * 1024) return String.format(java.util.Locale.US, "%.0f КБ/с", bytesPerSec / 1024.0);
        return String.format(java.util.Locale.US, "%.1f МБ/с", bytesPerSec / (1024.0 * 1024.0));
    }
}
