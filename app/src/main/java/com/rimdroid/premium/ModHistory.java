package com.rimdroid.premium;

import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rimdroid.GameBuilds;
import com.rimdroid.game.GameInstance;
import com.rimdroid.mods.ModList;
import com.rimdroid.mods.ModUpdates;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What changed about a game copy's mods, and on which day: "it worked yesterday" is most often a mod that came,
 * went or got a new version since. The player reads it in Mods, "…", Mod history; the last two weeks go along
 * with the reports they send.
 *
 * <p>Nothing that changes mods has to tell it. It compares the mods with what they were at its last look: when
 * the Mods page opens, after a download, before a game starts and before a report goes out. So a folder copied
 * in by hand and a switch in the game's own list are in it too, on the day they were first seen.
 *
 * <p>Two looks on the same day become one line per mod: added and removed again is nothing, switched off and on
 * again is nothing. The first look of all only remembers what is there.
 */
public final class ModHistory {
    private static final String TAG = "RimDroid/ModHistory";
    static final String FILE = ".rd_mod_history.json";
    /** Older lines go, and so do the oldest of very many. */
    static final int KEEP_DAYS = 90, KEEP_LINES = 600;
    /** What goes along with a report, and what the report service takes. */
    static final int SENT_DAYS = 14, SENT_MOST = 30, NAME_MOST = 60;

    private ModHistory() {}

    /** What happened to a mod; the order they are shown in. */
    enum Did { ADDED, REMOVED, UPDATED, ON, OFF;
        String sent() { return name().toLowerCase(java.util.Locale.ROOT); }
    }

    /** One mod as it was at a look. */
    static final class Mod {
        final String name;
        final boolean on;
        /** Its version, the first letter says what kind of number it is; "" when it has none. */
        final String version;
        /** Its number on the Workshop, "" when it isn't from there. */
        final String workshop;

        Mod(String name, boolean on, String version, String workshop) {
            this.name = name; this.on = on; this.version = version; this.workshop = workshop;
        }

        String state() { return (on ? "1" : "0") + version; }
    }

    /** One mod on one day: how it was before the first change of that day ("" = not there), and after the last. */
    static final class Line {
        long at;
        final String id;
        String name, workshop;
        final String before;
        String after;

        Line(long at, String id, String name, String workshop, String before, String after) {
            this.at = at; this.id = id; this.name = name; this.workshop = workshop; this.before = before; this.after = after;
        }

        /** Null when it ended the day as it began it. */
        Did did() { return ModHistory.did(before, after); }
    }

    /** Everything a game copy's file holds. */
    static final class Book {
        /** The mods at the last look; null before the first one. */
        Map<String, Mod> now;
        /** Oldest first. */
        final List<Line> lines = new ArrayList<>();
    }

    /** The lines of one day, the newest day first. */
    static final class Day {
        final LocalDate date;
        final Map<Did, List<Line>> did = new java.util.EnumMap<>(Did.class);
        Day(LocalDate date) { this.date = date; }
    }

    // ---- For the launcher (never on the UI thread) ----

    /** Compares the mods with the last look and writes down what changed. */
    public static void look(GameInstance gi) {
        if (gi == null) return;
        try {
            File dir = new File(gi.getGamePath());
            look(gi, ModList.byId(ModList.installed(dir)));
        } catch (Throwable t) {
            Log.w(TAG, "no look: " + t);
        }
    }

    /** The same with the mods already read. */
    static synchronized void look(GameInstance gi, Map<String, ModList.Mod> byId) {
        try {
            File dir = new File(gi.getGamePath());
            // A game that is being replaced, or a folder that can't be read, isn't a player removing everything.
            if (!byId.containsKey(ModList.CORE) || new File(dir, "Mods").listFiles() == null) return;
            // While a test game or a run without mods has the player's own list set aside, that one counts.
            List<String> on = CrashWatch.ownOrder(gi);
            if (on.isEmpty()) return;
            Book book = read(dir);
            if (note(book, mods(dir, byId, on), System.currentTimeMillis(), ZoneId.systemDefault())) write(dir, book);
        } catch (Throwable t) {
            Log.w(TAG, "no look: " + t);
        }
    }

    /** The days with a change, the newest first. */
    static List<Day> days(GameInstance gi) {
        try {
            return days(read(new File(gi.getGamePath())).lines, ZoneId.systemDefault());
        } catch (Throwable t) {
            Log.w(TAG, "can't be read: " + t);
            return new ArrayList<>();
        }
    }

    /** Adds the last two weeks to a report; nothing when nothing changed. */
    static void addTo(JsonObject report, GameInstance gi) {
        JsonArray a = sent(gi);
        if (a.size() > 0) report.add("modHistory", a);
    }

    /** What a report takes along. */
    static JsonArray sent(GameInstance gi) {
        if (gi == null) return new JsonArray();
        look(gi);
        return json(days(gi), LocalDate.now());
    }

    /** One line in English for report.txt. */
    public static String line(GameInstance gi) {
        return words(sent(gi));
    }

    /** Every mod as it is now. The game itself counts by its build, the expansions only by being there and on. */
    private static Map<String, Mod> mods(File dir, Map<String, ModList.Mod> byId, List<String> on) {
        Map<String, Mod> now = new LinkedHashMap<>();
        for (ModList.Mod m : byId.values()) {
            if (ModList.BUILTIN.equals(m.packageId)) continue;
            boolean core = ModList.CORE.equals(m.packageId);
            long workshop = m.official ? 0 : ModUpdates.workshopId(m.folder);
            now.put(m.packageId, new Mod(core ? "RimWorld" : m.name, core || on.contains(m.packageId),
                    core ? build(dir) : m.official ? "" : version(m.folder), workshop > 0 ? String.valueOf(workshop) : ""));
        }
        return now;
    }

    /** "g1.7.5041". */
    private static String build(File dir) {
        String s = GameBuilds.installedVersion(dir);
        return s == null ? "" : "g" + s;
    }

    private static final Pattern VERSION = Pattern.compile("<modVersion[^>]*>\\s*([^<]{1,60}?)\\s*</modVersion>");

    /**
     * Steam's number for the version on the phone; without one the version its About.xml names; without that the
     * size of its code. Never a date: a copy of the same version has a new one.
     */
    private static String version(File folder) {
        long steam = ModUpdates.installedVersion(folder);
        if (steam != 0) return "s" + Long.toUnsignedString(steam);
        try {
            Matcher m = VERSION.matcher(new String(Files.readAllBytes(new File(folder, "About/About.xml").toPath()), StandardCharsets.UTF_8));
            if (m.find()) return "v" + m.group(1);
        } catch (Exception ignored) { }
        long size = 0;
        List<File> places = new ArrayList<>();
        places.add(folder);
        File[] inside = folder.listFiles();
        if (inside != null) Collections.addAll(places, inside);
        for (File p : places) {
            File[] code = new File(p, "Assemblies").listFiles();
            if (code != null) for (File f : code) size += f.length();
        }
        return size == 0 ? "" : "c" + size;
    }

    // ---- The rules ----

    static Did did(String before, String after) {
        if (before.equals(after)) return null;
        if (before.isEmpty()) return Did.ADDED;
        if (after.isEmpty()) return Did.REMOVED;
        if (before.charAt(0) != after.charAt(0)) return after.charAt(0) == '1' ? Did.ON : Did.OFF;
        // A version of another kind (a folder that Steam's number was written into later) says nothing.
        return before.length() > 1 && after.length() > 1 && before.charAt(1) == after.charAt(1) ? Did.UPDATED : null;
    }

    /** Writes what is different from the last look into the book; false when nothing has to be written. */
    static boolean note(Book book, Map<String, Mod> now, long at, ZoneId zone) {
        Map<String, Mod> was = book.now;
        book.now = now;
        if (was == null) return true;
        boolean changed = false;
        for (Map.Entry<String, Mod> e : now.entrySet()) {
            Mod old = was.get(e.getKey()), m = e.getValue();
            changed |= note(book, e.getKey(), m, old == null ? "" : old.state(), m.state(), at, zone);
        }
        for (Map.Entry<String, Mod> e : was.entrySet())
            if (!now.containsKey(e.getKey())) changed |= note(book, e.getKey(), e.getValue(), e.getValue().state(), "", at, zone);
        if (changed) prune(book.lines, at);
        return changed;
    }

    private static boolean note(Book book, String id, Mod m, String before, String after, long at, ZoneId zone) {
        if (before.equals(after)) return false;
        LocalDate day = day(at, zone);
        for (int i = book.lines.size() - 1; i >= 0; i--) {
            Line l = book.lines.get(i);
            if (!l.id.equals(id)) continue;
            if (!day(l.at, zone).equals(day)) break;
            l.at = at;
            l.after = after;
            l.name = m.name;
            if (!m.workshop.isEmpty()) l.workshop = m.workshop;
            book.lines.remove(i);
            if (l.did() != null) book.lines.add(l);
            return true;
        }
        Line l = new Line(at, id, m.name, m.workshop, before, after);
        if (l.did() != null) book.lines.add(l);
        return true;
    }

    private static void prune(List<Line> lines, long now) {
        lines.removeIf(l -> l.at < now - KEEP_DAYS * 86_400_000L);
        if (lines.size() > KEEP_LINES) lines.subList(0, lines.size() - KEEP_LINES).clear();
    }

    static LocalDate day(long at, ZoneId zone) { return Instant.ofEpochMilli(at).atZone(zone).toLocalDate(); }

    /** The newest day first; within a day what came, what went, new versions, switches, each by name. */
    static List<Day> days(List<Line> lines, ZoneId zone) {
        Map<LocalDate, Day> days = new java.util.TreeMap<>(Collections.reverseOrder());
        for (Line l : lines) {
            Did did = l.did();
            if (did == null) continue;
            days.computeIfAbsent(day(l.at, zone), Day::new).did.computeIfAbsent(did, d -> new ArrayList<>()).add(l);
        }
        for (Day d : days.values())
            for (List<Line> l : d.did.values()) l.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return new ArrayList<>(days.values());
    }

    /** For a report: the last two weeks, the newest first, as many as it takes. */
    static JsonArray json(Collection<Day> days, LocalDate today) {
        JsonArray a = new JsonArray();
        for (Day d : days) {
            long ago = Math.max(0, ChronoUnit.DAYS.between(d.date, today));
            if (ago > SENT_DAYS) break;
            for (Map.Entry<Did, List<Line>> e : d.did.entrySet())
                for (Line l : e.getValue()) {
                    if (a.size() >= SENT_MOST) return a;
                    JsonObject o = new JsonObject();
                    o.addProperty("daysAgo", ago);
                    o.addProperty("did", e.getKey().sent());
                    o.addProperty("name", cut(l.name));
                    a.add(o);
                }
        }
        return a;
    }

    private static String cut(String name) {
        if (name.length() <= NAME_MOST) return name;
        int end = Character.isHighSurrogate(name.charAt(NAME_MOST - 1)) ? NAME_MOST - 1 : NAME_MOST;   // no half of an emoji
        return name.substring(0, end).trim();
    }

    /** "today added Concord, removed IsoRim; 3 days ago updated RimWorld". */
    static String words(JsonArray sent) {
        StringBuilder sb = new StringBuilder();
        long day = -1;
        String did = "";
        for (JsonElement e : sent) {
            JsonObject o = e.getAsJsonObject();
            long ago = o.get("daysAgo").getAsLong();
            String does = o.get("did").getAsString();
            boolean newDay = ago != day;
            if (sb.length() > 0) sb.append(newDay ? "; " : ", ");
            if (newDay) sb.append(ago == 0 ? "today " : ago == 1 ? "yesterday " : ago + " days ago ");
            if (newDay || !does.equals(did)) sb.append(does.equals("on") || does.equals("off") ? "turned " + does : does).append(' ');
            sb.append(o.get("name").getAsString());
            day = ago;
            did = does;
        }
        return sb.length() == 0 ? "nothing in the last " + SENT_DAYS + " days" : sb.toString();
    }

    // ---- The file ----

    private static Book read(File dir) {
        File f = new File(dir, FILE);
        if (!f.isFile()) return new Book();
        try {
            return parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.w(TAG, "unreadable, starts anew: " + e);
            return new Book();
        }
    }

    private static void write(File dir, Book book) throws java.io.IOException {
        File f = new File(dir, FILE), tmp = new File(dir, FILE + ".tmp");
        Files.write(tmp.toPath(), text(book).getBytes(StandardCharsets.UTF_8));
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    static Book parse(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        Book book = new Book();
        book.now = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("now").entrySet()) {
            JsonObject m = e.getValue().getAsJsonObject();
            String state = m.get("s").getAsString();
            book.now.put(e.getKey(), new Mod(m.get("n").getAsString(), state.charAt(0) == '1', state.substring(1), str(m, "w")));
        }
        for (JsonElement e : o.getAsJsonArray("log")) {
            JsonObject l = e.getAsJsonObject();
            book.lines.add(new Line(l.get("t").getAsLong(), l.get("i").getAsString(), l.get("n").getAsString(), str(l, "w"),
                    str(l, "a"), str(l, "b")));
        }
        return book;
    }

    static String text(Book book) {
        JsonObject o = new JsonObject(), now = new JsonObject();
        JsonArray log = new JsonArray();
        for (Map.Entry<String, Mod> e : book.now.entrySet()) {
            JsonObject m = new JsonObject();
            m.addProperty("n", e.getValue().name);
            m.addProperty("s", e.getValue().state());
            if (!e.getValue().workshop.isEmpty()) m.addProperty("w", e.getValue().workshop);
            now.add(e.getKey(), m);
        }
        for (Line l : book.lines) {
            JsonObject m = new JsonObject();
            m.addProperty("t", l.at);
            m.addProperty("i", l.id);
            m.addProperty("n", l.name);
            if (!l.workshop.isEmpty()) m.addProperty("w", l.workshop);
            if (!l.before.isEmpty()) m.addProperty("a", l.before);
            if (!l.after.isEmpty()) m.addProperty("b", l.after);
            log.add(m);
        }
        o.addProperty("v", 1);
        o.add("now", now);
        o.add("log", log);
        return o.toString();
    }

    private static String str(JsonObject o, String key) { return o.has(key) ? o.get(key).getAsString() : ""; }
}
