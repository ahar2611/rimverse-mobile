package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class GameFileErrorTest {
    private static void is(GameFileError e, String message) { assertEquals(message, e, GameFileError.of(message)); }

    /** The installer's messages as they are today: a reworded one must be matched again. */
    @Test public void theInstallersOwnMessages() {
        is(GameFileError.NO_GAME, "RimWorldLinux not found in the archive — this doesn't look like a RimWorld Linux build (nor a GOG installer). Nothing was installed.");
        is(GameFileError.NO_GAME, "RimWorldLinux not found after extraction — nothing was installed.");
        is(GameFileError.NO_GAME, "No RimWorld game files in /data/x. Nothing was installed.");
        is(GameFileError.NO_GAME, "No .sh installers found in game.zip");
        is(GameFileError.NO_GAME, "witcher.sh: no game payload found (expected entries under data/noarch/game/)");
        is(GameFileError.PARTS_MISSING, "Instance 'RimWorld2' is INCOMPLETE — this copy of the game is missing: Data/Core. Use a complete copy.");
    }

    @Test public void filesThatDontOpen() {
        is(GameFileError.DAMAGED, "error in opening zip file");
        is(GameFileError.DAMAGED, "zip END header not found");
        is(GameFileError.DAMAGED, "Truncated ZIP file");
        is(GameFileError.DAMAGED, "Unexpected end of ZLIB input stream");
        is(GameFileError.DAMAGED, "archive is not a ZIP archive");
        is(GameFileError.DAMAGED, "RimWorld/Assets.zip: wrong CRC, this zip is damaged");
        is(GameFileError.DAMAGED, "Instance 'RimWorld2' is INCOMPLETE — this copy of the game is missing: RimWorld.dll"
                + com.rimdroid.game.GameInstance.DAMAGED + ". Use a complete copy.");
    }

    @Test public void theRestKeepsItsMessage() {
        is(GameFileError.OTHER, null);
        is(GameFileError.OTHER, "Could not add biotech.sh: Truncated ZIP file. Nothing was installed.");
        is(GameFileError.OTHER, "The file can't be opened");
    }

    @Test public void oneFullStopOnly() {
        assertEquals("Nothing was installed", GameFileError.open("Nothing was installed."));
        assertEquals("The copy stopped", GameFileError.open("The copy stopped"));
        assertEquals("And then...", GameFileError.open("And then..."));
    }
}
