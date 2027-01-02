package com.rimdroid.premium;

/**
 * Looks at small copies of the game's picture during a phone test ({@link PhoneTest}): is there one, and does it move?
 * The picture itself is never kept or sent, only the word for it.
 */
final class PictureCheck {
    /** The size of a copy. Small, but big enough that plants swaying in the wind change it. */
    static final int WIDTH = 320, HEIGHT = 180;
    static final String OK = "ok", BLACK = "black", FLAT = "flat", STILL = "still";

    private int[] last;

    /**
     * @param pixels WIDTH x HEIGHT colours, row by row
     * @param moves  the colony is on screen and runs, so two copies can't be the same
     */
    String look(int[] pixels, boolean moves) {
        String what = middle(pixels);
        if (what.equals(OK) && moves && last != null && java.util.Arrays.equals(last, pixels)) what = STILL;
        last = moves ? pixels : null;
        return what;
    }

    /** Only the middle: our buttons at the edges are drawn even when the map isn't. */
    private static String middle(int[] pixels) {
        int all = 0, dark = 0, same = 0, first = pixels[HEIGHT / 4 * WIDTH + WIDTH / 4];
        for (int y = HEIGHT / 4; y < HEIGHT * 3 / 4; y++)
            for (int x = WIDTH / 4; x < WIDTH * 3 / 4; x++) {
                int p = pixels[y * WIDTH + x], r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;
                all++;
                if (r < 8 && g < 8 && b < 8) dark++;
                if (Math.abs(r - (first >> 16 & 255)) < 4 && Math.abs(g - (first >> 8 & 255)) < 4 && Math.abs(b - (first & 255)) < 4) same++;
            }
        return dark > all * 0.995 ? BLACK : same > all * 0.995 ? FLAT : OK;
    }
}
