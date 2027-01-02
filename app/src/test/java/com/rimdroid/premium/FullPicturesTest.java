package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

import com.rimdroid.InstanceSettings;

import org.junit.Test;

/** Which phones get the map's pictures at the PC's size. */
public class FullPicturesTest {
    private static int mb(int ramGb) { return FullPictures.budget(ramGb, InstanceSettings.TEX_LOW, false, null); }

    @Test public void moreMemoryMorePictures() {
        for (int gb : new int[] { -1, 0, 3, 4 }) assertEquals(gb + " GB", 0, mb(gb));
        assertEquals(FullPictures.LITTLE, mb(6));
        for (int gb : new int[] { 8, 10 }) assertEquals(gb + " GB", FullPictures.GROUND, mb(gb));
        for (int gb : new int[] { 12, 16, 24 }) assertEquals(gb + " GB", FullPictures.PLENTY, mb(gb));
    }

    @Test public void smallerPicturesStaysSmaller() {
        assertEquals(0, FullPictures.budget(16, InstanceSettings.TEX_ULTRA, false, null));
    }

    @Test public void notWhereEveryPictureIsMadeAnew() {
        assertEquals(0, FullPictures.budget(16, InstanceSettings.TEX_LOW, true, null));
    }

    @Test public void theTestSwitchWins() {
        assertEquals(64, FullPictures.budget(4, InstanceSettings.TEX_ULTRA, true, "64"));
        assertEquals(0, FullPictures.budget(16, InstanceSettings.TEX_LOW, false, "0"));
        assertEquals(FullPictures.PLENTY, FullPictures.budget(16, InstanceSettings.TEX_LOW, false, "yes"));
    }
}
