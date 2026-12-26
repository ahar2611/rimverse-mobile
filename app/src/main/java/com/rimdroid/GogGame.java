package com.rimdroid;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * RimWorld on GOG: the game and its expansions with their Linux installers, from GOG's public product page
 * (api.gog.com/products/ID, no sign-in), matched with the products an account owns. So nobody's library has to be
 * read game by game. No Android here: unit-tested.
 */
public final class GogGame {
    public static final long RIMWORLD = 1094900565L;
    /** GOG's product, Steam's app and the expansion's name in Data/. */
    private static final Object[][] EXPANSIONS = {
            {1233017772L, 1149640, "Royalty"},
            {1827857764L, 1392840, "Ideology"},
            {1865538500L, 1826140, "Biotech"},
            {1547069028L, 2380740, "Anomaly"},
            {1940312433L, 3022790, "Odyssey"},
    };

    /** One installer: the game or an expansion. */
    public static final class Part {
        public final long product;
        /** "RimWorld", "Royalty"... */
        public final String name;
        public final String version;
        /** About: GOG rounds it to whole MB. The exact size comes with the download. */
        public final long size;
        /** GOG's address that hands out the file's real one, to somebody who owns it. */
        public final String link;

        Part(long product, String name, String version, long size, String link) {
            this.product = product;
            this.name = name;
            this.version = version;
            this.size = size;
            this.link = link;
        }

        public boolean game() { return product == RIMWORLD; }

        /** The version is in the name: a newer installer never goes on where an older one stopped. */
        public String fileName() {
            return (name + "_" + version).replaceAll("[^A-Za-z0-9._-]+", "_") + ".sh";
        }
    }

    private GogGame() {}

    /** The game first, then every expansion that has a Linux installer. {@code json}: GOG's product page. */
    public static List<Part> parse(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        List<Part> out = new ArrayList<>();
        add(out, o);
        JsonElement more = o.get("expanded_dlcs");
        if (more != null && more.isJsonArray())
            for (JsonElement e : more.getAsJsonArray()) if (e.isJsonObject()) add(out, e.getAsJsonObject());
        return out;
    }

    private static void add(List<Part> out, JsonObject product) {
        JsonElement downloads = product.get("downloads");
        if (downloads == null || !downloads.isJsonObject() || !downloads.getAsJsonObject().has("installers")) return;
        JsonObject best = null;
        for (JsonElement e : downloads.getAsJsonObject().getAsJsonArray("installers")) {
            JsonObject i = e.getAsJsonObject();
            if (!"linux".equals(text(i, "os")) || !i.has("files") || i.getAsJsonArray("files").size() == 0) continue;
            // Once per language where a game has several: the game itself holds them all.
            if (best == null || "en".equals(text(i, "language")) && !"en".equals(text(best, "language"))) best = i;
        }
        if (best == null) return;
        JsonArray files = best.getAsJsonArray("files");
        JsonObject f = files.get(0).getAsJsonObject();
        long id = product.get("id").getAsLong();
        out.add(new Part(id, id == RIMWORLD ? "RimWorld" : expansion(id, text(product, "title")), text(best, "version"),
                f.has("size") ? f.get("size").getAsLong() : 0, text(f, "downlink")));
    }

    private static String text(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    /** What the account has of it. Empty without the game itself: an expansion alone can't be played. */
    public static List<Part> owned(List<Part> all, Collection<Long> products) {
        List<Part> out = new ArrayList<>();
        if (!products.contains(RIMWORLD)) return out;
        for (Part p : all) if (products.contains(p.product)) out.add(p);
        return out;
    }

    /** The expansions' names, as they are called in the game. */
    public static List<String> expansions(List<Part> parts) {
        List<String> out = new ArrayList<>();
        for (Part p : parts) if (!p.game()) out.add(p.name);
        return out;
    }

    private static String expansion(long product, String title) {
        for (Object[] e : EXPANSIONS) if ((Long) e[0] == product) return (String) e[2];
        String t = title.replaceFirst("^RimWorld\\s*[-:–]\\s*", "").trim();   // one that is newer than this app
        return t.isEmpty() ? String.valueOf(product) : t;
    }

    /** Steam's number for a GOG expansion, which is how the Store page knows them; 0 for anything else. */
    public static int steamApp(long product) {
        for (Object[] e : EXPANSIONS) if ((Long) e[0] == product) return (Integer) e[1];
        return 0;
    }

    /** The game's version in GOG's list ("1.7.5041"), or null. */
    static String version(List<Part> parts) {
        for (Part p : parts) if (p.game()) return Versions.parse(p.version);
        return null;
    }

    /**
     * Whether GOG's {@code newest} goes into a game that is on {@code installed}. GOG hands out its newest build and
     * no other, so everyone waits until that is the one tested with Rimverse; beta players get a newer one before.
     */
    public static boolean offer(String newest, String installed, String tested, boolean beta) {
        if (!Versions.sameMajor(installed, newest) || Versions.compare(newest, installed) <= 0) return false;
        int beside = tested == null ? 1 : Versions.compare(newest, tested);
        return beside == 0 || beta && beside > 0;
    }

    /** How much of {@code p} is in {@code dir} already, whole or begun. */
    static long have(Part p, File dir) {
        File whole = new File(dir, p.fileName());
        return whole.isFile() ? whole.length() : new File(dir, p.fileName() + ".part").length();
    }

    /**
     * The free space it takes to get {@code parts} into the game, one after the other: each needs its installer
     * beside everything that is unpacked by then. Unpacked, the game is 1.7 times its installer (546 of 320 MB) and
     * an expansion up to 1.5 times.
     */
    public static long room(List<Part> parts, File dir) {
        long in = 0, most = 0;
        for (Part p : parts) {
            in += p.size * (p.game() ? 17 : 15) / 10;
            most = Math.max(most, in + Math.max(0, p.size - have(p, dir)));
        }
        return most == 0 ? 0 : most + SPARE;
    }

    private static final long SPARE = 150_000_000L;
}
