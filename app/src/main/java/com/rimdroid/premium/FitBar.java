package com.rimdroid.premium;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * A page's bottom buttons on a phone held upright: two side buttons, then the main one, which takes
 * whatever width they leave. When the labels don't all fit on one line (long languages, a large system
 * font), the side buttons share the first line and the main one gets a full line of its own, so no
 * label is ever squeezed away.
 */
final class FitBar extends ViewGroup {
    private final int height, gap, mainGap;
    private boolean two;

    FitBar(Context c, int height, View a, View b, View main) {
        super(c);
        this.height = height;
        gap = PdUi.dp(c, 8);
        mainGap = PdUi.dp(c, 10);
        addView(a);
        addView(b);
        addView(main);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        int tall = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY);
        int[] want = new int[3];
        for (int i = 0; i < 3; i++) {
            getChildAt(i).measure(free, tall);
            want[i] = getChildAt(i).getMeasuredWidth();
        }
        two = want[0] + gap + want[1] + mainGap + want[2] > width;
        int a, b, main;
        if (two) {
            // Even halves, unless one label needs more than half.
            int room = width - gap;
            a = room / 2;
            if (want[1] > room - a) a = Math.max(room - want[1], Math.min(want[0], room / 3));
            else if (want[0] > a) a = Math.min(want[0], room - Math.min(want[1], room / 3));
            b = room - a;
            main = width;
        } else {
            a = want[0];
            b = want[1];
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
