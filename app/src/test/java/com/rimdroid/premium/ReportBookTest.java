package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.Test;

public class ReportBookTest {
    private static final long DAY = 24 * 3600_000L;

    private static JsonArray list(String... codes) {
        JsonArray l = new JsonArray();
        for (int i = codes.length - 1; i >= 0; i--) l = ReportBook.add(l, codes[i], null, "bug", "Report " + codes[i], 1000);
        return l;
    }

    private static JsonObject at(JsonArray l, int i) { return l.get(i).getAsJsonObject(); }

    @Test public void newestFirstAndNoMoreThanTwenty() {
        JsonArray l = new JsonArray();
        for (int i = 0; i < 30; i++) l = ReportBook.add(l, "RV-" + i, "https://discord.com/" + i, "bug", "T" + i, i);
        assertEquals(20, l.size());
        assertEquals("RV-29", at(l, 0).get("code").getAsString());
        assertEquals("RV-10", at(l, 19).get("code").getAsString());
    }

    @Test public void theSameCodeAgainOnlyBringsItsLink() {
        JsonArray l = list("RV-A", "RV-B");
        l = ReportBook.add(l, "RV-B", "https://discord.com/b", "bug", "again", 9000);
        assertEquals(2, l.size());
        assertEquals("https://discord.com/b", at(l, 1).get("url").getAsString());
        assertEquals("Report RV-B", at(l, 1).get("title").getAsString());
    }

    @Test public void longTitlesAreCut() {
        String t = new String(new char[200]).replace("\0", "x");
        assertTrue(at(ReportBook.add(new JsonArray(), "RV-A", null, "bug", t, 1), 0).get("title").getAsString().length() <= 80);
    }

    @Test public void oldOnesGo() {
        long now = 100 * DAY;
        JsonArray l = ReportBook.add(new JsonArray(), "RV-OLD", null, "bug", "", now - 61 * DAY);
        l = ReportBook.add(l, "RV-NEW", null, "bug", "", now - 59 * DAY);
        l = ReportBook.prune(l, now);
        assertEquals(1, l.size());
        assertEquals("RV-NEW", at(l, 0).get("code").getAsString());
    }

    private static JsonArray replies(String s) { return ReportBook.parse(s); }

    @Test public void anAnswerIsNewsOnce() {
        JsonArray l = list("RV-A", "RV-B");
        JsonArray r = replies("[{'code':'RV-B','status':'reported','url':'https://discord.com/b',"
                + "'items':[{'id':'1','text':'Which phone?','at':'2026-12-21T10:00:00Z'}]}]");
        assertTrue(ReportBook.merge(l, r));
        assertFalse(at(l, 0).has("news"));
        assertTrue(at(l, 1).get("news").getAsBoolean());
        assertEquals("https://discord.com/b", at(l, 1).get("url").getAsString());
        at(l, 1).remove("news");   // read
        assertFalse("the same answer again", ReportBook.merge(l, r));
        assertFalse(at(l, 1).has("news"));
        JsonArray r2 = replies("[{'code':'RV-B','status':'reported','items':[{'id':'1','text':'Which phone?'},{'id':'2','text':'Found it'}]}]");
        assertTrue(ReportBook.merge(l, r2));
        assertEquals(2, at(l, 1).getAsJsonArray("items").size());
    }

    @Test public void fixedIsNewsOtherStatusesAreNot() {
        JsonArray l = list("RV-A");
        assertFalse(ReportBook.merge(l, replies("[{'code':'RV-A','status':'confirmed','items':[]}]")));
        assertEquals("confirmed", at(l, 0).get("status").getAsString());
        assertTrue(ReportBook.merge(l, replies("[{'code':'RV-A','status':'fixed_next_build'}]")));
        at(l, 0).remove("news");
        assertFalse(ReportBook.merge(l, replies("[{'code':'RV-A','status':'fixed_next_build'}]")));
    }

    @Test public void emptyAnswersAndNullsDontCount() {
        JsonArray l = list("RV-A");
        assertFalse(ReportBook.merge(l, replies("[{'code':'RV-A','status':null,'url':null,'items':[{'id':'1','text':' '}]}]")));
        assertFalse(at(l, 0).has("news"));
        assertFalse(at(l, 0).has("status"));
    }

    @Test public void brokenStorageIsAnEmptyList() {
        assertEquals(0, ReportBook.parse("not json").size());
        assertEquals(0, ReportBook.parse("").size());
    }
}
