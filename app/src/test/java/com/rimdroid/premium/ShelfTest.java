package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The "Runs well on phones" shelf holds exactly the mods whose badge says "Works on phone". */
public class ShelfTest {
    @Test
    public void shelfOnlyHoldsModsTheBadgeCallsWorking() {
        ModNotes.Notes notes = new ModNotes.Notes();
        // Must-support order: checked, unchecked, checked-but-covered, checked.
        notes.shelf.addAll(Arrays.asList("1", "2", "3", "4"));
        notes.tested.addAll(Arrays.asList("1", "3", "4", "9"));
        notes.byWorkshop.put("3", new ModNotes.Note("Camera+", ModNotes.COVERED, ""));
        Map<String, String> tags = new HashMap<>();
        tags.put("4", PhoneVotes.HOLD);    // somebody says it looks wrong: that beats our own check
        tags.put("7", PhoneVotes.WORKS);   // players' games ran with it
        tags.put("8", PhoneVotes.HOLD);
        List<String> shelf = PhoneVotes.shelfIds(notes, tags, 40);
        assertEquals(Arrays.asList("1", "9", "7"), shelf);
        for (String id : shelf) assertTrue(id, PhoneVotes.works(tags.get(id), notes.tested(id)));
    }

    @Test
    public void tagsAreReadBesideTheOldVotes() {
        Map<String, String> tags = PhoneVotes.parse(JsonParser.parseString("{"
                + "\"100000001\":{\"tag\":\"works\"},"
                + "\"100000002\":{\"tag\":\"hold\",\"works\":3,\"slow\":0,\"broken\":0,\"verdict\":\"works\"},"
                + "\"100000003\":{\"works\":9,\"slow\":0,\"broken\":0,\"verdict\":\"works\"},"
                + "\"100000004\":{\"tag\":\"something new\"},"
                + "\"100000005\":{\"tag\":7},"
                + "\"100000006\":null}").getAsJsonObject());
        assertTrue(PhoneVotes.works(tags.get("100000001"), false));
        assertFalse("our own check doesn't outweigh a report", PhoneVotes.works(tags.get("100000002"), true));
        for (String id : new String[]{ "100000003", "100000004", "100000005", "100000006" }) {
            assertFalse(id, PhoneVotes.works(tags.get(id), false));
            assertTrue(id, PhoneVotes.works(tags.get(id), true));
        }
    }

    @Test
    public void aReportLastsTwoWeeks() {
        java.util.Set<String> none = new java.util.HashSet<>();
        java.util.Set<String> said = LooksWrong.with(none, "123", true, 100);
        assertTrue(LooksWrong.fresh(said, 113).contains("123"));
        assertTrue(LooksWrong.fresh(said, 114).isEmpty());
        assertTrue("another mod whose number starts alike", LooksWrong.with(said, "12", false, 100).contains("123@100"));
        assertTrue(LooksWrong.with(said, "123", false, 101).isEmpty());
        assertEquals("a second tap counts from its own day", java.util.Collections.singleton("123@105"), LooksWrong.with(said, "123", true, 105));
        assertTrue("an old one goes when another comes", !LooksWrong.with(said, "456", true, 120).contains("123@100"));
    }

    @Test
    public void onlyAnAnswerThatIsFinalEndsAReport() {
        for (int done : new int[]{ 200, 400, 404 }) assertFalse(String.valueOf(done), LooksWrong.later(done));
        for (int later : new int[]{ 429, 500, 502, 503 }) assertTrue(String.valueOf(later), LooksWrong.later(later));
    }
}
