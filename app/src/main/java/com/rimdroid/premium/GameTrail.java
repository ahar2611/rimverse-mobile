package com.rimdroid.premium;

import android.content.Context;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * What the last game left behind for a report (Dec 21, Lanney: "do all"): its memory once a minute, and
 * what was going on last (the last screens, the speed, the colony's size, whether it was saving). The
 * game process writes it to files/device-results/trail.json as it goes, because a crash gives no
 * warning; the launcher reads it when a report or a game result is sent. Nothing leaves the phone from
 * here. Screens are the mod's coarse tags (map, trade, window:&lt;class&gt;, mod:&lt;packageId&gt;).
 */
public final class GameTrail {
    /** Points kept: 4 hours at one a minute; a longer game keeps every second one, then every fourth. */
    static final int POINTS = 240;
    static final int SCREENS = 8;
    /** On disk at least this often; a new screen, speed or save goes at once (at most once a second). */
    private static final long WRITE_EVERY_NS = 15_000_000_000L;

    private final long start;
    private int everyMin = 1, skipped;
    private final List<int[]> memory = new ArrayList<>();        // { resident MB, free on the phone MB }
    private final List<Object[]> screens = new ArrayList<>();    // { tag, long[] { ns on it } }, oldest first
    private long lastNs = -1, writtenNs = Long.MIN_VALUE;
    private int speed = -2, saving = -1, colonists = -1, mapSize = -1;
    private JsonObject front;
    private boolean changed = true;

    /** @param start when this game started (ms), so a report can tell its trail from an older game's. */
    public GameTrail(long start) { this.start = start; }

    // ---- Game side ----

    /** Once a minute: the game's resident memory and what the phone has free, in MB (0 or less = unknown). */
    public synchronized void memory(int rssMb, int availMb) {
        if (rssMb <= 0) return;
        if (!memory.isEmpty() && ++skipped < everyMin) return;
        skipped = 0;
        if (memory.size() >= POINTS) {
            for (int i = memory.size() - 1; i > 0; i--) if (i % 2 == 1) memory.remove(i);
            everyMin *= 2;   // the new point is an even step from the first one, so it stays on the grid
        }
        memory.add(new int[] { rssMb, Math.max(0, availMb) });
        changed = true;
    }

    /** About once a second: the screens the mod named since the last call and when (System.nanoTime's clock). */
    public synchronized void screens(long nowNs, long[] tagNs, String[] tags) {
        long t = lastNs < 0 ? nowNs : lastNs;
        for (int i = 0; i < tags.length; i++) {
            long at = Math.max(t, Math.min(nowNs, tagNs[i]));
            spend(at - t);
            t = at;
            if (!screens.isEmpty() && tags[i].equals(screens.get(screens.size() - 1)[0])) continue;
            screens.add(new Object[] { tags[i], new long[1] });
            if (screens.size() > SCREENS) screens.remove(0);
            changed = true;
        }
        spend(nowNs - t);
        lastNs = nowNs;
    }

    private void spend(long ns) {
        if (ns > 0 && !screens.isEmpty()) ((long[]) screens.get(screens.size() - 1)[1])[0] += ns;
    }

    /** What the mod last said; -2 speed, -1 for the rest = unknown (an older mod), speed -1 = no map. */
    public synchronized void state(int speed, int saving, int colonists, int mapSize) {
        changed |= speed != this.speed || saving != this.saving;
        this.speed = speed;
        this.saving = saving;
        this.colonists = colonists;
        this.mapSize = mapSize;
    }

    /** {@link FrontWatch#json}: when the picture stood still while the game was in front; {@code news} = write it soon. */
    public synchronized void front(JsonObject front, boolean news) {
        this.front = front;
        changed |= news;
    }

    /** The player left the game: the time away isn't time on a screen. */
    public synchronized void pause() { lastNs = -1; }

    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "rd-trail");
        t.setDaemon(true);
        return t;
    });

    /** Call about once a second: writes when something changed or the copy on disk is getting old. */
    public void saveIfDue(Context c) {
        long now = System.nanoTime();
        String text;
        synchronized (this) {
            if (!changed && now - writtenNs < WRITE_EVERY_NS) return;
            changed = false;
            writtenNs = now;
            text = json().toString();
        }
        File f = file(c);
        WRITER.execute(() -> write(f, text));
    }

    static void write(File f, String text) {
        try {
            File dir = f.getParentFile();
            if (dir != null) dir.mkdirs();
            File tmp = new File(dir, "trail.tmp");
            Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Throwable ignored) { }   // a report without it is still a report
    }

    synchronized JsonObject json() {
        JsonObject o = new JsonObject();
        o.addProperty("start", start);
        if (!memory.isEmpty()) {
            JsonObject m = new JsonObject();
            m.addProperty("everyMin", everyMin);
            JsonArray rss = new JsonArray(), avail = new JsonArray();
            for (int[] p : memory) { rss.add(p[0]); avail.add(p[1]); }
            m.add("rssMb", rss);
            m.add("availMb", avail);
            o.add("memory", m);
        }
        JsonObject b = new JsonObject();
        if (!screens.isEmpty()) {
            JsonArray a = new JsonArray();
            for (Object[] s : screens) {
                JsonObject e = new JsonObject();
                e.addProperty("tag", (String) s[0]);
                e.addProperty("sec", Math.round(((long[]) s[1])[0] / 1e9));
                a.add(e);
            }
            b.add("screens", a);
        }
        if (speed >= 0) b.addProperty("speed", speed);
        if (saving >= 0) b.addProperty("saving", saving == 1);
        if (colonists > 0) b.addProperty("colonists", colonists);
        if (mapSize > 0) b.addProperty("mapSize", mapSize);
        if (front != null) b.add("front", front);
        if (b.size() > 0) o.add("before", b);
        return o;
    }

    // ---- Launcher side ----

    static File file(Context c) { return new File(new File(c.getFilesDir(), "device-results"), "trail.json"); }

    /** The last game's trail, or null when there is none. */
    static JsonObject read(File f) {
        try {
            return f.isFile() ? JsonParser.parseString(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8))
                    .getAsJsonObject() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Whether {@code trail} is from a game that began at {@code since} (ms) or later. */
    static boolean from(JsonObject trail, long since) {
        try { return trail != null && trail.get("start").getAsLong() >= since; } catch (Throwable t) { return false; }
    }

    /** Adds a game's "memory", and with {@code before} what was going on last, to a report or a result. */
    static void addTo(JsonObject to, JsonObject trail, boolean before) {
        if (trail == null) return;
        if (trail.has("memory")) to.add("memory", trail.get("memory"));
        if (before && trail.has("before")) to.add("before", trail.get("before"));
    }
}
