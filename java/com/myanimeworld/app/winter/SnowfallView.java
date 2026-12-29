package com.myanimeworld.app.winter;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

import com.myanimeworld.app.ui.Theme;

import java.util.Random;

/**
 * Lightweight decorative layer of falling snow, shown only while the winter
 * theme is active. Purely visual: it never consumes touches, has no
 * accessibility nodes, draws a small bounded set of flakes (26) at ~60 fps
 * from pre-allocated arrays and paints, and makes no allocations in onDraw.
 *
 * The frame loop is time-based, pauses when the window is hidden or the view
 * is detached, and renders a single static frame when system animations are
 * disabled.
 */
public final class SnowfallView extends View {
    /** Fixed upper bound of flakes: 10 far + 9 mid + 7 near. */
    static final int MAX_FLAKES = 26;
    /** ~60 fps for smooth snow motion; frame loop is still capped and pausable. */
    private static final long FRAME_MS = 16L;
    private static final float TAU = (float) (Math.PI * 2.0);
    private static final int SHAPE_DOT = 0;
    private static final int SHAPE_CRYSTAL = 1;
    private static final int SHAPE_SPARK = 2;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

    // Normalized start positions plus per-flake behaviour, filled once.
    private final float[] x0 = new float[MAX_FLAKES];
    private final float[] y0 = new float[MAX_FLAKES];
    private final float[] radius = new float[MAX_FLAKES];
    private final float[] speed = new float[MAX_FLAKES];
    private final float[] drift = new float[MAX_FLAKES];
    private final float[] sway = new float[MAX_FLAKES];
    private final float[] swayFreq = new float[MAX_FLAKES];
    private final float[] phase = new float[MAX_FLAKES];
    private final float[] alpha = new float[MAX_FLAKES];
    private final float[] twinkleAmp = new float[MAX_FLAKES];
    private final float[] twinkleFreq = new float[MAX_FLAKES];
    private final float[] spin = new float[MAX_FLAKES];
    private final int[] colors = new int[MAX_FLAKES];
    private final int[] shape = new int[MAX_FLAKES];

    private float density = 1f;
    private int width;
    private int height;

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

    public SnowfallView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setBackgroundColor(Color.TRANSPARENT);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        paint.setStyle(Paint.Style.FILL);
        haloPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        initFlakes();
    }

    private void initFlakes() {
        Random rnd = new Random(20261231L);
        final int snowWhite = Theme.COLOR_ON_BG;
        final int snowSilver = Theme.COLOR_SECONDARY;
        final int snowBlue = Theme.COLOR_PRIMARY_LIGHT;
        for (int i = 0; i < MAX_FLAKES; i++) {
            x0[i] = rnd.nextFloat();
            y0[i] = rnd.nextFloat();
            phase[i] = rnd.nextFloat() * TAU;
            spin[i] = (0.25f + rnd.nextFloat() * 0.75f) * (rnd.nextBoolean() ? 1f : -1f);
            twinkleAmp[i] = 0.08f + rnd.nextFloat() * 0.18f;
            twinkleFreq[i] = 0.6f + rnd.nextFloat() * 1.4f;
            colors[i] = i % 3 == 0 ? snowWhite : (i % 3 == 1 ? snowSilver : snowBlue);
            // Shape variety: small distant dots, mid crystals, some near sparkles.
            if (i % 5 == 0) shape[i] = SHAPE_SPARK;
            else if (i % 2 == 0) shape[i] = SHAPE_CRYSTAL;
            else shape[i] = SHAPE_DOT;
            if (i < 10) {
                // Far layer: tiny, slow, faint.
                radius[i] = (0.8f + rnd.nextFloat() * 1.1f) * density;
                speed[i] = (8f + rnd.nextFloat() * 10f) * density;
                drift[i] = (-1.8f + rnd.nextFloat() * 3.6f) * density;
                sway[i] = (3f + rnd.nextFloat() * 7f) * density;
                swayFreq[i] = 0.25f + rnd.nextFloat() * 0.45f; // rad/sec, smooth
                alpha[i] = 0.18f + rnd.nextFloat() * 0.18f;
            } else if (i < 19) {
                // Middle layer.
                radius[i] = (1.5f + rnd.nextFloat() * 1.5f) * density;
                speed[i] = (16f + rnd.nextFloat() * 14f) * density;
                drift[i] = (-2.8f + rnd.nextFloat() * 5.6f) * density;
                sway[i] = (6f + rnd.nextFloat() * 10f) * density;
                swayFreq[i] = 0.35f + rnd.nextFloat() * 0.55f;
                alpha[i] = 0.30f + rnd.nextFloat() * 0.24f;
            } else {
                // Near layer: larger, faster, with a soft halo.
                radius[i] = (2.4f + rnd.nextFloat() * 2.0f) * density;
                speed[i] = (28f + rnd.nextFloat() * 18f) * density;
                drift[i] = (-3.6f + rnd.nextFloat() * 7.2f) * density;
                sway[i] = (10f + rnd.nextFloat() * 14f) * density;
                swayFreq[i] = 0.45f + rnd.nextFloat() * 0.70f;
                alpha[i] = 0.40f + rnd.nextFloat() * 0.28f;
            }
        }
    }

    /** System-level reduced motion check; falls back to animations allowed. */
    private static boolean animationsEnabled() {
        try {
            return ValueAnimator.areAnimatorsEnabled();
        } catch (Throwable ignored) {
            return true;
        }
    }

    /**
     * Explicit reduced-motion switch (also refreshed from the system setting
     * on every {@link #start()}). When true a single static frame is drawn.
     */
    public void setReducedMotion(boolean reduced) {
        reducedMotion = reduced;
        if (reduced) {
            cancelTick();
            timing = false;
            accumulatedMs = 0L;
            invalidate();
        }
    }

    /** Starts or resumes the snow animation (or shows a static frame). */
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

    /** Stops all frame work and pending callbacks, keeping elapsed time for resume. */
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
        if (!running) return;
        if (reducedMotion) invalidate();
        else scheduleNext();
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
            if (!running) return;
            if (reducedMotion) {
                invalidate();
            } else {
                if (!timing) {
                    timing = true;
                    segmentStartMs = nowMs();
                }
                scheduleNext();
            }
        } else {
            pauseClock();
            cancelTick();
        }
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        width = w;
        height = h;
    }

    /** Decorative overlay must never intercept gestures meant for the app below. */
    @Override public boolean onTouchEvent(MotionEvent event) {
        return false;
    }

    private static float wrap(float value, float span) {
        float v = value % span;
        return v < 0f ? v + span : v;
    }

    private static int clampAlpha(float value) {
        if (value <= 0f) return 0;
        if (value >= 255f) return 255;
        return (int) (value + 0.5f);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (width <= 0 || height <= 0) return;
        long elapsed = elapsedMs();
        float tSec = elapsed / 1000f;
        float margin = 16f * density;
        float spanX = width + margin * 2f;
        float spanY = height + margin * 2f;
        float nearThreshold = 2.4f * density;
        for (int i = 0; i < MAX_FLAKES; i++) {
            float y = wrap(y0[i] * spanY + speed[i] * tSec, spanY) - margin;
            // Sway uses seconds (not milliseconds) so motion stays smooth, not jittery.
            float swayX = (float) Math.sin(tSec * swayFreq[i] * TAU + phase[i]) * sway[i];
            float driftX = tSec * drift[i];
            float x = wrap(x0[i] * spanX + driftX + swayX, spanX) - margin;
            float twinkle = 1f - twinkleAmp[i] + twinkleAmp[i]
                    * (0.5f + 0.5f * (float) Math.sin(tSec * twinkleFreq[i] * TAU + phase[i]));
            int a = clampAlpha(255f * alpha[i] * twinkle);
            if (a <= 0) continue;
            int color = colors[i];
            paint.setColor(color);
            paint.setAlpha(a);
            if (radius[i] >= nearThreshold) {
                // Soft glow disc instead of a blur mask: cheap and allocation-free.
                haloPaint.setColor(color);
                haloPaint.setAlpha(a / 4);
                canvas.drawCircle(x, y, radius[i] * 2.2f, haloPaint);
            }
            int s = shape[i];
            if (s == SHAPE_CRYSTAL) {
                // Small 6-arm crystal: three crossed strokes give a snowflake look.
                float r = radius[i] * 1.35f;
                float armA = tSec * spin[i] + phase[i];
                strokePaint.setColor(color);
                strokePaint.setAlpha(clampAlpha(a * 0.92f));
                strokePaint.setStrokeWidth(Math.max(0.8f, radius[i] * 0.35f));
                for (int arm = 0; arm < 3; arm++) {
                    double ang = armA + arm * (Math.PI / 3.0);
                    float dx = (float) Math.cos(ang) * r;
                    float dy = (float) Math.sin(ang) * r;
                    canvas.drawLine(x - dx, y - dy, x + dx, y + dy, strokePaint);
                }
                canvas.drawCircle(x, y, radius[i] * 0.45f, paint);
            } else if (s == SHAPE_SPARK) {
                // 4-point sparkle for variety in near/mid layers.
                float r = radius[i] * 1.55f;
                float armA = tSec * spin[i] * 0.7f + phase[i];
                strokePaint.setColor(color);
                strokePaint.setAlpha(clampAlpha(a * 0.88f));
                strokePaint.setStrokeWidth(Math.max(0.8f, radius[i] * 0.30f));
                for (int arm = 0; arm < 2; arm++) {
                    double ang = armA + arm * (Math.PI / 2.0);
                    float dx = (float) Math.cos(ang) * r;
                    float dy = (float) Math.sin(ang) * r;
                    canvas.drawLine(x - dx, y - dy, x + dx, y + dy, strokePaint);
                }
                canvas.drawCircle(x, y, radius[i] * 0.55f, paint);
            } else {
                canvas.drawCircle(x, y, radius[i], paint);
            }
        }
    }
}
