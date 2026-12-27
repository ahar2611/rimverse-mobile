package com.rimdroid.input;

import static com.rimdroid.input.AttachedDevices.CONTROLLER;
import static com.rimdroid.input.AttachedDevices.KEYBOARD;
import static com.rimdroid.input.AttachedDevices.MOUSE;
import static org.junit.Assert.assertEquals;

import com.rimdroid.input.AttachedDevices.Seen;

import org.junit.Test;

import java.util.Arrays;

public class AttachedDevicesTest {
    private static Seen seen(String what, int vendor, int product) {
        Seen s = new Seen();
        s.pointer = what.contains("pointer");
        s.letters = what.contains("letters");
        s.controller = what.contains("controller");
        s.external = what.contains("external");
        s.vendor = vendor;
        s.product = product;
        return s;
    }

    private static int of(Seen... all) { return AttachedDevices.of(Arrays.asList(all)); }

    @Test public void aPhoneAlone() {
        assertEquals(0, of());
        assertEquals(0, of(seen("", 0, 0), seen("", 1, 1)));   // the screen, the volume keys
        assertEquals("a pen's or a remote control's pointer", 0, of(seen("pointer", 0, 0)));
    }

    @Test public void mouseAndKeyboard() {
        assertEquals(MOUSE, of(seen("pointer external", 0x46d, 1)));
        assertEquals(KEYBOARD, of(seen("letters external", 0x46d, 2)));
        assertEquals("one receiver for both", MOUSE | KEYBOARD,
                of(seen("pointer external", 0x46d, 3), seen("letters external", 0x46d, 3)));
        assertEquals("both in one device", MOUSE | KEYBOARD, of(seen("pointer letters external", 0x46d, 4)));
    }

    @Test public void aCoverWithTouchpad() {
        assertEquals(MOUSE | KEYBOARD, of(seen("pointer", 0, 0), seen("letters", 0, 0)));
        assertEquals("the phone's own keys", KEYBOARD, of(seen("letters", 0, 0)));
    }

    @Test public void aControllersTouchpadIsNoMouse() {
        Seen pad = seen("controller external", 0x54c, 0xce6), touchpad = seen("pointer external", 0x54c, 0xce6);
        assertEquals(CONTROLLER, of(pad, touchpad));
        assertEquals("in any order", CONTROLLER, of(touchpad, pad));
        assertEquals("nor its keyboard", CONTROLLER, of(pad, seen("letters external", 0x54c, 0xce6)));
        assertEquals("a real mouse beside it counts", CONTROLLER | MOUSE, of(pad, touchpad, seen("pointer external", 0x46d, 1)));
        assertEquals("without a maker nothing is the same thing", CONTROLLER | MOUSE,
                of(seen("controller external", 0, 0), seen("pointer external", 0, 0)));
    }
}
