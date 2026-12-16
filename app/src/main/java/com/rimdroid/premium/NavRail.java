package com.rimdroid.premium;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;

import com.rimdroid.R;

/**
 * The launcher's rail (landscape) or bottom bar (portrait), with the light pill under the page
 * that's open. Picking another page stretches the pill across like an iPhone tab bar: its front edge
 * moves on Snappy and its back edge on Smooth, so it stretches, then settles on the new item. Each
 * item's icon and label switch colour as the pill's edges pass their middle, so a dark icon never
 * sits on bare glass. The pill is drawn over the rail's glass and under the items.
 */
public final class NavRail extends LinearLayout {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float radius;
    /** The pill now (in this view's coordinates); empty before the first pick. */
    private final RectF pill = new RectF();
    private final RectF from = new RectF(), to = new RectF();
    private View selected;
    private ValueAnimator move;

    public NavRail(Context c, AttributeSet attrs) {
        super(c, attrs);
        fill.setColor(c.getColor(R.color.pd_rail_active));
        radius = 16 * c.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        // Items keep their pill place when the rail lays out again (rotation, a font change).
        addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (selected != null && (move == null || !move.isRunning())) {
                bounds(selected, pill);
                invalidate();
            }
        });
    }

    /** Puts the pill under {@code item} (one of this rail's children; null for none). */
    void select(View item, boolean animate) {
        if (item == selected) return;
        View old = selected;
        selected = item;
        if (move != null) move.cancel();
        if (item == null) {
            pill.setEmpty();
            for (int i = 0; i < getChildCount(); i++) getChildAt(i).setSelected(false);
            invalidate();
            return;
        }
        boolean laidOut = item.getWidth() > 0;
        if (!animate || old == null || pill.isEmpty() || !laidOut || !Motion.on(getContext())) {
            for (int i = 0; i < getChildCount(); i++) getChildAt(i).setSelected(getChildAt(i) == item);
            if (laidOut) bounds(item, pill);
            else post(() -> { if (selected == item) { bounds(item, pill); invalidate(); } });
            invalidate();
            return;
        }
        from.set(pill);
        bounds(item, to);
        boolean vertical = getOrientation() == VERTICAL;
        boolean forward = vertical ? to.centerY() > from.centerY() : to.centerX() > from.centerX();
        float total = Motion.SMOOTH.ms;
        float snappyShare = Motion.SNAPPY.ms / total;
        move = ValueAnimator.ofFloat(0f, 1f);
        move.setDuration(Motion.SMOOTH.ms);
        move.setInterpolator(Motion.LINEAR);
        move.addUpdateListener(a -> {
            float f = a.getAnimatedFraction();
            float lead = Motion.SNAPPY.getInterpolation(Math.min(1f, f / snappyShare));
            float trail = Motion.SMOOTH.getInterpolation(f);
            // Forward, the far edge leads; back, the near edge does.
            float lo = forward ? trail : lead, hi = forward ? lead : trail;
            if (vertical) {
                pill.set(lerp(from.left, to.left, trail), lerp(from.top, to.top, lo),
                        lerp(from.right, to.right, trail), lerp(from.bottom, to.bottom, hi));
            } else {
                pill.set(lerp(from.left, to.left, lo), lerp(from.top, to.top, trail),
                        lerp(from.right, to.right, hi), lerp(from.bottom, to.bottom, trail));
            }
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                float mid = vertical ? c.getTop() + c.getHeight() / 2f : c.getLeft() + c.getWidth() / 2f;
                float a0 = vertical ? pill.top : pill.left, a1 = vertical ? pill.bottom : pill.right;
                // Anything the pill covers reads dark on it, the items it crosses too.
                c.setSelected(mid >= a0 && mid <= a1);
            }
            invalidate();
        });
        Motion.after(move, () -> {
            for (int i = 0; i < getChildCount(); i++) getChildAt(i).setSelected(getChildAt(i) == item);
            bounds(item, pill);
            invalidate();
        });
        move.start();
    }

    private static float lerp(float a, float b, float f) { return a + (b - a) * f; }

    private static void bounds(View item, RectF out) {
        out.set(item.getLeft(), item.getTop(), item.getRight(), item.getBottom());
    }

    @Override
    protected void dispatchDraw(Canvas c) {
        if (!pill.isEmpty()) c.drawRoundRect(pill, radius, radius, fill);
        super.dispatchDraw(c);
    }
}
