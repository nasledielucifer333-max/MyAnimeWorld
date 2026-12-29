package com.myanimeworld.app;

import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.myanimeworld.app.storage.SharedPreferencesPrefStore;

import java.text.SimpleDateFormat;
import com.myanimeworld.app.ui.Theme;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** History tab: opened anime and watched episodes (continue watching). */
public class HistoryScreen extends BaseScreen {
    private LinearLayout content;
    private TextView clearBtn;
    private TextView subtitle;

    public HistoryScreen(MainActivity act) {
        super(act);
    }

    @Override protected View build() {
        LinearLayout root = Theme.linear(act, LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.COLOR_BG);
        LinearLayout header = Theme.linear(act, LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Theme.dp(act, Theme.SPACING_LG), Theme.dp(act, 14), Theme.dp(act, 10), Theme.dp(act, 6));
        LinearLayout col = Theme.linear(act, LinearLayout.VERTICAL);
        col.addView(Theme.title(act, "История", Theme.TEXT_HEADLINE));
        subtitle = Theme.text(act, "", Theme.TEXT_LABEL, Theme.COLOR_ON_SURFACE_VARIANT, false);
        LinearLayout.LayoutParams slp = Theme.match();
        slp.topMargin = Theme.dp(act, 2);
        col.addView(subtitle, slp);
        header.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        clearBtn = Theme.text(act, "Очистить", Theme.TEXT_BODY_SMALL, Theme.COLOR_ERROR, true);
        clearBtn.setPadding(Theme.dp(act, 10), Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, 6), Theme.dp(act, Theme.SPACING_SM));
        clearBtn.setBackground(Theme.ripple(Theme.COLOR_SURFACE, Theme.RADIUS_MD, act));
        clearBtn.setContentDescription("Очистить историю");
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Ui.confirm(act, "Очистить историю?", "Все записи о просмотре и открытых страницах будут удалены.", "Очистить", new Runnable() {
                    @Override public void run() {
                        Store.clearHistory();
                        render();
                        Ui.toast(act, "История очищена");
                    }
                });
            }
        });
        header.addView(clearBtn);
        root.addView(header);

        ScrollView sv = new ScrollView(act);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        content = Theme.linear(act, LinearLayout.VERTICAL);
        content.setPadding(Theme.dp(act, Theme.SPACING_MD), Theme.dp(act, 6), Theme.dp(act, Theme.SPACING_MD), Theme.dp(act, Theme.SPACING_XL));
        sv.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    @Override public void onShow() {
        render();
    }

    private void render() {
        if (content == null) return;
        final List<Models.HistoryEntry> raw = Store.history();
        final List<Models.HistoryEntry> list = new ArrayList<Models.HistoryEntry>();
        for (Models.HistoryEntry e : raw) {
            boolean hasEp = e.sid != null && !e.sid.isEmpty();
            boolean hasPos = e.posMs > 0 || e.durMs > 0;
            boolean hasLabel = e.epLabel != null && !e.epLabel.isEmpty();
            // Скрываем старые записи "просто открыта страница" без реального просмотра.
            if (hasEp || hasPos || hasLabel) list.add(e);
        }
        subtitle.setText(list.isEmpty() ? "Просмотренные серии" : "Записей: " + list.size());
        clearBtn.setVisibility(raw.isEmpty() ? View.GONE : View.VISIBLE);
        content.removeAllViews();
        if (list.isEmpty()) {
            content.addView(Theme.emptyState(act, R.drawable.ic_history, "Истории просмотров пока нет",
                    "Здесь появятся серии, которые вы реально смотрели. Открытие страницы без просмотра больше не засоряет историю."));
            return;
        }
        for (final Models.HistoryEntry e : list) {
            content.addView(buildRow(e));
        }
    }

    private View buildRow(final Models.HistoryEntry e) {
        final android.content.SharedPreferences prefs = act.getSharedPreferences(
                "maw_prefs", android.content.Context.MODE_PRIVATE);
        final StoreFacade.ConflictInfo conflict = StoreFacade.conflictForUrl(prefs, e.url);
        final boolean canonicalWatched = StoreFacade.isEpisodeWatched(prefs, e.url, e.sid, e.epIndex);
        LinearLayout card = Theme.linear(act, LinearLayout.HORIZONTAL);
        card.setBackground(Theme.ripple(Theme.COLOR_SURFACE, Theme.RADIUS_LG, act));
        card.setPadding(Theme.dp(act, 10), Theme.dp(act, 10), Theme.dp(act, 6), Theme.dp(act, 10));
        card.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = Theme.dp(act, 10);
        card.setLayoutParams(clp);

        int pw = Theme.dp(act, 62);
        ImageView iv = new ImageView(act);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, 10, act));
        iv.setClipToOutline(true);
        ImageLoader.load(iv, e.poster, pw);
        card.addView(iv, new LinearLayout.LayoutParams(pw, Cards.posterHeight(pw)));

        LinearLayout col = Theme.linear(act, LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.leftMargin = Theme.dp(act, Theme.SPACING_MD);
        colLp.rightMargin = Theme.dp(act, 6);
        card.addView(col, colLp);

        TextView title = Theme.text(act, e.title == null || e.title.isEmpty() ? "Аниме" : e.title, Theme.TEXT_BODY_LARGE, Theme.COLOR_ON_BG, false);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(title, Theme.match());

        boolean hasEp = e.sid != null && !e.sid.isEmpty();
        String line;
        if (hasEp) {
            line = (e.epLabel == null || e.epLabel.isEmpty() ? "Серия" : e.epLabel);
            if (e.posMs > 5000) line += " · " + Ui.formatTime(e.posMs);
            if (canonicalWatched) line += " · Просмотрено";
        } else {
            line = "Страница открыта";
        }
        TextView sub = Theme.text(act, line, Theme.TEXT_BODY_SMALL, hasEp ? Theme.COLOR_PRIMARY : Theme.COLOR_ON_SURFACE_VARIANT, true);
        LinearLayout.LayoutParams slp = Theme.match();
        slp.topMargin = Theme.dp(act, Theme.SPACING_XS);
        col.addView(sub, slp);

        if (conflict != null) {
            TextView conflictLink = Theme.text(act, "Конфликт прогресса — разрешить", Theme.TEXT_CAPTION, Theme.COLOR_ERROR, true);
            conflictLink.setContentDescription("Разрешить конфликт прогресса");
            conflictLink.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    ConflictDialog.show(act, new SharedPreferencesPrefStore(prefs), conflict,
                            new Runnable() { @Override public void run() { render(); } });
                }
            });
            LinearLayout.LayoutParams conflictLp = Theme.match(); conflictLp.topMargin = Theme.dp(act, 3);
            col.addView(conflictLink, conflictLp);
        }

        if (hasEp && e.durMs > 0 && e.posMs > 0) {
            ProgressBar pb = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(1000);
            pb.setProgress((int) Math.min(1000, Math.max(0, e.posMs * 1000 / e.durMs)));
            pb.setProgressTintList(ColorStateList.valueOf(Theme.COLOR_PRIMARY));
            pb.setProgressBackgroundTintList(ColorStateList.valueOf(Theme.COLOR_SURFACE_3));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(act, 5));
            plp.topMargin = Theme.dp(act, 7);
            plp.bottomMargin = Theme.dp(act, 2);
            col.addView(pb, plp);
        }

        String when = relativeTime(e.ts);
        String extra = e.shortInfo();
        String meta = when + (extra.isEmpty() ? "" : " · " + extra);
        TextView tm = Theme.text(act, meta, Theme.TEXT_CAPTION, Theme.COLOR_ON_SURFACE_DISABLED, false);
        tm.setSingleLine(true);
        tm.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = Theme.match();
        tlp.topMargin = Theme.dp(act, 5);
        col.addView(tm, tlp);

        // action column
        LinearLayout actions = Theme.linear(act, LinearLayout.VERTICAL);
        actions.setGravity(Gravity.CENTER);
        if (hasEp) {
            ImageView play = Theme.icon(act, R.drawable.ic_play, Theme.COLOR_ON_PRIMARY, 20);
            play.setBackground(Theme.ripple(Theme.COLOR_PRIMARY, Theme.RADIUS_CIRCLE, act));
            play.setPadding(Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_SM), Theme.dp(act, Theme.SPACING_SM));
            play.setContentDescription("Продолжить просмотр");
            play.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { continueWatching(e); }
            });
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Theme.dp(act, 36), Theme.dp(act, 36));
            plp.bottomMargin = Theme.dp(act, 6);
            actions.addView(play, plp);
        }
        ImageView del = Theme.icon(act, R.drawable.ic_close, Theme.COLOR_ON_SURFACE_VARIANT, 18);
        del.setPadding(Theme.dp(act, 7), Theme.dp(act, 7), Theme.dp(act, 7), Theme.dp(act, 7));
        del.setBackground(Theme.ripple(Theme.COLOR_SURFACE_2, Theme.RADIUS_CIRCLE, act));
        del.setContentDescription("Удалить из истории");
        del.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.removeHistory(e.url);
                render();
            }
        });
        actions.addView(del, new LinearLayout.LayoutParams(Theme.dp(act, 32), Theme.dp(act, 32)));
        card.addView(actions);

        card.setContentDescription(e.title);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                act.openTitle(e.url, e.title, e.poster, e.status, e.episodes);
            }
        });
        return card;
    }

    private void continueWatching(Models.HistoryEntry e) {
        PlayerActivity.launch(act, e.url, e.sid, e.epIndex, e.epLabel, "", e.title);
    }

    private String relativeTime(long ts) {
        if (ts <= 0) return "";
        Calendar now = Calendar.getInstance();
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(ts);
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.getDefault());
        boolean sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR);
        if (sameDay) return "сегодня, " + hm.format(new Date(ts));
        Calendar y = Calendar.getInstance();
        y.add(Calendar.DAY_OF_YEAR, -1);
        boolean yest = y.get(Calendar.YEAR) == then.get(Calendar.YEAR)
                && y.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR);
        if (yest) return "вчера, " + hm.format(new Date(ts));
        return new SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(new Date(ts));
    }
}
