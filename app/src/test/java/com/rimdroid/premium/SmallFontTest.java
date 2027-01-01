package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Phones with the smallest system font: Android closes an app whose self-shrinking text has nothing to shrink to. */
public class SmallFontTest {
    /** The smallest step phones offer is 0.8; some go lower by other ways. */
    private static final float SMALLEST = 0.65f;

    @Test public void theFloorIsAlwaysBelowTheText() {
        for (float density = 0.75f; density <= 4.5f; density += 0.05f)
            for (float scale = SMALLEST; scale <= 2.01f; scale += 0.05f)
                for (int sp = 9; sp <= 24; sp++) {
                    int size = Math.round(sp * scale * density), floor = PdUi.floor(Math.round(12 * density), size);
                    assertTrue(sp + " sp at " + scale + " on " + density + ": " + floor + " of " + size, floor >= 1 && floor < size);
                }
    }

    @Test public void aNormalTextKeepsItsFloor() {
        assertEquals(36, PdUi.floor(36, 45));   // 12 dp under 15 sp on a density of 3
        assertEquals(22, PdUi.floor(23, 23));   // the smallest font of a Galaxy A07: 15 sp is 23 pixels there, and so is 12 dp
    }

    @Test public void aTextThatDoesNotFitNeverGrows() {
        assertEquals(40f, PdUi.smaller(50f, 0.81f, 27f), 0);   // as much smaller as it has to be
        assertEquals(27f, PdUi.smaller(50f, 0.3f, 27f), 0);    // but still readable
        assertEquals(20f, PdUi.smaller(20f, 0.9f, 27f), 0);    // already under that: stays as it is
    }

    @Test public void nothingElseAsksAndroidItself() throws IOException {
        List<String> bad = new ArrayList<>();
        for (Path p : files(new File("src/main/java"), ".java"))
            if (!p.endsWith("PdUi.java") && read(p).contains("setAutoSizeTextTypeUniformWithConfiguration(")) bad.add(p.toString());
        assertEquals("use PdUi.shrink", List.of(), bad);
    }

    @Test public void layoutsLeaveRoomToShrink() throws IOException {
        Pattern min = Pattern.compile("autoSizeMinTextSize=\"([0-9.]+)(dp|sp)\""), max = Pattern.compile("autoSizeMaxTextSize=\"([0-9.]+)(dp|sp)\"");
        int seen = 0;
        for (Path p : files(new File("src/main/res"), ".xml"))
            for (String tag : read(p).split("<")) {
                if (!tag.contains("autoSizeTextType=\"uniform\"")) continue;
                Matcher a = min.matcher(tag), b = max.matcher(tag);
                assertTrue(p + " names both sizes: " + tag, a.find() && b.find());
                float small = Float.parseFloat(a.group(1)) * (a.group(2).equals("sp") ? SMALLEST : 1);
                float large = Float.parseFloat(b.group(1)) * (b.group(2).equals("sp") ? SMALLEST : 1);
                assertTrue(p + ": " + small + " under " + large, small < large);
                seen++;
            }
        assertTrue("the names under Home's buttons", seen >= 5);
    }

    private static String read(Path p) throws IOException { return new String(Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8); }

    private static List<Path> files(File under, String end) throws IOException {
        try (Stream<Path> all = Files.walk(under.toPath())) {
            return all.filter(p -> p.toString().endsWith(end)).collect(Collectors.toList());
        }
    }
}
