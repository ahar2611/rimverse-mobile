package com.rimdroid.premium;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/**
 * A page's bottom buttons on a phone held upright: two side buttons, then the main one, which takes
 * whatever width they leave. When the labels don't all fit on one line (long languages, a large system
 * font), the side buttons share the first line and the main one gets a full line of its own. Where even
 * that line is too short for the two (a small phone, large text), their labels shrink to fit.
 */
final class FitBar extends ViewGroup {
    private final int height, gap, mainGap, needA, needB;
    private boolean two;

    FitBar(Context c, int height, TextView a, TextView b, View main) {
        super(c);
        this.height = height;
        gap = PdUi.dp(c, 8);
        mainGap = PdUi.dp(c, 10);
        // Taken before fitOneLine shrinks a label: later on they would ask for the shrunk width.
        needA = (int) Math.ceil(PdUi.need(a));
        needB = (int) Math.ceil(PdUi.need(b));
        addView(PdUi.fitOneLine(a));
        addView(PdUi.fitOneLine(b));
        addView(main);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        int tall = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY);
        getChildAt(2).measure(free, tall);
        two = needA + gap + needB + mainGap + getChildAt(2).getMeasuredWidth() > width;
        int a, b, main;
        if (two) {
            // Even halves, unless one label needs more than half.
            int room = width - gap;
            a = PairBar.first(room, 0.5f, needA, needB);
            b = room - a;
            main = width;
        } else {
            a = needA;
            b = needB;
            main = width - a - gap - b - mainGap;
        }
        getChildAt(0).measure(MeasureSpec.makeMeasureSpec(a, MeasureSpec.EXACTLY), tall);
        getChildAt(1).measure(MeasureSpec.makeMeasureSpec(b, MeasureSpec.EXACTLY), tall);
        getChildAt(2).measure(MeasureSpec.makeMeasureSpec(main, MeasureSpec.EXACTLY), tall);
        setMeasuredDimension(width, two ? height * 2 + mainGap : height);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int x = place(getChildAt(0), 0, 0, rtl) + gap;
        x = place(getChildAt(1), x, 0, rtl) + mainGap;
        if (two) place(getChildAt(2), 0, height + mainGap, rtl);
        else place(getChildAt(2), x, 0, rtl);
    }

    private int place(View v, int x, int y, boolean rtl) {
        int w = v.getMeasuredWidth(), left = rtl ? getWidth() - x - w : x;
        v.layout(left, y, left + w, y + height);
        return x + w;
    }
}
