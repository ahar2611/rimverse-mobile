package com.rimdroid.premium;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.AbsListView;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;

import com.rimdroid.Haptics;
import com.rimdroid.R;

/**
 * The launcher's Tap: one light tick the moment a finger lands on anything that can be pressed,
 * like iPhone buttons, so no click listener has to remember it. Inside a scrolling list it waits for
 * the press to settle (Android's tap timeout) so a scroll never buzzes. A view can ask for another
 * kind with {@link #kind(View, int)}, or none ({@link #NONE}) when it plays its own on a value
 * change (switches, choice rows, pickers).
 */
final class TouchHaptics {
    static final int NONE = -1;

    /** The haptic a pressable view plays on touch-down instead of Tap. */
    static void kind(View v, int kind) { v.setTag(R.id.pd_haptic, kind); }

    private final View root;
    private final int slop;
    private final long tapTimeout;
    private View target;
    private int targetKind;
    private float downX, downY;
    private final Runnable fire = () -> play();

    TouchHaptics(View root) {
        this.root = root;
        ViewConfiguration vc = ViewConfiguration.get(root.getContext());
        slop = vc.getScaledTouchSlop();
        tapTimeout = ViewConfiguration.getTapTimeout();
    }

    /** Call from dispatchTouchEvent before the event goes on; never consumes it. */
    void onTouch(MotionEvent e) {
        try {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    cancel();
                    downX = e.getRawX();
                    downY = e.getRawY();
                    target = find(root, (int) downX, (int) downY);
                    if (target == null) return;
                    Object k = target.getTag(R.id.pd_haptic);
                    targetKind = k instanceof Integer ? (Integer) k
                            : target instanceof CompoundButton || target instanceof EditText ? NONE
                            : Haptics.TAP;
                    if (targetKind == NONE) { target = null; return; }
                    if (inScroller(target)) root.postDelayed(fire, tapTimeout);
                    else play();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (target != null && (Math.abs(e.getRawX() - downX) > slop
                            || Math.abs(e.getRawY() - downY) > slop)) cancel();
                    break;
                case MotionEvent.ACTION_UP:
                    if (target != null) { root.removeCallbacks(fire); play(); }
                    break;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                    cancel();
                    break;
            }
        } catch (Throwable ignored) {
            // Haptics must never break a touch.
        }
    }

    private void play() {
        View t = target;
        target = null;
        if (t != null && t.isEnabled()) Haptics.play(t, targetKind);
    }

    private void cancel() {
        root.removeCallbacks(fire);
        target = null;
    }

    private static boolean inScroller(View v) {
        for (ViewParent p = v.getParent(); p instanceof View; p = p.getParent()) {
            if (p instanceof ScrollView || p instanceof HorizontalScrollView || p instanceof AbsListView
                    || p.getClass().getName().endsWith("RecyclerView")) return true;
        }
        return false;
    }

    private static final int[] LOC = new int[2];

    /** The deepest shown, pressable view under the point (screen coordinates). */
    private static View find(View v, int x, int y) {
        if (v.getVisibility() != View.VISIBLE || v.getAlpha() == 0f) return null;
        v.getLocationOnScreen(LOC);
        if (x < LOC[0] || y < LOC[1] || x >= LOC[0] + v.getWidth() || y >= LOC[1] + v.getHeight()) return null;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                View hit = find(g.getChildAt(i), x, y);
                if (hit != null) return hit;
            }
        }
        return (v.isClickable() || v.isLongClickable()) && v.isEnabled() ? v : null;
    }
}
