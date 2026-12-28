package com.rimdroid.mods;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.rimdroid.mods.ModPresets.Change;
import com.rimdroid.mods.ModPresets.Preset;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ModPresetsTest {
    private static final String HARMONY = "brrainz.harmony", UI = "ahar2611.rimworldmobileui", CORE = ModList.CORE,
            ROYALTY = CORE + ".royalty", BIOTECH = CORE + ".biotech", PACK = "alkirhmdni.rimworld.indonesianlanguagepack";

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static List<String> l(String... ids) { return new ArrayList<>(Arrays.asList(ids)); }

    /** On the phone: the game, the launcher's own mods and these. */
    private static Map<String, ModList.Mod> phone(String... ids) {
        Map<String, ModList.Mod> out = new LinkedHashMap<>();
        for (String id : l(CORE, HARMONY, UI)) out.put(id, mod(id));
        for (String id : ids) out.put(id, mod(id));
        return out;
    }

    private static ModList.Mod mod(String id) {
        return new ModList.Mod(new File(id), id, "Name of " + id, "", "", Collections.emptyList(), id.startsWith(CORE));
    }

    private static Preset add(ModPresets m, String name, List<String> now, Map<String, ModList.Mod> phone) {
        return m.add(name, now, phone, x -> x.packageId.length());
    }

    @Test public void switchingBringsBackTheModsAndTheirExactOrder() {
        Map<String, ModList.Mod> phone = phone("b", "a", "c");
        ModPresets m = new ModPresets();
        List<String> main = l(HARMONY, CORE, UI, "b", "a", "c"), medieval = l(HARMONY, CORE, UI, "c");
        Preset one = add(m, "Main colony", main, phone), two = add(m, "Medieval run", medieval, phone);
        assertSame(two, m.current());
        assertEquals(main, ModPresets.order(one, medieval));
        assertEquals(medieval, ModPresets.order(two, main));
        assertEquals(3, ModPresets.count(one.order(), phone));
        assertEquals(1, ModPresets.count(two.order(), phone));
    }

    @Test public void saysWhatChanged() {
        ModPresets m = new ModPresets();
        Preset p = add(m, "Main", l(HARMONY, CORE, UI, "a", "b"), phone("a", "b", "c"));
        assertEquals(Change.NONE, ModPresets.change(p, l(HARMONY, CORE, UI, "a", "b")));
        assertEquals(Change.ORDER, ModPresets.change(p, l(HARMONY, CORE, UI, "b", "a")));
        assertEquals(Change.MODS, ModPresets.change(p, l(HARMONY, CORE, UI, "a")));
        assertEquals(Change.MODS, ModPresets.change(p, l(HARMONY, CORE, UI, "a", "b", "c")));
        assertEquals(Change.MODS, ModPresets.change(p, l(HARMONY, CORE, UI, "a", "c")));
    }

    @Test public void theLaunchersOwnModsAreNobodysChange() {
        ModPresets m = new ModPresets();
        Preset p = add(m, "Main", l(CORE, "a", "b"), phone("a", "b"));
        // They came later, moved, or (developer mode) are off: nothing the player changed.
        assertEquals(Change.NONE, ModPresets.change(p, l(HARMONY, CORE, "a", UI, "b", PACK)));
        assertEquals(l(HARMONY, CORE, "a", UI, "b", PACK), ModPresets.order(p, l(HARMONY, CORE, "a", UI, "b", PACK)));
        Preset q = add(m, "With ours", l(HARMONY, CORE, UI, "a", PACK), phone("a", PACK));
        assertEquals(l(CORE, "a"), ModPresets.order(q, l(CORE, "a")));
    }

    @Test public void anExpansionIsPartOfItOnlyWhenItWasThere() {
        ModPresets m = new ModPresets();
        // Royalty on and Biotech off; Anomaly isn't on the phone yet.
        Preset p = add(m, "Main", l(CORE, ROYALTY, "a"), phone(ROYALTY, BIOTECH, "a"));
        String anomaly = CORE + ".anomaly";
        assertEquals(Change.MODS, ModPresets.change(p, l(CORE, "a")));
        assertEquals(Change.MODS, ModPresets.change(p, l(CORE, ROYALTY, BIOTECH, "a")));
        assertEquals(Change.NONE, ModPresets.change(p, l(CORE, ROYALTY, anomaly, "a")));
        assertEquals(l(CORE, ROYALTY, anomaly, "a"), ModPresets.order(p, l(CORE, ROYALTY, BIOTECH, anomaly, "x")));
        assertEquals(l(CORE, ROYALTY, "a"), ModPresets.order(p, l(CORE, ROYALTY, BIOTECH, "x")));
        // Saved again, it knows the new one too.
        m.store(p, l(CORE, ROYALTY, "a"), phone(ROYALTY, BIOTECH, anomaly, "a"), x -> 0);
        assertEquals(Change.MODS, ModPresets.change(p, l(CORE, ROYALTY, anomaly, "a")));
    }

    @Test public void aModThatIsGoneStaysInItWithItsName() {
        ModPresets m = new ModPresets();
        Preset p = add(m, "Main", l(CORE, "a", "gone"), phone("a", "gone"));
        Map<String, ModList.Mod> now = phone("a", "x");
        assertEquals(1, ModPresets.missing(p, now));
        assertEquals(1, ModPresets.count(p.order(), now));
        assertEquals(l(CORE, "a", "gone"), ModPresets.order(p, l(CORE, "a", "x")));
        assertEquals("Name of gone", m.nameOf("gone"));
        assertEquals(4, m.workshopOf("gone"));
        assertNull(m.nameOf("x"));
        // Saved without it, nobody needs its name any more.
        m.store(p, l(CORE, "a"), now, x -> 0);
        assertNull(m.nameOf("gone"));
        assertEquals("Name of a", m.nameOf("a"));
    }

    @Test public void namesTheOneThatIsReallyOn() {
        Map<String, ModList.Mod> phone = phone("a", "b");
        ModPresets m = new ModPresets();
        assertNull(m.on(l(CORE)));
        Preset one = add(m, "One", l(CORE, "a"), phone), two = add(m, "Two", l(CORE, "b"), phone);
        assertSame(two, m.on(l(CORE, "b")));
        // A save's own mods were switched on, and they are the other preset's.
        assertSame(one, m.on(l(CORE, "a")));
        assertSame(two, m.on(l(CORE, "a", "b")));
        m.remove(two);
        assertNull(m.on(l(CORE, "a", "b")));
        assertSame(one, m.on(l(CORE, "a")));
    }

    @Test public void offAndOnAgainIsTheSameOrder() {
        Map<String, ModList.Mod> phone = phone("a", "b", "c");
        ModPresets m = new ModPresets();
        List<String> sorted = l(HARMONY, CORE, "b", "c", "a");
        assertSame(sorted, m.again(sorted));
        add(m, "One", l(HARMONY, CORE, "a", "b", "c"), phone);
        assertEquals(l(HARMONY, CORE, "a", "b", "c"), m.again(sorted));
        List<String> other = l(HARMONY, CORE, "b", "a");
        assertSame(other, m.again(other));
    }

    @Test public void namesAreNeverTheSame() {
        ModPresets m = new ModPresets();
        Preset a = add(m, " Main ", l(CORE), phone()), b = add(m, "main", l(CORE), phone()), c = add(m, "Other", l(CORE), phone());
        assertEquals("Main", a.name);
        assertEquals("main 2", b.name);
        m.rename(c, "Main");
        assertEquals("Main 3", c.name);
        m.rename(a, "Main");
        assertEquals("Main", a.name);
        m.remove(c);
        assertNotEquals(c.id, add(m, "New", l(CORE), phone()).id);
    }

    @Test public void savedAndReadAgain() throws Exception {
        File dir = tmp.newFolder();
        ModPresets m = ModPresets.load(dir);
        assertTrue(m.isEmpty());
        Preset one = add(m, "One", l(CORE, "a", "b"), phone(BIOTECH, "a", "b"));
        add(m, "Two", l(CORE, "b"), phone(BIOTECH, "a", "b"));
        m.use(one);
        assertTrue(m.save(dir));
        assertEquals(1, dir.list().length);
        ModPresets back = ModPresets.load(dir);
        assertEquals(2, back.presets().size());
        assertEquals("One", back.current().name);
        assertEquals(l(CORE, "a", "b"), back.current().order());
        assertEquals(Change.MODS, ModPresets.change(back.current(), l(CORE, BIOTECH, "a", "b")));
        assertEquals("Name of a", back.nameOf("a"));
    }

    @Test public void aBrokenFileIsNoPresets() throws Exception {
        File dir = tmp.newFolder();
        Files.write(new File(dir, ModPresets.FILE).toPath(), "{not json".getBytes(StandardCharsets.UTF_8));
        ModPresets none = ModPresets.load(dir);
        assertTrue(none.isEmpty());
        add(none, "New", l(CORE, "a"), phone("a"));
        assertTrue(none.save(dir));
        assertEquals("New", ModPresets.load(dir).presets().get(0).name);
        assertEquals("what couldn't be read is still there", "{not json",
                new String(Files.readAllBytes(new File(dir, ModPresets.FILE + ".unreadable").toPath()), StandardCharsets.UTF_8));
        ModPresets half = ModPresets.parse("{\"current\":\"p1\",\"presets\":[null,{\"id\":\"p1\"},"
                + "{\"id\":\"p2\",\"name\":\"Two\",\"order\":[\"ludeon.rimworld\",null,\"a\"]}],\"mods\":{\"a\":null}}");
        assertEquals(1, half.presets().size());
        assertNull(half.current());
        assertFalse(half.isEmpty());
        assertEquals(Change.NONE, ModPresets.change(half.presets().get(0), l(CORE, "a")));
        assertNull(half.nameOf("a"));
    }
}
