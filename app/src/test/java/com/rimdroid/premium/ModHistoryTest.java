package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;

import org.junit.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What the mod history writes down, how one day adds up, and what goes along with a report. */
public class ModHistoryTest {
    private static final ZoneId ZONE = ZoneId.of("America/Los_Angeles");

    private static long at(int day, int hour) {
        return LocalDateTime.of(2026, 12, day, hour, 0).atZone(ZONE).toInstant().toEpochMilli();
    }

    /** "Concord 1s5": the mod Concord, on, Steam's number 5. */
    private static Map<String, ModHistory.Mod> mods(String... all) {
        Map<String, ModHistory.Mod> m = new LinkedHashMap<>();
        for (String s : all) {
            String[] p = s.split(" ");
            m.put(p[0].toLowerCase(), new ModHistory.Mod(p[0], p[1].charAt(0) == '1', p[1].substring(1), ""));
        }
        return m;
    }

    private static ModHistory.Book book(String... all) {
        ModHistory.Book b = new ModHistory.Book();
        assertTrue(ModHistory.note(b, mods(all), at(1, 9), ZONE));
        assertTrue("the first look only remembers", b.lines.isEmpty());
        return b;
    }

    /** "25 ADDED Concord; 24 OFF IsoRim". */
    private static String told(ModHistory.Book b) {
        StringBuilder sb = new StringBuilder();
        for (ModHistory.Day d : ModHistory.days(b.lines, ZONE))
            for (Map.Entry<ModHistory.Did, List<ModHistory.Line>> e : d.did.entrySet())
                for (ModHistory.Line l : e.getValue())
                    sb.append(sb.length() == 0 ? "" : "; ").append(d.date.getDayOfMonth()).append(' ').append(e.getKey()).append(' ').append(l.name);
        return sb.toString();
    }

    @Test public void everyKindOfChangeIsTold() {
        ModHistory.Book b = book("RimWorld 1g1.7.5028", "IsoRim 1s1", "Old 1s3", "Sleeps 0s9", "Awake 1s9");
        assertTrue(ModHistory.note(b, mods("RimWorld 1g1.7.5041", "Concord 1s7", "Old 1s4", "Sleeps 1s9", "Awake 0s9"), at(25, 12), ZONE));
        assertEquals("25 ADDED Concord; 25 REMOVED IsoRim; 25 UPDATED Old; 25 UPDATED RimWorld; 25 ON Sleeps; 25 OFF Awake", told(b));
    }

    @Test public void nothingNewWritesNothing() {
        ModHistory.Book b = book("A 1s1");
        assertFalse(ModHistory.note(b, mods("A 1s1"), at(25, 12), ZONE));
        assertEquals("", told(b));
    }

    @Test public void aDayAddsUp() {
        ModHistory.Book b = book("A 1s1", "B 1s1");
        ModHistory.note(b, mods("A 0s1", "B 1s2", "C 1s1"), at(25, 9), ZONE);
        ModHistory.note(b, mods("A 1s1", "B 1s3", "C 0s1"), at(25, 22), ZONE);
        // Off and on again is nothing; two updates are one; new and then off is still new.
        assertEquals("25 ADDED C; 25 UPDATED B", told(b));
        ModHistory.note(b, mods("A 1s1", "B 1s1"), at(25, 23), ZONE);
        assertEquals("", told(b));
        assertTrue(b.lines.isEmpty());
    }

    @Test public void theNextDayIsItsOwn() {
        ModHistory.Book b = book("A 1s1");
        ModHistory.note(b, mods("A 0s1"), at(24, 23), ZONE);
        ModHistory.note(b, mods("A 1s1"), at(25, 0), ZONE);
        ModHistory.note(b, mods(), at(25, 8), ZONE);
        assertEquals("25 REMOVED A; 24 OFF A", told(b));
    }

    @Test public void aReplacedModIsAnUpdate() {
        ModHistory.Book b = book("A 1s1");
        ModHistory.note(b, mods(), at(25, 9), ZONE);
        ModHistory.note(b, mods("A 1s2"), at(25, 10), ZONE);
        assertEquals("25 UPDATED A", told(b));
    }

    @Test public void anotherKindOfNumberIsNoUpdate() {
        assertNull(ModHistory.did("1c5000", "1s77"));
        assertNull(ModHistory.did("1", "1s77"));
        assertEquals(ModHistory.Did.UPDATED, ModHistory.did("1v1.0", "1v1.1"));
        assertEquals(ModHistory.Did.OFF, ModHistory.did("1c5000", "0s77"));
        ModHistory.Book b = book("A 1c5000");
        assertTrue("remembered all the same", ModHistory.note(b, mods("A 1s77"), at(25, 9), ZONE));
        assertEquals("", told(b));
        assertFalse(ModHistory.note(b, mods("A 1s77"), at(25, 10), ZONE));
    }

    @Test public void theFileKeepsEverything() {
        ModHistory.Book b = book("A 1s1", "Ünïcödé 0v\"2\"");
        ModHistory.note(b, mods("B 1s1", "Ünïcödé 1v\"2\""), at(25, 9), ZONE);
        ModHistory.Book again = ModHistory.parse(ModHistory.text(b));
        assertEquals(told(b), told(again));
        assertFalse(ModHistory.note(again, mods("B 1s1", "Ünïcödé 1v\"2\""), at(25, 10), ZONE));
        assertEquals(ModHistory.text(b), ModHistory.text(again));
    }

    @Test public void oldLinesGo() {
        ModHistory.Book b = book("A 1s1");
        ModHistory.note(b, mods("A 0s1"), at(2, 9), ZONE);
        ModHistory.note(b, mods("A 1s1"), at(2, 9) + (ModHistory.KEEP_DAYS + 1) * 86_400_000L, ZONE);
        assertEquals(1, b.lines.size());
        String[] many = new String[ModHistory.KEEP_LINES + 50];
        for (int i = 0; i < many.length; i++) many[i] = "M" + i + " 1s1";
        ModHistory.note(b, mods(many), at(3, 9) + (ModHistory.KEEP_DAYS + 1) * 86_400_000L, ZONE);
        assertEquals(ModHistory.KEEP_LINES, b.lines.size());
    }

    @Test public void aReportTakesTheLastTwoWeeks() {
        ModHistory.Book b = book("RimWorld 1g1", "IsoRim 1s1", "Long 1s1", "A 1s1");
        ModHistory.note(b, mods("RimWorld 1g1", "IsoRim 1s1", "Long 1s1"), at(10, 9), ZONE);
        ModHistory.note(b, mods("RimWorld 1g2", "IsoRim 1s1", "Long 1s1"), at(22, 9), ZONE);
        ModHistory.note(b, mods("RimWorld 1g2", "Concord 1s1", "Long 0s1"), at(25, 9), ZONE);
        JsonArray sent = ModHistory.json(ModHistory.days(b.lines, ZONE), LocalDate.of(2026, 12, 25));
        assertEquals("[{\"daysAgo\":0,\"did\":\"added\",\"name\":\"Concord\"},{\"daysAgo\":0,\"did\":\"removed\",\"name\":\"IsoRim\"},"
                + "{\"daysAgo\":0,\"did\":\"off\",\"name\":\"Long\"},{\"daysAgo\":3,\"did\":\"updated\",\"name\":\"RimWorld\"}]", sent.toString());
        assertEquals("today added Concord, removed IsoRim, turned off Long; 3 days ago updated RimWorld", ModHistory.words(sent));
        assertEquals("nothing in the last 14 days", ModHistory.words(new JsonArray()));
    }

    @Test public void aReportTakesOnlySoMuch() {
        String[] many = new String[80];
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < 90; i++) name.append('x');
        for (int i = 0; i < many.length; i++) many[i] = name + "" + i + " 1s1";
        ModHistory.Book b = book("A 1s1");
        ModHistory.note(b, mods(many), at(25, 9), ZONE);
        JsonArray sent = ModHistory.json(ModHistory.days(b.lines, ZONE), LocalDate.of(2026, 12, 25));
        assertEquals(ModHistory.SENT_MOST, sent.size());
        assertEquals(ModHistory.NAME_MOST, sent.get(0).getAsJsonObject().get("name").getAsString().length());
        // A clock that was set back must not send a day that hasn't come.
        assertEquals(0, ModHistory.json(ModHistory.days(b.lines, ZONE), LocalDate.of(2026, 12, 20)).get(0).getAsJsonObject().get("daysAgo").getAsInt());
    }
}
