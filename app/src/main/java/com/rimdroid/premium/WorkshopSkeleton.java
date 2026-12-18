package com.rimdroid.premium;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.R;

/**
 * The Workshop while its first page loads: glass placeholders laid out like the real page (the
 * "Runs well on phones" shelf, then the rows, or a grid of cards side by side), with one soft cream
 * shimmer sweeping across all of them at once. When the mods arrive the placeholders fade out one by
 * one, top to bottom, in step with the real items rising in ({@link #reveal}).
 */
final class WorkshopSkeleton extends FrameLayout {
    private static final float PERIOD = 1.6f;       // seconds for one sweep across the screen
    static final long STAGGER_MS = Motion.ROW_GAP_MS, FADE_MS = Motion.FADE_IN;

    private final LinearLayout column;
    private final float dp;

    WorkshopSkeleton(Context c, boolean port, int span, boolean shelf) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        column = new LinearLayout(c);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(port ? dp(12) : 0, 0, port ? dp(12) : 0, 0);
        addView(column, new LayoutParams(-1, -1));
        int gap = dp(port ? 8 : 10);
        if (shelf) {
            LinearLayout box = new LinearLayout(c);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(gap / 2, gap / 2, 0, gap / 2);
            TextView title = PdUi.text(c, c.getString(R.string.pd_wb_shelf), 17, 700, PdUi.TEXT);
            title.setPadding(dp(4), dp(4), dp(4), dp(8));
            box.addView(title);
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < 3; i++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(port ? 168 : 200), -2);
                lp.setMarginEnd(dp(10));
                row.addView(card(c, dp(port ? 168 : 200)), lp);
            }
            box.addView(row);
            column.addView(box);
        }
        if (port) {
            for (int i = 0; i < 8; i++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.setMargins(gap / 2, gap / 2, gap / 2, gap / 2);
                column.addView(row(c), lp);
            }
        } else {
            for (int r = 0; r < 3; r++) {
                LinearLayout line = new LinearLayout(c);
                line.setOrientation(LinearLayout.HORIZONTAL);
                for (int i = 0; i < span; i++) {
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
                    lp.setMargins(gap / 2, gap / 2, gap / 2, gap / 2);
                    line.addView(card(c, 0), lp);
                }
                column.addView(line);
            }
        }
    }

    /**
     * Fades the placeholders out top to bottom (shelf cards, then each row or grid line), the same
     * stagger the real items use to come in. Ends hidden.
     */
    void reveal(Runnable done) {
        if (!Motion.on(getContext())) { setVisibility(GONE); if (done != null) done.run(); return; }
        int k = 0;
        for (int i = 0; i < column.getChildCount(); i++) {
            View v = column.getChildAt(i);
            v.animate().alpha(0f).setStartDelay(STAGGER_MS * k++).setDuration(FADE_MS).start();
        }
        postDelayed(() -> {
            setVisibility(GONE);
            for (int i = 0; i < column.getChildCount(); i++) column.getChildAt(i).setAlpha(1f);
            if (done != null) done.run();
        }, STAGGER_MS * k + FADE_MS);
    }

    private View card(Context c, int widthPx) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(GlassLook.of(c, PdUi.CARD_RADIUS));
        card.setClipToOutline(true);
        // The picture: 16:10, as on the real card.
        View pic = new Bar(c, 0) {
            @Override protected void onMeasure(int w, int h) {
                int width = MeasureSpec.getSize(w);
                setMeasuredDimension(width, width * 10 / 16);
            }
        };
        card.addView(pic, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(12), dp(12), dp(12), dp(14));
        words.addView(new Bar(c, 6), bar(0.7f, 12, 0));
        words.addView(new Bar(c, 6), bar(0.5f, 10, 8));
        words.addView(new Bar(c, 6), bar(0.8f, 10, 7));
        card.addView(words, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    private View row(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(8), dp(12), dp(8));
        row.setBackground(GlassLook.of(c, PdUi.CARD_RADIUS));
        row.addView(new Bar(c, 14), new LinearLayout.LayoutParams(dp(112), dp(70)));
        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(dp(12), 0, dp(10), 0);
        words.addView(new Bar(c, 6), bar(0.85f, 12, 0));
        words.addView(new Bar(c, 6), bar(0.55f, 10, 9));
        words.addView(new Bar(c, 6), bar(0.75f, 10, 7));
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(new Bar(c, 20), new LinearLayout.LayoutParams(dp(40), dp(40)));
        return row;
    }

    /** A text line's placeholder: a share of the column's width, a height and a gap above (dp). */
    private LinearLayout.LayoutParams bar(float share, int height, int top) {
        ShareParams lp = new ShareParams(dp(height), share);
        lp.topMargin = dp(top);
        return lp;
    }

    /** LinearLayout can't size a child by a share of its width: Bar reads this in onMeasure. */
    private static final class ShareParams extends LinearLayout.LayoutParams {
        final float share;
        ShareParams(int height, float share) { super(ViewGroup.LayoutParams.MATCH_PARENT, height); this.share = share; }
    }

    private int dp(float v) { return Math.round(v * dp); }

    /**
     * One placeholder block. Every block shares one shimmer: its band is placed in window
     * coordinates from the clock, so the light sweeps across all the blocks as one diagonal wave.
     */
    private static class Bar extends View {
        private static final int BASE = 0x14F4F1EA, LIGHT = 0x3DFFF6E4;
        private final float radius;
        private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Matrix m = new Matrix();
        private final int[] at = new int[2];
        private LinearGradient band;
        private float bandWidth;

        Bar(Context c, float radiusDp) {
            super(c);
            radius = radiusDp * c.getResources().getDisplayMetrics().density;
            base.setColor(BASE);
        }

        @Override protected void onMeasure(int w, int h) {
            super.onMeasure(w, h);
            if (getLayoutParams() instanceof ShareParams) {
                setMeasuredDimension(Math.round(MeasureSpec.getSize(w) * ((ShareParams) getLayoutParams()).share), getMeasuredHeight());
            }
        }

        @Override protected void onDraw(Canvas c) {
            r.set(0, 0, getWidth(), getHeight());
            c.drawRoundRect(r, radius, radius, base);
            View root = getRootView();
            float screen = root.getWidth();
            if (screen <= 0) return;
            if (band == null || bandWidth != screen) {
                bandWidth = screen;
                float half = screen * 0.18f;
                band = new LinearGradient(-half, 0, half, 0, new int[]{0, LIGHT, 0}, null, Shader.TileMode.CLAMP);
                glow.setShader(band);
            }
            // The shimmer is an ambient loop: it rests easing off (low battery, hot).
            boolean moving = Motion.on(getContext()) && !Motion.easedOff(getContext()) && isShown();
            float t = moving ? (SystemClock.uptimeMillis() % (long) (PERIOD * 1000)) / (PERIOD * 1000f) : 0.35f;
            getLocationInWindow(at);
            // Sweep from just off the left edge to just off the right; tilted, so lower blocks trail.
            float x = -screen * 0.3f + screen * 1.6f * t - at[0] - at[1] * 0.25f;
            m.setTranslate(x, 0);
            band.setLocalMatrix(m);
            c.drawRoundRect(r, radius, radius, glow);
            if (moving) postInvalidateOnAnimation();
        }
    }
}
