package com.rimdroid.premium;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

/** Which part of a Workshop picture its box shows. */
public class WorkshopImagesCutTest {

    private static void cut(int w, int h, int boxW, int boxH, int... wanted) {
        assertArrayEquals(w + "x" + h, wanted, WorkshopImages.Cut.of(w, h, boxW, boxH));
    }

    @Test public void theMiddleInTheBoxesShape() {
        cut(512, 512, 160, 100, 0, 96, 512, 320);     // square: top and bottom go
        cut(1000, 500, 160, 100, 100, 0, 800, 500);   // wide: left and right go
        cut(1280, 720, 44, 44, 280, 0, 720, 720);
    }

    @Test public void theSameShapeStaysWhole() {
        cut(640, 400, 160, 100, 0, 0, 640, 400);
        cut(44, 44, 88, 88, 0, 0, 44, 44);
    }

    @Test public void neverOutsideThePicture() {
        for (int w = 1; w < 40; w++) for (int h = 1; h < 40; h++) {
            int[] c = WorkshopImages.Cut.of(w, h, 367, 229);
            if (c[0] < 0 || c[1] < 0 || c[2] < 1 || c[3] < 1 || c[0] + c[2] > w || c[1] + c[3] > h)
                throw new AssertionError(w + "x" + h + ": " + java.util.Arrays.toString(c));
        }
    }
}
