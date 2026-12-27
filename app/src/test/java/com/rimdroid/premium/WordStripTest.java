package com.rimdroid.premium;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** How words side by side share a line. */
public class WordStripTest {
    private static final int[] SIDES = { 10, 10, 10 };

    @Test public void equalTilesWhereEveryWordFits() {
        float[] words = { 80, 60, 90 };
        assertEquals(1f, WordStrip.scale(300, words, SIDES), 0);
        assertArrayEquals(new int[] { 100, 100, 100 }, WordStrip.widths(300, words, SIDES, 1f));
    }

    @Test public void aLongWordTakesWhatTheOthersCanSpare() {
        float[] words = { 60, 140, 40 };
        assertEquals(1f, WordStrip.scale(300, words, SIDES), 0);
        assertArrayEquals(new int[] { 80, 160, 60 }, WordStrip.widths(300, words, SIDES, 1f));
    }

    @Test public void allWordsShrinkTogetherWhenNothingIsLeft() {
        float[] words = { 100, 200, 100 };
        float scale = WordStrip.scale(330, words, SIDES);
        assertEquals(0.75f, scale, 0.001f);
        assertArrayEquals(new int[] { 85, 160, 85 }, WordStrip.widths(330, words, SIDES, scale));
    }

    @Test public void theTilesAlwaysFillTheLine() {
        float[] words = { 71.3f, 133.7f, 90.1f };
        int sum = 0;
        for (int width : WordStrip.widths(317, words, SIDES, WordStrip.scale(317, words, SIDES))) sum += width;
        assertEquals(317, sum);
    }

    @Test public void noRoomYet() {
        assertEquals(0.5f, WordStrip.scale(0, new float[] { 50, 50 }, new int[] { 5, 5 }), 0);
    }
}
