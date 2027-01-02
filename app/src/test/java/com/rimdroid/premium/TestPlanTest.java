package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Which start of the phone test comes next, and what its crashes say. */
public class TestPlanTest {
    private static final long MIN = 60_000L;
    private static final List<TestPlan.Try> ALL = new ArrayList<>();
    static {
        ALL.add(new TestPlan.Try(180, null));
        ALL.add(new TestPlan.Try(60, "RIMVERSE_X=1"));
        ALL.addAll(TestPlan.more(TestPlan.MORE));
    }

    private static List<TestPlan.Step> done(String... lines) {
        List<TestPlan.Step> out = new ArrayList<>();
        for (String l : lines) out.add(TestPlan.Step.read(l));
        return out;
    }

    private static String next(long left, long later, String... lines) {
        return String.valueOf(TestPlan.next(done(lines), ALL, 2, true, left * MIN, later * MIN));
    }

    @Test public void theChecksOwnStartsThenMore() {
        assertEquals("OWN 0", next(43, 0));
        assertEquals("OWN 1", next(30, 0, "OWN 0 OK"));
        assertEquals("OWN 1", next(1, 0, "OWN 0 OK"));              // always was so
        assertEquals("MORE 2", next(25, 0, "OWN 0 OK", "OWN 1 OK"));
        assertEquals("MORE 3", next(15, 0, "OWN 0 OK", "OWN 1 OK", "MORE 2 OK"));
        assertEquals("null", next(40, 0, "OWN 0 OK", "OWN 1 OK", "MORE 2 OK", "MORE 3 OK", "MORE 4 OK", "MORE 5 OK"));
    }

    @Test public void moreOnlyInTheLastCheckAndOnlyIfItFits() {
        assertEquals("null", next(40, 12, "OWN 0 OK", "OWN 1 OK"));
        assertEquals("null", next(6, 0, "OWN 0 OK", "OWN 1 OK"));   // opens the world and Build too: over 6 minutes
        assertEquals("MORE 2", next(7, 0, "OWN 0 OK", "OWN 1 OK"));
    }

    @Test public void howAMenuEnds() {
        assertEquals(TestPlan.End.OK, TestPlan.end("sec\n60,menu,30.0\n# done\n"));
        assertEquals(TestPlan.End.NEVER, TestPlan.end("sec\n60,start,30.0\n# no menu\n"));
        assertEquals(TestPlan.End.CRASH, TestPlan.end("sec\n60,menu,30.0\n"));
    }

    @Test public void aCrashIsDoneAgain() {
        assertEquals("SAME 0", next(40, 24, "OWN 0 CRASH"));
        assertEquals("OWN 1", next(36, 24, "OWN 0 CRASH", "SAME 0 OK"));
        assertEquals("GRAPHICS 0", next(36, 24, "OWN 0 CRASH", "SAME 0 CRASH"));
        assertEquals("MEMORY 0", next(34, 24, "OWN 0 CRASH", "SAME 0 CRASH", "GRAPHICS 0 LATE"));
        assertEquals("null", next(34, 0, "OWN 0 CRASH", "SAME 0 CRASH", "GRAPHICS 0 OK"));
        assertEquals("null", next(30, 0, "OWN 0 CRASH", "SAME 0 CRASH", "GRAPHICS 0 CRASH", "MEMORY 0 CRASH"));
        assertNull(TestPlan.next(done("OWN 0 CRASH", "SAME 0 CRASH", "GRAPHICS 0 CRASH"), ALL, 2, false, 30 * MIN, 0));
        assertEquals("SAME 3", next(20, 0, "OWN 0 OK", "OWN 1 OK", "MORE 2 OK", "MORE 3 LATE"));
    }

    @Test public void theLaterChecksKeepTheirTime() {
        assertEquals("null", next(28, 24, "OWN 0 CRASH"));
        assertEquals("OWN 1", next(28, 24, "OWN 0 LATE"));          // it was in the colony: the next start still counts, as before
    }

    @Test public void oneCrashACheckIsLookedInto() {
        assertEquals("OWN 1", next(20, 0, "OWN 0 LATE", "SAME 0 LATE", "GRAPHICS 0 OK"));
        assertEquals("null", next(30, 0, "OWN 0 LATE", "SAME 0 LATE", "GRAPHICS 0 OK", "OWN 1 CRASH"));
    }

    @Test public void noColonyIsNoCrash() {
        assertEquals("null", next(30, 0, "OWN 0 NEVER"));
        assertEquals("null", next(30, 0, "OWN 0 CRASH", "SAME 0 NEVER"));
    }

    @Test public void neverForEver() {
        List<TestPlan.Try> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) many.add(new TestPlan.Try(60, null));
        List<TestPlan.Step> done = new ArrayList<>();
        for (TestPlan.Step s; (s = TestPlan.next(done, many, 2, true, 100 * MIN, 0)) != null; ) done.add(new TestPlan.Step(s.kind, s.index, TestPlan.End.OK));
        assertEquals(TestPlan.MOST, done.size());
    }

    private static String words(String step) {
        TestPlan.Step s = TestPlan.Step.read(step);
        return TestPlan.words(s, ALL.get(s.index));
    }

    @Test public void words() {
        assertNull(words("OWN 0"));
        assertEquals("RIMVERSE_X=1", words("SAME 1"));
        assertEquals("RIMVERSE_X=1 " + TestPlan.LOWER_GRAPHICS, words("GRAPHICS 1"));
        assertEquals("RIMVERSE_X=1 " + TestPlan.LESS_MEMORY, words("MEMORY 1"));
        assertEquals(TestPlan.FRESH, words("SAME 0"));              // the first start crashed as a new install: so again
        assertEquals(TestPlan.FRESH + " " + TestPlan.LESS_MEMORY, words("MEMORY 0"));
        assertEquals(TestPlan.LOWER_GRAPHICS, words("GRAPHICS 5"));   // instead of its own "smooth"
    }

    @Test public void end() {
        assertEquals(TestPlan.End.CRASH, TestPlan.end(null));
        assertEquals(TestPlan.End.CRASH, TestPlan.end("sec,part\n1,load,0\n"));
        assertEquals(TestPlan.End.LATE, TestPlan.end("sec,part\n90,1x,30\n"));
        assertEquals(TestPlan.End.LATE, TestPlan.end("sec,part\n90,3x far,30\n"));
        assertEquals(TestPlan.End.OK, TestPlan.end("sec,part\n90,1x,30\n# done\n"));
        assertEquals(TestPlan.End.NEVER, TestPlan.end("sec,part\n720,load,30\n# no colony\n"));
    }

    @Test public void givesUpBeforeTheLabDoes() {
        assertEquals(720, ALL.get(0).limit(43 * MIN, 720));
        assertEquals(170, ALL.get(1).limit(5 * MIN, 720));
        assertEquals(224, ALL.get(2).limit(7 * MIN, 720));          // 66 s for the world and Build
        assertEquals(120, ALL.get(0).limit(3 * MIN, 720));
    }

    @Test public void aCrashOnPurposeIsCuredByLowerGraphics() {
        TestPlan.Try t = new TestPlan.Try(60, "RIMVERSE_TEST_CRASH=20");
        assertEquals(-1, TestRun.crashAt(null));
        assertEquals(20, TestRun.crashAt(TestPlan.words(TestPlan.Step.read("SAME 0"), t)));
        assertEquals(-1, TestRun.crashAt(TestPlan.words(TestPlan.Step.read("GRAPHICS 0"), t)));
    }

    @Test public void moreFile() {
        List<TestPlan.Try> m = TestPlan.more(List.of("90 RIMVERSE_TEST_FAR=1  RIMVERSE_X=2", "", " 30 "));
        assertEquals(2, m.size());
        assertEquals(90, m.get(0).seconds);
        assertEquals("RIMVERSE_TEST_FAR=1  RIMVERSE_X=2", m.get(0).words);
        assertEquals(30, m.get(1).seconds);
        assertNull(m.get(1).words);
    }

    @Test public void verdict() {
        assertNull(TestPlan.verdict(done("OWN 0 OK", "OWN 1 OK")));
        assertEquals("start 1 crashed before the colony, not done again", TestPlan.verdict(done("OWN 0 CRASH")));
        assertEquals("start 2 crashed in the colony, but not again with the same settings",
                TestPlan.verdict(done("OWN 0 OK", "OWN 1 LATE", "SAME 1 OK")));
        assertTrue(TestPlan.verdict(done("OWN 0 CRASH", "SAME 0 CRASH", "GRAPHICS 0 OK")).endsWith("not with lower graphics"));
        assertTrue(TestPlan.verdict(done("OWN 0 CRASH", "SAME 0 CRASH", "GRAPHICS 0 CRASH", "MEMORY 0 OK")).endsWith("not with less memory"));
    }
}
