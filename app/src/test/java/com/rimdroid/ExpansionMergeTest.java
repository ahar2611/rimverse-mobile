package com.rimdroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ExpansionMergeTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static void write(File f, String s) throws Exception {
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), s.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test public void expansionFolderMovesIntoDataAndKeepsTheRest() throws Exception {
        File game = tmp.newFolder("game");
        write(new File(game, "Data/Core/About/About.xml"), "core");
        write(new File(game, "Mods/Mine/About/About.xml"), "mine");
        File work = tmp.newFolder("work");
        write(new File(work, "Data/Royalty/About/About.xml"), "royalty");
        write(new File(work, "Data/Royalty/Defs/a.xml"), "a");
        write(new File(work, ".DepotDownloader/state"), "x");

        SteamDownloadSpike.mergeInto(work, game);

        assertEquals("royalty", read(new File(game, "Data/Royalty/About/About.xml")));
        assertEquals("a", read(new File(game, "Data/Royalty/Defs/a.xml")));
        assertEquals("core", read(new File(game, "Data/Core/About/About.xml")));
        assertEquals("mine", read(new File(game, "Mods/Mine/About/About.xml")));
        assertFalse(new File(game, ".DepotDownloader").exists());
        assertFalse(new File(game, "Data/Royalty.part").exists());
    }

    @Test public void filesTheGameHasAreReplaced() throws Exception {
        File game = tmp.newFolder("game2");
        write(new File(game, "Data/Royalty/About/About.xml"), "old");
        File work = tmp.newFolder("work2");
        write(new File(work, "Data/Royalty/About/About.xml"), "new");
        write(new File(work, "Data/Royalty/Defs/b.xml"), "b");

        SteamDownloadSpike.mergeInto(work, game);

        assertEquals("new", read(new File(game, "Data/Royalty/About/About.xml")));
        assertTrue(new File(game, "Data/Royalty/Defs/b.xml").isFile());
        assertFalse(new File(game, "Data/Royalty/About/About.xml.part").exists());
    }
}
