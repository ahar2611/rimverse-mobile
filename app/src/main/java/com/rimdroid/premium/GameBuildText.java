package com.rimdroid.premium;

import android.content.Context;

import com.rimdroid.GameBuilds;
import com.rimdroid.R;

/** The words for game versions: what is installed or installing, what we tested, what Steam has. */
final class GameBuildText {
    private GameBuildText() { }

    /** "1.7.5028", or "build 27117547" when the version is not known. */
    static String name(Context c, GameBuilds.Build b) {
        return b.version != null ? b.version : c.getString(R.string.pd_gb_build, b.build);
    }

    /** "Steam has 1.7.5028", "Steam has 1.7.5031, not tested yet", or null when Steam's build is not known. */
    static String steam(Context c, GameBuilds.Snapshot s) {
        if (s.steam == null) return null;
        if (s.steamSame()) return c.getString(R.string.pd_gb_steam_has, name(c, s.tested));
        boolean newer = s.steam.build > s.tested.build;
        if (s.steam.version == null) {
            return c.getString(newer ? R.string.pd_gb_steam_newer_build : R.string.pd_gb_steam_has,
                    c.getString(R.string.pd_gb_build, s.steam.build));
        }
        return c.getString(newer ? R.string.pd_gb_steam_untested : R.string.pd_gb_steam_has, s.steam.version);
    }

    /** Setup: "RimWorld 1.7.5028, tested with Rimverse · Steam has 1.7.5028". */
    static String setup(Context c, GameBuilds.Snapshot s, String installing) {
        String v = installing != null ? installing : name(c, s.tested);
        String line = c.getString(R.string.pd_gb_installing, v);
        String steam = steam(c, s);
        return steam != null ? line + "  ·  " + steam : line;
    }

    /** Settings, one short line: "Tested 1.7.5028 · Steam 1.7.5028" (Steam's part only when known). */
    static String settingsMeta(Context c, GameBuilds.Snapshot s) {
        String tested = name(c, s.tested);
        if (s.steam == null) return c.getString(R.string.pd_gb_tested, tested);
        String steam = s.steamSame() ? tested : s.steam.version != null ? s.steam.version
                : s.steam.build > s.tested.build ? c.getString(R.string.pd_gb_set_steam_newer) : name(c, s.steam);
        return c.getString(R.string.pd_gb_set_meta, tested, steam);
    }
}
