package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public class SpeedupTrialTest {
    private static final String[] ONE = {"pacing"}, TWO = {"pacing", "other"};
    private static final Set<String> NONE = Collections.emptySet();

    /** One game, with the state kept as text in between, like on the phone. */
    private static String game(String state, String[] candidates, int minutes, boolean crashed, boolean worked, String expect) {
        SpeedupTrial.State s = SpeedupTrial.State.read(state);
        SpeedupTrial.Turn t = s.begin(candidates, NONE, 5);
        assertEquals(expect, t == null ? null : t.id + (t.on ? "+" : "-"));
        s = SpeedupTrial.State.read(s.write());
        s.end(minutes, crashed, worked, 5);
        return s.write();
    }

    @Test public void gamesTakeTurns() {
        String s = game("", ONE, 12, false, true, "pacing+");
        s = game(s, ONE, 6, false, true, "pacing-");
        s = game(s, ONE, 5, false, true, "pacing+");
        game(s, ONE, 5, false, true, "pacing-");
    }

    @Test public void aShortGameKeepsItsTurn() {
        String s = game("", ONE, 4, false, true, "pacing+");
        s = game(s, ONE, 0, false, true, "pacing+");
        s = game(s, ONE, 8, false, true, "pacing+");
        s = game(s, ONE, 2, false, true, "pacing-");
        game(s, ONE, 20, false, true, "pacing-");
    }

    @Test public void aCrashWithItOnStopsTheTrialUntilTheNextVersion() {
        String s = game("", ONE, 30, true, true, "pacing+");
        s = game(s, ONE, 10, false, true, null);
        SpeedupTrial.State later = SpeedupTrial.State.read(s);
        assertNull(later.candidate(ONE, NONE, 5));
        assertEquals("pacing", later.candidate(ONE, NONE, 6));
        // The next one in line may be tried meanwhile, from its own first turn.
        assertEquals("other", later.candidate(TWO, NONE, 5));
        game(s, TWO, 9, false, true, "other+");
    }

    @Test public void aCrashWithoutItProvesNothing() {
        String s = game("", ONE, 6, false, true, "pacing+");
        s = game(s, ONE, 1, true, true, "pacing-");
        game(s, ONE, 6, false, true, "pacing-");
    }

    @Test public void aPhoneThatCannotDoItStopsToo() {
        String s = game("", ONE, 6, false, false, "pacing+");
        game(s, ONE, 6, false, true, null);
    }

    @Test public void oneSpeedupAtATimeAndNeverAnOffOne() {
        SpeedupTrial.State s = SpeedupTrial.State.read("");
        assertEquals("pacing", s.begin(TWO, NONE, 5).id);
        assertEquals("other", s.candidate(TWO, new HashSet<>(Arrays.asList("pacing")), 5));
        assertNull(s.begin(TWO, new HashSet<>(Arrays.asList("pacing", "other")), 5));
        assertNull(s.played());
    }

    @Test public void aStateThatDoesNotReadStartsOver() {
        for (String bad : new String[]{"", "null", "[]", "{\"next\":\"x\",\"id\":[]}", "{"}) {
            SpeedupTrial.Turn t = SpeedupTrial.State.read(bad).begin(ONE, NONE, 5);
            assertEquals("pacing", t.id);
        }
    }

    @Test public void theRecord() {
        SpeedupTrial.Turn on = new SpeedupTrial.Turn("pacing", true);
        JsonObject o = SpeedupTrial.object(on, 1, 10_000, 9_712);
        assertEquals("{\"id\":\"pacing\",\"on\":true,\"worked\":true,\"onBeat\":97}", o.toString());
        assertFalse(SpeedupTrial.object(on, 1, 200, 200).has("onBeat"));   // too few to say
        assertFalse(SpeedupTrial.object(on, -1, 0, 0).get("worked").getAsBoolean());
        assertFalse(SpeedupTrial.object(on, 0, 0, 0).has("worked"));
        assertTrue(SpeedupTrial.object(on, 1, 1000, 1005).get("onBeat").getAsInt() == 100);
    }
}
