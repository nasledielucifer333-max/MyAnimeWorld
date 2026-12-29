package com.myanimeworld.app;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

/** Minimal flow layout that wraps children into rows (chips, tags, episodes). */
public class FlowLayout extends ViewGroup {
    private int hGap;
    private int vGap;

    public FlowLayout(Context c) {
        super(c);
        init(c);
    }

    public FlowLayout(Context c, AttributeSet a) {
        super(c, a);
        init(c);
    }

    private void init(Context c) {
        float d = c.getResources().getDisplayMetrics().density;
        hGap = Math.round(8 * d);
        vGap = Math.round(8 * d);
    }

    public void setGaps(int hPx, int vPx) {
        hGap = hPx;
        vGap = vPx;
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int maxW = widthMode == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE / 2 : widthSize - getPaddingLeft() - getPaddingRight();
        int x = 0, y = 0, rowH = 0, maxRowW = 0;
        int count = getChildCount();
        for (int i = 0; i < count; i++) {
            View ch = getChildAt(i);
            if (ch.getVisibility() == GONE) continue;
            measureChild(ch, MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), heightMeasureSpec);
            int cw = ch.getMeasuredWidth();
            int chh = ch.getMeasuredHeight();
            if (x > 0 && x + cw > maxW) {
                y += rowH + vGap;
                x = 0;
                rowH = 0;
            }
            if (cw > maxRowW) maxRowW = cw;
            x += cw + hGap;
            if (chh > rowH) rowH = chh;
        }
        int totalH = getPaddingTop() + getPaddingBottom() + y + rowH;
        int totalW = maxRowW + getPaddingLeft() + getPaddingRight();
        if (widthMode != MeasureSpec.UNSPECIFIED) totalW = widthSize;
        setMeasuredDimension(totalW, resolveSize(totalH, heightMeasureSpec));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int maxW = r - l - getPaddingLeft() - getPaddingRight();
        int x = 0, y = getPaddingTop(), rowH = 0;
        int count = getChildCount();
        for (int i = 0; i < count; i++) {
            View ch = getChildAt(i);
            if (ch.getVisibility() == GONE) continue;
            int cw = ch.getMeasuredWidth();
            int chh = ch.getMeasuredHeight();
            if (x > 0 && x + cw > maxW) {
                y += rowH + vGap;
                x = 0;
                rowH = 0;
            }
            ch.layout(getPaddingLeft() + x, y, getPaddingLeft() + x + cw, y + chh);
            x += cw + hGap;
            if (chh > rowH) rowH = chh;
        }
    }
}
