package com.rimdroid.premium;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.rimdroid.R;

/**
 * Play, once tapped, turns into the start's progress pill: the cream button fades to glass, the
 * play mark becomes a turning ring, the label says what is happening, a thin bar starts to fill
 * and the bottom bar steps back. The game's cover picks the bar up where it ends (StartCover).
 */
final class PlayMorph {
    /** Where the pill's bar stops; the cover carries on from here. */
    static final float HANDOFF = 0.08f;
    private static final int CREAM = 0xFFF3EFE6;

    private final Activity a;
    private final LinearLayout play;
    private final TextView label;
    private final ImageView icon;
    private final View more, nav;
    private final Drawable oldBackground, oldIcon;
    private final CharSequence oldText;
    private final int oldTextColor;
    private final int oldMoreWidth, oldMoreMargin, oldPlayWidth;
    private final Bar bar;
    private ValueAnimator spin, fill;

    private PlayMorph(Activity a) {
        this.a = a;
        play = a.findViewById(R.id.pd_play);
        label = a.findViewById(R.id.pd_play_text);
        icon = play.getChildAt(0) instanceof ImageView ? (ImageView) play.getChildAt(0) : null;
        more = a.findViewById(R.id.pd_more);
        nav = a.findViewById(R.id.pd_nav);
        oldBackground = play.getBackground();
        oldIcon = icon != null ? icon.getDrawable() : null;
        oldText = label.getText();
        oldTextColor = label.getCurrentTextColor();
        ViewGroup.MarginLayoutParams ml = more != null ? (ViewGroup.MarginLayoutParams) more.getLayoutParams() : null;
        oldMoreWidth = ml != null ? ml.width : 0;
        oldMoreMargin = ml != null ? ml.getMarginEnd() : 0;
        oldPlayWidth = play.getLayoutParams().width;
        bar = new Bar(a.getResources().getDisplayMetrics().density);
        boundsKeeper = (v, l, t, r, b, ol, ot, or, ob) -> bar.setBounds(0, 0, r - l, b - t);
    }

    /** Morphs Play; returns the morph so it can be put back once the player is home again. */
    static PlayMorph start(Activity a, boolean gettingSaves) {
        PlayMorph m = new PlayMorph(a);
        m.run(gettingSaves);
        return m;
    }

    private void run(boolean gettingSaves) {
        float d = a.getResources().getDisplayMetrics().density;
        // Cream fades to glass underneath.
        Drawable glass = GlassLook.of(a, PdUi.BUTTON_RADIUS);
        Drawable cream = oldBackground != null ? oldBackground.mutate() : null;
        LayerDrawable bg = cream != null ? new LayerDrawable(new Drawable[]{glass, cream}) : new LayerDrawable(new Drawable[]{glass});
        play.setBackground(bg);
        play.setClickable(false);
        play.getOverlay().add(bar);
        bar.setBounds(0, 0, play.getWidth(), play.getHeight());
        play.addOnLayoutChangeListener(boundsKeeper);

        ArgbEvaluator argb = new ArgbEvaluator();
        ValueAnimator fade = ValueAnimator.ofFloat(0f, 1f);
        fade.setDuration(Motion.ms(a, 260));
        fade.setInterpolator(new DecelerateInterpolator());
        fade.addUpdateListener(v -> {
            float f = (float) v.getAnimatedValue();
            if (cream != null) cream.setAlpha(Math.round(255 * (1f - f)));
            label.setTextColor((int) argb.evaluate(f, oldTextColor, CREAM));
            bar.setAlpha(f);
        });
        fade.start();

        label.animate().alpha(0f).setDuration(Motion.ms(a, 110)).withEndAction(() -> {
            label.setText(gettingSaves ? R.string.pd_start_saves : R.string.pd_start_step_game);
            label.animate().alpha(1f).setDuration(Motion.ms(a, 160)).start();
        }).start();
        if (icon != null) {
            icon.setImageDrawable(new Ring(d));
            icon.setRotation(0);
            spin = ValueAnimator.ofFloat(0f, 360f);
            spin.setDuration(900);   // a spinner goes round even with motion off: it says work is under way
            spin.setRepeatCount(ValueAnimator.INFINITE);
            spin.setInterpolator(new LinearInterpolator());
            spin.addUpdateListener(v -> icon.setRotation((float) v.getAnimatedValue()));
            spin.start();
        }

        // The pill takes the whole row; the bottom bar steps back.
        if (more != null && more.getVisibility() == View.VISIBLE && oldMoreWidth > 0) {
            ValueAnimator shrink = ValueAnimator.ofFloat(1f, 0f);
            shrink.setDuration(Motion.ms(a, 260));
            shrink.setInterpolator(new DecelerateInterpolator());
            int grow = oldMoreWidth + oldMoreMargin;
            shrink.addUpdateListener(v -> {
                float f = (float) v.getAnimatedValue();
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) more.getLayoutParams();
                lp.width = Math.round(oldMoreWidth * f);
                lp.setMarginEnd(Math.round(oldMoreMargin * f));
                more.setLayoutParams(lp);
                more.setAlpha(f);
                if (oldPlayWidth > 0) {   // a fixed-width Play (landscape) takes the room
                    ViewGroup.LayoutParams pl = play.getLayoutParams();
                    pl.width = oldPlayWidth + Math.round(grow * (1f - f));
                    play.setLayoutParams(pl);
                }
            });
            shrink.start();
        }
        if (nav != null) nav.animate().alpha(0.28f).translationY(10 * d).setDuration(Motion.ms(a, 260)).start();

        fill = ValueAnimator.ofFloat(0f, HANDOFF);
        fill.setDuration(Motion.ms(a, 900));
        fill.setInterpolator(new DecelerateInterpolator(1.6f));
        fill.addUpdateListener(v -> bar.set((float) v.getAnimatedValue()));
        fill.start();
    }

    private final View.OnLayoutChangeListener boundsKeeper;

    /**
     * The game is in front: nothing goes round behind it any more. Android runs an endless animation on
     * in an app nobody sees, unless the phone's maker left its own brake for that on; {@link #undo} comes
     * before this Home is seen again.
     */
    void rest() {
        if (spin != null) spin.cancel();
    }

    /** Back as it was: cream Play, the more button, the bottom bar. */
    void undo() {
        if (spin != null) spin.cancel();
        if (fill != null) fill.cancel();
        play.removeOnLayoutChangeListener(boundsKeeper);
        play.getOverlay().remove(bar);
        if (oldBackground != null) oldBackground.setAlpha(255);
        play.setBackground(oldBackground);
        play.setClickable(true);
        label.animate().cancel();
        label.setAlpha(1f);
        label.setText(oldText);
        label.setTextColor(oldTextColor);
        if (icon != null) { icon.setRotation(0); icon.setImageDrawable(oldIcon); }
        if (more != null) {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) more.getLayoutParams();
            lp.width = oldMoreWidth;
            lp.setMarginEnd(oldMoreMargin);
            more.setLayoutParams(lp);
            more.setAlpha(1f);
        }
        ViewGroup.LayoutParams pl = play.getLayoutParams();
        pl.width = oldPlayWidth;
        play.setLayoutParams(pl);
        if (nav != null) { nav.animate().cancel(); nav.setAlpha(1f); nav.setTranslationY(0); }
    }

    /** A cream arc on a faint ring: turned by the morph. */
    private static final class Ring extends Drawable {
        private final Paint faint = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float stroke;

        Ring(float d) {
            stroke = 2.5f * d;
            for (Paint p : new Paint[]{faint, arc}) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(stroke);
                p.setStrokeCap(Paint.Cap.ROUND);
            }
            faint.setColor(0x33F3EFE6);
            arc.setColor(CREAM);
        }

        @Override public void draw(Canvas c) {
            r.set(getBounds());
            r.inset(stroke, stroke);
            c.drawOval(r, faint);
            c.drawArc(r, -90, 90, false, arc);
        }

        @Override public int getIntrinsicWidth() { return -1; }
        @Override public int getIntrinsicHeight() { return -1; }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** The thin bar along the pill's lower edge, inset like the label. */
    private static final class Bar extends Drawable {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float d;
        private float f, alpha;

        Bar(float d) {
            this.d = d;
            track.setColor(0x29F3EFE6);
            fill.setColor(CREAM);
        }

        void set(float v) { f = v; invalidateSelf(); }

        void setAlpha(float a) { alpha = a; invalidateSelf(); }

        @Override public void draw(Canvas c) {
            if (alpha <= 0) return;
            android.graphics.Rect b = getBounds();
            float h = 3 * d, side = 20 * d, bottom = 11 * d;
            r.set(b.left + side, b.bottom - bottom - h, b.right - side, b.bottom - bottom);
            track.setAlpha(Math.round(0x29 * alpha));
            fill.setAlpha(Math.round(255 * alpha));
            c.drawRoundRect(r, h / 2, h / 2, track);
            r.right = r.left + Math.max(h, r.width() * Math.min(1f, f));
            c.drawRoundRect(r, h / 2, h / 2, fill);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
