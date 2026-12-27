package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import org.junit.Test;

/** A game's result says what it was mostly played with. */
public class PlayedWithTest {
    private final PlayedWith p = new PlayedWith();

    private void seconds(int n, int... kinds) {
        for (int i = 0; i < n; i++) {
            for (int k : kinds) p.came(k);
            p.second(true);
        }
    }

    @Test public void nothingCameInSaysNothing() {
        seconds(60);
        assertNull(p.mostly());
    }

    @Test public void theKindWithTheMostSecondsWins() {
        seconds(5, PlayedWith.TOUCH);
        seconds(6, PlayedWith.CONTROLLER);
        assertEquals("controller", p.mostly());
        seconds(7, PlayedWith.MOUSE);
        assertEquals("mouse", p.mostly());
        seconds(3, PlayedWith.TOUCH);
        assertEquals("touch", p.mostly());
    }

    @Test public void levelMeansTouch() {
        seconds(4, PlayedWith.TOUCH, PlayedWith.MOUSE);
        assertEquals("touch", p.mostly());
        seconds(3, PlayedWith.MOUSE, PlayedWith.CONTROLLER);
        seconds(4, PlayedWith.CONTROLLER);
        assertEquals("touch", p.mostly());   // mouse and controller 7 each
    }

    @Test public void menusAndTheStartDontCount() {
        for (int i = 0; i < 50; i++) { p.came(PlayedWith.MOUSE); p.second(false); }
        p.second(true);   // nothing left over from the second before
        assertNull(p.mostly());
        seconds(1, PlayedWith.TOUCH);
        assertEquals("touch", p.mostly());
    }

    @Test public void aMouseIsOneOnlyWithAMousePointer() {
        assertEquals(PlayedWith.MOUSE, PlayedWith.pointer(InputDevice.SOURCE_MOUSE, MotionEvent.TOOL_TYPE_MOUSE));
        assertEquals(PlayedWith.TOUCH, PlayedWith.pointer(InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.TOOL_TYPE_FINGER));
        assertEquals(PlayedWith.TOUCH, PlayedWith.pointer(InputDevice.SOURCE_TOUCHSCREEN | InputDevice.SOURCE_STYLUS, MotionEvent.TOOL_TYPE_STYLUS));
    }

    @Test public void buttonsOfAControllerCountAndAKeyboardsArrowsDont() {
        int pad = InputDevice.SOURCE_GAMEPAD | InputDevice.SOURCE_KEYBOARD;
        assertEquals(PlayedWith.CONTROLLER, PlayedWith.button(pad, KeyEvent.KEYCODE_DPAD_LEFT, false));
        assertEquals(0, PlayedWith.button(InputDevice.SOURCE_KEYBOARD, KeyEvent.KEYCODE_DPAD_LEFT, false));
        assertEquals(0, PlayedWith.button(InputDevice.SOURCE_KEYBOARD, KeyEvent.KEYCODE_A, false));
        assertEquals(0, PlayedWith.button(pad, KeyEvent.KEYCODE_VOLUME_UP, false));
        assertEquals(PlayedWith.CONTROLLER, PlayedWith.button(InputDevice.SOURCE_KEYBOARD, KeyEvent.KEYCODE_BUTTON_A, true));
    }
}
