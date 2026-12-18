package com.rimdroid.premium;

import android.content.SharedPreferences;

import com.rimdroid.R;

import com.rimdroid.LauncherPreferences;

import java.util.Locale;
import java.util.Set;

/**
 * The Mods page's "Built in" extras: features of popular mods that the Rimverse Mobile mod has built in,
 * grouped, each group with one switch (all on by default). The game reads them at start through the
 * bridge (rd_clr_get_extras, bridge 11): bit N is group N, 1 = on. Bits 0, 1 and 4 are In-Game UI's
 * screens, bits 2, 3 and 5 Mod Support's.
 *
 * A group "steps aside" while the real mod is on. The mod does that itself (it checks what is loaded);
 * the launcher only shows it, and only for groups whose mod-side check exists ({@link Group#asideIds}).
 */
public final class BuiltInExtras {
    private BuiltInExtras() {}

    public static final class Group {
        public final String id;
        public final int bit;
        final int name, credit, fullCredit, icon, details;
        /** packageIds (lower case) of the real mods this group steps aside for; empty = it never does (yet). */
        final String[] asideIds;
        /** The names to show for {@link #asideIds}, in the same order. */
        final String[] asideNames;

        Group(String id, int bit, int name, int credit, int fullCredit, int icon, int details,
              String[] asideIds, String[] asideNames) {
            this.id = id; this.bit = bit; this.name = name; this.credit = credit; this.fullCredit = fullCredit;
            this.icon = icon; this.details = details; this.asideIds = asideIds; this.asideNames = asideNames;
        }
    }

    private static final String[] NONE = new String[0];

    /** In page order. Add a mod to asideIds only once the mod really steps aside for it. */
    public static final Group[] GROUPS = {
        new Group("bills", 0, R.string.pd_x_bills, R.string.pd_x_bills_credit, R.string.pd_x_bills_full,
                R.drawable.ic_pd_x_bills, R.array.pd_x_bills_adds, NONE, NONE),
        new Group("warnings", 1, R.string.pd_x_warn, R.string.pd_x_warn_credit, R.string.pd_x_warn_full,
                R.drawable.ic_pd_x_warn, R.array.pd_x_warn_adds, NONE, NONE),
        // Bit 6: the Numbers-style table in All colonists (mod side reads it from MobileExtras).
        new Group("table", 6, R.string.pd_x_table, R.string.pd_x_table_credit, R.string.pd_x_table_credit,
                R.drawable.ic_pd_x_table, R.array.pd_x_table_adds, NONE, NONE),
        new Group("groups", 2, R.string.pd_x_group, R.string.pd_x_group_credit, R.string.pd_x_group_credit,
                R.drawable.ic_pd_x_group, R.array.pd_x_group_adds, NONE, NONE),
        new Group("build", 3, R.string.pd_x_build, R.string.pd_x_build_credit, R.string.pd_x_build_full,
                R.drawable.ic_pd_x_build, R.array.pd_x_build_adds, NONE, NONE),
        new Group("gear", 4, R.string.pd_x_gear, R.string.pd_x_gear_credit, R.string.pd_x_gear_full,
                R.drawable.ic_pd_x_gear, R.array.pd_x_gear_adds, NONE, NONE),
        new Group("plants", 5, R.string.pd_x_plant, R.string.pd_x_plant_credit, R.string.pd_x_plant_credit,
                R.drawable.ic_pd_x_plant, R.array.pd_x_plant_adds,
                new String[] {"andromeda.niceplantsmenu"}, new String[] {"Nice Plants Menu"}),
    };

    private static SharedPreferences prefs() { return LauncherPreferences.requireSingleton().getSharedPrefs(); }

    /** pd_ keys travel with the phone backup (SaveBackupAgent). */
    private static String key(Group g) { return "pd_extra_" + g.id; }

    public static boolean on(Group g) { return prefs().getBoolean(key(g), true); }

    static void set(Group g, boolean on) { prefs().edit().putBoolean(key(g), on).apply(); }

    /**
     * What the bridge hands the mod: bit N = group N switched on, and in bits 16 and up the groups this
     * launcher has a switch for (bit 16 + N = group N known). The mod counts a group the launcher does
     * not name as on, so a new group stays on with older launchers (Mod Support, Dec 15: bit 6).
     */
    public static int mask() {
        int m = 0, known = 0;
        for (Group g : GROUPS) {
            known |= 1 << g.bit;
            if (on(g)) m |= 1 << g.bit;
        }
        return m | (known << 16);
    }

    public static int onCount() { return onCount(null); }

    /** Groups really working: switched on and not standing aside for a real mod that's on. */
    static int onCount(Set<String> activeIds) {
        int n = 0;
        for (Group g : GROUPS) if (on(g) && asideFor(g, activeIds) == null) n++;
        return n;
    }

    /** The real mod this group steps aside for, if one is switched on; else null. */
    static String asideFor(Group g, Set<String> activeIds) {
        if (activeIds == null) return null;
        for (int i = 0; i < g.asideIds.length; i++) {
            for (String id : activeIds) {
                if (id != null && id.toLowerCase(Locale.ROOT).equals(g.asideIds[i])) return g.asideNames[i];
            }
        }
        return null;
    }
}
