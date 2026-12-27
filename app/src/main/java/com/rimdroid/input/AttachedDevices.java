package com.rimdroid.input;

import android.view.InputDevice;

import java.util.ArrayList;
import java.util.List;

/**
 * Which real mouse, keyboard and controller are attached, for the game's settings that need one
 * (the bridge's rd_clr_get_input_devices). What our own on-screen controls send has no device here.
 */
public final class AttachedDevices {
    public static final int MOUSE = 1, KEYBOARD = 2, CONTROLLER = 4;

    /** What counts of one device. */
    static final class Seen {
        boolean pointer, letters, controller, external;
        int vendor, product;

        private boolean sameThing(Seen o) { return vendor != 0 && vendor == o.vendor && product == o.product; }
    }

    private AttachedDevices() { }

    /** {@link #MOUSE}, {@link #KEYBOARD} and {@link #CONTROLLER} together; 0 = none of them. */
    public static int now() {
        List<Seen> all = new ArrayList<>();
        for (int id : InputDevice.getDeviceIds()) {
            try {
                InputDevice d = InputDevice.getDevice(id);
                if (d == null || d.isVirtual()) continue;
                Seen s = new Seen();
                s.pointer = d.supportsSource(InputDevice.SOURCE_MOUSE) || d.supportsSource(InputDevice.SOURCE_TOUCHPAD);
                // Android's own test for a keyboard: the volume keys and a fingerprint reader are "keyboards" too.
                s.letters = d.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC;
                s.controller = GamepadHandler.isController(d);
                s.external = d.isExternal();
                s.vendor = d.getVendorId();
                s.product = d.getProductId();
                all.add(s);
            } catch (RuntimeException ignored) { }   // gone meanwhile
        }
        return of(all);
    }

    /**
     * A PlayStation controller's touchpad comes as a mouse of its own, and some controllers bring a keyboard: both
     * have the controller's maker and model, and don't count. A pointer inside the phone (some have one for a pen or
     * a remote control) counts only beside a keyboard: then it is the touchpad of a cover or a laptop.
     */
    static int of(List<Seen> all) {
        int bits = 0;
        boolean inside = false;
        for (Seen s : all) {
            if (s.controller) { bits |= CONTROLLER; continue; }
            boolean part = false;
            for (Seen o : all) part |= o.controller && s.sameThing(o);
            if (part) continue;
            if (s.letters) bits |= KEYBOARD;
            if (s.pointer && s.external) bits |= MOUSE;
            inside |= s.pointer && !s.external;
        }
        return inside && (bits & KEYBOARD) != 0 ? bits | MOUSE : bits;
    }
}
