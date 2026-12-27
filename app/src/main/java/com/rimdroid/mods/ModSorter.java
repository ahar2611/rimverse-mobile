package com.rimdroid.mods;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Load-order sort from the rules mod authors declare in About.xml — the same rules RimWorld's own
 * auto-sort and RimSort start from: modDependencies (the dependency loads first), loadBefore /
 * loadAfter and their force- and ByVersion variants. On top of those come the rules players
 * collected for mods that do not declare them ({@link CommunityRules}, RimSort's database): more
 * loadBefore / loadAfter / incompatibleWith, and "load as early / as late as possible" (performance
 * mods such as RocketMan go last). Core and the DLC come right after anything that asks to load
 * before them (Harmony does), in their release order, ahead of every other mod.
 *
 * The sort is stable: among mods free to go next it always takes the one that stood earliest, so a
 * mod moves only when a rule makes it, and a list that is already right comes back unchanged.
 * "Early" and "late" mods are only preferred among the ready ones, so they never contradict a rule.
 * The database contradicts itself in places (XML Extensions, HugsLib and Vanilla Expanded Framework
 * form a loop), so a collected rule is skipped when it would contradict the rules already taken —
 * the authors' own rules always win and only their contradictions are reported.
 * Contradicting rules (A before B, B before A) cannot all hold: they are reported, and the mod that
 * stood earliest goes first. Rules naming mods that are not active are ignored for the order.
 *
 * The result also says why: {@link Result#why} has the rule behind each mod's place, {@link
 * Result#movers} the mods that really have to move, and {@link Result#leftOut} the rules that could
 * not hold because another one says the opposite.
 */
public final class ModSorter {
    static final String[] OFFICIAL = { ModList.CORE, "ludeon.rimworld.royalty", "ludeon.rimworld.ideology",
            "ludeon.rimworld.biotech", "ludeon.rimworld.anomaly", "ludeon.rimworld.odyssey" };

    /** Who asks for a mod's place. */
    public enum By {
        /** One of the two needs the other. */
        NEEDS,
        /** The author of the mod itself. */
        AUTHOR,
        /** The author of the other mod. */
        OTHER_AUTHOR,
        /** The rules players collected. */
        PLAYERS,
        /** Core and the expansions come before other mods. */
        GAME
    }

    /** The rule behind a mod's place. */
    public static final class Why {
        /** After {@link #other}, or before it. */
        public final boolean after;
        /** The packageId of the mod it is placed by; null for "as late (after) or as early as possible". */
        public final String other;
        public final By by;
        Why(boolean after, String other, By by) { this.after = after; this.other = other; this.by = by; }
    }

    /** "first loads before second", as packageIds. */
    public static final class Pair {
        public final String first, second;
        Pair(String first, String second) { this.first = first; this.second = second; }
    }

    public static final class Result {
        public final List<String> order = new ArrayList<>();
        /** How many places in the list hold another mod than before (one mod to the top moves them all). */
        public int moved;
        /** The mods that change place among the others, as few as possible, in the new order. */
        public final List<String> movers = new ArrayList<>();
        /** Why each mod stands where it does; no entry for one that no rule names. */
        public final Map<String, Why> why = new HashMap<>();
        /** Rules that lost to one that says the opposite. */
        public final List<Pair> leftOut = new ArrayList<>();
        /** Required but not installed: "Name (Workshop id)". */
        public final List<ModList.Dependency> missing = new ArrayList<>();
        /** Required, installed, but switched off: their mods. */
        public final List<ModList.Mod> inactive = new ArrayList<>();
        /** Mods whose rules contradict each other. */
        public final List<String> conflicts = new ArrayList<>();
        /** "A ↔ B": both on, one says it is incompatible with the other. */
        public final List<String> incompatible = new ArrayList<>();
    }

    public static Result sort(List<String> current, Map<String, ModList.Mod> installed,
                              Map<String, CommunityRules.Rule> community) {
        Result r = new Result();
        List<String> ids = new ArrayList<>(new LinkedHashSet<>(current));
        Map<String, Integer> pos = new HashMap<>();
        for (int i = 0; i < ids.size(); i++) pos.put(ids.get(i), i);

        Map<String, Set<String>> after = new HashMap<>();   // id -> ids that must come after it
        Map<String, Integer> incoming = new HashMap<>();
        for (String id : ids) { after.put(id, new LinkedHashSet<>()); incoming.put(id, 0); }
        Rules rules = new Rules();

        Set<String> beforeOfficial = new HashSet<>();   // mods that ask to load before Core or a DLC
        for (String id : ids) {
            ModList.Mod m = installed.get(id);
            if (m == null) continue;
            for (String b : m.loadBefore) {
                edge(id, b, after, incoming);
                rules.add(id, b, By.AUTHOR, true);
                for (String o : OFFICIAL) if (o.equals(b)) beforeOfficial.add(id);
            }
            for (String a : m.loadAfter) {
                edge(a, id, after, incoming);
                rules.add(a, id, By.AUTHOR, false);
            }
        }
        Map<String, Integer> tier = new HashMap<>();   // 0 as early as possible, 1 normal, 2 as late as possible
        for (String id : ids) {
            CommunityRules.Rule c = community.get(id);
            tier.put(id, c == null ? 1 : c.loadBottom ? 2 : c.loadTop ? 0 : 1);
            if (c == null || installed.get(id) != null && installed.get(id).official) continue;
            for (String b : c.loadBefore) for (String o : OFFICIAL) if (o.equals(b)) beforeOfficial.add(id);
        }
        // Core, then the DLC in release order, ahead of every other mod not asking otherwise.
        String prev = null;
        for (String o : OFFICIAL) {
            if (!pos.containsKey(o)) continue;
            if (prev != null) {
                edge(prev, o, after, incoming);
                rules.add(prev, o, By.GAME, false);
            }
            prev = o;
        }
        if (prev != null) {
            for (String id : ids) {
                ModList.Mod m = installed.get(id);
                boolean official = m != null && m.official;
                if (!official && !beforeOfficial.contains(id) && !isOfficialId(id)) {
                    edge(prev, id, after, incoming);
                    rules.add(prev, id, By.GAME, false);
                }
            }
        }

        // What a mod needs goes before it, unless the authors' own order says the opposite (Layered Wall Destruction
        // needs its Additional Patches and asks to load before them).
        for (String id : ids) {
            ModList.Mod m = installed.get(id);
            if (m == null) continue;
            for (ModList.Dependency d : m.dependencies) {
                if (!pos.containsKey(d.packageId) || reaches(id, d.packageId, after)) continue;
                edge(d.packageId, id, after, incoming);
                rules.add(d.packageId, id, By.NEEDS, false);
            }
        }

        // The collected rules last, each only if it keeps the order possible. Those the list already
        // follows go first: where they contradict each other, a list once sorted stays as it is.
        List<Pair> collected = new ArrayList<>(), broken = new ArrayList<>();
        for (String id : ids) {
            CommunityRules.Rule c = community.get(id);
            if (c == null) continue;
            for (String b : c.loadBefore) if (pos.containsKey(b)) (pos.get(id) < pos.get(b) ? collected : broken).add(new Pair(id, b));
            for (String a : c.loadAfter) if (pos.containsKey(a)) (pos.get(a) < pos.get(id) ? collected : broken).add(new Pair(a, id));
        }
        collected.addAll(broken);
        for (Pair l : collected) {
            if (l.first.equals(l.second)) continue;
            if (reaches(l.second, l.first, after)) leave(r, l.first, l.second);
            else {
                edge(l.first, l.second, after, incoming);
                rules.add(l.first, l.second, By.PLAYERS, false);
            }
        }

        // Kahn's algorithm, always taking the earliest-standing ready mod of the earliest tier.
        PriorityQueue<String> ready = new PriorityQueue<>((a, b) -> {
            int t = tier.get(a) - tier.get(b);
            return t != 0 ? t : pos.get(a) - pos.get(b);
        });
        for (String id : ids) if (incoming.get(id) == 0) ready.add(id);
        Set<String> placed = new HashSet<>();
        while (placed.size() < ids.size()) {
            if (ready.isEmpty()) {
                // A cycle: report what is left, place the earliest of it to break it.
                String first = null;
                for (String id : ids) if (!placed.contains(id) && (first == null || pos.get(id) < pos.get(first))) first = id;
                if (r.conflicts.isEmpty()) for (String id : ids) if (!placed.contains(id) && incoming.get(id) > 0) r.conflicts.add(id);
                incoming.put(first, 0);
                ready.add(first);
            }
            String id = ready.poll();
            if (placed.contains(id)) continue;
            placed.add(id);
            r.order.add(id);
            for (String next : after.get(id)) {
                if (placed.contains(next)) continue;
                int n = incoming.get(next) - 1;
                incoming.put(next, n);
                if (n == 0) ready.add(next);
            }
        }
        for (int i = 0; i < r.order.size(); i++) if (!r.order.get(i).equals(ids.get(i))) r.moved++;
        explain(r, pos, after, tier, rules, installed);

        // Warnings: what the active mods need, and incompatible pairs.
        Set<String> active = new HashSet<>(ids), seenMissing = new HashSet<>(), seenInactive = new HashSet<>();
        Set<String> seenPairs = new HashSet<>();
        for (String id : ids) {
            ModList.Mod m = installed.get(id);
            if (m == null) continue;
            for (ModList.Dependency d : m.dependencies) {
                if (d.among(active) != null) continue;
                ModList.Mod dep = installed.get(d.among(installed.keySet()));
                if (dep == null) { if (seenMissing.add(d.packageId)) r.missing.add(d); }
                else if (seenInactive.add(d.packageId)) r.inactive.add(dep);
            }
            for (String other : m.incompatibleWith) incompatible(m, other, installed, active, seenPairs, r);
        }
        for (String id : ids) {
            ModList.Mod m = installed.get(id);
            CommunityRules.Rule c = community.get(id);
            if (m == null || c == null) continue;
            for (String other : c.incompatibleWith) incompatible(m, other, installed, active, seenPairs, r);
        }
        return r;
    }

    /** Reports "m \u2194 other" once per pair, when both are on. */
    private static void incompatible(ModList.Mod m, String other, Map<String, ModList.Mod> installed,
                                     Set<String> active, Set<String> seenPairs, Result r) {
        if (!active.contains(other)) return;
        String a = m.packageId, b = other;
        if (!seenPairs.add(a.compareTo(b) < 0 ? a + "|" + b : b + "|" + a)) return;
        ModList.Mod o = installed.get(other);
        r.incompatible.add(m.name + " \u2194 " + (o != null ? o.name : other));
    }

    private static boolean isOfficialId(String id) {
        for (String o : OFFICIAL) if (o.equals(id)) return true;
        return false;
    }

    /** Who asked for "first loads before second", for every pair of mods in the list. */
    private static final class Rules {
        private static final class Rule {
            final By by;
            final boolean firstAsks;   // the mod that loads first asks for it, else the other one
            Rule(By by, boolean firstAsks) { this.by = by; this.firstAsks = firstAsks; }
        }
        private final Map<String, Map<String, Rule>> all = new HashMap<>();   // first -> second -> rule

        /** Asked for twice, the stronger reason stays: needed, then an author's, then the players'. */
        void add(String first, String second, By by, boolean firstAsks) {
            Map<String, Rule> m = all.computeIfAbsent(first, k -> new HashMap<>());
            Rule old = m.get(second);
            if (old == null || by.ordinal() < old.by.ordinal()) m.put(second, new Rule(by, firstAsks));
        }

        /** The reason seen from the mod that loads second ("after first") or first ("before second"). */
        Why why(String first, String second, boolean forSecond) {
            Map<String, Rule> m = all.get(first);
            Rule rule = m == null ? null : m.get(second);
            if (rule == null) return null;
            By by = rule.by == By.AUTHOR && rule.firstAsks == forSecond ? By.OTHER_AUTHOR : rule.by;
            return new Why(forSecond, forSecond ? first : second, by);
        }
    }

    /** Fills in why each mod stands where it does, which ones had to move, and the authors' rules that lost. */
    private static void explain(Result r, Map<String, Integer> old, Map<String, Set<String>> after,
                                Map<String, Integer> tier, Rules rules, Map<String, ModList.Mod> installed) {
        int n = r.order.size();
        Map<String, Integer> now = new HashMap<>();
        for (int i = 0; i < n; i++) now.put(r.order.get(i), i);
        Map<String, List<String>> before = new HashMap<>();   // id -> what a rule puts before it
        for (String id : r.order) before.put(id, new ArrayList<>());
        for (String first : r.order) for (String second : after.get(first)) before.get(second).add(first);

        int[] weight = new int[n];
        for (int i = 0; i < n; i++) {
            String id = r.order.get(i);
            if (isOfficialId(id)) { weight[i] = 4 * n + 4; continue; }
            Why turned = null, late = null, early = null;   // a rule the old order broke, then the nearest that hold
            for (String p : before.get(id)) {
                Why w = rules.why(p, id, true);
                if (now.get(p) > i) { if (w != null && w.by != By.GAME) leave(r, p, id); continue; }
                if (old.get(p) > old.get(id) && (turned == null || now.get(p) > now.get(turned.other)))
                    turned = w;
                if (w != null && w.by != By.GAME && (late == null || now.get(p) > now.get(late.other))) late = w;
            }
            boolean down = turned != null;
            for (String s : after.get(id)) {
                if (now.get(s) < i) continue;
                Why w = rules.why(id, s, false);
                if (!down && old.get(s) < old.get(id) && (turned == null || now.get(s) < now.get(turned.other)))
                    turned = w;
                if (w != null && w.by != By.GAME && (early == null || now.get(s) < now.get(early.other))) early = w;
            }
            int t = tier.get(id);
            Why why;
            if (t == 2 && (turned == null || turned.after)) why = new Why(true, null, By.PLAYERS);
            else if (turned != null) why = turned;
            else if (t == 0) why = new Why(false, null, By.PLAYERS);
            else if (late != null) why = late;
            else why = early;
            if (why != null) r.why.put(id, why);
            // Which mods "stay": as many as possible, and rather those that no rule asked to move.
            weight[i] = 4 * n + (t != 1 ? 0 : turned != null ? 1 : why != null ? 2 : 3);
        }

        // The heaviest run of mods that kept their order among each other stays; the rest moved.
        long[] best = new long[n];
        int[] from = new int[n];
        int end = -1;
        for (int i = 0; i < n; i++) {
            from[i] = -1;
            for (int j = 0; j < i; j++)
                if (old.get(r.order.get(j)) < old.get(r.order.get(i)) && best[j] > best[i]) { best[i] = best[j]; from[i] = j; }
            best[i] += weight[i];
            if (end < 0 || best[i] > best[end]) end = i;
        }
        Set<String> stay = new HashSet<>();
        for (int i = end; i >= 0; i = from[i]) stay.add(r.order.get(i));
        for (String id : r.order) if (!stay.contains(id) && installed.containsKey(id)) r.movers.add(id);
    }

    /** Notes a rule that could not hold, once (both mods can ask for the same). */
    private static void leave(Result r, String first, String second) {
        for (Pair l : r.leftOut) if (l.first.equals(first) && l.second.equals(second)) return;
        r.leftOut.add(new Pair(first, second));
    }

    /** True when "from" must load before "to" through the rules so far. */
    private static boolean reaches(String from, String to, Map<String, Set<String>> after) {
        java.util.ArrayDeque<String> stack = new java.util.ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        stack.push(from);
        while (!stack.isEmpty()) {
            String id = stack.pop();
            if (id.equals(to)) return true;
            if (seen.add(id)) for (String next : after.get(id)) if (!seen.contains(next)) stack.push(next);
        }
        return false;
    }

    /** "first loads before second", when both are in the list and the edge is new. */
    private static void edge(String first, String second, Map<String, Set<String>> after, Map<String, Integer> incoming) {
        if (first.equals(second) || !after.containsKey(first) || !after.containsKey(second)) return;
        if (after.get(first).add(second)) incoming.put(second, incoming.get(second) + 1);
    }

    private ModSorter() {}
}
