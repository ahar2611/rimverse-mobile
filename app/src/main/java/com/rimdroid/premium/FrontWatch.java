package com.rimdroid.premium;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Whether the engine should draw, and what a report says when it didn't. The engine stops drawing (and
 * loading) as soon as its window has no focus, so anything that takes the focus and keeps it (a phone's
 * game assistant, a floating window) froze the start until the player left the game and came back
 * (player report from a realme 10, Dec 23; that the focus was the reason there is not proven, so the
 * picture standing still is written down with what Android said at that moment).
 *
 * <p>Three rules: until a colony is up there is nothing to pause, so the game keeps going whatever has the
 * focus; a touch that reaches the game means the player is looking at it; and only a focus the game had in
 * the colony for a few seconds since it came to the front can be taken away from it. An OPPO A38 opens its
 * games panel over every game and keeps the focus there: the colony stood still from its first second until
 * a touch (Dec 26). A panel that comes a moment after the game does must not do that either. Else the focus
 * counts in a colony (the shade comes down, the game waits). A shade that was down before the colony was up
 * leaves the picture going; the mod stops the time by itself then (ClrActivity.setCover). "In a colony" is
 * true already while the last part of it loads (Dec 23: stopped there under the shade), so the picture must
 * have moved for a few seconds without the loading screen first. Used from the main thread only.
 */
public final class FrontWatch {
    /** The mod says when a colony is up. A game without it follows the focus again after this long. */
    static final long NO_MOD_NS = 600_000_000_000L;
    /** Stills shorter than this are the game's own loading steps. */
    static final int STILL_SEC = 8;
    /** Seconds of moving picture in a colony before it counts as up; the longer one when the mod names no screens. */
    static final int UP_SEC = 5, UP_UNNAMED_SEC = 30;
    static final int KEPT = 6;
    /** Seconds with the focus in a colony before losing it means something. */
    static final int HELD_SEC = 3;

    private final long createdNs;
    private boolean windowFocus, touched, resumed, surface, colony;
    private int heldSec;   // seconds with the focus in this colony since the game came to the front
    private boolean named, loading;   // whether the mod names its screens, and the loading screen is the last one
    private int upSec;
    private int focusLost;
    private long lastFrames = -1;
    private int still;   // seconds without a new frame, in front
    private final List<JsonObject> stills = new ArrayList<>();
    private JsonObject open;   // the still that is going on, already in the list
    private boolean news;

    public FrontWatch(long createdNs) { this.createdNs = createdNs; }

    /** What the engine is to be told about its focus. */
    public boolean draws() { return windowFocus || resumed && surface && (touched || !colony || heldSec < HELD_SEC); }

    /** The game has a surface to draw on, or no longer. */
    public void surface(boolean on) { surface = on; }

    /** The mod named the screen that came up. */
    public void screen(String tag) {
        named = true;
        loading = "loading".equals(tag);
    }

    public void focus(boolean has) {
        if (has == windowFocus) return;
        if (!has && resumed) { focusLost++; news = true; }
        windowFocus = has;
        touched = false;
    }

    /** A finger came down on the game; true when that brings back a game that had stopped for the focus. */
    public boolean touch() {
        if (windowFocus || touched || !resumed) return false;
        return touched = true;
    }

    public void resumed(boolean on) {
        if (on && !resumed) heldSec = 0;
        resumed = on;
        if (!on) {
            touched = false;
            end("left");
        }
        lastFrames = -1;
    }

    /**
     * Once a second while the game is in front.
     *
     * @param mod     the mod runs, so {@code inColony} can be believed
     * @param started the start is over, the game's menu is there
     * @param frames  frames shown so far, -1 = not known
     */
    public void tick(long now, boolean mod, boolean started, boolean inColony, long frames) {
        boolean moved = frames < 0 || lastFrames < 0 || frames != lastFrames;
        if (!mod) colony = now - createdNs > NO_MOD_NS;
        else if (!inColony) { colony = false; upSec = heldSec = 0; }
        else if (!colony) {   // once up it stays up: a save shows the loading screen too
            if (loading) upSec = 0;
            else if (moved && ++upSec >= (named ? UP_SEC : UP_UNNAMED_SEC)) colony = true;
        }
        if (colony && resumed && windowFocus && heldSec < HELD_SEC) heldSec++;
        if (frames < 0) return;
        lastFrames = frames;
        if (moved) { end("went on"); return; }
        if (++still < STILL_SEC) return;
        if (open == null) {
            open = new JsonObject();
            open.addProperty("at", Math.max(0, (now - createdNs) / 1_000_000_000L - still));
            open.addProperty("focus", windowFocus);
            open.addProperty("told", draws());
            open.addProperty("surface", surface);
            open.addProperty("place", colony ? "colony" : !mod || !started ? "start" : loading || inColony ? "loading" : "menu");
            news = true;
            stills.add(open);
            if (stills.size() > KEPT) stills.remove(0);
        }
        open.addProperty("sec", still);
    }

    private void end(String how) {
        if (open != null) { open.addProperty("end", how); news = true; }
        open = null;
        still = 0;
    }

    /** True once after something new for {@link #json}: worth writing down at once. */
    public boolean news() {
        boolean n = news;
        news = false;
        return n;
    }

    /** For a report: how often the focus went, and the last times the picture stood still; null = nothing to say. */
    public JsonObject json() {
        if (focusLost == 0 && stills.isEmpty()) return null;
        JsonObject o = new JsonObject();
        if (focusLost > 0) o.addProperty("focusLost", focusLost);
        if (!stills.isEmpty()) {
            JsonArray a = new JsonArray();
            for (JsonObject s : stills) a.add(s.deepCopy());
            o.add("stills", a);
        }
        return o;
    }
}
