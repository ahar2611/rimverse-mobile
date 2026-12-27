package com.rimdroid.mods;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the mods that are on need and don't have. One add-on without the mod it belongs to is enough to stop
 * the game's loading (Dec 26: three add-ons for a mod that wasn't there), and the error itself then points
 * at the game's version. The card after such a start and a report look here first. No Android here: unit-tested.
 */
public final class UnmetNeeds {

    public static final class Need {
        /** The first mod in the list that needs it. */
        public final ModList.Mod by;
        public final ModList.Dependency what;
        /** The needed mod when it is on the phone, but off. Null: not installed. */
        public final ModList.Mod off;

        Need(ModList.Mod by, ModList.Dependency what, ModList.Mod off) {
            this.by = by;
            this.what = what;
            this.off = off;
        }

        /** The needed mod's own name, or the one its add-on gives it. */
        public String name() {
            return off != null ? off.name : what.displayName.isEmpty() ? what.packageId : what.displayName;
        }

        /** One of the game's expansions: bought, never a download from the Workshop. */
        public boolean expansion() { return what.packageId.startsWith(ModList.CORE); }

        /** Its number on the Workshop; 0 when its add-on doesn't say. */
        public long workshopId() {
            try {
                return expansion() || what.workshopId.isEmpty() ? 0 : Long.parseLong(what.workshopId);
            } catch (NumberFormatException e) {
                return 0;
            }
        }
    }

    private UnmetNeeds() {}

    /**
     * Each needed mod once, in the order the list asks for them. What a mod that is only off needs in turn counts
     * too: it comes on with it. A mod that is listed but not installed neither needs nor helps, the game skips it.
     */
    public static List<Need> of(List<String> order, Map<String, ModList.Mod> installed) {
        List<Need> out = new ArrayList<>();
        ArrayDeque<String> todo = new ArrayDeque<>();
        for (String id : order) if (installed.containsKey(id)) todo.add(id);
        Set<String> on = new HashSet<>(todo), named = new HashSet<>();
        while (!todo.isEmpty()) {
            ModList.Mod by = installed.get(todo.poll());
            for (ModList.Dependency d : by.dependencies) {
                if (d.among(on) != null || !named.add(d.packageId)) continue;
                ModList.Mod off = installed.get(d.among(installed.keySet()));
                out.add(new Need(by, d, off));
                if (off != null) {
                    on.add(off.packageId);
                    todo.add(off.packageId);
                }
            }
        }
        return out;
    }

    /** A line for a report's diagnosis; null when nothing is missing. */
    public static String finding(List<Need> needs) {
        if (needs.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        int n = Math.min(3, needs.size());
        for (int i = 0; i < n; i++) {
            Need x = needs.get(i);
            sb.append(i == 0 ? "" : "; ").append(x.by.name).append(" needs ").append(x.name())
                    .append(" (").append(x.off != null ? x.off.packageId : x.what.packageId).append("), which is ").append(x.off != null ? "off" : "not installed");
        }
        if (needs.size() > n) sb.append("; and ").append(needs.size() - n).append(" more");
        return sb.append(". That alone can stop the loading: add what is missing first, or switch off what needs it.").toString();
    }
}
