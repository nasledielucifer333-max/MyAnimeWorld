package com.myanimeworld.app;

import com.myanimeworld.app.ui.Theme;

import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Pushed screen: titles for a specific genre/tag URL (AnimeFox/AnimeGO). */
public class GenreScreen extends BaseScreen {
    private final String source;
    private final String genreUrl;
    private final String title;
    private ScrollView sv;
    private LinearLayout grid;
    private LinearLayout footer;
    private final List<Models.Anime> items = new ArrayList<Models.Anime>();
    private int page = 0;
    private boolean hasNext = true;
    private boolean loading = false;
    private boolean started = false;
    private int seq = 0;

    public GenreScreen(MainActivity act, String source, String genreUrl, String title) {
        super(act);
        this.source = source;
        this.genreUrl = genreUrl;
        this.title = title;
    }

    @Override protected View build() {
        LinearLayout root = Theme.linear(act, LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.COLOR_BG);
        root.addView(Theme.topBar(act, title == null || title.isEmpty() ? "Жанр" : title, new View.OnClickListener() {
            @Override public void onClick(View v) { act.onBackPressed(); }
        }, null));
        sv = new ScrollView(act);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = Theme.linear(act, LinearLayout.VERTICAL);
        col.setPadding(Theme.dp(act, 10), Theme.dp(act, 4), Theme.dp(act, 10), Theme.dp(act, 24));
        grid = Theme.linear(act, LinearLayout.VERTICAL);
        col.addView(grid, Theme.match());
        footer = Theme.linear(act, LinearLayout.VERTICAL);
        footer.setGravity(Gravity.CENTER);
        col.addView(footer, Theme.match());
        sv.addView(col, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int scrollX, int scrollY, int oldScrollX, int oldScrollY) {
                if (scrollY > oldScrollY && hasNext && !loading) {
                    View child = sv.getChildAt(0);
                    if (child != null && scrollY + sv.getHeight() + Theme.dp(act, 500) >= child.getBottom()) {
                        load(page + 1, false);
                    }
                }
            }
        });
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    @Override public void onShow() {
        if (!started) { started = true; reload(); }
    }

    private void reload() {
        seq++;
        items.clear();
        page = 0;
        hasNext = true;
        loading = false;
        grid.removeAllViews();
        footer.removeAllViews();
        load(1, false);
    }

    private void load(final int p, final boolean append) {
        if (loading) return;
        final int my = seq;
        loading = true;
        showLoading(p > 1);
        AltRepo.catalogByUrl(source, genreUrl, p, new Repo.Cb<List<Models.Anime>>() {
            @Override public void ok(List<Models.Anime> value, boolean stale) {
                if (my != seq) return;
                loading = false;
                footer.removeAllViews();
                List<Models.Anime> fresh = value == null ? new ArrayList<Models.Anime>() : value;
                if (fresh.isEmpty()) {
                    hasNext = false;
                    if (items.isEmpty()) showEmpty();
                    return;
                }
                // dedup by url
                java.util.HashSet<String> seen = new java.util.HashSet<String>();
                for (Models.Anime a : items) if (a != null && a.url != null) seen.add(a.url);
                int added = 0;
                for (Models.Anime a : fresh) {
                    if (a == null || a.url == null || a.url.isEmpty()) continue;
                    if (!seen.add(a.url)) continue;
                    items.add(a);
                    added++;
                }
                page = p;
                hasNext = added > 0;
                render();
            }
            @Override public void fail(String message) {
                if (my != seq) return;
                loading = false;
                footer.removeAllViews();
                if (items.isEmpty()) showError(message);
                else Ui.toast(act, message);
            }
        });
    }

    private void render() {
        grid.removeAllViews();
        int pad = Theme.dp(act, 4);
        LinearLayout row = null;
        int col = 0;
        for (int i = 0; i < items.size(); i++) {
            final Models.Anime a = items.get(i);
            if (col == 0) {
                row = Theme.linear(act, LinearLayout.HORIZONTAL);
                row.setWeightSum(2f);
                grid.addView(row, Theme.match());
            }
            LinearLayout card = makeCard(a);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(pad, pad, pad, pad);
            row.addView(card, lp);
            col = (col + 1) % 2;
        }
        if (col == 1 && row != null) {
            // spacer
            View spacer = new View(act);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(pad, pad, pad, pad);
            row.addView(spacer, lp);
        }
    }

    private LinearLayout makeCard(final Models.Anime a) {
        LinearLayout card = Theme.linear(act, LinearLayout.VERTICAL);
        card.setBackground(Theme.ripple(Theme.COLOR_SURFACE, 12, act));
        card.setPadding(0,0,0,Theme.dp(act, 8));
        card.setClickable(true);
        card.setContentDescription(a.title == null ? "Открыть тайтл" : a.title);

        ImageView img = new ImageView(act);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setBackgroundColor(Theme.COLOR_SURFACE_2);
        LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(act, 220));
        img.setLayoutParams(imgLp);
        img.setClipToOutline(true);
        img.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight() + Theme.dp(act, 12), Theme.dp(act, 12));
            }
        });
        if (a.poster != null && !a.poster.isEmpty()) ImageLoader.load(img, a.poster, Theme.dp(act, 220));
        card.addView(img, imgLp);

        TextView t = Theme.text(act, a.title == null ? "" : a.title, 13, Theme.COLOR_ON_BG, true);
        t.setMaxLines(2);
        t.setPadding(Theme.dp(act, 8), Theme.dp(act, 8), Theme.dp(act, 8), 0);
        card.addView(t, Theme.match());

        String meta = a.shortInfo();
        if (meta != null && !meta.isEmpty()) {
            TextView m = Theme.text(act, meta, 11, Theme.COLOR_ON_SURFACE_VARIANT, false);
            m.setMaxLines(1);
            m.setPadding(Theme.dp(act, 8), Theme.dp(act, 2), Theme.dp(act, 8), 0);
            card.addView(m, Theme.match());
        }

        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (a.url != null && !a.url.isEmpty()) act.openTitle(a); }
        });
        return card;
    }

    private void showLoading(boolean bottom) {
        footer.removeAllViews();
        ProgressBar pb = new ProgressBar(act);
        pb.setIndeterminateTintList(ColorStateList.valueOf(Theme.COLOR_PRIMARY));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Theme.dp(act, 36), Theme.dp(act, 36));
        lp.topMargin = Theme.dp(act, bottom ? 8 : 40);
        lp.bottomMargin = Theme.dp(act, 16);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        footer.addView(pb, lp);
    }

    private void showEmpty() {
        footer.removeAllViews();
        TextView t = Theme.text(act, "В этом жанре пока ничего не найдено", 14, Theme.COLOR_ON_SURFACE_VARIANT, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Theme.dp(act, 60), 0, 0);
        footer.addView(t, Theme.match());
    }

    private void showError(String msg) {
        footer.removeAllViews();
        TextView t = Theme.text(act, msg == null ? "Ошибка загрузки" : msg, 14, Theme.COLOR_ON_SURFACE_VARIANT, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Theme.dp(act, 16), Theme.dp(act, 50), Theme.dp(act, 16), Theme.dp(act, 8));
        footer.addView(t, Theme.match());
        TextView retry = Theme.text(act, "Повторить", 14, Theme.COLOR_PRIMARY, true);
        retry.setGravity(Gravity.CENTER);
        retry.setPadding(0, Theme.dp(act, 10), 0, 0);
        retry.setContentDescription("Повторить загрузку жанра");
        retry.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { reload(); } });
        footer.addView(retry, Theme.match());
    }
}
