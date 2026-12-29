package com.myanimeworld.app.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * AniWorld Design System — Stage IX.
 *
 * Single source of truth for colors, typography, spacing, shapes and
 * common component factories. All values are derived from the existing
 * dark-purple theme already used in Ui.java, so visuals stay identical.
 *
 * Usage: reference Theme.* tokens instead of hardcoded Ui.* constants
 * when building or redesigning screens.
 */
public final class Theme {
    private Theme() {}

    // ================================================================== COLOR

    /** Window / screen background (deepest layer). */
    public static int COLOR_BG = 0xFF141018;
    /** Primary surface (cards, sheets). */
    public static int COLOR_SURFACE = 0xFF1E1828;
    /** Secondary surface (raised cards, inputs). */
    public static int COLOR_SURFACE_2 = 0xFF282134;
    /** Tertiary surface (chips, pressed states). */
    public static int COLOR_SURFACE_3 = 0xFF332A42;
    /** Navigation bar background. */
    public static int COLOR_NAV = 0xFF191320;

    /** Primary accent (purple). */
    public static int COLOR_PRIMARY = 0xFFA86DFF;
    /** Darker accent for gradients / pressed. */
    public static int COLOR_PRIMARY_DEEP = 0xFF7C4DDB;
    /** Lighter accent for gradients. */
    public static int COLOR_PRIMARY_LIGHT = 0xFF8C55F0;
    /** 20% accent for soft highlights. */
    public static int COLOR_PRIMARY_SOFT = 0x33A86DFF;
    /** Accent-pink secondary (badges, highlights). */
    public static int COLOR_SECONDARY = 0xFFFF7EB6;

    /** Primary text (near-white). */
    public static int COLOR_ON_BG = 0xFFF6F2FB;
    /** Secondary / muted text. */
    public static int COLOR_ON_SURFACE_VARIANT = 0xFFB6AEC8;
    /** Tertiary / disabled text. */
    public static int COLOR_ON_SURFACE_DISABLED = 0xFF948BA8;
    /** Text on accent (dark, for contrast on purple). */
    public static int COLOR_ON_PRIMARY = 0xFF140E1E;

    /** Success green. */
    public static int COLOR_SUCCESS = 0xFF4CD98B;
    /** Error red. */
    public static int COLOR_ERROR = 0xFFFF5C7A;
    /** Error stroke for outlined dangerous actions and notice cards. */
    public static int COLOR_ERROR_STROKE = 0x66FF5C7A;
    /** Divider line. */
    public static int COLOR_DIVIDER = 0xFF2F273B;
    /** Ripple overlay (white 20%). */
    public static int COLOR_RIPPLE = 0x33FFFFFF;
    /** Primary text on a surface. */
    public static int COLOR_ON_SURFACE = 0xFFD9D2E8;
    /** Informational accent. */
    public static int COLOR_INFO = 0xFF6FB7FF;
    /** Warning text and stroke. */
    public static int COLOR_WARNING = 0xFFF5A623;
    public static int COLOR_WARNING_STROKE = 0x66F5A623;
    /** Source badge background. */
    public static int COLOR_SOURCE_BADGE = 0xCC1A1524;
    /** Scrim used below card titles. */
    public static int COLOR_GRADIENT_SCRIM = 0xCC0B0810;
    /** Branded loading logo background. */
    public static int COLOR_LOGO_BACKGROUND = 0xFF25143D;
    /** Transparent color for ripple masks. */
    public static int COLOR_TRANSPARENT = 0x00000000;
    /** Strong ripple overlay. */
    public static int COLOR_RIPPLE_STRONG = 0x44FFFFFF;
    /** Pure white for icon tint. */
    public static int COLOR_WHITE = 0xFFFFFFFF;
    /** Secondary accent translucent fill and stroke. */
    public static int COLOR_SECONDARY_SOFT = 0x22FF7EB6;
    public static int COLOR_SECONDARY_STROKE = 0x66FF7EB6;
    /** Primary accent translucent fill. */
    public static int COLOR_PRIMARY_GHOST = 0x22A66BFF;
    /** Chart accent colors and soft value text. */
    public static int COLOR_CHART_WARM = 0xFFFFC46B;
    public static int COLOR_CHART_PURPLE = 0xFFB39DDB;
    public static int COLOR_TEXT_SOFT = 0xFFF4F0FA;
    /** Additional semantic colors used by legacy screens and player overlays. */
    public static int COLOR_RGB_MASK = 0x00FFFFFF;
    public static int COLOR_BLACK = 0xFF000000;
    public static int COLOR_BLACK_LOW = 0x22000000;
    public static int COLOR_BLACK_20 = 0x33000000;
    public static int COLOR_BLACK_MEDIUM = 0x55000000;
    public static int COLOR_BLACK_50 = 0x88000000;
    public static int COLOR_BLACK_60 = 0x99000000;
    public static int COLOR_BLACK_70 = 0xAA000000;
    public static int COLOR_BLACK_80 = 0xCC000000;
    public static int COLOR_BLACK_85 = 0xD9000000;
    public static int COLOR_BLACK_90 = 0xE6000000;
    public static int COLOR_WHITE_LOW = 0x22FFFFFF;
    public static int COLOR_WHITE_STROKE = 0x55FFFFFF;
    public static int COLOR_WHITE_40 = 0x66FFFFFF;
    public static int COLOR_PRIMARY_OVERLAY = 0x22A86DFF;
    public static int COLOR_PRIMARY_STROKE = 0x55A86DFF;
    public static int COLOR_PRIMARY_STROKE_STRONG = 0x66A86DFF;
    public static int COLOR_PRIMARY_TRACK = 0x66A66BFF;
    public static int COLOR_UPDATE_WARNING = 0xFFFFD27A;
    public static int COLOR_UPDATE_SUCCESS_SOFT = 0x33FFB34D;
    public static int COLOR_UPDATE_SUCCESS_STROKE = 0x88FFB34D;
    public static int COLOR_SWITCH_THUMB = 0xFFC9C2D8;
    public static int COLOR_STATUS_PLANNED = 0xFF5BA8FF;
    public static int COLOR_STATUS_ON_HOLD = 0xFFFFB454;
    public static int COLOR_RATING_BADGE = 0xCC1A1426;
    public static int COLOR_PLAYER_NEXT_OVERLAY = 0xDD1A1524;
    public static int COLOR_PLAYER_ERROR_OVERLAY = 0xF20B0810;
    /** Splash overlay logo tile gradient endpoints (mode-aware). */
    public static int COLOR_LOGO_TOP = 0xFF4B238A;
    public static int COLOR_LOGO_BOTTOM = 0xFF120D1D;
    /** Splash overlay radial halo behind the lockup (mode-aware). */
    public static int COLOR_SPLASH_HALO_CENTER = 0x99120E1B;
    public static int COLOR_SPLASH_HALO_MID = 0x52120E1B;
    public static int COLOR_SPLASH_HALO_EDGE = 0x00120E1B;

    // ================================================================== THEME MODE

    private static final String UI_PREFS = "maw_ui_prefs";
    private static final String KEY_WINTER = "winter_theme";
    private static volatile boolean winterMode = false;
    private static volatile boolean initialized = false;

    /**
     * Loads the persisted theme mode once. Dark is the default; any storage
     * problem safely falls back to it. Safe to call from Application/Activity.
     */
    public static synchronized void init(Context c) {
        if (initialized) return;
        boolean winter = false;
        if (c != null) {
            try {
                winter = c.getApplicationContext()
                        .getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                        .getBoolean(KEY_WINTER, false);
            } catch (Throwable ignored) { /* fall back to dark */ }
        }
        winterMode = winter;
        applyPalette(winter);
        initialized = true;
    }

    /**
     * Switches between the base dark theme and the winter theme (cold blue,
     * white and silver palette). Callers should rebuild visible screens after
     * this call; MainActivity.applyThemeChange() does that for the app.
     */
    public static synchronized void setWinterMode(boolean winter) {
        winterMode = winter;
        applyPalette(winter);
    }

    /** Convenience overload that also persists the chosen mode. */
    public static synchronized void setWinterMode(Context c, boolean winter) {
        winterMode = winter;
        initialized = true;
        applyPalette(winter);
        if (c != null) {
            try {
                c.getApplicationContext()
                        .getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                        .edit().putBoolean(KEY_WINTER, winter).apply();
            } catch (Throwable ignored) { /* keep in-memory mode */ }
        }
    }

    /** True when the winter (cold blue/silver) palette is active. */
    public static boolean isWinterMode() {
        return winterMode;
    }

    /** Short Russian name of the active mode for settings UI. */
    public static String modeLabelRu() {
        return winterMode ? "Зимняя" : "Тёмная";
    }

    private static void applyPalette(boolean winter) {
        if (winter) {
            COLOR_BG = 0xFF0A1522;
            COLOR_SURFACE = 0xFF122235;
            COLOR_SURFACE_2 = 0xFF1A3048;
            COLOR_SURFACE_3 = 0xFF24425F;
            COLOR_NAV = 0xFF0D1B2B;
            COLOR_PRIMARY = 0xFF7CC8FF;
            COLOR_PRIMARY_DEEP = 0xFF4E9EDB;
            COLOR_PRIMARY_LIGHT = 0xFFA6DBFF;
            COLOR_PRIMARY_SOFT = 0x337CC8FF;
            COLOR_SECONDARY = 0xFFB9DEFF;
            COLOR_ON_BG = 0xFFF3FAFF;
            COLOR_ON_SURFACE_VARIANT = 0xFFB7D0E6;
            COLOR_ON_SURFACE_DISABLED = 0xFF8CA8C2;
            COLOR_ON_PRIMARY = 0xFF07131F;
            COLOR_SUCCESS = 0xFF5AD8C2;
            COLOR_ERROR = 0xFFFF6B81;
            COLOR_ERROR_STROKE = 0x66FF6B81;
            COLOR_DIVIDER = 0xFF263F59;
            COLOR_RIPPLE = 0x33E6F4FF;
            COLOR_ON_SURFACE = 0xFFD5E6F5;
            COLOR_INFO = 0xFF8FD4FF;
            COLOR_WARNING = 0xFFFFD27A;
            COLOR_WARNING_STROKE = 0x66FFD27A;
            COLOR_SOURCE_BADGE = 0xCC0E1B2B;
            COLOR_GRADIENT_SCRIM = 0xCC07111C;
            COLOR_LOGO_BACKGROUND = 0xFF102B46;
            COLOR_RIPPLE_STRONG = 0x44EAF6FF;
            COLOR_SECONDARY_SOFT = 0x22B9DEFF;
            COLOR_SECONDARY_STROKE = 0x66B9DEFF;
            COLOR_PRIMARY_GHOST = 0x227CC8FF;
            COLOR_CHART_WARM = 0xFFFFD08A;
            COLOR_CHART_PURPLE = 0xFFA8C8EA;
            COLOR_TEXT_SOFT = 0xFFEAF5FF;
            COLOR_PRIMARY_OVERLAY = 0x227CC8FF;
            COLOR_PRIMARY_STROKE = 0x557CC8FF;
            COLOR_PRIMARY_STROKE_STRONG = 0x667CC8FF;
            COLOR_PRIMARY_TRACK = 0x667CC8FF;
            COLOR_UPDATE_WARNING = 0xFFFFE0A3;
            COLOR_UPDATE_SUCCESS_SOFT = 0x338FD4FF;
            COLOR_UPDATE_SUCCESS_STROKE = 0x888FD4FF;
            COLOR_SWITCH_THUMB = 0xFFDCEAF7;
            COLOR_STATUS_PLANNED = 0xFF9FA8FF;
            COLOR_STATUS_ON_HOLD = 0xFFFFC46B;
            COLOR_RATING_BADGE = 0xCC0C1A2A;
            COLOR_PLAYER_NEXT_OVERLAY = 0xDD101E2D;
            COLOR_PLAYER_ERROR_OVERLAY = 0xF2081018;
            COLOR_LOGO_TOP = 0xFF1F5C8F;
            COLOR_LOGO_BOTTOM = 0xFF07111E;
            COLOR_SPLASH_HALO_CENTER = 0x9910243A;
            COLOR_SPLASH_HALO_MID = 0x5210243A;
            COLOR_SPLASH_HALO_EDGE = 0x0010243A;
        } else {
            COLOR_BG = 0xFF141018;
            COLOR_SURFACE = 0xFF1E1828;
            COLOR_SURFACE_2 = 0xFF282134;
            COLOR_SURFACE_3 = 0xFF332A42;
            COLOR_NAV = 0xFF191320;
            COLOR_PRIMARY = 0xFFA86DFF;
            COLOR_PRIMARY_DEEP = 0xFF7C4DDB;
            COLOR_PRIMARY_LIGHT = 0xFF8C55F0;
            COLOR_PRIMARY_SOFT = 0x33A86DFF;
            COLOR_SECONDARY = 0xFFFF7EB6;
            COLOR_ON_BG = 0xFFF6F2FB;
            COLOR_ON_SURFACE_VARIANT = 0xFFB6AEC8;
            COLOR_ON_SURFACE_DISABLED = 0xFF948BA8;
            COLOR_ON_PRIMARY = 0xFF140E1E;
            COLOR_SUCCESS = 0xFF4CD98B;
            COLOR_ERROR = 0xFFFF5C7A;
            COLOR_ERROR_STROKE = 0x66FF5C7A;
            COLOR_DIVIDER = 0xFF2F273B;
            COLOR_RIPPLE = 0x33FFFFFF;
            COLOR_ON_SURFACE = 0xFFD9D2E8;
            COLOR_INFO = 0xFF6FB7FF;
            COLOR_WARNING = 0xFFF5A623;
            COLOR_WARNING_STROKE = 0x66F5A623;
            COLOR_SOURCE_BADGE = 0xCC1A1524;
            COLOR_GRADIENT_SCRIM = 0xCC0B0810;
            COLOR_LOGO_BACKGROUND = 0xFF25143D;
            COLOR_RIPPLE_STRONG = 0x44FFFFFF;
            COLOR_SECONDARY_SOFT = 0x22FF7EB6;
            COLOR_SECONDARY_STROKE = 0x66FF7EB6;
            COLOR_PRIMARY_GHOST = 0x22A66BFF;
            COLOR_CHART_WARM = 0xFFFFC46B;
            COLOR_CHART_PURPLE = 0xFFB39DDB;
            COLOR_TEXT_SOFT = 0xFFF4F0FA;
            COLOR_PRIMARY_OVERLAY = 0x22A86DFF;
            COLOR_PRIMARY_STROKE = 0x55A86DFF;
            COLOR_PRIMARY_STROKE_STRONG = 0x66A86DFF;
            COLOR_PRIMARY_TRACK = 0x66A66BFF;
            COLOR_UPDATE_WARNING = 0xFFFFD27A;
            COLOR_UPDATE_SUCCESS_SOFT = 0x33FFB34D;
            COLOR_UPDATE_SUCCESS_STROKE = 0x88FFB34D;
            COLOR_SWITCH_THUMB = 0xFFC9C2D8;
            COLOR_STATUS_PLANNED = 0xFF5BA8FF;
            COLOR_STATUS_ON_HOLD = 0xFFFFB454;
            COLOR_RATING_BADGE = 0xCC1A1426;
            COLOR_PLAYER_NEXT_OVERLAY = 0xDD1A1524;
            COLOR_PLAYER_ERROR_OVERLAY = 0xF20B0810;
            COLOR_LOGO_TOP = 0xFF4B238A;
            COLOR_LOGO_BOTTOM = 0xFF120D1D;
            COLOR_SPLASH_HALO_CENTER = 0x99120E1B;
            COLOR_SPLASH_HALO_MID = 0x52120E1B;
            COLOR_SPLASH_HALO_EDGE = 0x00120E1B;
        }
        com.myanimeworld.app.Ui.syncThemeColors();
    }

    // ================================================================== TYPOGRAPHY

    /** Display / hero titles (32sp bold). */
    public static final float TEXT_DISPLAY = 32f;
    /** Headline (24sp bold). */
    public static final float TEXT_HEADLINE = 24f;
    /** Extra-large title (26sp bold). */
    public static final float TEXT_TITLE_EXTRA_LARGE = 26f;
    /** Title large (20sp bold). */
    public static final float TEXT_TITLE_LARGE = 20f;
    /** Title medium (18sp bold) — app bar titles. */
    public static final float TEXT_TITLE_MEDIUM = 18f;
    /** Title small (16sp medium). */
    public static final float TEXT_TITLE_SMALL = 16f;
    /** Body large (15sp regular). */
    public static final float TEXT_BODY_LARGE = 15f;
    /** Body medium (14sp regular). */
    public static final float TEXT_BODY = 14f;
    /** Body small (13sp regular). */
    public static final float TEXT_BODY_SMALL = 13f;
    /** Label (13sp medium). */
    public static final float TEXT_LABEL = 13f;
    /** Caption (12sp regular). */
    public static final float TEXT_CAPTION = 12f;

    /** Font family for bold titles. */
    public static final String FONT_BOLD = "sans-serif";
    /** Font family for medium text. */
    public static final String FONT_MEDIUM = "sans-serif-medium";
    /** Font family for regular text. */
    public static final String FONT_REGULAR = "sans-serif";

    // ================================================================== SPACING

    /** 4dp — tiny gaps. */
    public static final float SPACING_XS = 4f;
    /** 8dp — small gaps. */
    public static final float SPACING_SM = 8f;
    /** 12dp — medium gaps. */
    public static final float SPACING_MD = 12f;
    /** 16dp — standard screen padding. */
    public static final float SPACING_LG = 16f;
    /** 24dp — section spacing. */
    public static final float SPACING_XL = 24f;
    /** 32dp — large section spacing. */
    public static final float SPACING_XXL = 32f;

    // ================================================================== SHAPE

    /** 8dp corner radius — small chips, badges. */
    public static final float RADIUS_SM = 8f;
    /** 12dp corner radius — inputs, small cards. */
    public static final float RADIUS_MD = 12f;
    /** 14dp corner radius — buttons, chips. */
    public static final float RADIUS_BTN = 14f;
    /** 16dp corner radius — cards, surfaces. */
    public static final float RADIUS_LG = 16f;
    /** 18dp corner radius — large cards. */
    public static final float RADIUS_XL = 18f;
    /** 22dp corner radius — filter chips. */
    public static final float RADIUS_CHIP = 22f;
    /** 50dp — circular (icon buttons). */
    public static final float RADIUS_CIRCLE = 50f;

    // ================================================================== METRICS

    /** Standard top app bar height (56dp). */
    public static final float APP_BAR_HEIGHT = 56f;
    /** Bottom navigation bar height (58dp). */
    public static final float NAV_BAR_HEIGHT = 58f;
    /** Icon button touch target (44dp). */
    public static final float TOUCH_TARGET = 44f;
    /** Default icon size (24dp). */
    public static final float ICON_SIZE = 24f;
    /** Small icon size (20dp). */
    public static final float ICON_SIZE_SM = 20f;
    /** Large icon size (48dp). */
    public static final float ICON_SIZE_LG = 48f;
    /** Poster card aspect ratio (width/height). */
    public static final float POSTER_ASPECT_RATIO = 256f / 178f;

    // ================================================================== DRAWABLE FACTORIES

    /** Solid rounded rectangle. */
    public static GradientDrawable rounded(int color, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    /** Rounded rectangle with stroke. */
    public static GradientDrawable roundedStroke(int fill, int stroke, float strokeDp, float radiusDp, Context c) {
        GradientDrawable g = rounded(fill, radiusDp, c);
        g.setStroke(Math.max(1, dp(c, strokeDp)), stroke);
        return g;
    }

    /** Ripple drawable with rounded mask. */
    public static Drawable ripple(int color, float radiusDp, Context c) {
        return new RippleDrawable(ColorStateList.valueOf(COLOR_RIPPLE), rounded(color, radiusDp, c), null);
    }

    /** Ripple drawable with rounded stroke mask. */
    public static Drawable rippleStroke(int fill, int stroke, float strokeDp, float radiusDp, Context c) {
        return new RippleDrawable(ColorStateList.valueOf(COLOR_RIPPLE), roundedStroke(fill, stroke, strokeDp, radiusDp, c), null);
    }

    /** Vertical gradient rounded rectangle. */
    public static GradientDrawable gradientV(int top, int bottom, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    /** Vertical gradient using the legacy factory name. */
    public static GradientDrawable gradient(int top, int bottom, float radiusDp, Context c) {
        return gradientV(top, bottom, radiusDp, c);
    }

    /** Horizontal gradient rounded rectangle (primary button). */
    public static GradientDrawable gradientH(int left, int right, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{left, right});
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    /** Primary button gradient background. */
    public static Drawable primaryButtonBg(Context c) {
        return new RippleDrawable(
                ColorStateList.valueOf(COLOR_RIPPLE_STRONG),
                gradientH(COLOR_PRIMARY, COLOR_PRIMARY_LIGHT, RADIUS_BTN, c), null);
    }

    /** Secondary (outlined) button background. */
    public static Drawable secondaryButtonBg(Context c) {
        return rippleStroke(COLOR_SURFACE_2, COLOR_DIVIDER, 1, RADIUS_BTN, c);
    }

    // ================================================================== VIEW FACTORIES

    /** dp to pixels. */
    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** Screen width in pixels. */
    public static int screenW(Context c) {
        return c.getResources().getDisplayMetrics().widthPixels;
    }

    /** Screen height in pixels. */
    public static int screenH(Context c) {
        return c.getResources().getDisplayMetrics().heightPixels;
    }

    /** LinearLayout with the requested orientation. */
    public static LinearLayout linear(Context c, int orientation) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(orientation);
        return l;
    }

    /** MATCH_PARENT width and WRAP_CONTENT height layout params. */
    public static LinearLayout.LayoutParams match() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** Layout params with explicit dimensions. */
    public static LinearLayout.LayoutParams lp(int width, int height) {
        return new LinearLayout.LayoutParams(width, height);
    }

    /** Layout params with explicit dimensions and weight. */
    public static LinearLayout.LayoutParams lp(int width, int height, float weight) {
        return new LinearLayout.LayoutParams(width, height, weight);
    }

    /** FrameLayout layout params. */
    public static FrameLayout.LayoutParams flp(int width, int height, int gravity) {
        return new FrameLayout.LayoutParams(width, height, gravity);
    }

    /** Weighted layout params with MATCH_PARENT width. */
    public static LinearLayout.LayoutParams matchWeight(float weight) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
    }

    /** Text input using the theme surface, text and hint colors. */
    public static EditText editText(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setContentDescription(hint);
        e.setHintTextColor(COLOR_ON_SURFACE_DISABLED);
        e.setTextColor(COLOR_ON_BG);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_BODY_LARGE);
        e.setSingleLine(true);
        e.setMinHeight(dp(c, 48));
        e.setBackground(roundedStroke(COLOR_SURFACE_2, COLOR_DIVIDER, 1, RADIUS_MD, c));
        e.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        return e;
    }

    /** Primary or secondary button using the shared button factories. */
    public static TextView button(Context c, String label, boolean primary, View.OnClickListener click) {
        return primary ? primaryButton(c, label, click) : secondaryButton(c, label, click);
    }

    /** Compact loading state with the theme spinner and typography. */
    public static LinearLayout loadingView(Context c, String label) {
        LinearLayout l = column(c);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setPadding(dp(c, 28), dp(c, 28), dp(c, 28), dp(c, 28));
        l.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        l.addView(loadingRow(c, label), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        l.setAlpha(0f);
        l.animate().alpha(1f).setDuration(300).start();
        return l;
    }

    /** Horizontal LinearLayout. */
    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    /** Vertical LinearLayout. */
    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
    l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** TextView with theme typography. */
    public static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.12f);
        if (bold) t.setTypeface(Typeface.create(FONT_MEDIUM, Typeface.NORMAL));
        return t;
    }

    /** Title TextView (bold, primary text color). */
    public static TextView title(Context c, CharSequence s, float sp) {
        TextView t = text(c, s, sp, COLOR_ON_BG, true);
        t.setTypeface(Typeface.create(FONT_BOLD, Typeface.BOLD));
        return t;
    }

    /** Body TextView (regular, primary text color). */
    public static TextView body(Context c, CharSequence s, float sp) {
        return text(c, s, sp, COLOR_ON_BG, false);
    }

    /** Muted TextView (regular, secondary text color). */
    public static TextView muted(Context c, CharSequence s, float sp) {
        return text(c, s, sp, COLOR_ON_SURFACE_VARIANT, false);
    }

    /** Caption TextView (small, disabled text color). */
    public static TextView caption(Context c, CharSequence s) {
        return text(c, s, TEXT_CAPTION, COLOR_ON_SURFACE_DISABLED, false);
    }

    /** Primary button (gradient purple). */
    public static TextView primaryButton(Context c, String label, View.OnClickListener click) {
        TextView t = text(c, label, TEXT_BODY, COLOR_ON_PRIMARY, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, SPACING_LG), dp(c, 11), dp(c, SPACING_LG), dp(c, 11));
        t.setSingleLine(true);
        t.setContentDescription(label);
        t.setBackground(primaryButtonBg(c));
        t.setOnClickListener(click);
        return t;
    }

    /** Secondary button (outlined). */
    public static TextView secondaryButton(Context c, String label, View.OnClickListener click) {
        TextView t = text(c, label, TEXT_BODY, COLOR_ON_BG, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, SPACING_LG), dp(c, 11), dp(c, SPACING_LG), dp(c, 11));
        t.setSingleLine(true);
        t.setContentDescription(label);
        t.setBackground(secondaryButtonBg(c));
        t.setOnClickListener(click);
        return t;
    }

    /** Filter chip (selected / unselected). */
    public static TextView chip(Context c, String label, boolean selected) {
        TextView t = text(c, label, TEXT_BODY_SMALL, selected ? COLOR_ON_PRIMARY : COLOR_ON_SURFACE, selected);
        t.setSingleLine(true);
        t.setContentDescription(label);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 14), dp(c, SPACING_SM), dp(c, 14), dp(c, SPACING_SM));
        applyChipStyle(t, selected);
        return t;
    }

    /** Update an existing chip's selected look without recreating the view. */
    public static void setChipSelected(TextView chip, boolean selected) {
        if (chip == null) return;
        chip.setTextColor(selected ? COLOR_ON_PRIMARY : COLOR_ON_SURFACE);
        applyChipStyle(chip, selected);
    }

    private static void applyChipStyle(TextView t, boolean selected) {
        Context c = t.getContext();
        if (selected) {
            t.setBackground(ripple(COLOR_PRIMARY, RADIUS_CHIP, c));
        } else {
            t.setBackground(rippleStroke(COLOR_SURFACE, COLOR_DIVIDER, 1, RADIUS_CHIP, c));
        }
    }

    /** Compact pill button used inside cards (collections, rows). */
    public static TextView pillButton(Context c, String label, boolean primary, boolean danger,
                                      View.OnClickListener click) {
        int textColor = primary ? COLOR_ON_PRIMARY : (danger ? COLOR_ERROR : COLOR_PRIMARY);
        TextView t = text(c, label, TEXT_BODY_SMALL, textColor, true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        if (primary) {
            t.setBackground(primaryButtonBg(c));
        } else {
            t.setBackground(rippleStroke(COLOR_SURFACE_2, danger ? COLOR_ERROR_STROKE : COLOR_DIVIDER,
                    1, RADIUS_MD, c));
        }
        t.setContentDescription(label);
        if (click != null) t.setOnClickListener(click);
        return t;
    }

    /** Small badge chip. */
    public static TextView badge(Context c, String label, int fill, int textColor) {
        TextView t = text(c, label, TEXT_CAPTION, textColor, true);
        t.setPadding(dp(c, 8), dp(c, 3), dp(c, 8), dp(c, 3));
        t.setBackground(rounded(fill, RADIUS_SM, c));
        t.setSingleLine(true);
        t.setContentDescription(label);
        return t;
    }

    /** Icon ImageView with tint. */
    public static ImageView icon(Context c, int res, int tint, float sizeDp) {
        ImageView iv = new ImageView(c);
        iv.setImageResource(res);
        iv.setColorFilter(tint);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int s = dp(c, sizeDp);
        iv.setLayoutParams(new ViewGroup.LayoutParams(s, s));
        return iv;
    }

    /** Circular icon button with ripple. */
    public static ImageView iconButton(Context c, int res, int tint, float sizeDp, View.OnClickListener click) {
        return iconButton(c, res, tint, sizeDp, null, click);
    }

    /** Circular icon button with an accessibility description. */
    public static ImageView iconButton(Context c, int res, int tint, float sizeDp,
                                       String description, View.OnClickListener click) {
        ImageView iv = icon(c, res, tint, sizeDp);
        iv.setBackground(ripple(COLOR_TRANSPARENT, RADIUS_CIRCLE, c));
        int pad = dp(c, 8);
        iv.setPadding(pad, pad, pad, pad);
        if (description != null) iv.setContentDescription(description);
        iv.setOnClickListener(click);
        return iv;
    }

    /** Horizontal divider line. */
    public static View divider(Context c) {
        View v = new View(c);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.7f)));
        p.topMargin = dp(c, 6);
        p.bottomMargin = dp(c, 6);
        v.setLayoutParams(p);
        v.setBackgroundColor(COLOR_DIVIDER);
        return v;
    }

    /** Vertical spacer. */
    public static View vSpace(Context c, float hDp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, hDp)));
        return v;
    }

    /** Horizontal spacer. */
    public static View hSpace(Context c, float wDp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, wDp), 1));
        return v;
    }

    /** Standard screen padding container. */
    public static LinearLayout padded(Context c, LinearLayout child, float padDp) {
        LinearLayout wrapper = column(c);
        wrapper.setPadding(dp(c, padDp), 0, dp(c, padDp), 0);
        wrapper.addView(child, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrapper;
    }

    /** Top app bar: back arrow + title + optional right action. */
    public static LinearLayout topBar(Context c, String titleText,
                                       View.OnClickListener onBack, View right) {
        LinearLayout bar = row(c);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int padH = dp(c, 6);
        bar.setPadding(padH, 0, dp(c, 8), 0);
        bar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(c, APP_BAR_HEIGHT)));
        if (onBack != null) {
            ImageView back = icon(c, com.myanimeworld.app.R.drawable.ic_back, COLOR_ON_BG, ICON_SIZE);
            back.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
            back.setBackground(ripple(COLOR_TRANSPARENT, RADIUS_CIRCLE, c));
            back.setContentDescription("Назад");
            back.setOnClickListener(onBack);
            bar.addView(back, new LinearLayout.LayoutParams(dp(c, TOUCH_TARGET), dp(c, TOUCH_TARGET)));
        }
        TextView t = title(c, titleText, TEXT_TITLE_MEDIUM);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(c, onBack == null ? 14 : 4);
        bar.addView(t, tlp);
        if (right != null) {
            bar.addView(right, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return bar;
    }

    /** Section header with accent bar and optional action link. */
    public static LinearLayout sectionHeader(Context c, String titleText, String action,
                                              View.OnClickListener onAction) {
        LinearLayout row = row(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, SPACING_LG), dp(c, 18), dp(c, SPACING_LG), dp(c, 8));
        View accent = new View(c);
        accent.setBackground(rounded(COLOR_PRIMARY, 2, c));
        LinearLayout.LayoutParams accentLp = new LinearLayout.LayoutParams(dp(c, 4), dp(c, 18));
        accentLp.rightMargin = dp(c, 10);
        row.addView(accent, accentLp);
        TextView t = title(c, titleText, TEXT_TITLE_LARGE);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (action != null && onAction != null) {
            TextView a = text(c, action, TEXT_BODY_SMALL, COLOR_PRIMARY, true);
            a.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
            a.setBackground(ripple(COLOR_PRIMARY_SOFT, RADIUS_CHIP, c));
            a.setContentDescription(action);
            a.setOnClickListener(onAction);
            row.addView(a);
        }
        return row;
    }

    /** Padded container for custom dialog content. */
    public static LinearLayout dialogContent(Context c) {
        LinearLayout box = column(c);
        box.setPadding(dp(c, 22), dp(c, 12), dp(c, 22), dp(c, 10));
        return box;
    }

    /** Readable notice / status card used for inline hints and errors. */
    public static TextView noticeCard(Context c, String message, boolean error) {
        TextView t = text(c, message, TEXT_BODY, error ? COLOR_ON_BG : COLOR_ON_SURFACE_VARIANT, false);
        t.setLineSpacing(dp(c, 2), 1.12f);
        t.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        t.setBackground(error
                ? rippleStroke(COLOR_SURFACE, COLOR_ERROR_STROKE, 1, RADIUS_MD, c)
                : rippleStroke(COLOR_SURFACE, COLOR_DIVIDER, 1, RADIUS_MD, c));
        return t;
    }

    /** Standard 16dp side margins for a notice card. */
    public static LinearLayout.LayoutParams noticeLp(Context c, float bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(c, SPACING_LG);
        lp.rightMargin = dp(c, SPACING_LG);
        lp.bottomMargin = dp(c, bottomDp);
        return lp;
    }

    /** Empty state view. */
    public static LinearLayout emptyState(Context c, int iconRes, String titleText, String hint) {
        LinearLayout l = column(c);
        l.setGravity(Gravity.CENTER);
        l.setPadding(dp(c, 28), dp(c, 56), dp(c, 28), dp(c, 40));
        ImageView iv = icon(c, iconRes, COLOR_ON_SURFACE_DISABLED, 54);
        l.addView(iv, new LinearLayout.LayoutParams(dp(c, 54), dp(c, 54)));
        TextView t = title(c, titleText, TEXT_TITLE_MEDIUM);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(c, 14);
        t.setGravity(Gravity.CENTER);
        l.addView(t, tlp);
        if (hint != null && !hint.isEmpty()) {
            TextView h = muted(c, hint, TEXT_BODY);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = dp(c, 8);
            h.setGravity(Gravity.CENTER);
            l.addView(h, hlp);
        }
        return l;
    }

    /** Error state view with retry. */
    public static LinearLayout errorState(Context c, String message, View.OnClickListener retry) {
        LinearLayout l = column(c);
        l.setGravity(Gravity.CENTER);
        l.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE);
        l.setPadding(dp(c, 28), dp(c, 44), dp(c, 28), dp(c, 36));
        ImageView iv = icon(c, com.myanimeworld.app.R.drawable.ic_error, COLOR_ERROR, ICON_SIZE_LG);
        l.addView(iv, new LinearLayout.LayoutParams(dp(c, ICON_SIZE_LG), dp(c, ICON_SIZE_LG)));
        TextView t = body(c, message == null || message.isEmpty() ? "Произошла ошибка" : message, TEXT_BODY_LARGE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(c, 12);
        t.setGravity(Gravity.CENTER);
        l.addView(t, tlp);
        if (retry != null) {
            TextView b = primaryButton(c, "Повторить", retry);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = dp(c, 18);
            l.addView(b, blp);
        }
        return l;
    }

    /** Dialog builder using the same dark dialog presentation as the app theme. */
    public static AlertDialog.Builder dialogBuilder(Context c) {
        return new AlertDialog.Builder(c, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }

    /** Branded or compact loading state using the same theme tokens. */
    public static LinearLayout loadingView(Context c, String label, boolean branded) {
        if (!branded) return loadingView(c, label);
        LinearLayout l = column(c);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setPadding(dp(c, 28), dp(c, 36), dp(c, 28), dp(c, 36));
        l.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        FrameLayout logoBox = new FrameLayout(c);
        View glow = new View(c);
        glow.setBackground(rounded(COLOR_PRIMARY_SOFT, 60, c));
        logoBox.addView(glow, new FrameLayout.LayoutParams(dp(c, 132), dp(c, 132), Gravity.CENTER));
        ImageView bg = new ImageView(c);
        bg.setImageResource(com.myanimeworld.app.R.drawable.ic_launcher_bg);
        bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bg.setBackground(rounded(COLOR_LOGO_BACKGROUND, 32, c));
        bg.setClipToOutline(true);
        int logoSize = dp(c, 112);
        logoBox.addView(bg, new FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER));
        ImageView fg = new ImageView(c);
        fg.setImageResource(com.myanimeworld.app.R.drawable.ic_launcher_fg);
        fg.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logoBox.addView(fg, new FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER));
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(c, 140), dp(c, 140));
        logoLp.topMargin = dp(c, 8);
        l.addView(logoBox, logoLp);

        TextView name = title(c, "AniWorld", 28);
        name.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nameLp = match();
        nameLp.topMargin = dp(c, 18);
        l.addView(name, nameLp);
        TextView tag = muted(c, "Твой мир аниме • Каталог • Озвучки", TEXT_BODY_SMALL);
        tag.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tagLp = match();
        tagLp.topMargin = dp(c, 6);
        l.addView(tag, tagLp);

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(c, 28);
        l.addView(loadingRow(c, label), rowLp);
        TextView hint = caption(c, "Подождите немного");
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintLp = match();
        hintLp.topMargin = dp(c, 10);
        l.addView(hint, hintLp);

        l.setAlpha(0f);
        l.animate().alpha(1f).setDuration(300).start();
        return l;
    }

    /** Loading spinner row. */
    public static LinearLayout loadingRow(Context c, String label) {
        LinearLayout row = row(c);
        row.setGravity(Gravity.CENTER);
        android.widget.ProgressBar pb = new android.widget.ProgressBar(c);
        pb.setIndeterminateTintList(ColorStateList.valueOf(COLOR_PRIMARY));
        row.addView(pb, new LinearLayout.LayoutParams(dp(c, 22), dp(c, 22)));
        TextView t = muted(c, label == null ? "Загрузка…" : label, TEXT_BODY);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(c, 10);
        row.addView(t, tlp);
        return row;
    }
}
