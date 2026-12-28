package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.TreeSet;

public class TricksTest {
    private static String list(String tricks) { return "{\"version\":2,\"tricks\":" + tricks + ",\"chips\":[]}"; }

    private static void assertOff(String json, String soc, String... names) {
        assertEquals(new TreeSet<>(Arrays.asList(names)), Tricks.off(json, soc));
    }

    @Test public void offForMatchesOnlyTheNamedChips() {
        String l = list("{\"pacing\":{\"offFor\":[\"SM6225\",\"sm8750\"]}}");
        assertOff(l, "SM6225", "pacing");
        assertOff(l, "SM8750", "pacing");
        assertOff(l, " sm8750-AC ", "pacing");   // Android's spelling varies; ids match as a start
        assertOff(l, "SM8650");
        assertOff(l, "SM622");
        assertOff(l, "");
        assertOff(l, null);
    }

    @Test public void aNameThatGoesOnIsAnotherChip() {
        String l = list("{\"heat\":{\"offFor\":[\"TENSOR\"]}}");
        assertOff(l, "Tensor", "heat");
        assertOff(l, "Tensor G4");
    }

    @Test public void offTrueIsForEveryPhone() {
        String l = list("{\"bigcores\":{\"off\":true},\"pipecache\":{\"off\":true},\"adpf\":{\"off\":true}}");
        assertOff(l, "SM8750", "bigcores", "pipecache", "adpf");
        assertOff(l, null, "bigcores", "pipecache", "adpf");
    }

    @Test public void theListCanNotTurnAnythingOn() {
        assertOff(list("{\"pacing\":{\"off\":false,\"on\":true,\"value\":\"1\"}}"), "SM8750");
        assertOff(list("{\"pacing\":{\"off\":\"true\"},\"heat\":{\"off\":1}}"), "SM8750");
    }

    @Test public void unknownNamesAndVariablesAreIgnored() {
        assertOff(list("{\"warp\":{\"off\":true},\"RIMVERSE_ADPF\":{\"off\":true},\"DOTNET_gcServer\":{\"off\":true}}"), "SM8750");
    }

    @Test public void aBrokenOrOldListTurnsNothingOff() {
        assertOff(null, "SM8750");
        assertOff("", "SM8750");
        assertOff("not a list", "SM8750");
        assertOff("[1,2]", "SM8750");
        assertOff("{\"version\":1,\"chips\":[]}", "SM8750");
        assertOff(list("[]"), "SM8750");
        assertOff(list("null"), "SM8750");
        assertOff(list("{\"pacing\":true,\"heat\":null,\"adpf\":{\"offFor\":\"SM8750\"},\"bigcores\":{\"offFor\":[null,{},[]]}}"), "SM8750");
    }

    @Test public void oneBadEntryDoesNotHideTheOthers() {
        assertOff(list("{\"pacing\":7,\"bigcores\":{\"offFor\":[{},\"SM8750\"]}}"), "SM8750", "bigcores");
    }

    @Test public void theShippedListHasTheBlock() throws Exception {
        Path p = Paths.get("src/main/assets/phone-classes.json");
        String text = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        assertTrue(text.contains("\"tricks\""));
        assertFalse(Tricks.off(text, "SM8750").contains("warp"));
    }

    /** applyOff clears every variable it knows. One that is set with a value of its own has to come after it (Dec 28: the first code list never ran). */
    @Test public void nothingIsSetBeforeItIsCleared() throws Exception {
        String text = new String(Files.readAllBytes(Paths.get("src/main/java/com/rimdroid/ClrActivity.java")), StandardCharsets.UTF_8);
        int cleared = text.indexOf("Tricks.applyOff(this);");
        assertTrue(cleared > 0);
        int looked = 0;
        for (java.lang.reflect.Field f : Tricks.class.getFields()) {
            if (f.getType() != String.class) continue;
            String variable = Tricks.variable((String) f.get(null));
            if (variable == null) continue;
            looked++;
            int set = text.indexOf("setenv(\"" + variable + "\"");
            assertTrue(variable + " is set before it is cleared", set < 0 || set > cleared);
        }
        assertTrue(looked > 10);
    }
}
