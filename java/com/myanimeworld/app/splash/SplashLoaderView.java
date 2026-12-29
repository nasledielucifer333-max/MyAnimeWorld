package com.myanimeworld.app.splash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import com.myanimeworld.app.ui.Theme;

/**
 * Minimal branded loading indicator: a translucent capsule with four gently
 * pulsing dots in the brand palette. Draws from pre-allocated paints and a
 * bounded frame loop; renders a calm static frame when reduced motion is on.
 */
public final class SplashLoaderView extends View {
    private final int[] dotColors = new int[4];
    private static final long CYCLE_MS = 1400L;

    private float density = 1f;
    private final Paint capsulePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF capsule = new RectF();
    private final float[] dotX = new float[4];

    private boolean reducedMotion = false;
    private boolean running = false;
    private boolean scheduled = false;
    private boolean timing = false;
    private long accumulatedMs = 0L;
    private long segmentStartNanos = 0L;

    private final Runnable frameRunnable = new Runnable() {
        @Override public void run() {
            scheduled = false;
            if (!running || reducedMotion) return;
            invalidate();
            scheduleNext();
        }
    };

    public SplashLoaderView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        capsulePaint.setStyle(Paint.Style.FILL);
        capsulePaint.setColor(0x73120E1B);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(dp(1f));
        strokePaint.setColor(0x2EFFFFFF);
        dotPaint.setStyle(Paint.Style.FILL);
        dotColors[0] = Theme.COLOR_PRIMARY;
        dotColors[1] = Theme.COLOR_PRIMARY_LIGHT;
        dotColors[2] = Theme.COLOR_SECONDARY;
        dotColors[3] = Theme.COLOR_ON_BG;
        setContentDescription("Загрузка");
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    private float dp(float value) { return value * density; }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredW = (int) (dp(84f) + 0.5f);
        int desiredH = (int) (dp(30f) + 0.5f);
        setMeasuredDimension(resolveSize(desiredW, widthMeasureSpec),
                resolveSize(desiredH, heightMeasureSpec));
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float inset = dp(0.5f);
        capsule.set(inset, inset, w - inset, h - inset);
        float gap = dp(10.5f);
        float start = w / 2f - gap * 1.5f;
        for (int i = 0; i < dotX.length; i++) dotX[i] = start + gap * i;
    }

    /** When true, only a static frame is drawn and no frame callbacks are scheduled. */
    public void setReducedMotion(boolean reduced) {
        reducedMotion = reduced;
        if (reduced) {
            cancelTick();
            accumulatedMs = 0L;
            timing = false;
        }
    }

    public void start() {
        running = true;
        accumulatedMs = 0L;
        if (reducedMotion) {
            timing = false;
            invalidate();
            return;
        }
        timing = true;
        segmentStartNanos = System.nanoTime();
        scheduleNext();
    }

    public void stop() {
        running = false;
        timing = false;
        cancelTick();
    }

    private void cancelTick() {
        removeCallbacks(frameRunnable);
        scheduled = false;
    }

    private void scheduleNext() {
        if (!running || reducedMotion || scheduled) return;
        if (!isAttachedToWindow() || getWindowVisibility() != VISIBLE) return;
        scheduled = true;
        postOnAnimation(frameRunnable);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (running && !reducedMotion) {
            if (!timing) {
                timing = true;
                segmentStartNanos = System.nanoTime();
            }
            scheduleNext();
        }
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        running = false;
        timing = false;
        cancelTick();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) {
            if (running && !reducedMotion) {
                if (!timing) {
                    timing = true;
                    segmentStartNanos = System.nanoTime();
                }
                scheduleNext();
            }
        } else {
            if (timing) {
                accumulatedMs += (System.nanoTime() - segmentStartNanos) / 1000000L;
                timing = false;
            }
            cancelTick();
        }
    }

    private long elapsedMs() {
        if (reducedMotion) return 0L;
        long total = accumulatedMs;
        if (timing) total += (System.nanoTime() - segmentStartNanos) / 1000000L;
        return total > 0L ? total : 0L;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (getWidth() <= 0 || getHeight() <= 0) return;
        float radius = getHeight() / 2f;
        canvas.drawRoundRect(capsule, radius, radius, capsulePaint);
        canvas.drawRoundRect(capsule, radius, radius, strokePaint);

        float phase = reducedMotion ? 0f : (elapsedMs() % CYCLE_MS) / (float) CYCLE_MS * 6.2831855f;
        float cy = getHeight() / 2f;
        for (int i = 0; i < dotX.length; i++) {
            float wave;
            if (reducedMotion) {
                wave = 0.62f;
            } else {
                float v = 0.5f + 0.5f * (float) Math.sin(phase - i * 0.82f);
                wave = v * v;
            }
            float dotRadius = dp(2.15f + 0.85f * wave);
            float dotCy = cy - dp(1.1f) * wave;
            int alpha = (int) (95f + 160f * wave);
            dotPaint.setColor(dotColors[i]);
            dotPaint.setAlpha(alpha < 0 ? 0 : (alpha > 255 ? 255 : alpha));
            canvas.drawCircle(dotX[i], dotCy, dotRadius, dotPaint);
        }
    }
}
