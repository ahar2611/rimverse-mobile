package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModUpdates;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Mods whose author never marked them for the player's RimWorld version. Such a mod can break the
 * game's menus or keep a new colony from starting, so the launcher says so when one is added or
 * switched on, and offers the version made for the game where somebody published one. It is a
 * warning, never a block: many older mods still work, and one the player keeps isn't asked about again.
 */
final class ModVersions {
    private static final String TAG = "RimDroid/ModVersions";
    /** Built by tools/newer-versions/build.py. */
    private static final String ASSET = "mods/newer-versions.txt";
    private static final String PREF_KEPT = "rd_mods_other_version_kept";

    /** The mod made for the game's version: its Workshop id and title. */
    static final class Newer {
        final long id;
        final String name;
        Newer(long id, String name) { this.id = id; this.name = name; }
    }

    /** One installed mod that isn't made for the game's version. */
    static final class Item {
        final ModList.Mod mod;
        /** Null when nobody published one. */
        final Newer newer;
        Item(ModList.Mod mod, Newer newer) { this.mod = mod; this.newer = newer; }
    }

    /** Old Workshop id to the mod made for {@link #game}. */
    static final class Newest {
        String game = "";
        final Map<Long, Newer> byOld = new HashMap<>();

        /** The one to use instead of {@code workshopId} on {@code gameVersion}, or null. */
        Newer find(long workshopId, String gameVersion) {
            return workshopId > 0 && !game.isEmpty() && game.equals(gameVersion) ? byOld.get(workshopId) : null;
        }
    }

    private static volatile Newest cached;

    private ModVersions() {}

    static Newest newest(Context c) {
        Newest n = cached;
        if (n != null) return n;
        try (Reader in = new InputStreamReader(c.getAssets().open(ASSET), StandardCharsets.UTF_8)) {
            n = parse(in);
        } catch (Exception e) {
            Log.w(TAG, "No list of newer versions: " + e);
            n = new Newest();
        }
        cached = n;
        return n;
    }

    static Newest parse(Reader in) throws IOException {
        Newest out = new Newest();
        BufferedReader r = new BufferedReader(in);
        for (String line; (line = r.readLine()) != null; ) {
            if (line.isEmpty() || line.charAt(0) == '#') continue;
            String[] p = line.split("\t", 3);
            if (p.length == 2 && p[0].equals("game")) { out.game = p[1].trim(); continue; }
            if (p.length < 3) continue;
            try { out.byOld.put(Long.parseLong(p[0]), new Newer(Long.parseLong(p[1]), p[2].trim())); }
            catch (NumberFormatException ignored) { }
        }
        return out;
    }

    /**
     * Whether a mod that names {@code versions} is meant for another RimWorld than {@code game}. False
     * when either is unknown, and for a mod known to work anyway ({@code works}: we checked it, or
     * players voted that it does).
     */
    static boolean other(Collection<String> versions, String game, boolean works) {
        if (works || game.isEmpty() || versions.isEmpty()) return false;
        String newest = newestOf(versions);
        if (newest == null) return false;
        for (String v : versions) if (game.equals(majorMinor(v))) return false;
        return true;
    }

    /** "1.5" out of 1.3, 1.5 and 1.4; null when none reads as a version. */
    static String newestOf(Collection<String> versions) {
        String best = null;
        for (String v : versions) {
            String m = majorMinor(v);
            if (m != null && (best == null || compare(m, best) > 0)) best = m;
        }
        return best;
    }

    /** "1.7" from "1.7" or "1.7.5041", null for anything else. */
    private static String majorMinor(String v) {
        String[] p = v.trim().split("\\.");
        if (p.length < 2 || !p[0].matches("\\d{1,4}") || !p[1].matches("\\d{1,4}")) return null;
        return p[0] + "." + p[1];
    }

    private static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        int c = Integer.compare(Integer.parseInt(x[0]), Integer.parseInt(y[0]));
        return c != 0 ? c : Integer.compare(Integer.parseInt(x[1]), Integer.parseInt(y[1]));
    }

    /** {@link #other} for an installed mod, with our own checks and the players' votes. */
    static boolean other(ModList.Mod m, String game, ModNotes.Notes notes, Map<String, PhoneVotes.Vote> votes) {
        if (m.official || BundledMobileUiMod.isBundledCopy(m.folder)) return false;
        String ws = PhoneVotes.workshopId(m.folder);
        return other(m.supportedVersions, game, works(ws, notes, votes));
    }

    static boolean works(String workshopId, ModNotes.Notes notes, Map<String, PhoneVotes.Vote> votes) {
        if (workshopId == null) return false;
        return PhoneVotes.works(votes == null ? null : votes.get(workshopId), notes != null && notes.tested(workshopId));
    }

    /** The mods among {@code mods} to warn about, each with the one to use instead. */
    static List<Item> among(Context c, Collection<ModList.Mod> mods, String game, ModNotes.Notes notes,
                            Map<String, PhoneVotes.Vote> votes) {
        List<Item> out = new ArrayList<>();
        Set<String> kept = kept(c);
        for (ModList.Mod m : mods) {
            if (!other(m, game, notes, votes)) continue;
            long ws = ModUpdates.workshopId(m.folder);
            if (kept.contains(key(m.packageId, game)) || kept.contains(key(String.valueOf(ws), game))) continue;
            out.add(new Item(m, newest(c).find(ws, game)));
        }
        return out;
    }

    // ---- "Turn on anyway": the player's answer, per mod and game version ----

    private static String key(String mod, String game) { return mod + "@" + game; }

    private static Set<String> kept(Context c) { return prefs(c).getStringSet(PREF_KEPT, new HashSet<>()); }

    static boolean isKept(Context c, long workshopId, String game) { return kept(c).contains(key(String.valueOf(workshopId), game)); }

    /** The player wants these as they are; {@code mods} are package ids or Workshop ids. */
    static void keep(Context c, Collection<String> mods, String game) {
        Set<String> all = new HashSet<>(kept(c));
        for (String m : mods) all.add(key(m, game));
        prefs(c).edit().putStringSet(PREF_KEPT, all).apply();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("premium", Context.MODE_PRIVATE);
    }
}
