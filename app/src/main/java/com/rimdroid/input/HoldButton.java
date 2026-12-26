package com.rimdroid.input;

/** A controller button with two jobs: a short press, and a wheel for as long as it is held. No Android in here, for the tests. */
final class HoldButton {
    enum Did { NOTHING, TAP, OPEN, TAKE, CLOSE }

    static final float HOLD_S = 0.25f;
    /** Where the stick points when it points nowhere. */
    static final int MIDDLE = 8;
    private static final double ENTER = 0.55, LEAVE = 0.35;

    private boolean down, open, spent, backHeld, tail;
    private float forS;

    boolean open() { return open; }

    /** One frame. {@code back} closes the wheel without taking anything. */
    Did frame(boolean pressed, boolean back, float dt) {
        if (!back) backHeld = false;
        if (pressed && !down) { down = true; spent = false; forS = 0f; return Did.NOTHING; }
        if (!pressed) {
            boolean was = down, wheel = open, used = spent;
            down = open = spent = false;
            if (wheel) { tail = true; return Did.TAKE; }
            return was && !used ? Did.TAP : Did.NOTHING;
        }
        if (open && back) { open = false; spent = backHeld = tail = true; return Did.CLOSE; }
        if (open || spent) return Did.NOTHING;
        forS += dt;
        if (forS < HOLD_S) return Did.NOTHING;
        open = true;
        return Did.OPEN;
    }

    /** The controller goes away: forget the press. True if the wheel was open. */
    boolean drop() {
        boolean was = open;
        down = open = spent = backHeld = tail = false;
        return was;
    }

    /** The press of B that closed the wheel does nothing else, until it is let go. */
    boolean swallowsBack(boolean back) { return back && backHeld; }

    /** After the wheel the stick is still tilted: it moves neither pointer nor map until it has been back in the middle. */
    boolean waitsForSticks(float ax, float ay, float bx, float by) {
        if (tail && Math.hypot(ax, ay) < LEAVE && Math.hypot(bx, by) < LEAVE) tail = false;
        return tail;
    }

    /** Where a stick points: 0 up, then clockwise in eighths, {@link #MIDDLE} in the middle. Once it points it may sink a little. */
    static int eighth(float x, float y, int before) {
        if (Math.hypot(x, y) < (before == MIDDLE ? ENTER : LEAVE)) return MIDDLE;
        double a = Math.atan2(x, -y) / (Math.PI / 4);
        // Near a border it stays with the one it had, so it doesn't flicker between two.
        if (before != MIDDLE) {
            double off = a - before;
            off -= 8 * Math.rint(off / 8);
            if (Math.abs(off) < 0.62) return before;
        }
        return (int) (Math.rint(a) + 8) % 8;
    }
}
