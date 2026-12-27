package com.rimdroid.mods;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class UnmetNeedsTest {
    private final Map<String, ModList.Mod> installed = new HashMap<>();

    private ModList.Mod mod(String id, String... needs) {
        ModList.Mod m = new ModList.Mod(null, id, "The " + id, "", "", Arrays.asList(), false);
        for (String d : needs) m.dependencies.add(new ModList.Dependency(d, "", ""));
        installed.put(id, m);
        return m;
    }

    private List<UnmetNeeds.Need> needs(String... order) { return UnmetNeeds.of(Arrays.asList(order), installed); }

    private static List<String> names(List<UnmetNeeds.Need> needs) {
        List<String> out = new ArrayList<>();
        for (UnmetNeeds.Need n : needs) out.add(n.by.packageId + ">" + n.name());
        return out;
    }

    @Test public void aListWithEverythingNeedsNothing() {
        mod("harmony"); mod("a", "harmony");
        assertTrue(needs("harmony", "a").isEmpty());
        assertNull(UnmetNeeds.finding(needs("harmony", "a")));
    }

    @Test public void severalAddOnsOfOneMissingModNameItOnce() {
        mod("core", "magic"); mod("extra", "magic"); mod("classes", "magic");
        List<UnmetNeeds.Need> n = needs("core", "extra", "classes");
        assertEquals(Arrays.asList("core>magic"), names(n));
        assertNull(n.get(0).off);
        assertEquals("The core needs magic (magic), which is not installed. That alone can stop the loading:"
                + " add what is missing first, or switch off what needs it.", UnmetNeeds.finding(n));
    }

    @Test public void aModThatIsOnlyOffGoesByItsOwnNameAndBringsItsNeeds() {
        ModList.Mod lib = mod("lib", "harmony");
        mod("harmony"); mod("a", "lib");
        List<UnmetNeeds.Need> n = needs("a");
        assertEquals(Arrays.asList("a>The lib", "lib>The harmony"), names(n));
        assertSame(lib, n.get(0).off);
    }

    @Test public void listedButNotInstalledIsStillMissing() {
        mod("a", "magic");
        assertEquals(Arrays.asList("a>magic"), names(needs("magic", "gone", "a")));
    }

    @Test public void aStandInCountsAsTheModItself() {
        ModList.Mod a = mod("a", "old");
        a.dependencies.get(0).alternatives.add("kept");
        ModList.Mod kept = mod("kept");
        assertTrue(needs("kept", "a").isEmpty());
        assertSame(kept, needs("a").get(0).off);
        assertTrue(UnmetNeeds.finding(needs("a")).contains("(kept), which is off"));
        assertTrue(DependencyClosure.of(Arrays.asList("kept", "a"), installed).missing.isEmpty());
        assertEquals(Arrays.asList("kept"), DependencyClosure.of(Arrays.asList("a"), installed).enable);
        assertTrue(DependencyKernel.of(Arrays.asList("kept", "a"), installed).dropped.isEmpty());
        assertTrue(ModSorter.sort(Arrays.asList("kept", "a"), installed, new HashMap<>()).missing.isEmpty());
    }

    @Test public void whereToGetIt() {
        ModList.Mod a = mod("a");
        a.dependencies.add(new ModList.Dependency("magic", "Moss Lamps", "1234567890"));
        a.dependencies.add(new ModList.Dependency("ludeon.rimworld.royalty", "Royalty", "123"));
        a.dependencies.add(new ModList.Dependency("x", "", "not a number"));
        List<UnmetNeeds.Need> n = needs("a");
        assertEquals(Arrays.asList("a>Moss Lamps", "a>Royalty", "a>x"), names(n));
        assertEquals(1234567890L, n.get(0).workshopId());
        assertTrue(n.get(1).expansion());
        assertEquals(0, n.get(1).workshopId());   // an expansion is never a Workshop download
        assertEquals(0, n.get(2).workshopId());
    }

    @Test public void aLongListIsCut() {
        mod("a", "p", "q", "r", "s", "t");
        assertTrue(UnmetNeeds.finding(needs("a")).contains("(r), which is not installed; and 2 more. That alone"));
    }
}
