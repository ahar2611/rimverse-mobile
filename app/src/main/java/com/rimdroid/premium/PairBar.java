package com.rimdroid.premium;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;

import java.util.function.Supplier;

/**
 * Two buttons side by side, each with its share of the width. A label that needs more than its share
 * takes it from the other button, as far as that one can spare it: a long "Paste link" beside a short
 * "Browse" was cut in Greek, Hungarian and Ukrainian on a phone held sideways, with room to spare next to it.
 */
final class PairBar extends LinearLayout {
    private final View a, b;
    private final float share;
    private final int gap;
    private final Supplier<Float> needA, needB;

    /** {@code share}: the first button's part of the width (0.5: halves). The needs are full widths, in pixels. */
    PairBar(Context c, int height, int gap, float share, View a, Supplier<Float> needA, View b, Supplier<Float> needB) {
        super(c);
        this.a = a;
        this.b = b;
        this.share = share;
        this.gap = gap;
        this.needA = needA;
        this.needB = needB;
        setGravity(Gravity.CENTER_VERTICAL);
        setBaselineAligned(false);   // else the two labels' baselines push one button down
        addView(a, new LayoutParams(0, height));
        LayoutParams lp = new LayoutParams(0, height);
        lp.setMarginStart(gap);
        addView(b, lp);
    }

    @Override protected void onMeasure(int w, int h) {
        int room = MeasureSpec.getSize(w) - getPaddingLeft() - getPaddingRight() - gap;
        int first = first(Math.max(0, room), share, needA.get(), needB.get());
        a.getLayoutParams().width = first;
        b.getLayoutParams().width = Math.max(0, room - first);
        super.onMeasure(w, h);
    }

    /** The first button's width: its share where both labels fit, else by what they need. */
    static int first(int room, float share, float needA, float needB) {
        int even = Math.round(room * share);
        if (needA <= even && needB <= room - even) return even;
        if (needA + needB >= room) return Math.round(room * needA / (needA + needB));
        return needA > even ? (int) Math.ceil(needA) : room - (int) Math.ceil(needB);
    }
}
