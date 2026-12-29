package com.myanimeworld.app;

import com.myanimeworld.app.ui.Theme;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** Reusable card widgets. */
public final class Cards {
    private Cards() {}

    public static final float POSTER_RATIO = 256f / 178f;

    public static int posterHeight(int widthPx) {
        return Math.round(widthPx * POSTER_RATIO);
    }

    /** Vertical poster card: poster + title (2 lines) + short info. */
    public static LinearLayout animeCard(Context c, Models.Anime a, int widthPx, View.OnClickListener click) {
        LinearLayout card = Theme.linear(c, LinearLayout.VERTICAL);
        card.setLayoutParams(new ViewGroup.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout posterBox = new FrameLayout(c);
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, 14, c));
        iv.setClipToOutline(true);
        posterBox.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageLoader.load(iv, a.poster, widthPx);

        String st = a.status == null ? "" : a.status.trim();
        if (st.equalsIgnoreCase("Ongoing")) {
            TextView badge = Theme.badge(c, "Онгоинг", Theme.COLOR_PRIMARY, Theme.COLOR_ON_PRIMARY);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
            blp.leftMargin = Theme.dp(c, 6);
            blp.topMargin = Theme.dp(c, 6);
            posterBox.addView(badge, blp);
        }
        if (a.source != null && Source.isAlt(a.source)) {
            TextView sb = Theme.badge(c, Source.label(a.source), Theme.COLOR_SOURCE_BADGE, Theme.COLOR_ON_BG);
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
            slp.rightMargin = Theme.dp(c, 6);
            slp.topMargin = Theme.dp(c, 6);
            posterBox.addView(sb, slp);
        }
        card.addView(posterBox, new LinearLayout.LayoutParams(widthPx, posterHeight(widthPx)));

        TextView title = Theme.text(c, a.title == null || a.title.trim().isEmpty() ? "Без названия" : a.title,
                14, Theme.COLOR_ON_BG, true);
        title.setMaxLines(2);
        title.setLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(Theme.dp(c, 1), Theme.dp(c, 7), Theme.dp(c, 1), 0);
        card.addView(title, Theme.match());

        String info = a.shortInfo();
        if (info.isEmpty()) info = a.added == null ? "" : a.added;
        if (info.isEmpty()) info = "Аниме";
        // card info should not include the episode counter alone without status; keep concise
        TextView sub = Theme.text(c, info, 12, Theme.COLOR_ON_SURFACE_VARIANT, false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setPadding(Theme.dp(c, 1), Theme.dp(c, 4), Theme.dp(c, 1), 0);
        card.addView(sub, Theme.match());

        card.setContentDescription(a.title);
        card.setOnClickListener(click);
        return card;
    }

    /**
     * Compact horizontal search result row.
     * Hierarchy: title -> meta info (year/type/status/episodes) -> source, with a
     * small poster thumbnail and a 44dp library action so several results fit on screen.
     */
    public static LinearLayout searchResultRow(Context c, Models.Anime a, String meta,
                                               String sourceLabel, boolean inLibrary,
                                               boolean libraryAvailable,
                                               View.OnClickListener click,
                                               View.OnClickListener libraryClick) {
        LinearLayout row = Theme.linear(c, LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Theme.rippleStroke(Theme.COLOR_SURFACE, Theme.COLOR_DIVIDER,
                1, Theme.RADIUS_MD, c));
        row.setPadding(Theme.dp(c, 10), Theme.dp(c, 10), Theme.dp(c, 4), Theme.dp(c, 10));
        row.setMinimumHeight(Theme.dp(c, 100));

        int thumbW = Theme.dp(c, 58);
        int thumbH = Theme.dp(c, 82);
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, 10, c));
        iv.setClipToOutline(true);
        ImageLoader.load(iv, a.poster, thumbW);
        row.addView(iv, new LinearLayout.LayoutParams(thumbW, thumbH));

        LinearLayout col = Theme.linear(c, LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.leftMargin = Theme.dp(c, 12);
        colLp.rightMargin = Theme.dp(c, 6);
        row.addView(col, colLp);

        TextView title = Theme.text(c, a.title == null || a.title.trim().isEmpty()
                ? "Без названия" : a.title, 15, Theme.COLOR_ON_BG, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(title, Theme.match());

        if (meta != null && !meta.isEmpty()) {
            TextView metaView = Theme.text(c, meta, 12, Theme.COLOR_ON_SURFACE_VARIANT, false);
            metaView.setSingleLine(true);
            metaView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mlp = Theme.match();
            mlp.topMargin = Theme.dp(c, 4);
            col.addView(metaView, mlp);
        }

        if (sourceLabel != null && !sourceLabel.isEmpty()) {
            TextView source = Theme.text(c, sourceLabel, 12, Theme.COLOR_PRIMARY, true);
            source.setSingleLine(true);
            source.setEllipsize(TextUtils.TruncateAt.END);
            source.setMaxWidth(Theme.dp(c, 200));
            source.setPadding(Theme.dp(c, 8), Theme.dp(c, 3), Theme.dp(c, 8), Theme.dp(c, 3));
            source.setBackground(Theme.rounded(Theme.COLOR_PRIMARY_SOFT, Theme.RADIUS_SM, c));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = Theme.dp(c, 7);
            col.addView(source, slp);
        }

        ImageView fav = Theme.icon(c, inLibrary ? com.myanimeworld.app.R.drawable.ic_heart_fill
                        : com.myanimeworld.app.R.drawable.ic_heart,
                inLibrary ? Theme.COLOR_PRIMARY : Theme.COLOR_ON_SURFACE_VARIANT, 22);
        fav.setBackground(Theme.ripple(Theme.COLOR_TRANSPARENT, Theme.RADIUS_CIRCLE, c));
        fav.setPadding(Theme.dp(c, 11), Theme.dp(c, 11), Theme.dp(c, 11), Theme.dp(c, 11));
        fav.setContentDescription(inLibrary ? "В библиотеке" : "В библиотеку");
        boolean enabled = libraryAvailable && !inLibrary;
        fav.setEnabled(enabled);
        fav.setAlpha(!libraryAvailable ? 0.35f : (inLibrary ? 1f : 0.9f));
        if (libraryClick != null) fav.setOnClickListener(libraryClick);
        row.addView(fav, new LinearLayout.LayoutParams(Theme.dp(c, 44), Theme.dp(c, 44)));

        row.setContentDescription(a.title);
        row.setOnClickListener(click);
        return row;
    }

    /**
     * Compact title card for a collection in the same visual language as
     * {@link #searchResultRow}/{@link #scheduleCard}: mini poster (with a neutral
     * placeholder when absent), title, season/year meta line, source pill and a
     * 44dp "remove from collection" action. The whole card opens the title.
     */
    public static LinearLayout collectionTitleRow(Context c, String poster, String title,
                                                  String meta, String sourceLabel,
                                                  View.OnClickListener click,
                                                  View.OnClickListener removeClick) {
        LinearLayout row = Theme.linear(c, LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Theme.rippleStroke(Theme.COLOR_SURFACE, Theme.COLOR_DIVIDER,
                1, Theme.RADIUS_MD, c));
        boolean hasRemove = removeClick != null;
        row.setPadding(Theme.dp(c, 10), Theme.dp(c, 10), Theme.dp(c, hasRemove ? 4 : 10), Theme.dp(c, 10));
        row.setMinimumHeight(Theme.dp(c, 100));

        int thumbW = Theme.dp(c, 58);
        int thumbH = Theme.dp(c, 82);
        FrameLayout posterBox = new FrameLayout(c);
        posterBox.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, 10, c));
        posterBox.setClipToOutline(true);
        ImageView placeholder = Theme.icon(c, R.drawable.ic_tv, Theme.COLOR_ON_SURFACE_DISABLED, 22);
        posterBox.addView(placeholder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        posterBox.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageLoader.load(iv, poster, thumbW);
        row.addView(posterBox, new LinearLayout.LayoutParams(thumbW, thumbH));

        LinearLayout col = Theme.linear(c, LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.leftMargin = Theme.dp(c, 12);
        colLp.rightMargin = Theme.dp(c, 6);
        row.addView(col, colLp);

        String safeTitle = title == null || title.trim().isEmpty() ? "Без названия" : title;
        TextView titleView = Theme.text(c, safeTitle, 15, Theme.COLOR_ON_BG, true);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(titleView, Theme.match());

        if (meta != null && !meta.isEmpty()) {
            TextView metaView = Theme.text(c, meta, 12, Theme.COLOR_ON_SURFACE_VARIANT, false);
            metaView.setSingleLine(true);
            metaView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mlp = Theme.match();
            mlp.topMargin = Theme.dp(c, 4);
            col.addView(metaView, mlp);
        }

        if (sourceLabel != null && !sourceLabel.isEmpty()) {
            TextView source = Theme.text(c, sourceLabel, 12, Theme.COLOR_PRIMARY, true);
            source.setSingleLine(true);
            source.setEllipsize(TextUtils.TruncateAt.END);
            source.setMaxWidth(Theme.dp(c, 140));
            source.setPadding(Theme.dp(c, 8), Theme.dp(c, 3), Theme.dp(c, 8), Theme.dp(c, 3));
            source.setBackground(Theme.rounded(Theme.COLOR_PRIMARY_SOFT, Theme.RADIUS_SM, c));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = Theme.dp(c, 7);
            col.addView(source, slp);
        }

        if (hasRemove) {
            ImageView remove = Theme.icon(c, R.drawable.ic_close,
                    Theme.COLOR_ON_SURFACE_VARIANT, 20);
            remove.setBackground(Theme.ripple(Theme.COLOR_TRANSPARENT, Theme.RADIUS_CIRCLE, c));
            remove.setPadding(Theme.dp(c, 12), Theme.dp(c, 12), Theme.dp(c, 12), Theme.dp(c, 12));
            remove.setContentDescription("Убрать из коллекции");
            remove.setOnClickListener(removeClick);
            row.addView(remove, new LinearLayout.LayoutParams(Theme.dp(c, 44), Theme.dp(c, 44)));
        }

        StringBuilder description = new StringBuilder(safeTitle);
        if (meta != null && !meta.isEmpty()) description.append(", ").append(meta);
        row.setContentDescription(description.toString());
        if (click != null) {
            row.setOnClickListener(click);
            row.setFocusable(true);
        }
        return row;
    }

    /**
     * Compact schedule card in the same visual language as {@link #searchResultRow}:
     * mini poster (with a neutral placeholder when absent), title, one-line
     * episode/date meta, source and status pills, plus a 44dp play action when the
     * episode can be opened directly. The whole card opens the title.
     */
    public static LinearLayout scheduleCard(Context c, String poster, String title,
                                            String meta, String sourceLabel,
                                            String statusLabel, int statusColor,
                                            boolean canOpenTitle, boolean canOpenEpisode,
                                            View.OnClickListener click,
                                            View.OnClickListener episodeClick) {
        LinearLayout row = Theme.linear(c, LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Theme.rippleStroke(Theme.COLOR_SURFACE, Theme.COLOR_DIVIDER,
                1, Theme.RADIUS_MD, c));
        boolean hasTrailing = canOpenEpisode || canOpenTitle;
        row.setPadding(Theme.dp(c, 10), Theme.dp(c, 10), Theme.dp(c, hasTrailing ? 4 : 10), Theme.dp(c, 10));
        row.setMinimumHeight(Theme.dp(c, 100));

        int thumbW = Theme.dp(c, 58);
        int thumbH = Theme.dp(c, 82);
        FrameLayout posterBox = new FrameLayout(c);
        posterBox.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, 10, c));
        posterBox.setClipToOutline(true);
        ImageView placeholder = Theme.icon(c, R.drawable.ic_tv, Theme.COLOR_ON_SURFACE_DISABLED, 22);
        posterBox.addView(placeholder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        posterBox.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageLoader.load(iv, poster, thumbW);
        row.addView(posterBox, new LinearLayout.LayoutParams(thumbW, thumbH));

        LinearLayout col = Theme.linear(c, LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.leftMargin = Theme.dp(c, 12);
        colLp.rightMargin = Theme.dp(c, 6);
        row.addView(col, colLp);

        String safeTitle = title == null || title.trim().isEmpty() ? "Без названия" : title;
        TextView titleView = Theme.text(c, safeTitle, 15, Theme.COLOR_ON_BG, true);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(titleView, Theme.match());

        if (meta != null && !meta.isEmpty()) {
            TextView metaView = Theme.text(c, meta, 12, Theme.COLOR_ON_SURFACE_VARIANT, false);
            metaView.setSingleLine(true);
            metaView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mlp = Theme.match();
            mlp.topMargin = Theme.dp(c, 4);
            col.addView(metaView, mlp);
        }

        LinearLayout pills = Theme.linear(c, LinearLayout.HORIZONTAL);
        pills.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams pillsLp = Theme.match();
        pillsLp.topMargin = Theme.dp(c, 7);
        col.addView(pills, pillsLp);

        if (sourceLabel != null && !sourceLabel.isEmpty()) {
            TextView source = Theme.text(c, sourceLabel, 12, Theme.COLOR_PRIMARY, true);
            source.setSingleLine(true);
            source.setEllipsize(TextUtils.TruncateAt.END);
            source.setMaxWidth(Theme.dp(c, 140));
            source.setPadding(Theme.dp(c, 8), Theme.dp(c, 3), Theme.dp(c, 8), Theme.dp(c, 3));
            source.setBackground(Theme.rounded(Theme.COLOR_PRIMARY_SOFT, Theme.RADIUS_SM, c));
            pills.addView(source, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        if (statusLabel != null && !statusLabel.isEmpty()) {
            TextView badge = Theme.badge(c, statusLabel, Theme.COLOR_SURFACE_2, statusColor);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (pills.getChildCount() > 0) blp.leftMargin = Theme.dp(c, 6);
            pills.addView(badge, blp);
        }

        if (canOpenEpisode) {
            ImageView play = Theme.icon(c, R.drawable.ic_play, Theme.COLOR_ON_PRIMARY, 20);
            play.setBackground(Theme.ripple(Theme.COLOR_PRIMARY, Theme.RADIUS_CIRCLE, c));
            play.setPadding(Theme.dp(c, 12), Theme.dp(c, 12), Theme.dp(c, 12), Theme.dp(c, 12));
            play.setContentDescription("Смотреть серию");
            if (episodeClick != null) play.setOnClickListener(episodeClick);
            row.addView(play, new LinearLayout.LayoutParams(Theme.dp(c, 44), Theme.dp(c, 44)));
        } else if (canOpenTitle) {
            ImageView chevron = Theme.icon(c, R.drawable.ic_chevron_right,
                    Theme.COLOR_ON_SURFACE_VARIANT, 22);
            row.addView(chevron, new LinearLayout.LayoutParams(Theme.dp(c, 44), Theme.dp(c, 44)));
        }

        StringBuilder description = new StringBuilder(safeTitle);
        if (meta != null && !meta.isEmpty()) {
            description.append(", ").append(meta);
        }
        if (statusLabel != null && !statusLabel.isEmpty()) {
            description.append(", ").append(statusLabel);
        }
        row.setContentDescription(description.toString());
        if (canOpenTitle && click != null) row.setOnClickListener(click);
        return row;
    }

    /**
     * Fill a vertical container with a grid of anime cards.
     * Returns the number of rows added.
     */
    public static void fillGrid(Context c, LinearLayout container, List<Models.Anime> items, int columns,
                                int sidePadDp, int gapDp, final OnAnimeClick onClick) {
        if (items == null || items.isEmpty()) return;
        int side = Theme.dp(c, sidePadDp);
        int gap = Theme.dp(c, gapDp);
        int cellW = (Theme.screenW(c) - side * 2 - gap * columns) / columns;
        if (cellW < Theme.dp(c, 70)) cellW = Theme.dp(c, 70);
        int n = items.size();
        for (int start = 0; start < n; start += columns) {
            LinearLayout row = Theme.linear(c, LinearLayout.HORIZONTAL);
            row.setLayoutParams(Theme.match());
            row.setPadding(side, 0, side, 0);
            for (int col = 0; col < columns; col++) {
                int idx = start + col;
                LinearLayout cell = Theme.linear(c, LinearLayout.VERTICAL);
                cell.setPadding(gap / 2, 0, gap / 2, Theme.dp(c, 14));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                row.addView(cell, clp);
                if (idx < n) {
                    final Models.Anime a = items.get(idx);
                    LinearLayout card = animeCard(c, a, cellW, new View.OnClickListener() {
                        @Override public void onClick(View v) { onClick.onClick(a); }
                    });
                    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    card.setLayoutParams(p);
                    card.getLayoutParams().width = ViewGroup.LayoutParams.MATCH_PARENT;
                    cell.addView(card);
                    // re-fit the poster width to the real cell width
                    fixPosterWidth(c, card, cellW);
                }
            }
            container.addView(row);
        }
    }

    /** After adding to a weighted cell, make poster width MATCH_PARENT while keeping aspect height. */
    private static void fixPosterWidth(Context c, LinearLayout card, int cellW) {
        if (card.getChildCount() == 0) return;
        View posterBox = card.getChildAt(0);
        ViewGroup.LayoutParams lp = posterBox.getLayoutParams();
        lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
        lp.height = posterHeight(cellW);
        posterBox.setLayoutParams(lp);
        if (posterBox instanceof FrameLayout) {
            View img = ((FrameLayout) posterBox).getChildAt(0);
            if (img != null) {
                ViewGroup.LayoutParams ilp = img.getLayoutParams();
                ilp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                ilp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                img.setLayoutParams(ilp);
            }
        }
    }

    public interface OnAnimeClick {
        void onClick(Models.Anime a);
    }

    /** Horizontal carousel card (Home "Советуем посмотреть"). */
    public static LinearLayout carouselAnimeCard(Context c, Models.Anime a, int widthPx, View.OnClickListener click) {
        return animeCard(c, a, widthPx, click);
    }

    /** Wide compilation tile with 16:9 picture. */
    public static LinearLayout compilationTile(Context c, Models.Compilation comp, int widthDp, View.OnClickListener click) {
        int w = Theme.dp(c, widthDp);
        int imgH = w * 9 / 16;
        LinearLayout card = Theme.linear(c, LinearLayout.VERTICAL);
        FrameLayout box = new FrameLayout(c);
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, 16, c));
        iv.setClipToOutline(true);
        box.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageLoader.load(iv, comp.poster, w);
        box.addView(new View(c), new FrameLayout.LayoutParams(1, 1));
        card.addView(box, new LinearLayout.LayoutParams(w, imgH));
        // dark bottom gradient for readability
        View grad = new View(c);
        grad.setBackground(Theme.gradient(Theme.COLOR_TRANSPARENT, Theme.COLOR_GRADIENT_SCRIM, 16, c));
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(c, 56), Gravity.BOTTOM);
        box.addView(grad, glp);
        TextView t = Theme.text(c, comp.title, 15, Theme.COLOR_ON_BG, true);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        tlp.leftMargin = Theme.dp(c, 10);
        tlp.rightMargin = Theme.dp(c, 10);
        tlp.bottomMargin = Theme.dp(c, 8);
        box.addView(t, tlp);
        card.setContentDescription(comp.title);
        card.setOnClickListener(click);
        return card;
    }

    /** Horizontal article card for ongoings / compilations. */
    public static LinearLayout articleCard(Context c, Models.Compilation comp, View.OnClickListener click) {
        LinearLayout card = Theme.linear(c, LinearLayout.HORIZONTAL);
        card.setBackground(Theme.ripple(Theme.COLOR_SURFACE, 18, c));
        card.setPadding(Theme.dp(c, 10), Theme.dp(c, 10), Theme.dp(c, 10), Theme.dp(c, 10));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = Theme.dp(c, 10);
        card.setLayoutParams(clp);

        int pw = Theme.dp(c, 94);
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(Theme.rounded(Theme.COLOR_SURFACE_2, 12, c));
        iv.setClipToOutline(true);
        ImageLoader.load(iv, comp.poster, pw);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(pw, posterHeight(pw));
        card.addView(iv, plp);

        LinearLayout col = Theme.linear(c, LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.leftMargin = Theme.dp(c, 12);
        card.addView(col, colLp);

        TextView t = Theme.text(c, comp.title, 17, Theme.COLOR_ON_BG, true);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(t, Theme.match());
        if (comp.desc != null && !comp.desc.isEmpty()) {
            TextView d = Theme.text(c, comp.desc, 14, Theme.COLOR_ON_SURFACE_VARIANT, false);
            d.setMaxLines(5);
            d.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams dlp = Theme.match();
            dlp.topMargin = Theme.dp(c, 6);
            col.addView(d, dlp);
        }
        card.setContentDescription(comp.title);
        card.setOnClickListener(click);
        return card;
    }

    /** Small 3-column tile used inside GridLayout-like flows; not used directly. */
    public static TextView metaChip(Context c, String key, String value) {
        TextView t = Theme.text(c, key + ": " + value, 12, Theme.COLOR_ON_SURFACE_VARIANT, false);
        t.setPadding(0, Theme.dp(c, 2), 0, Theme.dp(c, 2));
        return t;
    }
}
