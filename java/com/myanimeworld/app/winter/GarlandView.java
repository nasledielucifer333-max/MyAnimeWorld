package com.myanimeworld.app.winter;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import com.myanimeworld.app.ui.Theme;

/**
 * Festive garland: three gently sagging swags with glowing bulbs in the
 * active Theme palette. Purely decorative (no touches, no accessibility node),
 * draws with pre-allocated paints/paths and makes no allocations in onDraw.
 * Bulbs twinkle with per-bulb phase/frequency for a lively but lightweight
 * effect; animation pauses when hidden/detached and degrades to a static frame
 * when system animations are disabled. Shown only as part of the winter theme.
 */
public final class GarlandView extends View {
    private static final int SWAGS = 3;
    private static final int BULBS_PER_SWAG = 4;
    private static final int BULBS = SWAGS * BULBS_PER_SWAG;
    private static final float[] BULB_T = {0.16f, 0.38f, 0.62f, 0.84f};
    private static final long FRAME_MS = 50L; // ~20 fps, enough for soft twinkle
    private static final float TAU = (float) (Math.PI * 2.0);

    private final Paint wirePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bulbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path wirePath = new Path();
    private final float[] bulbX = new float[BULBS];
    private final float[] bulbY = new float[BULBS];
    private final int[] bulbColors = new int[BULBS];
    private final float[] phase = new float[BULBS];
    private final float[] speed = new float[BULBS];
    private final float[] minA = new float[BULBS];
    private final int highlightColor;
    private final float density;

    private boolean running = false;
    private boolean scheduled = false;
    private boolean reducedMotion = false;
    private boolean timing = false;
    private long accumulatedMs = 0L;
    private long segmentStartMs = 0L;

    private final Runnable frameRunnable = new Runnable() {
        @Override public void run() {
            scheduled = false;
            if (!running || reducedMotion) return;
            invalidate();
            scheduleNext();
        }
    };

    public GarlandView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

        wirePaint.setStyle(Paint.Style.STROKE);
        wirePaint.setStrokeCap(Paint.Cap.ROUND);
        wirePaint.setStrokeWidth(dp(1.2f));
        wirePaint.setColor(Theme.COLOR_SECONDARY);
        wirePaint.setAlpha(130);

        bulbPaint.setStyle(Paint.Style.FILL);
        glowPaint.setStyle(Paint.Style.FILL);
        highlightPaint.setStyle(Paint.Style.FILL);
        highlightColor = Theme.COLOR_ON_BG;

        final int[] palette = {
                Theme.COLOR_CHART_WARM, Theme.COLOR_PRIMARY, Theme.COLOR_SECONDARY,
                Theme.COLOR_ERROR, Theme.COLOR_SUCCESS
        };
        for (int i = 0; i < BULBS; i++) {
            bulbColors[i] = palette[i % palette.length];
            // Different phase/frequency/min brightness per bulb for realism.
            phase[i] = (i * 0.73f) % TAU;
            speed[i] = 0.55f + (i % 5) * 0.18f; // rad/sec
            minA[i] = 0.45f + (i % 3) * 0.10f;
        }
    }

    private float dp(float value) {
        return value * density;
    }

    private static boolean animationsEnabled() {
        try {
            return ValueAnimator.areAnimatorsEnabled();
        } catch (Throwable ignored) {
            return true;
        }
    }

    /** Starts twinkling (or shows a static frame when animations are disabled). */
    public void start() {
        reducedMotion = !animationsEnabled();
        running = true;
        if (reducedMotion) {
            timing = false;
            cancelTick();
            invalidate();
            return;
        }
        if (!timing) {
            timing = true;
            segmentStartMs = nowMs();
        }
        scheduleNext();
    }

    /** Stops frame work and pending callbacks, keeping elapsed time for resume. */
    public void stop() {
        running = false;
        pauseClock();
        cancelTick();
    }

    private void pauseClock() {
        if (timing) {
            accumulatedMs += Math.max(0L, nowMs() - segmentStartMs);
            timing = false;
        }
    }

    private static long nowMs() {
        return System.nanoTime() / 1000000L;
    }

    private void cancelTick() {
        removeCallbacks(frameRunnable);
        scheduled = false;
    }

    private void scheduleNext() {
        if (!running || reducedMotion || scheduled) return;
        if (!isAttachedToWindow() || getWindowVisibility() != VISIBLE) return;
        scheduled = true;
        postDelayed(frameRunnable, FRAME_MS);
    }

    private long elapsedMs() {
        if (reducedMotion) return 0L;
        long total = accumulatedMs;
        if (timing) total += Math.max(0L, nowMs() - segmentStartMs);
        return total > 0L ? total : 0L;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // Auto-start when attached as part of visible winter UI.
        start();
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        running = false;
        pauseClock();
        cancelTick();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) {
            start();
        } else {
            pauseClock();
            cancelTick();
        }
    }

    /** Decorative view must never intercept gestures meant for the app below. */
    @Override public boolean onTouchEvent(android.view.MotionEvent event) {
        return false;
    }

    private static int clampAlpha(float value) {
        if (value <= 0f) return 0;
        if (value >= 255f) return 255;
        return (int) (value + 0.5f);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float pad = dp(6f);
        float swagW = (w - pad * 2f) / SWAGS;
        if (swagW <= 0f) return;
        float y0 = h * 0.14f;
        float sag = h * 0.42f;
        wirePath.reset();
        int index = 0;
        for (int s = 0; s < SWAGS; s++) {
            float xa = pad + s * swagW;
            float xb = xa + swagW;
            float cx = (xa + xb) * 0.5f;
            float cy = y0 + sag * 2f;
            wirePath.moveTo(xa, y0);
            wirePath.quadTo(cx, cy, xb, y0);
            for (int k = 0; k < BULBS_PER_SWAG; k++) {
                float t = BULB_T[k];
                float omt = 1f - t;
                bulbX[index] = omt * omt * xa + 2f * omt * t * cx + t * t * xb;
                bulbY[index] = omt * omt * y0 + 2f * omt * t * cy + t * t * y0;
                index++;
            }
        }
        canvas.drawPath(wirePath, wirePaint);

        float bulbR = Math.min(dp(2.4f), h * 0.12f);
        float glowR = bulbR * 2.2f;
        float tSec = elapsedMs() / 1000f;
        for (int i = 0; i < BULBS; i++) {
            int color = bulbColors[i];
            // Per-bulb twinkle: smooth sine with different phase/speed/min brightness.
            float wave = 0.5f + 0.5f * (float) Math.sin(tSec * speed[i] * TAU + phase[i]);
            float k = minA[i] + (1f - minA[i]) * wave;
            glowPaint.setColor(color);
            glowPaint.setAlpha(clampAlpha(28f + 52f * k));
            canvas.drawCircle(bulbX[i], bulbY[i], glowR, glowPaint);

            bulbPaint.setColor(color);
            bulbPaint.setAlpha(clampAlpha(150f + 105f * k));
            canvas.drawCircle(bulbX[i], bulbY[i], bulbR, bulbPaint);

            highlightPaint.setColor(highlightColor);
            highlightPaint.setAlpha(clampAlpha(120f + 110f * k));
            canvas.drawCircle(bulbX[i] - bulbR * 0.28f, bulbY[i] - bulbR * 0.28f,
                    bulbR * 0.32f, highlightPaint);
        }
    }
}
