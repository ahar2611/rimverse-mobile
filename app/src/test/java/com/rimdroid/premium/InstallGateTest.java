package com.rimdroid.premium;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** A RimWorld update and a tap on Play: never both at once. */
public class InstallGateTest {
    private final InstallGate gate = new InstallGate();

    @Test
    public void notUnderAnOpenGame() {
        assertFalse(gate.installMayStart(true, 0));
        assertTrue(gate.installMayStart(false, 1));
    }

    @Test
    public void notWhileAGameIsOnItsWay() {
        assertTrue(gate.gameMayStart(1_000));
        assertFalse("its process isn't there yet", gate.installMayStart(false, 1_500));
        gate.backFromGame();
        assertTrue(gate.installMayStart(false, 1_600));
    }

    @Test
    public void aStartThatCameToNothingDoesNotHoldItForGood() {
        assertTrue(gate.gameMayStart(1_000));
        assertTrue(gate.installMayStart(false, 1_000 + InstallGate.STARTING_MS));
    }

    @Test
    public void noGameWhileTheFilesAreReplaced() {
        assertTrue(gate.installMayStart(false, 0));
        assertFalse(gate.gameMayStart(1));
        assertFalse("one at a time", gate.installMayStart(false, 1));
        gate.installed();
        assertTrue(gate.gameMayStart(2));
    }

    @Test
    public void aTapOnPlayHoldsTheAppsOwnUpdate() {
        assertFalse(gate.gameOnItsWay(0));
        assertTrue(gate.gameMayStart(1_000));
        assertTrue(gate.gameOnItsWay(1_500));
        gate.backFromGame();
        assertFalse(gate.gameOnItsWay(1_600));
    }
}
