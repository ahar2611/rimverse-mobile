package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.rimdroid.premium.SetupCount.Steps;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** How far a first setup gets: each step once per version of the app. */
public class SetupCountTest {
    @Test public void eachStepOnce() {
        Steps s = new Steps("0.4.0-beta.8", null, null);
        assertTrue(s.open("welcome"));
        assertFalse("the page drawn again", s.open("welcome"));
        String kept = s.told("welcome");
        assertFalse(s.open("welcome"));
        assertFalse("the app opened again", new Steps("0.4.0-beta.8", "0.4.0-beta.8", kept).open("welcome"));
        assertTrue(new Steps("0.4.0-beta.8", "0.4.0-beta.8", kept).open("signin"));
    }

    @Test public void anUpdateStartsOver() {
        assertTrue(new Steps("0.4.0-beta.9", "0.4.0-beta.8", "welcome signin").open("welcome"));
    }

    @Test public void whatFoundNoConnectionGoesWithTheNextStep() {
        Steps s = new Steps("0.4.0-beta.8", "0.4.0-beta.8", "welcome");
        s.open("signin");
        s.open("approve");
        assertEquals(Arrays.asList("signin", "approve"), s.waiting());
        String kept = s.told("signin");
        assertEquals(Collections.singletonList("approve"), s.waiting());
        Steps later = new Steps("0.4.0-beta.8", "0.4.0-beta.8", kept);
        assertFalse(later.open("welcome") || later.open("signin"));
        s.drop();
        assertTrue("sharing was switched off meanwhile", s.waiting().isEmpty());
    }

    @Test public void onlyAFirstSetupAndNeverWithSharingOff() {
        assertTrue("on, as in a beta before the welcome", SetupCount.counts(false, true, true));
        assertTrue("not asked yet", SetupCount.counts(false, false, true));
        assertTrue(SetupCount.counts(true, true, true));
        assertFalse("switched off", SetupCount.counts(true, false, true));
        assertFalse("there is a game already", SetupCount.counts(true, true, false));
    }

    @Test public void unknownWordsStayHere() {
        assertFalse(new Steps("0.4.0-beta.8", null, null).open("somewhere"));
    }

    /** The site refuses other words, so a new step of the setup has to be added there first. */
    @Test public void everyStepOfTheSetupIsKnown() throws Exception {
        List<File> files;
        try (Stream<java.nio.file.Path> all = Files.walk(new File("src/main/java/com/rimdroid").toPath())) {
            files = all.map(java.nio.file.Path::toFile).filter(f -> f.getName().endsWith(".java")).collect(Collectors.toList());
        }
        int found = 0;
        for (File f : files) {
            Matcher call = Pattern.compile("SetupReport\\.enter\\(([^;]*);").matcher(new String(Files.readAllBytes(f.toPath()), "UTF-8"));
            while (call.find()) {
                Matcher word = Pattern.compile("\"([^\"]*)\"").matcher(call.group(1));
                while (word.find()) {
                    found++;
                    assertTrue(f.getName() + ": " + word.group(1), SetupCount.WORDS.contains(word.group(1)));
                }
            }
        }
        assertTrue("the calls are found: " + found, found >= 9);
    }
}
