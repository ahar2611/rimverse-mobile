package com.rimdroid.mods;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** The sorted order, and what the launcher says about it: who moved, why, and which rules lost. */
public class ModSorterTest {
    private final Map<String, ModList.Mod> mods = new HashMap<>();
    private final Map<String, CommunityRules.Rule> players = new HashMap<>();

    private ModList.Mod mod(String id) {
        boolean official = Arrays.asList(ModSorter.OFFICIAL).contains(id);
        ModList.Mod m = new ModList.Mod(new File("/mods/" + id), id, id, "", "", Collections.emptyList(), official);
        mods.put(id, m);
        return m;
    }

    private CommunityRules.Rule rule(String id) { return players.computeIfAbsent(id, k -> new CommunityRules.Rule()); }

    private ModSorter.Result sort(String... order) { return ModSorter.sort(Arrays.asList(order), mods, players); }

    private static void why(ModSorter.Result r, String id, boolean after, String other, ModSorter.By by) {
        ModSorter.Why w = r.why.get(id);
        assertEquals(id, other, w.other);
        assertEquals(id, after, w.after);
        assertEquals(id, by, w.by);
    }

    @Test public void aSortedListStaysAndNothingMoved() {
        mod(ModList.CORE);
        mod("lib");
        mod("a").dependencies.add(new ModList.Dependency("lib", "Lib", ""));
        mod("b");
        ModSorter.Result r = sort(ModList.CORE, "lib", "a", "b");
        assertEquals(Arrays.asList(ModList.CORE, "lib", "a", "b"), r.order);
        assertTrue(r.movers.isEmpty());
        assertEquals(0, r.moved);
        why(r, "a", true, "lib", ModSorter.By.NEEDS);
        why(r, "lib", false, "a", ModSorter.By.NEEDS);
        assertNull(r.why.get("b"));
        assertNull(r.why.get(ModList.CORE));
    }

    @Test public void onlyTheModThatHadToMoveIsNamed() {
        mod(ModList.CORE);
        mod("a").loadAfter.add("d");
        mod("b"); mod("c"); mod("d"); mod("e");
        ModSorter.Result r = sort(ModList.CORE, "a", "b", "c", "d", "e");
        assertEquals(Arrays.asList(ModList.CORE, "b", "c", "d", "a", "e"), r.order);
        assertEquals(Collections.singletonList("a"), r.movers);
        assertEquals(4, r.moved);
        why(r, "a", true, "d", ModSorter.By.AUTHOR);
        why(r, "d", false, "a", ModSorter.By.OTHER_AUTHOR);
    }

    @Test public void whatFollowsAMovedModSaysSo() {
        mod(ModList.CORE);
        mod("x").loadAfter.add("z");
        mod("w").dependencies.add(new ModList.Dependency("x", "X", ""));
        mod("y"); mod("z");
        ModSorter.Result r = sort(ModList.CORE, "x", "w", "y", "z");
        assertEquals(Arrays.asList(ModList.CORE, "y", "z", "x", "w"), r.order);
        assertEquals(Arrays.asList("x", "w"), r.movers);
        why(r, "x", true, "z", ModSorter.By.AUTHOR);
        why(r, "w", true, "x", ModSorter.By.NEEDS);
    }

    @Test public void aModMovedUpSaysBeforeWhat() {
        mod(ModList.CORE);
        mod("a"); mod("b"); mod("c");
        mod("lib").loadBefore.add("a");
        ModSorter.Result r = sort(ModList.CORE, "a", "b", "c", "lib");
        assertEquals(Arrays.asList(ModList.CORE, "b", "c", "lib", "a"), r.order);
        assertEquals(Collections.singletonList("a"), r.movers);
        why(r, "a", true, "lib", ModSorter.By.OTHER_AUTHOR);
        why(r, "lib", false, "a", ModSorter.By.AUTHOR);
    }

    @Test public void theGameComesFirstButHarmonyMayStandBefore() {
        mod(ModList.CORE); mod("ludeon.rimworld.royalty");
        mod("harmony").loadBefore.add(ModList.CORE);
        mod("a");
        ModSorter.Result r = sort("a", ModList.CORE, "harmony", "ludeon.rimworld.royalty");
        assertEquals(Arrays.asList("harmony", ModList.CORE, "ludeon.rimworld.royalty", "a"), r.order);
        assertEquals(Arrays.asList("harmony", "a"), r.movers);
        why(r, "harmony", false, ModList.CORE, ModSorter.By.AUTHOR);
        why(r, "a", true, "ludeon.rimworld.royalty", ModSorter.By.GAME);
    }

    @Test public void playersRulesAndLateMods() {
        mod(ModList.CORE);
        mod("rocket"); mod("a"); mod("b"); mod("first");
        rule("rocket").loadBottom = true;
        rule("first").loadTop = true;
        rule("a").loadAfter.add("b");
        ModSorter.Result r = sort(ModList.CORE, "rocket", "a", "b", "first");
        assertEquals(Arrays.asList(ModList.CORE, "first", "b", "a", "rocket"), r.order);
        why(r, "rocket", true, null, ModSorter.By.PLAYERS);
        why(r, "first", false, null, ModSorter.By.PLAYERS);
        why(r, "a", true, "b", ModSorter.By.PLAYERS);
        why(r, "b", false, "a", ModSorter.By.PLAYERS);
        assertTrue(r.movers.contains("rocket"));
        assertTrue(r.movers.contains("first"));
        assertEquals(3, r.movers.size());
    }

    @Test public void aPlayersRuleLosesToAnAuthorsAndIsNamedOnce() {
        mod(ModList.CORE);
        mod("a").loadAfter.add("b");
        mod("b");
        rule("a").loadBefore.add("b");
        rule("b").loadAfter.add("a");
        ModSorter.Result r = sort(ModList.CORE, "a", "b");
        assertEquals(Arrays.asList(ModList.CORE, "b", "a"), r.order);
        assertEquals(1, r.leftOut.size());
        assertEquals("a", r.leftOut.get(0).first);
        assertEquals("b", r.leftOut.get(0).second);
        why(r, "a", true, "b", ModSorter.By.AUTHOR);
    }

    /** Layered Wall Destruction (3024527775) needs a mod that it asks to load before. */
    @Test public void whatAModNeedsMayLoadAfterItWhenItsAuthorSaysSo() {
        mod(ModList.CORE);
        mod("patches");
        mod("walls").dependencies.add(new ModList.Dependency("patches", "Patches", ""));
        mods.get("walls").loadBefore.add("patches");
        mod("a").dependencies.add(new ModList.Dependency("walls", "Walls", ""));
        ModSorter.Result r = sort(ModList.CORE, "patches", "a", "walls");
        assertEquals(Arrays.asList(ModList.CORE, "walls", "patches", "a"), r.order);
        assertTrue(r.conflicts.isEmpty());
        assertTrue(r.missing.isEmpty());
        why(r, "a", true, "walls", ModSorter.By.NEEDS);
    }

    /** The shared rules contradict themselves in places: the list must not turn over at every sort. */
    @Test public void playersRulesThatContradictEachOtherKeepTheOrder() {
        mod(ModList.CORE);
        mod("a"); mod("b"); mod("c");
        rule("a").loadAfter.add("b");
        rule("b").loadAfter.add("c");
        rule("c").loadAfter.add("a");
        for (String[] o : new String[][] {{"a", "b", "c"}, {"b", "a", "c"}, {"c", "b", "a"}}) {
            List<String> order = new ArrayList<>(Collections.singletonList(ModList.CORE));
            order.addAll(Arrays.asList(o));
            ModSorter.Result r = ModSorter.sort(order, mods, players);
            assertEquals(1, r.leftOut.size());
            assertTrue(ModSorter.sort(r.order, mods, players).movers.isEmpty());
        }
    }

    @Test public void authorsWhoContradictEachOther() {
        mod(ModList.CORE);
        mod("a").loadAfter.add("b");
        mod("b").loadAfter.add("a");
        ModSorter.Result r = sort(ModList.CORE, "a", "b");
        assertEquals(Arrays.asList(ModList.CORE, "a", "b"), r.order);
        assertFalse(r.conflicts.isEmpty());
        assertEquals(1, r.leftOut.size());
        assertEquals("b", r.leftOut.get(0).first);
        assertEquals("a", r.leftOut.get(0).second);
        assertTrue(r.movers.isEmpty());
        why(r, "b", true, "a", ModSorter.By.AUTHOR);
    }

    @Test public void aModThatIsGoneIsNeverNamedAsMoved() {
        mod(ModList.CORE);
        mod("a");
        rule("gone").loadBottom = true;
        ModSorter.Result r = sort(ModList.CORE, "gone", "a");
        assertEquals(Arrays.asList(ModList.CORE, "a", "gone"), r.order);
        assertTrue(r.movers.isEmpty());
    }

    /** Whatever the rules: every kept rule holds, sorting twice changes nothing, the mods that moved explain the change. */
    @Test public void randomListsHoldTogether() {
        Random rnd = new Random(7);
        for (int round = 0; round < 400; round++) {
            mods.clear();
            players.clear();
            int n = 2 + rnd.nextInt(12);
            List<String> order = new ArrayList<>();
            mod(ModList.CORE);
            order.add(ModList.CORE);
            for (int i = 0; i < n; i++) { mod("m" + i); order.add("m" + i); }
            for (int i = 0; i < n; i++) {
                String other = "m" + rnd.nextInt(n);
                switch (rnd.nextInt(6)) {
                    case 0: mods.get("m" + i).loadAfter.add(other); break;
                    case 1: mods.get("m" + i).loadBefore.add(other); break;
                    case 2: rule("m" + i).loadAfter.add(other); break;
                    case 3: rule("m" + i).loadBottom = true; break;
                    default: break;
                }
            }
            Collections.shuffle(order, rnd);
            ModSorter.Result r = ModSorter.sort(order, mods, players);
            assertEquals(order.size(), r.order.size());
            // Without the ones that moved, the rest stands as before.
            List<String> a = new ArrayList<>(order), b = new ArrayList<>(r.order);
            a.removeAll(r.movers);
            b.removeAll(r.movers);
            assertEquals(a, b);
            assertEquals(r.moved == 0, r.movers.isEmpty());
            for (Map.Entry<String, ModSorter.Why> e : r.why.entrySet()) {
                if (e.getValue().other == null) continue;
                int me = r.order.indexOf(e.getKey()), it = r.order.indexOf(e.getValue().other);
                assertTrue(e.getValue().after ? it < me : it > me);
            }
            ModSorter.Result again = ModSorter.sort(r.order, mods, players);
            assertEquals(r.order, again.order);
            assertTrue(again.movers.isEmpty());
        }
    }
}
