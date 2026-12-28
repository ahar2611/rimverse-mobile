package com.rimdroid.premium;

import static com.rimdroid.premium.Sharpness.AUTOMATIC;
import static com.rimdroid.premium.Sharpness.FULL;
import static com.rimdroid.premium.Sharpness.SHARPER;
import static org.junit.Assert.assertEquals;

import com.rimdroid.LauncherPreferences;

import org.junit.Test;

import java.util.Arrays;

/** Which sizes Settings offers, and which one a stored number counts as. */
public class SharpnessTest {
    private static final int AUTO = Sharpness.MOST;

    private static int floor(int w, int h) { return LauncherPreferences.minRenderScalePercent(w, h); }

    @Test public void allThreeOnCommonPhones() {
        assertEquals(Arrays.asList(AUTOMATIC, SHARPER, FULL), Sharpness.choices(AUTO, floor(2340, 1080)));
        assertEquals(Arrays.asList(AUTOMATIC, SHARPER, FULL), Sharpness.choices(AUTO, floor(3120, 1440)));
    }

    @Test public void onlyWhatLooksDifferent() {
        // 1600x720: the game needs the whole screen anyway.
        assertEquals(Arrays.asList(AUTOMATIC), Sharpness.choices(AUTO, floor(1600, 720)));
        // A screen that is drawn at 86 % already.
        assertEquals(Arrays.asList(AUTOMATIC, FULL), Sharpness.choices(AUTO, 86));
        assertEquals(Arrays.asList(AUTOMATIC), Sharpness.choices(AUTO, 97));
        // Automatic at 85 leaves one bigger size.
        assertEquals(Arrays.asList(AUTOMATIC, FULL), Sharpness.choices(85, 72));
    }

    @Test public void aNumberFromTheOldScreensShowsAsTheNearest() {
        assertEquals(AUTOMATIC, Sharpness.nearest(72, AUTO, 72));
        assertEquals("the old screens' smallest on a 1440 phone", AUTOMATIC, Sharpness.nearest(54, AUTO, 54));
        assertEquals("their middle one", SHARPER, Sharpness.nearest(86, AUTO, 72));
        assertEquals(FULL, Sharpness.nearest(100, AUTO, 72));
        assertEquals(SHARPER, Sharpness.nearest(80, AUTO, 72));
        assertEquals("below the floor it is drawn at the floor", AUTOMATIC, Sharpness.nearest(30, AUTO, 72));
        assertEquals("no such choice here", AUTOMATIC, Sharpness.nearest(85, AUTO, 86));
    }

    @Test public void automaticIsSharperOnAStrongPhone() {
        assertEquals(SHARPER, Sharpness.automatic(true, false, 1080));
        assertEquals("not a strong one", AUTO, Sharpness.automatic(false, false, 1080));
        assertEquals("on Battery, picked or gone down to", AUTO, Sharpness.automatic(true, true, 1080));
        assertEquals("a 1440 screen has more lines at 72 already", AUTO, Sharpness.automatic(true, false, 1440));
        assertEquals("a screen that can't be read", AUTO, Sharpness.automatic(true, false, 0));
    }

    @Test public void aStrongPhonesChoicesFollowThePreset() {
        assertEquals("Automatic is Sharper already", Arrays.asList(AUTOMATIC, FULL), Sharpness.choices(Sharpness.automatic(true, false, 1080), 72));
        assertEquals(Arrays.asList(AUTOMATIC, SHARPER, FULL), Sharpness.choices(Sharpness.automatic(true, true, 1080), 72));
        assertEquals("chosen on Battery, then Balanced", AUTOMATIC, Sharpness.nearest(SHARPER, SHARPER, 72));
    }
}
