package com.rimdroid.premium;

/**
 * The game's files aren't replaced while a game is open or on its way to open, and no game starts while they are
 * being replaced. Both sides ask here, so that a tap on Play and a finished download can't slip past each other.
 */
final class InstallGate {
    /** From Play to the game's own process: mods and settings are put in order first. */
    static final long STARTING_MS = 60_000;

    private boolean installing;
    private Long startedAt;

    /** Play was tapped. False: the files are being replaced, don't start. */
    synchronized boolean gameMayStart(long now) {
        if (installing) return false;
        startedAt = now;
        return true;
    }

    /** The game's files are there. False: wait until the game is closed. */
    synchronized boolean installMayStart(boolean gameRunning, long now) {
        if (installing || gameRunning || gameOnItsWay(now)) return false;
        installing = true;
        return true;
    }

    /** Play was tapped a moment ago: the game's process may not be there yet. */
    synchronized boolean gameOnItsWay(long now) { return startedAt != null && now - startedAt < STARTING_MS; }

    /** Back in the launcher after a game, or the start came to nothing: only its process counts from here on. */
    synchronized void backFromGame() { startedAt = null; }

    synchronized void installed() { installing = false; }
}
