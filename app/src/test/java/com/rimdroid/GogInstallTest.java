package com.rimdroid;

import static org.junit.Assert.*;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class GogInstallTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    private final GogGame.Part game = new GogGame.Part(GogGame.RIMWORLD, "RimWorld", "1.7", 6_000, "");
    private final GogGame.Part royalty = new GogGame.Part(GogGameTest.ROYALTY, "Royalty", "1.7", 2_000, "");
    private final GogGame.Part odyssey = new GogGame.Part(GogGameTest.ODYSSEY, "Odyssey", "1.7", 2_000, "");

    private final List<String> fetched = new ArrayList<>();
    private final List<Float> progress = new ArrayList<>();
    /** The part whose download fails, or arrives as something that is no installer. */
    private String fails = "", broken = "";
    private File dir;

    private GogInstall install() throws IOException {
        if (dir == null) dir = new File(tmp.getRoot(), "gog_download");
        return new GogInstall(dir, l -> new GogFetch(dir, () -> true, l) {
            @Override File fetch(GogGame.Part p) throws IOException {
                if (fails.equals(p.name)) throw new IOException("the app was closed");
                fetched.add(p.name);
                l.onBytes(p.size / 2, p.size);
                File f = new File(dir, p.fileName());
                Files.write(f.toPath(), broken.equals(p.name) ? new byte[500] : p.game() ? GogInstallerExtractorTest.base()
                        : GogInstallerExtractorTest.expansion(p.name));
                return f;
            }
        }, new GogInstall.Listener() {
            @Override public void onExpansions(List<String> names) { }
            @Override public void onProgress(float all) { progress.add(all); }
            @Override public void onWaiting(boolean waiting) { }
        });
    }

    private void assertHas(File out, String... expansions) {
        assertTrue(new File(out, "RimWorld.runtimeconfig.json").isFile());
        assertTrue(new File(out, "Data/Core/About/About.xml").isFile());
        assertEquals(expansions.length + 1, new File(out, "Data").list().length);
        for (String x : expansions) assertTrue(x, new File(out, "Data/" + x + "/About/About.xml").isFile());
        assertArrayEquals("only the unpacked game is left", new String[]{"game"}, dir.list());
    }

    @Test
    public void theGameAndEveryExpansion() throws IOException {
        GogInstall i = install();
        File out = new File(dir, "game");
        i.install(Arrays.asList(game, royalty, odyssey), out);
        assertHas(out, "Royalty", "Odyssey");
        assertEquals(Arrays.asList("RimWorld", "Royalty", "Odyssey"), fetched);
        float last = 0;
        for (float p : progress) { assertTrue(p + " after " + last, p >= last && p <= 1.0001f); last = p; }
        assertEquals(1, last, 0.001);
        assertTrue("the game weighs most", progress.contains(0.6f));
    }

    @Test
    public void goesOnWithTheNextPartAfterItWasClosed() throws IOException {
        File out = new File(new File(tmp.getRoot(), "gog_download"), "game");
        fails = "Odyssey";
        try {
            install().install(Arrays.asList(game, royalty, odyssey), out);
            fail();
        } catch (IOException expected) { }
        assertTrue(GogInstall.unfinished(tmp.getRoot()));
        fails = "";
        fetched.clear();
        install().install(Arrays.asList(game, royalty, odyssey), out);
        assertEquals("the first two are in already", Arrays.asList("Odyssey"), fetched);
        assertHas(out, "Royalty", "Odyssey");
        GogInstall.forget(tmp.getRoot());
        assertFalse(GogInstall.unfinished(tmp.getRoot()));
    }

    @Test
    public void anotherAccountOrANewerGameStartsAgain() throws IOException {
        GogInstall i = install();
        File out = new File(dir, "game");
        i.install(Arrays.asList(game, royalty), out);
        fetched.clear();
        install().install(Arrays.asList(game, odyssey), out);
        assertEquals(Arrays.asList("RimWorld", "Odyssey"), fetched);
        assertHas(out, "Odyssey");
        fetched.clear();
        GogGame.Part newer = new GogGame.Part(GogGame.RIMWORLD, "RimWorld", "1.8", 6_000, "");
        Files.write(new File(dir, "RimWorld_1.7.sh.part").toPath(), new byte[10]);
        install().install(Arrays.asList(newer), out);
        assertEquals(Arrays.asList("RimWorld"), fetched);
        assertHas(out);
    }

    @Test
    public void aBrokenInstallerIsNotKept() throws IOException {
        broken = "Royalty";
        GogInstall i = install();
        File out = new File(dir, "game");
        try {
            i.install(Arrays.asList(game, royalty), out);
            fail();
        } catch (IOException expected) { }
        assertFalse(new File(dir, royalty.fileName()).exists());
        broken = "";
        install().install(Arrays.asList(game, royalty), out);
        assertHas(out, "Royalty");
    }

    @Test
    public void saysBeforeItStartsThatThereIsNoRoom() throws IOException {
        GogGame.Part huge = new GogGame.Part(GogGame.RIMWORLD, "RimWorld", "1.7", 1L << 55, "");
        GogInstall i = install();
        try {
            i.install(Arrays.asList(huge), new File(dir, "game"));
            fail();
        } catch (GogInstall.NoRoom e) {
            assertTrue(e.needed > e.free && e.free > 0);
            assertFalse("no use in trying again", GogFetch.again(e));
        }
        assertTrue(fetched.isEmpty());
    }

    @Test
    public void anExpansionBoughtLaterGoesIntoTheGame() throws IOException {
        GogInstall i = install();
        File mine = tmp.newFolder("mine"), out = new File(dir, "expansion");
        assertTrue(new File(mine, "Data/Core").mkdirs());
        assertTrue(new File(mine, "Data/Royalty/half").mkdirs());
        i.install(Arrays.asList(royalty), out);
        GogInstall.moveIn(out, mine);
        assertTrue(new File(mine, "Data/Royalty/About/About.xml").isFile());
        assertFalse(new File(mine, "Data/Royalty/half").exists());
        assertTrue(new File(mine, "Data/Core").isDirectory());
    }
}
