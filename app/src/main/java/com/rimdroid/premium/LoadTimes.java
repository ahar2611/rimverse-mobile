package com.rimdroid.premium;

/**
 * How long a game's start took and getting into the first colony, for its record: whole seconds, 0 = not
 * over yet, -1 = never known (the player left the game meanwhile, or an older mod names no screens).
 *
 * <p>The colony counts from the game's loading screen coming up to it going away: "in a colony" is true
 * already while that screen finishes (Dec 21: 4 s written down where a stopwatch said 10).
 */
public final class LoadTimes {
    private static final String LOADING = "loading";
    /** Two loading screens this close together are one load (the game hands over from one step to the next). */
    private static final long GAP_NS = 1_500_000_000L;

    private final long createdNs;
    private int menu, colony;
    private long since = -1, gone = -1;

    public LoadTimes(long createdNs) { this.createdNs = createdNs; }

    public int menuSec() { return menu; }

    public int colonySec() { return colony; }

    /** The game's loading screen is up, as far as the mod said. */
    public boolean loading() { return since >= 0 && gone < 0; }

    /** The mod named the screen that came up at {@code ns}. */
    public void screen(long ns, String tag) {
        if (LOADING.equals(tag)) {
            if (since < 0 || gone >= 0 && ns - gone > GAP_NS) since = ns;
            gone = -1;
        } else if (since >= 0 && gone < 0) {
            gone = ns;
        }
    }

    /** Once a second, after the screens; true when a time just became known. */
    public boolean tick(boolean startDone, boolean inGame, long now) {
        if (colony != 0) return false;
        if (menu == 0) {
            if (!startDone) return false;
            int sec = seconds(createdNs, now);
            if (inGame) { menu = -1; colony = sec; }   // Continue: straight into the colony
            else menu = sec;
            return true;
        }
        if (!inGame || since >= 0 && gone < 0) return false;   // the loading screen is still up
        colony = since < 0 ? -1 : seconds(since, gone);
        return true;
    }

    /** The game was left while it loaded: that time says nothing. */
    public void paused() {
        if (menu == 0) menu = -1;
        since = gone = -1;
    }

    private static int seconds(long from, long to) { return (int) Math.max(1, Math.round((to - from) / 1e9)); }
}
