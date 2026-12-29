package com.myanimeworld.app;

import com.myanimeworld.app.ui.Theme;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Compatibility facade for the original UI toolkit.
 * Visual tokens and factories live in {@link Theme}; non-visual helpers stay here.
 */
public final class Ui {
    private Ui() {}

    // Mirrored from Theme so legacy references stay in sync after a theme switch.
    public static int BG = Theme.COLOR_BG;
    public static int SURFACE = Theme.COLOR_SURFACE;
    public static int SURFACE2 = Theme.COLOR_SURFACE_2;
    public static int SURFACE3 = Theme.COLOR_SURFACE_3;
    public static int ACCENT = Theme.COLOR_PRIMARY;
    public static int ACCENT_DEEP = Theme.COLOR_PRIMARY_DEEP;
    public static int ACCENT_SOFT = Theme.COLOR_PRIMARY_SOFT;
    public static int PINK = Theme.COLOR_SECONDARY;
    public static int TEXT = Theme.COLOR_ON_BG;
    public static int MUTED = Theme.COLOR_ON_SURFACE_VARIANT;
    public static int DIM = Theme.COLOR_ON_SURFACE_DISABLED;
    public static int GREEN = Theme.COLOR_SUCCESS;
    public static int RED = Theme.COLOR_ERROR;
    public static int NAV = Theme.COLOR_NAV;
    public static int DIVIDER = Theme.COLOR_DIVIDER;
    public static int RIPPLE = Theme.COLOR_RIPPLE;

    /** Refreshes legacy color aliases after Theme switches between dark and winter palettes. */
    public static void syncThemeColors() {
        BG = Theme.COLOR_BG;
        SURFACE = Theme.COLOR_SURFACE;
        SURFACE2 = Theme.COLOR_SURFACE_2;
        SURFACE3 = Theme.COLOR_SURFACE_3;
        ACCENT = Theme.COLOR_PRIMARY;
        ACCENT_DEEP = Theme.COLOR_PRIMARY_DEEP;
        ACCENT_SOFT = Theme.COLOR_PRIMARY_SOFT;
        PINK = Theme.COLOR_SECONDARY;
        TEXT = Theme.COLOR_ON_BG;
        MUTED = Theme.COLOR_ON_SURFACE_VARIANT;
        DIM = Theme.COLOR_ON_SURFACE_DISABLED;
        GREEN = Theme.COLOR_SUCCESS;
        RED = Theme.COLOR_ERROR;
        NAV = Theme.COLOR_NAV;
        DIVIDER = Theme.COLOR_DIVIDER;
        RIPPLE = Theme.COLOR_RIPPLE;
    }

    public static int dp(Context c, float v) { return Theme.dp(c, v); }
    public static int screenW(Context c) { return Theme.screenW(c); }
    public static int screenH(Context c) { return Theme.screenH(c); }

    public static GradientDrawable round(int color, float radiusDp, Context c) {
        return Theme.rounded(color, radiusDp, c);
    }

    public static GradientDrawable roundStroke(int fill, int stroke, float strokeDp, float radiusDp, Context c) {
        return Theme.roundedStroke(fill, stroke, strokeDp, radiusDp, c);
    }

    public static Drawable ripple(int color, float radiusDp, Context c) {
        return Theme.ripple(color, radiusDp, c);
    }

    public static Drawable rippleStroke(int fill, int stroke, float strokeDp, float radiusDp, Context c) {
        return Theme.rippleStroke(fill, stroke, strokeDp, radiusDp, c);
    }

    public static GradientDrawable gradient(int top, int bottom, float radiusDp, Context c) {
        return Theme.gradient(top, bottom, radiusDp, c);
    }

    public static GradientDrawable gradientH(int left, int right, float radiusDp, Context c) {
        return Theme.gradientH(left, right, radiusDp, c);
    }

    public static LinearLayout linear(Context c, int orientation) { return Theme.linear(c, orientation); }
    public static LinearLayout.LayoutParams lp(int w, int h) { return Theme.lp(w, h); }
    public static LinearLayout.LayoutParams lp(int w, int h, float weight) { return Theme.lp(w, h, weight); }
    public static LinearLayout.LayoutParams match() { return Theme.match(); }
    public static LinearLayout.LayoutParams matchWeight(float weight) { return Theme.matchWeight(weight); }
    public static FrameLayout.LayoutParams flp(int w, int h, int gravity) { return Theme.flp(w, h, gravity); }

    public static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        return Theme.text(c, s, sp, color, bold);
    }

    public static TextView title(Context c, CharSequence s, float sp) { return Theme.title(c, s, sp); }

    public static ImageView icon(Context c, int res, int tint, int sizeDp) {
        return Theme.icon(c, res, tint, sizeDp);
    }

    public static ImageButtonHolder iconButton(Context c, int res, int tint, int sizeDp, View.OnClickListener click) {
        return new ImageButtonHolder(Theme.iconButton(c, res, tint, sizeDp, click));
    }

    /** Tiny wrapper so callers can pass an ImageView as a button. */
    public static class ImageButtonHolder {
        public final ImageView view;
        ImageButtonHolder(ImageView v) { view = v; }
    }

    public static TextView chip(Context c, String label, boolean selected) {
        return Theme.chip(c, label, selected);
    }

    public static TextView button(Context c, String label, boolean primary, View.OnClickListener click) {
        return Theme.button(c, label, primary, click);
    }

    public static TextView smallChip(Context c, String label, int fill, int textColor) {
        return Theme.badge(c, label, fill, textColor);
    }

    public static View space(Context c, float hDp) { return Theme.vSpace(c, hDp); }
    public static View hSpace(Context c, float wDp) { return Theme.hSpace(c, wDp); }
    public static View divider(Context c) { return Theme.divider(c); }

    /** Open an external http(s) link in the system browser. Returns false if no handler. */
    public static boolean openUrl(Activity a, String url) {
        if (a == null || url == null || url.isEmpty()) return false;
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static void toast(Context c, String msg) {
        Toast.makeText(c, msg, Toast.LENGTH_SHORT).show();
    }

    /** Top app bar for pushed screens: back arrow + title + optional right view. */
    public static LinearLayout topBar(Activity a, String titleText, View.OnClickListener onBack, View right) {
        return Theme.topBar(a, titleText, onBack, right);
    }

    public static View.OnClickListener finish(final Activity a) {
        return new View.OnClickListener() {
            @Override public void onClick(View v) { a.finish(); }
        };
    }

    public static void confirm(Activity a, String titleText, String message, String positive, final Runnable onYes) {
        Theme.dialogBuilder(a)
                .setTitle(titleText)
                .setView(dialogMessage(a, message))
                .setNegativeButton("Отмена", null)
                .setPositiveButton(positive, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { onYes.run(); }
                })
                .show();
    }

    public static void infoDialog(Activity a, String titleText, String message) {
        Theme.dialogBuilder(a)
                .setTitle(titleText)
                .setView(dialogMessage(a, message))
                .setPositiveButton("Понятно", null)
                .show();
    }

    /** Dialog body with comfortable padding and line spacing instead of the dense system message. */
    private static View dialogMessage(Context c, String message) {
        LinearLayout box = Theme.dialogContent(c);
        TextView t = Theme.text(c, message == null ? "" : message, Theme.TEXT_BODY_LARGE,
                Theme.COLOR_ON_SURFACE, false);
        t.setLineSpacing(Theme.dp(c, 3), 1.2f);
        box.addView(t, Theme.match());
        return box;
    }

    public static EditText editText(Context c, String hint) { return Theme.editText(c, hint); }
    public static LinearLayout loadingView(Context c, String label) { return Theme.loadingView(c, label); }
    public static LinearLayout loadingView(Context c, String label, boolean branded) {
        return Theme.loadingView(c, label, branded);
    }
    public static LinearLayout emptyView(Context c, int iconRes, String titleText, String hint) {
        return Theme.emptyState(c, iconRes, titleText, hint);
    }
    public static LinearLayout errorView(Context c, String message, View.OnClickListener retry) {
        return Theme.errorState(c, message, retry);
    }
    public static LinearLayout sectionHeader(Context c, String titleText, String action, View.OnClickListener onAction) {
        return Theme.sectionHeader(c, titleText, action, onAction);
    }

    public static String formatTime(long ms) {
        if (ms < 0) ms = 0;
        long totalSec = ms / 1000;
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        long s = totalSec % 60;
        if (h > 0) return String.format("%d:%02d:%02d", h, m, s);
        return String.format("%02d:%02d", m, s);
    }
}
