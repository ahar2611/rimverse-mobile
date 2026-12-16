package com.rimdroid.premium;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewPropertyAnimator;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;

import com.rimdroid.LauncherPreferences;
import com.rimdroid.R;

/**
 * The launcher's one motion language (v2, iPhone-style; the in-game mod's MobileMotion uses the same
 * numbers). Everything that moves runs on one of four springs, defined the SwiftUI way by a response
 * (how quick) and a damping (1 = no overshoot):
 * <ul>
 * <li>{@link #SMOOTH} 0.45 s / 0.88: anything that arrives or moves (pages, sheets, rows, a pill's back edge).</li>
 * <li>{@link #SNAPPY} 0.32 s / 0.82: small fast moves (a pill's front edge, an old page stepping aside).</li>
 * <li>{@link #BOUNCY} 0.42 s / 0.68: a press letting go, badges and ticks popping in, the Thrumbo's bubble.</li>
 * <li>{@link #QUICK} 0.28 s / 1.0: everything that closes.</li>
 * </ul>
 * Content fades are short and straight (in 160 ms, out 90 ms). Every animation starts from where the
 * view is now, so a new one takes over smoothly. With Android's "Remove animations" or our own
 * Animations switch off (Settings > Theme) everything snaps; Android's animator scale stretches the
 * springs like any animation. Ease off (low battery or a hot phone) keeps the springs but drops the
 * extras: row staggers, the page tuck behind sheets and the Home art's zoom.
 */
final class Motion {
    private Motion() {}

    /** A spring as a time curve: x(t) runs from 0 to 1 over the time it takes to settle. */
    static final class Spring implements TimeInterpolator {
        final float response, damping;
        /** Milliseconds until it stays within 0.1 % of its target. */
        final long ms;
        private final double w, wd, zw;

        Spring(float response, float damping) {
            this.response = response;
            this.damping = damping;
            w = 2 * Math.PI / response;
            zw = damping * w;
            wd = damping < 1 ? w * Math.sqrt(1 - damping * damping) : 0;
            long last = 0;
            for (int t = 1; t <= 3000; t++) if (Math.abs(1 - at(t / 1000.0)) >= 0.001) last = t;
            ms = last + 1;
        }

        /** Where the spring is after {@code t} seconds (0 = start, 1 = target). */
        double at(double t) {
            if (damping >= 1) return 1 - Math.exp(-w * t) * (1 + w * t);
            return 1 - Math.exp(-zw * t) * (Math.cos(wd * t) + zw / wd * Math.sin(wd * t));
        }

        @Override public float getInterpolation(float f) {
            if (f >= 1f) return 1f;
            return (float) at(f * ms / 1000.0);
        }
    }

    static final Spring SMOOTH = new Spring(0.45f, 0.88f);
    static final Spring SNAPPY = new Spring(0.32f, 0.82f);
    static final Spring BOUNCY = new Spring(0.42f, 0.68f);
    static final Spring QUICK = new Spring(0.28f, 1f);

    /** Content fades: in, out. */
    static final long FADE_IN = 160, FADE_OUT = 90;
    /** A press goes down this far in {@link #PRESS_MS}, on the Glide curve. */
    static final float PRESS_SCALE = 0.95f;
    static final long PRESS_MS = 70;
    static final TimeInterpolator GLIDE = new PathInterpolator(0.2f, 0.8f, 0.2f, 1f);
    static final TimeInterpolator LINEAR = new LinearInterpolator();
    /** Lists on first show: rows rise this far, this far apart, at most this many. */
    static final float ROW_RISE_DP = 22;
    static final long ROW_GAP_MS = 25;
    static final int ROW_MAX = 8;

    private static final String KEY_ON = "pd_animations";

    // ---- on / off ----

    /** The Animations switch in Settings > Theme (on by default). */
    static boolean switchedOn() {
        try {
            return LauncherPreferences.requireSingleton().getSharedPrefs().getBoolean(KEY_ON, true);
        } catch (Throwable t) {
            return true;
        }
    }

    static void setSwitchedOn(boolean on) {
        LauncherPreferences.requireSingleton().getSharedPrefs().edit().putBoolean(KEY_ON, on).apply();
    }

    /** Whether our UI moves at all: Android's animations are on and so is our switch. */
    static boolean on(Context c) {
        return ValueAnimator.areAnimatorsEnabled() && switchedOn();
    }

    private static long easedAt = -1;
    private static boolean eased;

    /**
     * Ease off: the "Ease off when low or hot" switch is on and the battery is under 15 % and not
     * charging, or the phone runs hot. Read at most every 10 s.
     */
    static boolean easedOff(Context c) {
        long now = SystemClock.elapsedRealtime();
        if (easedAt >= 0 && now - easedAt < 10_000) return eased;
        easedAt = now;
        boolean e = false;
        try {
            if (PerfPreset.easeOffSwitch()) {
                Intent b = c.getApplicationContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (b != null) {
                    int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    int plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                    int pct = level >= 0 && scale > 0 ? level * 100 / scale : -1;
                    e = plugged == 0 && pct >= 0 && pct < PerfPreset.LOW_PERCENT;
                }
                PowerManager pm = c.getSystemService(PowerManager.class);
                if (pm != null && pm.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_MODERATE) e = true;
            }
        } catch (Throwable ignored) {
            // Unknown counts as cool and charged.
        }
        eased = e;
        return e;
    }

    /** The extras (staggers, the tuck behind sheets, the art zoom): only with motion on and not easing off. */
    static boolean extras(Context c) {
        return on(c) && !easedOff(c);
    }

    /** {@code ms}, or 0 with motion off. */
    static long ms(Context c, long ms) {
        return on(c) ? ms : 0;
    }

    // ---- building blocks ----

    /** The view's animator on a spring, from where it is now (a running one is taken over). */
    static ViewPropertyAnimator spring(View v, Spring s) {
        return v.animate().setStartDelay(0).setDuration(ms(v.getContext(), s.ms)).setInterpolator(s);
    }

    /** A straight fade of the view's animator: in (160 ms) or out (90 ms). */
    static ViewPropertyAnimator fade(View v, float to) {
        long d = to >= v.getAlpha() ? FADE_IN : FADE_OUT;
        return v.animate().setStartDelay(0).setDuration(ms(v.getContext(), d)).setInterpolator(LINEAR).alpha(to);
    }

    /**
     * A fade beside a spring on the same view (the view's own animator keeps the spring): straight,
     * 160 ms in or 90 ms out, after {@code delay}. A newer fade of the same view takes over. Returns
     * the fade, or null with motion off (the view is then already there).
     */
    static Animator fadeAlong(View v, float to, long delay) {
        Object old = v.getTag(R.id.pd_motion_fade);
        if (old instanceof Animator) ((Animator) old).cancel();
        Context c = v.getContext();
        if (!on(c)) { v.setAlpha(to); return null; }
        ObjectAnimator f = ObjectAnimator.ofFloat(v, View.ALPHA, v.getAlpha(), to);
        f.setDuration(to >= v.getAlpha() ? FADE_IN : FADE_OUT);
        f.setStartDelay(delay);
        f.setInterpolator(LINEAR);
        v.setTag(R.id.pd_motion_fade, f);
        f.start();
        return f;
    }

    /** A number animating on a spring (from {@code values[0]}). */
    static ValueAnimator value(Context c, Spring s, float... values) {
        ValueAnimator a = ValueAnimator.ofFloat(values);
        a.setDuration(ms(c, s.ms));
        a.setInterpolator(s);
        return a;
    }

    /** A badge, tick or bubble popping in: from 0.7 to full size on Bouncy, fading in. */
    static void pop(View v) {
        if (!on(v.getContext())) {
            v.setScaleX(1f); v.setScaleY(1f); v.setAlpha(1f);
            return;
        }
        v.setScaleX(0.7f);
        v.setScaleY(0.7f);
        v.setAlpha(0f);
        spring(v, BOUNCY).scaleX(1f).scaleY(1f).start();
        fadeAlong(v, 1f, 0);
    }

    /**
     * A list's first show: its first rows rise {@link #ROW_RISE_DP} on Smooth, {@link #ROW_GAP_MS} apart
     * (at most {@link #ROW_MAX}), fading in. Never on scroll, refresh or a data change; off when easing off.
     */
    static void rise(ViewGroup rows) {
        Context c = rows.getContext();
        if (!extras(c)) return;
        float dy = ROW_RISE_DP * c.getResources().getDisplayMetrics().density;
        int k = 0;
        for (int i = 0; i < rows.getChildCount() && k < ROW_MAX; i++) {
            View r = rows.getChildAt(i);
            if (r.getVisibility() != View.VISIBLE) continue;
            long delay = ROW_GAP_MS * k++;
            float alpha = r.getAlpha();
            r.setTranslationY(dy);
            r.setAlpha(0f);
            spring(r, SMOOTH).setStartDelay(delay).translationY(0f).start();
            fadeAlong(r, alpha, delay);
        }
    }

    // ---- press ----

    /** Whether a press shrinks this view (a view can opt out with {@link #noPress(View)}). */
    static boolean presses(View v) {
        return v.getTag(R.id.pd_motion_no_press) == null;
    }

    static void noPress(View v) {
        v.setTag(R.id.pd_motion_no_press, Boolean.TRUE);
    }

    /**
     * Finger down: 0.95 in 70 ms on the Glide curve. A wide row shrinks by the same few dp a button
     * does instead of 5 % of its width, so a full-width row doesn't jump.
     */
    static void pressDown(View v) {
        if (!on(v.getContext()) || v.getWidth() == 0) return;
        float d = v.getResources().getDisplayMetrics().density;
        float s = Math.max(PRESS_SCALE, 1f - 16f * d / v.getWidth());
        v.setTag(R.id.pd_motion_pressed, Boolean.TRUE);
        v.animate().setStartDelay(0).setDuration(PRESS_MS).setInterpolator(GLIDE).scaleX(s).scaleY(s).start();
    }

    /** Finger up (or the press was cancelled): back to full size on Bouncy. */
    static void pressUp(View v) {
        if (v.getTag(R.id.pd_motion_pressed) == null) return;
        v.setTag(R.id.pd_motion_pressed, null);
        spring(v, BOUNCY).scaleX(1f).scaleY(1f).start();
    }

    // ---- heartbeat ----

    /** One heartbeat: a lub-dub every 1.3 s (lub at 0.14 s, dub 0.24 s later at 70 %), the mod's numbers. */
    static final long BEAT_MS = 1300;
    private static final float LUB = 0.14f, DUB = LUB + 0.24f;

    /** 0 at rest, up to 1 on the lub, 0.7 on the dub, at {@code ms} into the beat cycle. */
    static float beat(long ms) {
        float t = (ms % BEAT_MS) / 1000f;
        return bump(t, LUB) + 0.7f * bump(t, DUB);
    }

    /**
     * An alert that just came up beats {@code times} times (lub-dub, 1.3 s apart), then rests:
     * up to 1.08, or a few dp for something wide. Colour and opacity stay as they are.
     */
    static void beatTimes(View v, int times) {
        if (!on(v.getContext())) return;
        float d = v.getResources().getDisplayMetrics().density;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(BEAT_MS * times);
        a.setInterpolator(LINEAR);
        a.addUpdateListener(x -> {
            float swell = v.getWidth() > 0 ? Math.min(0.08f, 10f * d / v.getWidth()) : 0.08f;
            float s = 1f + swell * beat((long) (x.getAnimatedFraction() * BEAT_MS * times));
            if (v.getTag(R.id.pd_motion_pressed) == null) { v.setScaleX(s); v.setScaleY(s); }
        });
        Motion.after(a, () -> { if (v.getTag(R.id.pd_motion_pressed) == null) { v.setScaleX(1f); v.setScaleY(1f); } });
        a.start();
    }

    private static float bump(float t, float at) {
        float x = (t - at) / 0.07f;
        return (float) Math.exp(-x * x);
    }

    // ---- opening from what was tapped ----

    private static java.lang.ref.WeakReference<View> tapped;
    private static long tappedAt;

    /** The launcher's touch hook notes each tap, so what it opens can zoom out of it. */
    static void tapped(View v) {
        tapped = new java.lang.ref.WeakReference<>(v);
        tappedAt = SystemClock.uptimeMillis();
    }

    /**
     * Options for opening a screen out of the card or button just tapped (it grows from that spot),
     * or null when nothing was tapped a moment ago, it's gone, or motion is off.
     */
    static android.os.Bundle zoomFromTap(android.app.Activity from) {
        View v = tappedView(from);
        return v == null ? null : android.app.ActivityOptions.makeScaleUpAnimation(v, 0, 0, v.getWidth(), v.getHeight()).toBundle();
    }

    /** The view tapped a moment ago, still on screen (null with motion off). */
    static View tappedView(Context c) {
        View v = tapped != null ? tapped.get() : null;
        if (v == null || !on(c) || SystemClock.uptimeMillis() - tappedAt > 1500
                || !v.isAttachedToWindow() || v.getWidth() == 0) return null;
        return v;
    }

    /** Ends a view's animations where they stand when it's cleared away (no end actions run). */
    static void stop(View v) {
        v.animate().cancel();
        Object f = v.getTag(R.id.pd_motion_fade);
        if (f instanceof Animator) ((Animator) f).cancel();
    }

    /** Runs {@code then} once {@code a} ends, unless it was cancelled. */
    static void after(Animator a, Runnable then) {
        a.addListener(new AnimatorListenerAdapter() {
            boolean cancelled;
            @Override public void onAnimationCancel(Animator x) { cancelled = true; }
            @Override public void onAnimationEnd(Animator x) { if (!cancelled) then.run(); }
        });
    }
}
