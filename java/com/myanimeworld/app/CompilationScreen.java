package com.myanimeworld.app;

import com.myanimeworld.app.ui.Theme;

import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Pushed screen: a compilation (article-style list of anime with pagination). */
public class CompilationScreen extends BaseScreen {
    private final String urlPath;
    private final String title;
    private ScrollView sv;
    private LinearLayout listBox;
    private LinearLayout footer;
    private final List<Models.Compilation> items = new ArrayList<>();
    private int page = 0;
    private boolean hasNext = true;
    private boolean loading = false;
    private boolean started = false;
    private int seq = 0;

    public CompilationScreen(MainActivity act, String urlPath, String title) {
        super(act);
        this.urlPath = urlPath;
        this.title = title;
    }

    @Override protected View build() {
        LinearLayout root = Theme.linear(act, LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.COLOR_BG);
        root.addView(Theme.topBar(act, title == null || title.isEmpty() ? "Подборка" : title, new View.OnClickListener() {
            @Override public void onClick(View v) { act.onBackPressed(); }
        }, null));
        sv = new ScrollView(act);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = Theme.linear(act, LinearLayout.VERTICAL);
        col.setPadding(Theme.dp(act, 12), Theme.dp(act, 4), Theme.dp(act, 12), Theme.dp(act, 24));
        listBox = Theme.linear(act, LinearLayout.VERTICAL);
        col.addView(listBox, Theme.match());
        footer = Theme.linear(act, LinearLayout.VERTICAL);
        footer.setGravity(Gravity.CENTER);
        col.addView(footer, Theme.match());
        sv.addView(col, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int scrollX, int scrollY, int oldScrollX, int oldScrollY) {
                if (scrollY > oldScrollY && hasNext && !loading) {
                    View child = sv.getChildAt(0);
                    if (child != null && scrollY + sv.getHeight() + Theme.dp(act, 400) >= child.getBottom()) {
                        load(page + 1, false);
                    }
                }
            }
        });
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    @Override public void onShow() {
        if (!started) {
            started = true;
            reload();
        }
    }

    private void reload() {
        seq++;
        items.clear();
        page = 0;
        hasNext = true;
        loading = false;
        listBox.removeAllViews();
        footer.removeAllViews();
        listBox.addView(Theme.loadingView(act, "Загружаем подборку…"));
        load(1, true);
    }

    private void load(final int p, final boolean first) {
        if (loading) return;
        loading = true;
        final int my = seq;
        if (!first) updateFooter(null);
        Repo.compilation(urlPath, p, false, new Repo.Cb<Models.PageResult<Models.Compilation>>() {
            @Override public void ok(Models.PageResult<Models.Compilation> r, boolean stale) {
                if (my != seq) return;
                loading = false;
                page = p;
                hasNext = r.hasNext;
                if (first) {
                    listBox.removeAllViews();
                    if (r.items.isEmpty()) {
                        listBox.addView(Theme.emptyState(act, R.drawable.ic_catalog, "В подборке пока пусто", "Загляните позже"));
                        updateFooter(null);
                        return;
                    }
                }
                items.addAll(r.items);
                for (final Models.Compilation c : r.items) {
                    LinearLayout card = Cards.articleCard(act, c, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (c.url != null && c.url.startsWith("/pages/")) {
                                act.openTitle(c.url, c.title, c.poster, "", "");
                            }
                        }
                    });
                    listBox.addView(card);
                }
                updateFooter(stale ? "Нет сети — показаны сохранённые данные" : null);
            }

            @Override public void fail(final String message) {
                if (my != seq) return;
                loading = false;
                if (first) {
                    listBox.removeAllViews();
                    listBox.addView(Theme.errorState(act, message, new View.OnClickListener() {
                        @Override public void onClick(View v) { reload(); }
                    }));
                } else {
                    footer.removeAllViews();
                    TextView t = Theme.text(act, message + ". Нажмите, чтобы повторить", 13, Theme.COLOR_ON_SURFACE_VARIANT, false);
                    t.setPadding(Theme.dp(act, 12), Theme.dp(act, 12), Theme.dp(act, 12), Theme.dp(act, 12));
                    t.setContentDescription("Повторить загрузку подборки");
                    t.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { load(page + 1, false); }
                    });
                    footer.addView(t);
                }
            }
        });
    }

    private void updateFooter(String note) {
        footer.removeAllViews();
        if (note != null) {
            TextView t = Theme.text(act, note, 11, Theme.COLOR_ON_SURFACE_DISABLED, false);
            footer.addView(t);
        }
        if (loading) {
            LinearLayout row = Theme.linear(act, LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            row.setPadding(0, Theme.dp(act, 12), 0, Theme.dp(act, 12));
            ProgressBar pb = new ProgressBar(act);
            pb.setIndeterminateTintList(ColorStateList.valueOf(Theme.COLOR_PRIMARY));
            row.addView(pb, new LinearLayout.LayoutParams(Theme.dp(act, 22), Theme.dp(act, 22)));
            row.addView(Theme.text(act, "  Загружаем ещё…", 13, Theme.COLOR_ON_SURFACE_VARIANT, false));
            footer.addView(row);
        } else if (hasNext) {
            TextView more = Theme.button(act, "Показать ещё", false, new View.OnClickListener() {
                @Override public void onClick(View v) { load(page + 1, false); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Theme.dp(act, 4);
            footer.addView(more, lp);
        } else if (!items.isEmpty()) {
            TextView t = Theme.text(act, "Это всё", 12, Theme.COLOR_ON_SURFACE_DISABLED, false);
            t.setPadding(0, Theme.dp(act, 12), 0, 0);
            footer.addView(t);
        }
    }
}
