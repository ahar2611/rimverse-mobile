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
        if (installing || gameRunning || startedAt != null && now - startedAt < STARTING_MS) return false;
        installing = true;
        return true;
    }

    /** Back in the launcher after a game, or the start came to nothing: only its process counts from here on. */
    synchronized void backFromGame() { startedAt = null; }

    synchronized void installed() { installing = false; }
}
