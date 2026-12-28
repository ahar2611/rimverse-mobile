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
    private static final int AUTO = 72;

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
}
