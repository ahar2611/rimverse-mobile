package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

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
        Map<String, PhoneVotes.Vote> votes = new HashMap<>();
        votes.put("4", new PhoneVotes.Vote(0, 4, 0, "slow"));       // players' Slow beats our check
        votes.put("7", new PhoneVotes.Vote(5, 0, 0, "works"));      // voted onto the shelf
        votes.put("8", new PhoneVotes.Vote(1, 0, 0, "works"));      // too few votes for the shelf
        List<String> shelf = PhoneVotes.shelfIds(notes, votes, 40);
        assertEquals(Arrays.asList("1", "9", "7"), shelf);
        for (String id : shelf) assertEquals(id, true, PhoneVotes.works(votes.get(id), notes.tested(id)));
    }
}
