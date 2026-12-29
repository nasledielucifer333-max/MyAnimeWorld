package com.myanimeworld.app.winter;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import com.myanimeworld.app.ui.Theme;

/**
 * Static stylized New Year tree for the winter theme: three frosted tiers in
 * the Theme success/snow palette, a warm gold star, a small light garland and
 * ornaments in Theme accent colours. Purely decorative (non-interactive, no
 * accessibility node, no animation); paints/paths are pre-allocated and onDraw
 * makes no allocations.
 */
public final class NewYearTreeView extends View {
    private static final float[] GARLAND_T = {0.12f, 0.31f, 0.50f, 0.69f, 0.88f};
    private static final float[] LOWER_X = {0.36f, 0.50f, 0.64f};
    private static final float[] LOWER_Y = {0.77f, 0.72f, 0.78f};

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tierPath = new Path();
    private final Path starPath = new Path();
    private final Path garlandPath = new Path();
    private final int treeColor;
    private final int trunkColor;
    private final int starColor;
    private final int snowColor;
    private final int garlandColor;
    private final int[] ornamentColors;
    private final float density;

    public NewYearTreeView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        strokePaint.setStrokeWidth(dp(1.4f));

        // All colours come from the active Theme palette (winter values at creation).
        treeColor = Theme.COLOR_SUCCESS;
        trunkColor = Theme.COLOR_CHART_WARM;
        starColor = Theme.COLOR_CHART_WARM;
        snowColor = Theme.COLOR_ON_BG;
        garlandColor = Theme.COLOR_CHART_WARM;
        ornamentColors = new int[]{
                Theme.COLOR_ERROR, Theme.COLOR_CHART_WARM, Theme.COLOR_SECONDARY,
                Theme.COLOR_PRIMARY, Theme.COLOR_ON_BG
        };
    }

    private float dp(float value) {
        return value * density;
    }

    private void drawBulb(Canvas canvas, float x, float y, float radius, int color) {
        fillPaint.setColor(color);
        fillPaint.setAlpha(58);
        canvas.drawCircle(x, y, radius * 2.2f, fillPaint);
        fillPaint.setAlpha(242);
        canvas.drawCircle(x, y, radius, fillPaint);
        fillPaint.setColor(snowColor);
        fillPaint.setAlpha(195);
        canvas.drawCircle(x - radius * 0.28f, y - radius * 0.28f, radius * 0.32f, fillPaint);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w * 0.5f;

        // Trunk (behind the lowest tier).
        fillPaint.setColor(trunkColor);
        fillPaint.setAlpha(185);
        canvas.drawRoundRect(cx - w * 0.055f, h * 0.80f, cx + w * 0.055f, h * 0.95f,
                dp(1.5f), dp(1.5f), fillPaint);

        // Three frosted tiers, bottom to top; lower tiers are more translucent.
        drawTier(canvas, cx, h * 0.40f, h * 0.84f, w * 0.42f, 140);
        drawTier(canvas, cx, h * 0.26f, h * 0.65f, w * 0.34f, 185);
        drawTier(canvas, cx, h * 0.13f, h * 0.48f, w * 0.25f, 235);

        // Draped gold light garland with glowing bulbs.
        float gx0 = cx - w * 0.27f;
        float gx2 = cx + w * 0.27f;
        float gy = h * 0.50f;
        float gcy = gy + h * 0.18f;
        garlandPath.reset();
        garlandPath.moveTo(gx0, gy);
        garlandPath.quadTo(cx, gcy, gx2, gy);
        strokePaint.setColor(garlandColor);
        strokePaint.setAlpha(185);
        strokePaint.setStrokeWidth(dp(1.1f));
        canvas.drawPath(garlandPath, strokePaint);

        float bulbR = Math.max(dp(1.6f), Math.min(w, h) * 0.042f);
        for (int i = 0; i < GARLAND_T.length; i++) {
            float t = GARLAND_T[i];
            float omt = 1f - t;
            float bx = omt * omt * gx0 + 2f * omt * t * cx + t * t * gx2;
            float by = omt * omt * gy + 2f * omt * t * gcy + t * t * gy;
            drawBulb(canvas, bx, by, bulbR, ornamentColors[i % 3]);
        }
        for (int i = 0; i < LOWER_X.length; i++) {
            drawBulb(canvas, w * LOWER_X[i], h * LOWER_Y[i], bulbR * 0.92f,
                    ornamentColors[(i + 1) % ornamentColors.length]);
        }

        // Snow trims on the branches are drawn inside drawTier; add a snow dab at the top.
        fillPaint.setColor(snowColor);
        fillPaint.setAlpha(215);
        canvas.drawCircle(cx, h * 0.16f, dp(1.4f), fillPaint);

        // Gold five-point star with soft halo.
        float starCy = h * 0.10f;
        float starR = Math.min(w * 0.14f, h * 0.10f);
        float innerR = starR * 0.45f;
        starPath.reset();
        for (int i = 0; i < 10; i++) {
            float r = (i & 1) == 0 ? starR : innerR;
            double angle = -Math.PI / 2.0 + i * Math.PI / 5.0;
            float px = cx + (float) Math.cos(angle) * r;
            float py = starCy + (float) Math.sin(angle) * r;
            if (i == 0) starPath.moveTo(px, py);
            else starPath.lineTo(px, py);
        }
        starPath.close();
        fillPaint.setColor(starColor);
        fillPaint.setAlpha(48);
        canvas.drawCircle(cx, starCy, starR * 1.8f, fillPaint);
        fillPaint.setAlpha(255);
        canvas.drawPath(starPath, fillPaint);
        fillPaint.setColor(snowColor);
        fillPaint.setAlpha(200);
        canvas.drawCircle(cx, starCy, starR * 0.22f, fillPaint);
    }

    private void drawTier(Canvas canvas, float cx, float apexY, float baseY, float halfW, int alpha) {
        tierPath.reset();
        tierPath.moveTo(cx, apexY);
        tierPath.lineTo(cx - halfW, baseY);
        tierPath.lineTo(cx + halfW, baseY);
        tierPath.close();
        fillPaint.setColor(treeColor);
        fillPaint.setAlpha(alpha);
        canvas.drawPath(tierPath, fillPaint);

        // Frosted snow along the branch.
        strokePaint.setColor(snowColor);
        strokePaint.setAlpha(205);
        strokePaint.setStrokeWidth(dp(1.4f));
        float trimHalf = halfW * 0.74f;
        canvas.drawLine(cx - trimHalf, baseY, cx + trimHalf, baseY, strokePaint);
    }
}
