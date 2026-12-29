package com.myanimeworld.app;

import com.myanimeworld.app.ui.Theme;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Segmented donut chart with a centered total, drawn with Canvas
 * (no external libraries). Slices with value <= 0 are not painted.
 */
public class DonutChartView extends View {
    public static final class Slice {
        public final String label;
        public final int value;
        public final int color;

        public Slice(String label, int value, int color) {
            this.label = label;
            this.value = value;
            this.color = color;
        }
    }

    private static final float VIEW_HEIGHT_DP = 196f;
    private static final float STROKE_DP = 22f;

    private final List<Slice> slices;
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint totalPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint captionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ringRect = new RectF();

    private final float density;
    private final float strokeW;

    public DonutChartView(Context c, List<Slice> slices) {
        super(c);
        this.slices = slices == null ? new ArrayList<Slice>() : slices;
        density = c.getResources().getDisplayMetrics().density;
        float sp = c.getResources().getDisplayMetrics().scaledDensity;
        strokeW = STROKE_DP * density;

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(strokeW);
        arcPaint.setStrokeCap(Paint.Cap.BUTT);

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(strokeW);
        trackPaint.setColor(Theme.COLOR_SURFACE_2);

        totalPaint.setColor(Theme.COLOR_ON_BG);
        totalPaint.setTextAlign(Paint.Align.CENTER);
        totalPaint.setTypeface(Typeface.create(Theme.FONT_MEDIUM, Typeface.NORMAL));
        totalPaint.setTextSize(30f * sp);

        captionPaint.setColor(Theme.COLOR_ON_SURFACE_VARIANT);
        captionPaint.setTextAlign(Paint.Align.CENTER);
        captionPaint.setTextSize(12f * sp);

        int total = 0;
        StringBuilder cd = new StringBuilder("Статусы библиотеки");
        for (Slice slice : this.slices) {
            if (slice == null) continue;
            if (slice.value > 0) total += slice.value;
            cd.append("; ").append(slice.label).append(" ").append(Math.max(0, slice.value));
        }
        cd.append(", всего ").append(total);
        setContentDescription(cd.toString());
    }

    public static Slice slice(String label, int value, int color) {
        return new Slice(label, value, color);
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int desired = (int) (VIEW_HEIGHT_DP * density) + getPaddingTop() + getPaddingBottom();
        int h = resolveSize(desired, heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w / 2f;
        float cy = h / 2f;
        float radius = Math.min(w, h) / 2f - strokeW / 2f - 4f * density;
        if (radius <= 0f) radius = Math.max(1f, Math.min(w, h) / 2f - 2f);
        ringRect.set(cx - radius, cy - radius, cx + radius, cy + radius);

        canvas.drawCircle(cx, cy, radius, trackPaint);

        int total = 0;
        int active = 0;
        for (Slice slice : slices) {
            if (slice != null && slice.value > 0) {
                total += slice.value;
                active++;
            }
        }
        if (total > 0) {
            float gap = active > 1 ? 2.5f : 0f;
            float available = 360f - gap * active;
            float angle = -90f;
            for (Slice slice : slices) {
                if (slice == null || slice.value <= 0) continue;
                float sweep = available * (float) slice.value / (float) total;
                arcPaint.setColor(slice.color);
                if (active == 1) {
                    canvas.drawCircle(cx, cy, radius, arcPaint);
                } else {
                    canvas.drawArc(ringRect, angle, sweep, false, arcPaint);
                }
                angle += sweep + gap;
            }
        }

        Paint.FontMetrics tfm = totalPaint.getFontMetrics();
        float totalCenterY = cy - 7f * density;
        float totalBaseline = totalCenterY - (tfm.ascent + tfm.descent) / 2f;
        canvas.drawText(String.valueOf(total), cx, totalBaseline, totalPaint);

        String caption = total == 0 ? "нет данных" : pluralTitles(total);
        Paint.FontMetrics cfm = captionPaint.getFontMetrics();
        float captionCenterY = cy + 17f * density;
        float captionBaseline = captionCenterY - (cfm.ascent + cfm.descent) / 2f;
        canvas.drawText(caption, cx, captionBaseline, captionPaint);
    }

    private static String pluralTitles(int n) {
        int mod10 = Math.abs(n) % 10;
        int mod100 = Math.abs(n) % 100;
        if (mod10 == 1 && mod100 != 11) return "тайтл";
        if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) return "тайтла";
        return "тайтлов";
    }
}
