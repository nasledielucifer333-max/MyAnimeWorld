package com.myanimeworld.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.myanimeworld.app.splash.SplashLoaderView;
import com.myanimeworld.app.splash.SplashMode;
import com.myanimeworld.app.splash.SplashSceneView;
import com.myanimeworld.app.ui.Theme;

/**
 * Branded cold-start overlay: a seasonal day/night animated scene derived from
 * Moscow time, a central AniWorld lockup and a compact loading indicator.
 *
 * The overlay never gates app readiness: MainActivity calls {@link #onAppReady()}
 * as soon as the home UI is built, which starts the exit fade immediately.
 * A timer-only safety cap and an independent exit failsafe guarantee removal
 * even if an animator callback never arrives.
 */
final class SplashOverlay extends FrameLayout {
    /** Minimum display time: the overlay stays visible for at least this long. */
    private static final long HOLD_MS = 5000L;
    private static final long ENTRANCE_FALLBACK_MS = 740L;
    private static final long EXIT_MS = 260L;
    private static final long EXIT_FALLBACK_MS = EXIT_MS + 140L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SplashMode mode;
    private final SplashSceneView sceneView;
    private final SplashLoaderView loaderView;
    private View animatedColumn;
    private View animatedLogo;
    private View animatedAccent;
    private View brandHolder;
    private View haloView;
    private Runnable onDone;
    private boolean done;
    private boolean dismissing;
    private boolean playing;
    private boolean appReady;
    private long playStartTime = 0;
    private boolean compact;
    private int insetLeft, insetTop, insetRight, insetBottom;

    private final Runnable holdRunnable = new Runnable() {
        @Override public void run() { dismiss(); }
    };
    private final Runnable entranceFallbackRunnable = new Runnable() {
        @Override public void run() { showFinalEntranceState(); }
    };
    private final Runnable exitFallbackRunnable = new Runnable() {
        @Override public void run() { finish(); }
    };

    SplashOverlay(Context c) {
        this(c, SplashMode.resolveNow());
    }

    /** Deterministic constructor used by previews and tests. */
    SplashOverlay(Context c, SplashMode mode) {
        super(c);
        this.mode = mode == null ? SplashMode.resolveNow() : mode;
        setBackgroundColor(Theme.COLOR_BG);
        setClickable(true);
        setFocusable(true);
        setContentDescription("AniWorld. Твой мир аниме. " + this.mode.titleRu()
                + ". Загрузка приложения. Нажмите, чтобы пропустить.");
        setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { dismiss(); }
        });

        boolean animationsEnabled = animationsEnabled();

        sceneView = new SplashSceneView(c, this.mode);
        sceneView.setReducedMotion(!animationsEnabled);
        addView(sceneView, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Soft dark halo behind the lockup keeps white branding readable on every
        // bright daytime sky without hiding the surrounding landscape.
        View halo = new View(c);
        haloView = halo;
        halo.setBackground(radialGlow(c, 430, Theme.COLOR_SPLASH_HALO_CENTER,
                Theme.COLOR_SPLASH_HALO_MID, Theme.COLOR_SPLASH_HALO_EDGE));
        LayoutParams haloLp = new LayoutParams(Theme.dp(c, 430), Theme.dp(c, 430), Gravity.CENTER);
        addView(halo, haloLp);

        FrameLayout holder = new FrameLayout(c);
        brandHolder = holder;
        holder.setTranslationY(Theme.dp(c, -12));
        addView(holder, new LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        LinearLayout column = new LinearLayout(c);
        animatedColumn = column;
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        holder.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        FrameLayout logoBox = new FrameLayout(c);
        animatedLogo = logoBox;
        int tileSize = Theme.dp(c, 104);
        ImageView bg = new ImageView(c);
        bg.setImageResource(R.drawable.ic_launcher_bg);
        bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable tileBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Theme.COLOR_LOGO_TOP, Theme.COLOR_LOGO_BACKGROUND, Theme.COLOR_LOGO_BOTTOM});
        tileBg.setCornerRadius(Theme.dp(c, 27));
        bg.setBackground(tileBg);
        bg.setClipToOutline(true);
        bg.setElevation(Theme.dp(c, 10));
        logoBox.addView(bg, new LayoutParams(tileSize, tileSize, Gravity.CENTER));

        ImageView fg = new ImageView(c);
        fg.setImageResource(R.drawable.ic_launcher_fg);
        fg.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logoBox.addView(fg, new LayoutParams(tileSize, tileSize, Gravity.CENTER));
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(
                Theme.dp(c, 112), Theme.dp(c, 112));
        column.addView(logoBox, logoLp);

        SpannableString brand = new SpannableString("AniWorld");
        brand.setSpan(new ForegroundColorSpan(Theme.COLOR_PRIMARY), 3, 8,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView title = Theme.title(c, brand, 34f);
        title.setGravity(Gravity.CENTER);
        title.setLetterSpacing(0.015f);
        title.setSingleLine(true);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = Theme.dp(c, 10);
        column.addView(title, titleLp);

        View accent = new View(c);
        animatedAccent = accent;
        GradientDrawable accentBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Theme.COLOR_PRIMARY, Theme.COLOR_SECONDARY});
        accentBg.setCornerRadius(Theme.dp(c, 2));
        accent.setBackground(accentBg);
        LinearLayout.LayoutParams accentLp = new LinearLayout.LayoutParams(
                Theme.dp(c, 44), Theme.dp(c, 3));
        accentLp.topMargin = Theme.dp(c, 10);
        column.addView(accent, accentLp);

        TextView slogan = Theme.text(c, "Твой мир аниме", Theme.TEXT_BODY_SMALL,
                Theme.COLOR_ON_SURFACE, false);
        slogan.setAllCaps(true);
        slogan.setLetterSpacing(0.16f);
        slogan.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sloganLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sloganLp.topMargin = Theme.dp(c, 9);
        column.addView(slogan, sloganLp);

        loaderView = new SplashLoaderView(c);
        loaderView.setReducedMotion(!animationsEnabled);
        LayoutParams loaderLp = new LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        loaderLp.bottomMargin = Theme.dp(c, 26);
        addView(loaderView, loaderLp);
    }

    private static boolean animationsEnabled() {
        try {
            return ValueAnimator.areAnimatorsEnabled();
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static ShapeDrawable radialGlow(Context c, int sizeDp, int center, int mid, int edge) {
        ShapeDrawable d = new ShapeDrawable(new OvalShape());
        int r = Theme.dp(c, sizeDp) / 2;
        d.getPaint().setShader(new RadialGradient(
                r, r, r, new int[]{center, mid, edge}, new float[]{0f, 0.48f, 1f},
                Shader.TileMode.CLAMP));
        return d;
    }

    /**
     * Called from MainActivity's window-insets listener on API 30+. Extends the
     * overlay behind transparent system bars (full-bleed scene) while keeping the
     * lockup and loader inside the safe area.
     */
    void setSystemBarInsets(int left, int top, int right, int bottom) {
        insetLeft = left;
        insetTop = top;
        insetRight = right;
        insetBottom = bottom;
        ViewGroup.LayoutParams raw = getLayoutParams();
        if (raw instanceof MarginLayoutParams) {
            MarginLayoutParams lp = (MarginLayoutParams) raw;
            lp.leftMargin = -left;
            lp.topMargin = -top;
            lp.rightMargin = -right;
            lp.bottomMargin = -bottom;
            setLayoutParams(lp);
        }
        if (loaderView != null) {
            ViewGroup.LayoutParams loaderRaw = loaderView.getLayoutParams();
            if (loaderRaw instanceof MarginLayoutParams) {
                MarginLayoutParams loaderLp = (MarginLayoutParams) loaderRaw;
                loaderLp.bottomMargin = Theme.dp(getContext(), 26) + bottom;
                loaderView.setLayoutParams(loaderLp);
            }
        }
        applyBrandPlacement();
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (sceneView != null) {
            sceneView.setPivotX(w / 2f);
            sceneView.setPivotY(h / 2f);
        }
        if (brandHolder == null) return;
        boolean shortScreen = h > 0 && h < Theme.dp(getContext(), 400);
        if (shortScreen != compact) {
            compact = shortScreen;
            applyBrandPlacement();
        }
    }

    private void applyBrandPlacement() {
        if (brandHolder == null) return;
        float safeShift = (insetTop - insetBottom) / 2f;
        float scale = compact ? 0.82f : 1f;
        brandHolder.setScaleX(scale);
        brandHolder.setScaleY(scale);
        brandHolder.setTranslationY(Theme.dp(getContext(), compact ? -8 : -12) + safeShift);
        if (haloView != null) haloView.setTranslationY(safeShift);
    }

    /** Starts the ambient scene, visible lockup entrance and independent timers. */
    void play(Runnable doneCallback) {
        if (done || dismissing) return;
        onDone = doneCallback;
        playing = true;
        playStartTime = System.currentTimeMillis();
        setAlpha(1f);
        setVisibility(VISIBLE);
        handler.removeCallbacks(holdRunnable);
        handler.removeCallbacks(entranceFallbackRunnable);
        handler.removeCallbacks(exitFallbackRunnable);
        startEntrance();
        handler.postDelayed(entranceFallbackRunnable, ENTRANCE_FALLBACK_MS);
        handler.postDelayed(holdRunnable, HOLD_MS);
    }

    private void startEntrance() {
        boolean animate = animationsEnabled();
        sceneView.setReducedMotion(!animate);
        loaderView.setReducedMotion(!animate);
        sceneView.start();
        loaderView.start();
        if (!animate) {
            showFinalEntranceState();
            return;
        }

        sceneView.animate().cancel();
        sceneView.setAlpha(0.72f);
        sceneView.setScaleX(1.075f);
        sceneView.setScaleY(1.075f);
        sceneView.animate().alpha(1f).scaleX(1.02f).scaleY(1.02f)
                .setDuration(680).setInterpolator(new DecelerateInterpolator(1.6f)).start();

        if (animatedColumn != null) {
            animatedColumn.animate().cancel();
            animatedColumn.setAlpha(0.52f);
            animatedColumn.setScaleX(0.93f);
            animatedColumn.setScaleY(0.93f);
            animatedColumn.setTranslationY(Theme.dp(getContext(), 22));
            animatedColumn.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setDuration(460).setInterpolator(new DecelerateInterpolator(1.5f)).start();
        }
        if (animatedLogo != null) {
            animatedLogo.animate().cancel();
            animatedLogo.setScaleX(0.72f);
            animatedLogo.setScaleY(0.72f);
            animatedLogo.animate().scaleX(1f).scaleY(1f).setStartDelay(40)
                    .setDuration(540).setInterpolator(new OvershootInterpolator(0.75f)).start();
        }
        if (animatedAccent != null) {
            animatedAccent.animate().cancel();
            animatedAccent.setScaleX(0.25f);
            animatedAccent.animate().scaleX(1f).setStartDelay(120).setDuration(420)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
        loaderView.animate().cancel();
        loaderView.setAlpha(0.35f);
        loaderView.animate().alpha(1f).setStartDelay(160).setDuration(360)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /** Guarantees the fully visible final state even if animator callbacks never run. */
    private void showFinalEntranceState() {
        if (done || dismissing) return;
        if (sceneView != null) {
            sceneView.animate().cancel();
            sceneView.setAlpha(1f);
            sceneView.setScaleX(1.02f);
            sceneView.setScaleY(1.02f);
        }
        if (animatedColumn != null) {
            animatedColumn.animate().cancel();
            animatedColumn.setAlpha(1f);
            animatedColumn.setScaleX(1f);
            animatedColumn.setScaleY(1f);
            animatedColumn.setTranslationY(0f);
        }
        if (animatedLogo != null) {
            animatedLogo.animate().cancel();
            animatedLogo.setScaleX(1f);
            animatedLogo.setScaleY(1f);
        }
        if (animatedAccent != null) {
            animatedAccent.animate().cancel();
            animatedAccent.setScaleX(1f);
        }
        if (loaderView != null) {
            loaderView.animate().cancel();
            loaderView.setAlpha(1f);
        }
    }

    /**
     * Called by MainActivity as soon as the home UI is built and ready to show.
     * Does not dismiss immediately: the overlay stays visible for at least HOLD_MS.
     */
    void onAppReady() {
        appReady = true;
        if (!playing || done || dismissing) return;
        long elapsed = System.currentTimeMillis() - playStartTime;
        long remaining = HOLD_MS - elapsed;
        if (remaining <= 0) {
            dismiss();
        } else {
            handler.removeCallbacks(holdRunnable);
            handler.postDelayed(holdRunnable, remaining);
        }
    }

    boolean isShowing() {
        return !done && getParent() != null;
    }

    /** Starts an exit animation, with a timer that always removes the overlay. */
    void dismiss() {
        if (done || dismissing) return;
        dismissing = true;
        handler.removeCallbacks(holdRunnable);
        handler.removeCallbacks(entranceFallbackRunnable);
        handler.removeCallbacks(exitFallbackRunnable);
        if (!animationsEnabled()) {
            finish();
            return;
        }
        animate().cancel();
        animate().alpha(0f).setDuration(EXIT_MS)
                .setInterpolator(new DecelerateInterpolator()).start();
        handler.postDelayed(exitFallbackRunnable, EXIT_FALLBACK_MS);
    }

    private void cancelChildAnimations() {
        if (sceneView != null) sceneView.animate().cancel();
        if (animatedColumn != null) animatedColumn.animate().cancel();
        if (animatedLogo != null) animatedLogo.animate().cancel();
        if (animatedAccent != null) animatedAccent.animate().cancel();
        if (loaderView != null) loaderView.animate().cancel();
    }

    private void finish() {
        if (done) return;
        done = true;
        playing = false;
        handler.removeCallbacks(holdRunnable);
        handler.removeCallbacks(entranceFallbackRunnable);
        handler.removeCallbacks(exitFallbackRunnable);
        cancelChildAnimations();
        if (sceneView != null) sceneView.stop();
        if (loaderView != null) loaderView.stop();
        animate().cancel();
        setVisibility(GONE);
        Runnable callback = onDone;
        onDone = null;
        if (callback != null) callback.run();
    }

    /** Stops pending work without invoking the callback during Activity destruction. */
    void cancel() {
        done = true;
        playing = false;
        handler.removeCallbacks(holdRunnable);
        handler.removeCallbacks(entranceFallbackRunnable);
        handler.removeCallbacks(exitFallbackRunnable);
        cancelChildAnimations();
        if (sceneView != null) sceneView.stop();
        if (loaderView != null) loaderView.stop();
        animate().cancel();
        onDone = null;
    }

    @Override protected void onDetachedFromWindow() {
        cancel();
        super.onDetachedFromWindow();
    }
}
