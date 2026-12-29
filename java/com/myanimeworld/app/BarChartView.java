package com.myanimeworld.app;

import com.myanimeworld.app.ui.Theme;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Horizontal ranking bar chart drawn with Canvas (no external libraries).
 * Each row: rank badge, title on the left, value on the right and a gradient
 * progress bar underneath. Measures its own height based on row count.
 */
public class BarChartView extends View {
    public interface Row {
        String label();
        int value();
    }

    private static int barColor(int index) {
        switch (index % 6) {
            case 0: return Theme.COLOR_PRIMARY;
            case 1: return Theme.COLOR_SECONDARY;
            case 2: return Theme.COLOR_SUCCESS;
            case 3: return Theme.COLOR_CHART_WARM;
            case 4: return Theme.COLOR_INFO;
            default: return Theme.COLOR_CHART_PURPLE;
        }
    }

    private final List<Row> rows;
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emptyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();
    private final RectF badgeRect = new RectF();

    private final float density;
    private final float pad;
    private final float rowH;
    private final float barH;
    private final float radius;
    private final float badgeSize;
    private final float badgeRadius;
    private final float badgeGap;
    private final float valueGap;
    private final float titleCenterOffset;
    private final float barTopOffset;

    public BarChartView(Context c, List<Row> rows) {
        super(c);
        this.rows = rows == null ? new ArrayList<Row>() : rows;
        density = c.getResources().getDisplayMetrics().density;
        float sp = c.getResources().getDisplayMetrics().scaledDensity;

        pad = 2f * density;
        rowH = 48f * density;
        barH = 9f * density;
        radius = barH / 2f;
        badgeSize = 22f * density;
        badgeRadius = 7f * density;
        badgeGap = 10f * density;
        valueGap = 8f * density;
        titleCenterOffset = 12f * density;
        barTopOffset = 28f * density;

        titlePaint.setColor(Theme.COLOR_ON_BG);
        titlePaint.setTextSize(13f * sp);
        titlePaint.setTypeface(Typeface.create(Theme.FONT_MEDIUM, Typeface.NORMAL));

        valuePaint.setColor(Theme.COLOR_TEXT_SOFT);
        valuePaint.setTextSize(12f * sp);
        valuePaint.setTextAlign(Paint.Align.LEFT);
        valuePaint.setTypeface(Typeface.create(Theme.FONT_MEDIUM, Typeface.NORMAL));

        trackPaint.setColor(Theme.COLOR_SURFACE_2);
        trackPaint.setStyle(Paint.Style.FILL);

        badgeBgPaint.setStyle(Paint.Style.FILL);
        badgeTextPaint.setTextSize(11f * sp);
        badgeTextPaint.setTextAlign(Paint.Align.CENTER);
        badgeTextPaint.setTypeface(Typeface.create(Theme.FONT_MEDIUM, Typeface.NORMAL));

        emptyPaint.setColor(Theme.COLOR_ON_SURFACE_DISABLED);
        emptyPaint.setTextSize(13f * sp);
        emptyPaint.setTextAlign(Paint.Align.CENTER);

        StringBuilder description = new StringBuilder("Диаграмма");
        for (int i = 0; i < this.rows.size(); i++) {
            Row row = this.rows.get(i);
            if (row == null) continue;
            description.append(i == 0 ? ": " : "; ")
                    .append(row.label()).append(" — ").append(row.value());
        }
        setContentDescription(description.toString());
    }

    public static Row row(final String label, final int value) {
        return new Row() {
            @Override public String label() { return label; }
            @Override public int value() { return value; }
        };
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int n = rows.isEmpty() ? 1 : rows.size();
        int desired = (int) (getPaddingTop() + getPaddingBottom() + pad * 2 + n * rowH);
        int h = resolveSize(desired, heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (rows.isEmpty()) {
            Paint.FontMetrics fm = emptyPaint.getFontMetrics();
            float ty = h / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText("Пока нет данных", w / 2f, ty, emptyPaint);
            return;
        }

        int max = 0;
        for (Row r : rows) if (r != null && r.value() > max) max = r.value();

        float left = getPaddingLeft() + pad;
        float right = w - getPaddingRight() - pad;
        float top = getPaddingTop() + pad;

        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r == null) continue;
            int accent = barColor(i);
            float rowTop = top + i * rowH;
            float titleCenterY = rowTop + titleCenterOffset;

            // rank badge (rounded square)
            badgeRect.set(left, titleCenterY - badgeSize / 2f,
                    left + badgeSize, titleCenterY + badgeSize / 2f);
            badgeBgPaint.setColor(withAlpha(accent, 0x30));
            canvas.drawRoundRect(badgeRect, badgeRadius, badgeRadius, badgeBgPaint);
            badgeTextPaint.setColor(accent);
            Paint.FontMetrics bfm = badgeTextPaint.getFontMetrics();
            float rankBaseline = titleCenterY - (bfm.ascent + bfm.descent) / 2f;
            canvas.drawText(String.valueOf(i + 1), badgeRect.centerX(), rankBaseline, badgeTextPaint);

            // value label on the right of the title line
            String val = formatValue(r.value()) + " эп.";
            Paint.FontMetrics vfm = valuePaint.getFontMetrics();
            float valueX = right - valuePaint.measureText(val);
            float valueBaseline = titleCenterY - (vfm.ascent + vfm.descent) / 2f;
            canvas.drawText(val, valueX, valueBaseline, valuePaint);

            // title between badge and value
            float contentLeft = left + badgeSize + badgeGap;
            float titleMaxW = Math.max(0f, valueX - valueGap - contentLeft);
            String title = ellipsize(r.label(), titleMaxW, titlePaint);
            Paint.FontMetrics tfm = titlePaint.getFontMetrics();
            float titleBaseline = titleCenterY - (tfm.ascent + tfm.descent) / 2f;
            canvas.drawText(title, contentLeft, titleBaseline, titlePaint);

            // progress track
            float barTop = rowTop + barTopOffset;
            float barBottom = barTop + barH;
            barRect.set(contentLeft, barTop, right, barBottom);
            canvas.drawRoundRect(barRect, radius, radius, trackPaint);

            // proportional gradient bar
            float fraction = max > 0 ? (float) r.value() / (float) max : 0f;
            if (fraction > 1f) fraction = 1f;
            float barW = fraction * (right - contentLeft);
            if (r.value() > 0 && barW < badgeGap) barW = badgeGap;
            if (barW > right - contentLeft) barW = right - contentLeft;
            if (r.value() > 0 && barW > 0f) {
                barPaint.setShader(new LinearGradient(contentLeft, 0f, right, 0f,
                        accent, blend(accent, Theme.COLOR_WHITE, 0.45f), Shader.TileMode.CLAMP));
                barRect.set(contentLeft, barTop, contentLeft + barW, barBottom);
                canvas.drawRoundRect(barRect, radius, radius, barPaint);
            }
        }
    }

    private String formatValue(int v) {
        return String.valueOf(v);
    }

    private String ellipsize(String s, float maxPx, Paint p) {
        if (s == null) return "";
        if (maxPx <= 0f) return "";
        if (p.measureText(s) <= maxPx) return s;
        String ell = "…";
        int end = s.length();
        while (end > 0) {
            String sub = s.substring(0, end).trim() + ell;
            if (p.measureText(sub) <= maxPx) return sub;
            end--;
        }
        return ell;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static int blend(int from, int to, float t) {
        float u = 1f - t;
        int a = Math.round(Color.alpha(from) * u + Color.alpha(to) * t);
        int r = Math.round(Color.red(from) * u + Color.red(to) * t);
        int g = Math.round(Color.green(from) * u + Color.green(to) * t);
        int b = Math.round(Color.blue(from) * u + Color.blue(to) * t);
        return Color.argb(a, r, g, b);
    }
}
