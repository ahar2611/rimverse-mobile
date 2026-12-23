package com.rimdroid.premium;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** Actions of the same width in one row, or in two rows of half as many when a word would be cut. */
final class ActionGrid extends ViewGroup {
    private int columns = 1;

    ActionGrid(Context c) { super(c); }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w), inner = Math.max(0, width - getPaddingLeft() - getPaddingRight()), n = getChildCount();
        columns = Math.max(1, n);
        int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        for (int i = 0; i < n && n > 2; i++) {
            View v = getChildAt(i);
            v.measure(free, free);
            if (v.getMeasuredWidth() > inner / n) { columns = (n + 1) / 2; break; }
        }
        int cell = MeasureSpec.makeMeasureSpec(inner / columns, MeasureSpec.EXACTLY), high = 0;
        for (int i = 0; i < n; i++) {
            getChildAt(i).measure(cell, free);
            high = Math.max(high, getChildAt(i).getMeasuredHeight());
        }
        for (int i = 0; i < n; i++) getChildAt(i).measure(cell, MeasureSpec.makeMeasureSpec(high, MeasureSpec.EXACTLY));
        int rows = (n + columns - 1) / columns;
        setMeasuredDimension(width, resolveSize(rows * high + getPaddingTop() + getPaddingBottom(), h));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            int col = i % columns, w = v.getMeasuredWidth(), h = v.getMeasuredHeight();
            int x = getPaddingLeft() + (rtl ? columns - 1 - col : col) * w, y = getPaddingTop() + i / columns * h;
            v.layout(x, y, x + w, y + h);
        }
    }
}
