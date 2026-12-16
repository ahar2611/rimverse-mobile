package com.rimdroid.premium;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * Small labels in a row that go on to the next line when they don't fit side by side (badges at a
 * large system font). Children keep their own size, up to the row's width.
 */
final class FlowRow extends ViewGroup {
    private final int gapX, gapY;

    FlowRow(Context c, int gapX, int gapY) {
        super(c);
        this.gapX = gapX;
        this.gapY = gapY;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int max = MeasureSpec.getSize(widthSpec);
        boolean bounded = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED;
        int inner = Math.max(0, max - getPaddingLeft() - getPaddingRight());
        int x = 0, y = 0, lineH = 0, widest = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View ch = getChildAt(i);
            if (ch.getVisibility() == GONE) continue;
            ch.measure(bounded ? MeasureSpec.makeMeasureSpec(inner, MeasureSpec.AT_MOST)
                    : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int w = ch.getMeasuredWidth(), h = ch.getMeasuredHeight();
            if (x > 0 && bounded && x + gapX + w > inner) { y += lineH + gapY; x = 0; lineH = 0; }
            if (x > 0) x += gapX;
            x += w;
            lineH = Math.max(lineH, h);
            widest = Math.max(widest, x);
        }
        int width = widest + getPaddingLeft() + getPaddingRight();
        if (MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY) width = max;
        setMeasuredDimension(width, y + lineH + getPaddingTop() + getPaddingBottom());
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int inner = r - l - getPaddingLeft() - getPaddingRight();
        int x = 0, y = 0, lineH = 0;
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        for (int i = 0; i < getChildCount(); i++) {
            View ch = getChildAt(i);
            if (ch.getVisibility() == GONE) continue;
            int w = ch.getMeasuredWidth(), h = ch.getMeasuredHeight();
            if (x > 0 && x + gapX + w > inner) { y += lineH + gapY; x = 0; lineH = 0; }
            if (x > 0) x += gapX;
            int left = rtl ? r - l - getPaddingRight() - x - w : getPaddingLeft() + x;
            ch.layout(left, getPaddingTop() + y, left + w, getPaddingTop() + y + h);
            x += w;
            lineH = Math.max(lineH, h);
        }
    }
}
