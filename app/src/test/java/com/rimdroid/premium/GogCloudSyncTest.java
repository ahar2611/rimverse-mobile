package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.rimdroid.GogCloudForTests;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The whole way over HTTP, against a made-up GOG cloud that packs and dates saves as the real one does. */
public class GogCloudSyncTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();
    private static final long T = 1_766_000_000_000L, HOUR = 3_600_000L;
    private GogCloudForTests gog;
    private File saves, records, kept;
    private boolean noRoom;

    @Before public void start() throws Exception {
        gog = new GogCloudForTests();
        saves = new File(tmp.getRoot(), "Saves");
        records = tmp.newFolder("records");
        kept = tmp.newFolder("Backups");
    }

    @After public void stop() throws Exception { gog.close(); }

    private final CloudMerge.Keeper keeper = new CloudMerge.Keeper() {
        private boolean copy(File f, String how) {
            if (noRoom) return false;
            try {
                Files.copy(f.toPath(), new File(kept, how + " " + f.getName()).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return true;
            } catch (IOException e) { throw new AssertionError(e); }
        }
        @Override public boolean backUp(File f) { return copy(f, "backup"); }
        @Override public boolean hasCopy(File f, String sha) { return false; }
        @Override public boolean keep(File f, boolean fromPhone) { return copy(f, fromPhone ? "phone" : "GOG"); }
        @Override public boolean remove(File f) { return copy(f, "removed") && f.delete(); }
    };

    private GogCloudSync sync() {
        return new GogCloudSync(gog.open(), saves, records, new File(tmp.getRoot(), "temp"), keeper);
    }

    private CloudSync.Result pull() throws IOException {
        CloudSync.Result r = new CloudSync.Result();
        sync().pull(r);
        return r;
    }

    /** As CloudSync does it after a game. */
    private CloudSync.Result both() throws IOException {
        CloudSync.Result r = new CloudSync.Result();
        GogCloudSync s = sync();
        s.pull(r);
        if (r.ran && !r.unsafe) { r.moved = 0; s.push(r); }
        return r;
    }

    private void here(String name, String text, long at) throws Exception {
        saves.mkdirs();
        File f = new File(saves, name);
        Files.write(f.toPath(), text.getBytes("UTF-8"));
        assertTrue(f.setLastModified(at));
    }

    private String here(String name) throws Exception { return read(new File(saves, name)); }
    private String kept(String name) throws Exception { return read(new File(kept, name)); }
    private static String read(File f) throws Exception { return f.isFile() ? new String(Files.readAllBytes(f.toPath()), "UTF-8") : null; }

    @Test public void thePcsColoniesComeDownWithTheirDates() throws Exception {
        gog.put("Übung 2 + 1.rws", "far", T);
        gog.put("Autosave-1.rws", "auto", T + HOUR);
        CloudSync.Result r = pull();
        assertTrue(r.ran);
        assertEquals(2, r.moved);
        assertEquals("far", here("Übung 2 + 1.rws"));
        assertEquals(T, new File(saves, "Übung 2 + 1.rws").lastModified());
        assertEquals(0, kept.list().length);
        int before = gog.fetched;
        assertEquals("nothing new, nothing fetched", 0, pull().moved);
        assertEquals(before, gog.fetched);
    }

    @Test public void afterAGameThisPhonesSavesGoUp() throws Exception {
        gog.put("A.rws", "one", T);
        both();
        here("A.rws", "two", T + HOUR);
        here("New.rws", "new", T + HOUR);
        CloudSync.Result r = both();
        assertTrue(r.ran);
        assertEquals(2, r.moved);
        assertEquals("two", gog.text("A.rws"));
        assertEquals("2025-12-17T20:33:20+00:00", gog.date("New.rws"));
        assertEquals("only played on here: no copy", 0, r.kept);
        int sent = gog.sent;
        assertEquals(0, both().moved);
        assertEquals(sent, gog.sent);
    }

    @Test public void aSaveThatBrokeOffStaysHere() throws Exception {
        here("Half.rws", "<savegame><meta>", T);
        here("Whole.rws", "<savegame></savegame>", T);
        CloudSync.Result r = both();
        assertTrue(r.ran);
        assertEquals(1, r.moved);
        assertNull(gog.text("Half.rws"));
        assertEquals("<savegame></savegame>", gog.text("Whole.rws"));
        assertEquals("<savegame><meta>", here("Half.rws"));
    }

    @Test public void playedOnBothSidesKeepsBothVersions() throws Exception {
        gog.put("A.rws", "one", T);
        both();
        here("A.rws", "phone", T + HOUR);
        gog.put("A.rws", "pc", T + 2 * HOUR);
        CloudSync.Result r = both();
        assertEquals("pc", here("A.rws"));
        assertEquals("phone", kept("phone A.rws"));
        assertEquals(1, r.kept);
        assertEquals("pc", gog.text("A.rws"));

        gog.put("A.rws", "pc 2", T + 3 * HOUR);
        here("A.rws", "phone 2", T + 4 * HOUR);
        both();
        assertEquals("phone 2", here("A.rws"));
        assertEquals("pc 2", kept("GOG A.rws"));
        assertEquals("phone 2", gog.text("A.rws"));
    }

    @Test public void whatCantBeKeptIsNotReplaced() throws Exception {
        gog.put("A.rws", "pc", T);
        here("A.rws", "phone", T + HOUR);
        noRoom = true;
        CloudSync.Result r = both();
        assertTrue(r.unsafe);
        assertEquals("pc", gog.text("A.rws"));
        assertEquals("phone", here("A.rws"));
    }

    /** Wherever it is when a game starts: the saves here are all as before or all through, and none is lost up there. */
    @Test public void aGameThatStartsStopsItBetweenTwoWholeStates() throws Exception {
        int stoppedPulls = 0, stoppedPushes = 0;
        for (int n = 0; n < 40; n++) {
            gog.close();
            gog = new GogCloudForTests();
            for (File dir : new File[]{saves, records, kept}) if (dir.isDirectory()) for (File f : dir.listFiles()) assertTrue(f.delete());
            gog.put("A.rws", "one", T);
            gog.put("B.rws", "one", T);
            both();
            gog.put("A.rws", "pc", T + HOUR);
            here("B.rws", "phone", T + HOUR);
            java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
            int after = n;
            gog.over = () -> asked.getAndIncrement() >= after;
            try {
                both();
            } catch (IOException e) {
                if ("one".equals(here("A.rws"))) stoppedPulls++;
                else stoppedPushes++;
            }
            assertTrue(Arrays.asList("one", "pc").contains(here("A.rws")));
            assertEquals("pc", gog.text("A.rws"));
            assertEquals("phone", here("B.rws"));
            assertTrue(Arrays.asList("one", "phone").contains(gog.text("B.rws")));
            gog.over = () -> false;   // the sync after that game does the rest
            both();
            assertEquals("pc", here("A.rws"));
            assertEquals("phone", gog.text("B.rws"));
        }
        assertTrue(stoppedPulls > 0 && stoppedPushes > 0);
    }

    @Test public void deletedOnThePcGoesToTheBackups() throws Exception {
        gog.put("A.rws", "a", T);
        gog.put("B.rws", "b", T);
        gog.put("C.rws", "c", T);
        both();
        here("B.rws", "played on", T + HOUR);
        gog.remove("A.rws");
        gog.remove("B.rws");
        CloudSync.Result r = both();
        assertEquals(1, r.removed);
        assertNull(here("A.rws"));
        assertEquals("a", kept("removed A.rws"));
        assertEquals("played on here: it stays and goes up", "played on", gog.text("B.rws"));
        assertNull(gog.text("A.rws"));
    }

    @Test public void anEmptyOrMuchShorterListDeletesNothing() throws Exception {
        for (int i = 0; i < 12; i++) gog.put("S" + i + ".rws", "s" + i, T);
        both();
        for (int i = 1; i < 12; i++) gog.remove("S" + i + ".rws");
        assertEquals(0, pull().removed);
        assertEquals(12, saves.list().length);
        both();
        gog.clear();
        assertEquals(0, both().removed);
        assertEquals(12, saves.list().length);
    }

    @Test public void anotherAccountLooksLikeNothingWasDeleted() throws Exception {
        gog.put("A.rws", "a", T);
        both();
        gog.user = "2002";
        gog.clear();
        CloudSync.Result r = pull();
        assertEquals(0, r.removed);
        assertEquals("a", here("A.rws"));
    }

    @Test public void aBrokenDownloadChangesNothing() throws Exception {
        here("A.rws", "phone", T);
        gog.put("A.rws", "a much longer save from the pc", T + HOUR);
        gog.broken = true;
        try { pull(); fail(); } catch (IOException expected) { }
        assertEquals("phone", here("A.rws"));
        assertEquals(1, saves.list().length);
    }

    @Test public void changedInTheCloudMeanwhileWaitsForNextTime() throws Exception {
        gog.put("A.rws", "one", T);
        both();
        here("A.rws", "phone", T + HOUR);
        CloudSync.Result r = new CloudSync.Result();
        GogCloudSync s = sync();
        s.pull(r);
        gog.put("A.rws", "pc", T + 2 * HOUR);
        s.push(r);
        assertEquals("pc", gog.text("A.rws"));
        assertFalse("the two sides aren't the same yet", r.ran);
        assertTrue(both().ran);
        assertEquals("pc", here("A.rws"));
        assertEquals("phone", kept("phone A.rws"));
    }

    @Test public void namesThatLeadElsewhereAreLeftAlone() throws Exception {
        gog.put("../evil.rws", "x", T);
        gog.put("sub/other.rws", "x", T);
        gog.put("notes.txt", "x", T);
        gog.put("Good.rws", "good", T);
        assertEquals(1, pull().moved);
        assertEquals(Arrays.asList("Good.rws"), Arrays.asList(saves.list()));
        assertFalse(new File(tmp.getRoot(), "evil.rws").exists());
    }

    @Test public void anOldPassIsRenewedOnce() throws Exception {
        gog.put("A.rws", "a", T);
        gog.oldPasses = 1;
        assertEquals(1, pull().moved);
        gog.oldPasses = 9;
        try { pull(); fail(); } catch (IOException expected) { }
        assertEquals("a", here("A.rws"));
    }

    @Test public void deletedEverywhere() throws Exception {
        gog.put("A.rws", "a", T);
        gog.put("B.rws", "b", T);
        both();
        assertTrue(new File(saves, "A.rws").delete());
        assertTrue(sync().delete("A.rws"));
        assertTrue("not there is as good", sync().delete("A.rws"));
        List<String> there = new ArrayList<>(gog.names());
        assertEquals(Arrays.asList("B.rws"), there);
        both();
        assertNull(here("A.rws"));
    }
}
