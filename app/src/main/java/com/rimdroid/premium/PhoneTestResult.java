package com.rimdroid.premium;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What a phone test ({@link PhoneTest}) found, read from the lines {@link TestRun} wrote each second. A crash leaves them cut off. */
final class PhoneTestResult {
    /** How it ended. */
    static final String DONE = "done", STOPPED = "stopped", CRASH = "crash", MEMORY = "memory", LATE = "late";
    /** The map's three parts, which the card shows and a later test is compared with. */
    static final String[] MAP = { "1x", "3x", "3x far" };
    /** A part with fewer seconds says nothing about speed. */
    private static final int ENOUGH = 10;

    private PhoneTestResult() {}

    private static final class Part {
        final List<Double> fps = new ArrayList<>(), work = new ArrayList<>();
        int stutters;
    }

    /**
     * @param lines   the file's text
     * @param crashed the game went away by itself; the phone took its memory: {@code memory}
     */
    static JsonObject read(String lines, String kind, boolean crashed, boolean memory) {
        Map<String, Part> parts = new LinkedHashMap<>();
        Map<String, Integer> looks = new LinkedHashMap<>();
        String last = "start", why = null, refused = null;
        boolean done = false, late = false;
        int load = -1, from = 0, sec = 0;
        long most = -1, free = -1, heat = -1;
        for (String l : lines.split("\n")) {
            if (l.startsWith(TestRun.STOPPED)) why = l.substring(TestRun.STOPPED.length()).trim();
            else if (l.startsWith(TestRun.LOOKED)) looks.merge(l.substring(TestRun.LOOKED.length()).trim(), 1, Integer::sum);
            else if (l.startsWith(TestRun.REFUSED)) refused = l.substring(TestRun.REFUSED.length()).trim();
            else if (l.startsWith("# done")) done = true;
            else if (l.startsWith("# no colony")) late = true;
            if (l.startsWith("#") || l.startsWith("sec,")) continue;
            String[] f = l.split(",");
            if (f.length < 9) continue;   // the crash cut it off
            try {
                sec = Integer.parseInt(f[0]);
                double fps = Double.parseDouble(f[2]);
                long ram = Long.parseLong(f[5]), swap = Long.parseLong(f[6]), left = Long.parseLong(f[7]);
                if (ram >= 0) most = Math.max(most, ram + Math.max(0, swap));
                if (left >= 0) free = free < 0 ? left : Math.min(free, left);
                heat = Math.max(heat, Long.parseLong(f[8]));
                if (last.equals("start") && !f[1].equals("start")) load = sec;
                last = f[1];
                Part p = parts.computeIfAbsent(last, k -> new Part());
                p.fps.add(fps);
                p.stutters += Integer.parseInt(f[3]);
                if (f.length > 9 && Long.parseLong(f[9]) >= 0) p.work.add((double) Long.parseLong(f[9]));
            } catch (NumberFormatException cut) {
                // half a line
            }
        }
        JsonObject o = new JsonObject();
        o.addProperty("kind", kind);
        // A run that ended by itself is over, whatever Android says about how its process went.
        String end = why != null ? STOPPED : done ? DONE : late ? LATE : memory ? MEMORY : crashed ? CRASH : STOPPED;
        o.addProperty("end", end);
        if (end.equals(STOPPED)) o.addProperty("why", why == null ? PhoneTest.LEFT : why);
        if (end.equals(CRASH) || end.equals(MEMORY)) o.addProperty("where", last);
        if (load >= 0) o.addProperty("loadSec", load);
        o.addProperty("seconds", sec);
        JsonArray list = new JsonArray();
        for (Map.Entry<String, Part> e : parts.entrySet()) {
            Part p = e.getValue();
            if (e.getKey().equals("start") || e.getKey().equals("settle") || p.fps.size() < 5) continue;
            JsonObject one = new JsonObject();
            one.addProperty("part", e.getKey());
            one.addProperty("sec", p.fps.size());
            one.addProperty("fps", round(mean(p.fps)));
            one.addProperty("low", round(low(p.fps)));
            one.addProperty("stutters", p.stutters);
            if (!p.work.isEmpty()) one.addProperty("workUs", Math.round(mean(p.work)));
            list.add(one);
        }
        o.add("parts", list);
        if (most >= 0) o.addProperty("memMaxMb", most);
        if (free >= 0) o.addProperty("freeMinMb", free);
        if (heat >= 0) o.addProperty("heatMax", heat);
        JsonObject saw = new JsonObject();
        for (Map.Entry<String, Integer> e : looks.entrySet()) saw.addProperty(e.getKey(), e.getValue());
        o.add("pictures", saw);
        if (refused != null) {
            String[] n = refused.split(" ");
            String[] names = { "submit", "present", "pipeline", "memory", "first" };
            JsonObject g = new JsonObject();
            try {
                for (int i = 0; i < names.length; i++) g.addProperty(names[i], Integer.parseInt(n[i]));
                o.add("graphicsErrors", g);
            } catch (RuntimeException cut) {
                // half a line
            }
        }
        return o;
    }

    private static double mean(List<Double> l) {
        double all = 0;
        for (double d : l) all += d;
        return all / l.size();
    }

    /** What the slowest tenth of the seconds stayed under. */
    private static double low(List<Double> l) {
        List<Double> s = new ArrayList<>(l);
        java.util.Collections.sort(s);
        return s.get((int) (s.size() * 0.1));
    }

    private static double round(double d) { return Math.round(d * 10) / 10.0; }

    /** A part's frame rate, -1 when it didn't run long enough. */
    static double fps(JsonObject result, String part) {
        if (result != null && result.has("parts"))
            for (com.google.gson.JsonElement e : result.getAsJsonArray("parts")) {
                JsonObject p = e.getAsJsonObject();
                if (p.get("part").getAsString().equals(part)) return p.get("sec").getAsInt() < ENOUGH ? -1 : p.get("fps").getAsDouble();
            }
        return -1;
    }

    /** Everything the driver refused. -1 = not known. */
    static int refused(JsonObject result) {
        if (!result.has("graphicsErrors")) return -1;
        JsonObject g = result.getAsJsonObject("graphicsErrors");
        return g.get("submit").getAsInt() + g.get("present").getAsInt() + g.get("pipeline").getAsInt() + g.get("memory").getAsInt();
    }

    /** The worst a look at the picture found, one of {@link PictureCheck}'s words, or null when none could be had. */
    static String picture(JsonObject result) {
        JsonObject p = result.getAsJsonObject("pictures");
        for (String bad : new String[] { PictureCheck.BLACK, PictureCheck.FLAT, PictureCheck.STILL, PictureCheck.OK }) if (p.has(bad)) return bad;
        return null;
    }

    /** What is kept of a finished test to compare the next one with. */
    static JsonObject forLater(JsonObject result, String appVersion, String modVersion, String like) {
        JsonObject o = new JsonObject();
        o.addProperty("like", like);
        o.addProperty("appVersion", appVersion);
        if (modVersion != null) o.addProperty("modVersion", modVersion);
        if (result.has("loadSec")) o.add("loadSec", result.get("loadSec"));
        o.add("parts", result.get("parts"));
        return o;
    }

    /** Only the same test with the same game and settings, and neither of them hot, says whether we got faster or slower. */
    static boolean comparable(JsonObject before, JsonObject now, String like) {
        return before != null && before.has("like") && before.get("like").getAsString().equals(like)
                && now.get("end").getAsString().equals(DONE) && !hot(now);
    }

    /** From "moderate" on, Android slows a phone down. */
    static boolean hot(JsonObject result) { return result.has("heatMax") && result.get("heatMax").getAsInt() >= 2; }
}
