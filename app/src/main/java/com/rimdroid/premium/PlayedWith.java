package com.rimdroid.premium;

import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

/**
 * What a game is mostly played with, for its results (D21): each second in a colony notes which kinds of input
 * came in, and the kind with the most seconds wins. The activity tells it in its own dispatch methods, on the
 * main thread, before anything takes the event.
 */
public final class PlayedWith {
    static final int TOUCH = 1, MOUSE = 2, CONTROLLER = 4;
    /** A stick or trigger counts past this part of its way: one that isn't quite still sends all the time. */
    private static final float QUARTER = 0.25f;

    private static final int[] STICKS = { MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ,
            MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y };
    private static final int[] TRIGGERS = { MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER,
            MotionEvent.AXIS_BRAKE, MotionEvent.AXIS_GAS };

    private int now;   // the kinds seen since the last second()
    private int touch, mouse, controller;   // seconds

    public void touch(MotionEvent e) { came(pointer(e.getSource(), e.getToolType(0))); }

    /** A mouse that moves, scrolls or clicks, or a controller's sticks and triggers. */
    public void motion(MotionEvent e) {
        if (from(e.getSource(), InputDevice.SOURCE_JOYSTICK) || from(e.getSource(), InputDevice.SOURCE_GAMEPAD)) {
            if ((now & CONTROLLER) != 0) return;
            for (int a : STICKS) if (Math.abs(e.getAxisValue(a)) > QUARTER) { came(CONTROLLER); return; }
            // Not the other way: a trigger may rest at -1.
            for (int a : TRIGGERS) if (e.getAxisValue(a) > QUARTER) { came(CONTROLLER); return; }
        } else if (pointer(e.getSource(), e.getToolType(0)) == MOUSE) {
            came(MOUSE);
        }
    }

    public void key(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN) came(button(e.getSource(), e.getKeyCode(), KeyEvent.isGamepadButton(e.getKeyCode())));
    }

    /** What a touch event is from: the same test as ClrActivity's for a mouse; the rest is a finger or a pen. */
    static int pointer(int source, int tool) {
        return from(source, InputDevice.SOURCE_MOUSE) && tool == MotionEvent.TOOL_TYPE_MOUSE ? MOUSE : TOUCH;
    }

    /** A keyboard's arrow keys are the same keys as a controller's D-pad. */
    static int button(int source, int key, boolean gamepadKey) {
        boolean pad = from(source, InputDevice.SOURCE_GAMEPAD) || from(source, InputDevice.SOURCE_JOYSTICK);
        boolean dpad = key >= KeyEvent.KEYCODE_DPAD_UP && key <= KeyEvent.KEYCODE_DPAD_CENTER;
        return gamepadKey || pad && dpad ? CONTROLLER : 0;
    }

    private static boolean from(int source, int kind) { return (source & kind) == kind; }

    void came(int kind) { now |= kind; }

    /** Once a second; {@code counted}: it was one in a colony, in front. */
    public void second(boolean counted) {
        if (counted) {
            if ((now & TOUCH) != 0) touch++;
            if ((now & MOUSE) != 0) mouse++;
            if ((now & CONTROLLER) != 0) controller++;
        }
        now = 0;
    }

    /** touch, mouse or controller; touch when two are level, null when nothing came in. */
    public String mostly() {
        int most = Math.max(touch, Math.max(mouse, controller));
        if (most == 0) return null;
        if (touch == most || mouse == controller) return "touch";
        return mouse == most ? "mouse" : "controller";
    }
}
