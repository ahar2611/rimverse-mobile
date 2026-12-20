package com.rimdroid.premium;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

import com.rimdroid.Haptics;

/**
 * A folder's switch on the Mods page (L14): all on, all off, or a half state with a dash when
 * only some of its mods are on. Drawn like {@link PdUi#toggle} (amber track when on). A tap from
 * half or off asks for all on; from on, all off: the page does the switching and sets the state.
 */
final class TriSwitch extends View {

    static final int OFF = 0, HALF = 1, ON = 2;

    interface Listener { void wants(boolean allOn); }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private int state;
    private float pos;   // 0 = left (off), 0.5 = middle (half), 1 = right (on)
    private ValueAnimator anim;
    private Listener listener;

    TriSwitch(Context c, int state) {
        super(c);
        this.state = state;
        pos = at(state);
        setClickable(true);
        setFocusable(true);
        TouchHaptics.kind(this, TouchHaptics.NONE);
        setOnClickListener(v -> {
            if (listener == null) return;
            boolean allOn = this.state != ON;
            Haptics.play(this, Haptics.SELECT);
            set(allOn ? ON : OFF);
            listener.wants(allOn);
        });
    }

    void listen(Listener l) { listener = l; }

    int state() { return state; }

    void set(int s) {
        if (s == state) return;
        state = s;
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(pos, at(s));
        anim.setDuration(Motion.ms(getContext(), 220));
        anim.setInterpolator(Motion.GLIDE);
        anim.addUpdateListener(a -> { pos = (float) a.getAnimatedValue(); invalidate(); });
        anim.start();
        sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED);
    }

    private static float at(int s) { return s == ON ? 1f : s == HALF ? 0.5f : 0f; }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(PdUi.dp(getContext(), 52), PdUi.dp(getContext(), 32));
    }

    @Override protected void onDraw(Canvas canvas) {
        float d = getResources().getDisplayMetrics().density;
        float w = getWidth(), h = getHeight();
        float alpha = isEnabled() ? 1f : 0.4f;
        // Track: amber for on, a softer amber for half, the switch's own grey for off.
        int track = state == ON ? PdUi.AMBER : state == HALF ? (PdUi.AMBER & 0x00FFFFFF) | 0x8C000000 : 0x33FFFFFF;
        paint.setColor(track);
        paint.setAlpha(Math.round(Color.alpha(track) * alpha));
        r.set(0, 0, w, h);
        canvas.drawRoundRect(r, h / 2f, h / 2f, paint);
        // Thumb: white when on or half, the switch's off grey when off (24 dp, 16 dp when off like Material 3).
        float big = 12 * d, small = 8 * d;
        float rad = state == OFF && pos < 0.05f ? small : big;
        float cx = 4 * d + big + pos * (w - 8 * d - 2 * big);
        paint.setColor(state == OFF ? 0xFFE9E6DF : 0xFFFFFFFF);
        paint.setAlpha(Math.round(255 * alpha));
        canvas.drawCircle(cx, h / 2f, rad, paint);
        if (state == HALF) {
            paint.setColor(PdUi.ON_AMBER);
            r.set(cx - 5 * d, h / 2f - 1.2f * d, cx + 5 * d, h / 2f + 1.2f * d);
            canvas.drawRoundRect(r, 1.2f * d, 1.2f * d, paint);
        }
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(android.widget.Switch.class.getName());
        info.setCheckable(true);
        info.setChecked(state == ON);
        info.setStateDescription(getContext().getString(state == ON ? com.rimdroid.R.string.pd_mf_state_on
                : state == HALF ? com.rimdroid.R.string.pd_mf_state_some : com.rimdroid.R.string.pd_mf_state_off));
    }

    private static final class Color {
        static int alpha(int c) { return c >>> 24; }
    }
}
