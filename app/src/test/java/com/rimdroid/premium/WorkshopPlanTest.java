package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class WorkshopPlanTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static Map<Long, String> map(Object... idsAndTitles) {
        Map<Long, String> m = new LinkedHashMap<>();
        for (int i = 0; i < idsAndTitles.length; i += 2) m.put(((Number) idsAndTitles[i]).longValue(), (String) idsAndTitles[i + 1]);
        return m;
    }

    @Test public void aCollectionBecomesItsMods() {
        Map<Long, String> titles = map(900, "My collection");
        WorkshopPlan.unfold(titles, map(11, "Harmony", 12, "HugsLib"));
        assertEquals(map(11, "Harmony", 12, "HugsLib"), titles);
    }

    @Test public void aModKeepsTheTitleItWasAskedForWith() {
        Map<Long, String> titles = map(11, "Harmony", 900, "My collection");
        WorkshopPlan.unfold(titles, map(11, null, 12, "HugsLib"));
        assertEquals(map(11, "Harmony", 12, "HugsLib"), titles);
        assertEquals(Arrays.asList(11L, 12L), new ArrayList<>(titles.keySet()));
    }

    @Test public void noTitleFromSteamLeavesTheNumber() {
        Map<Long, String> titles = map(900, "My collection");
        WorkshopPlan.unfold(titles, map(12, null, 13, ""));
        assertEquals(map(12, "12", 13, "13"), titles);
    }

    /** A mod folder; {@code manifest} null: put in by hand (the Workshop id is in its own file only). */
    private File mod(String folder, long id, String manifest) throws IOException {
        File d = new File(tmp.getRoot(), folder);
        Files.createDirectories(new File(d, "About").toPath());
        Files.write(new File(d, "About/About.xml").toPath(), "<ModMetaData/>".getBytes());
        Files.write(new File(d, "About/PublishedFileId.txt").toPath(), String.valueOf(id).getBytes());
        Files.write(new File(d, ".rimdroid_workshop").toPath(),
                (manifest == null ? "installed=5\n" : "id=" + id + "\nmanifest=" + manifest + "\ninstalled=5\n").getBytes());
        return d;
    }

    @Test public void onlyOurOwnDownloadsHaveAVersion() throws IOException {
        mod("Harmony", 2009463077L, "7318273182731827");
        mod("ByHand", 818773962L, null);
        Map<Long, Long> v = WorkshopPlan.versions(tmp.getRoot());
        assertEquals(1, v.size());
        assertEquals(Long.valueOf(7318273182731827L), v.get(2009463077L));
    }

    @Test public void aManifestBeyondASignedNumberStillMatches() throws IOException {
        mod("Big", 818773962L, "18446744073709551000");
        assertEquals(Long.valueOf(Long.parseUnsignedLong("18446744073709551000")), WorkshopPlan.versions(tmp.getRoot()).get(818773962L));
    }

    @Test public void twoCopiesInDifferentVersionsAreDownloadedAgain() throws IOException {
        mod("A", 818773962L, "11");
        mod("B", 818773962L, "12");
        mod("C", 818773962L, "12");
        mod("One", 818773963L, "5");
        mod("Two", 818773963L, "5");
        Map<Long, Long> v = WorkshopPlan.versions(tmp.getRoot());
        assertEquals(1, v.size());
        assertEquals(Long.valueOf(5), v.get(818773963L));
    }

    @Test public void aHalfDeletedModAndNoFolderAtAllHaveNone() throws IOException {
        File d = mod("Broken", 818773962L, "11");
        Files.delete(new File(d, "About/About.xml").toPath());
        assertEquals(0, WorkshopPlan.versions(tmp.getRoot()).size());
        assertEquals(0, WorkshopPlan.versions(new File(tmp.getRoot(), "Missing")).size());
    }
}
