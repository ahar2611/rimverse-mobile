package com.rimdroid.premium;

import static com.rimdroid.premium.PhoneClasses.TOLD_GAME;
import static com.rimdroid.premium.PhoneClasses.TOLD_NOTHING;
import static com.rimdroid.premium.PhoneClasses.TOLD_NO_GAME;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** D14: the two yes/no answers in the phone list's address, each once per app version. */
public class OpenCountTest {
    @Test public void theFirstOpenSaysWhetherThereIsAGame() {
        assertEquals("?first=1&game=0", PhoneClasses.answers(TOLD_NOTHING, false));
        assertEquals("?first=1&game=1", PhoneClasses.answers(TOLD_NOTHING, true));
    }

    @Test public void aGameThatComesLaterIsSaidOnce() {
        assertNull("still no game", PhoneClasses.answers(TOLD_NO_GAME, false));
        assertEquals("?first=0&game=1", PhoneClasses.answers(TOLD_NO_GAME, true));
        assertNull(PhoneClasses.answers(TOLD_GAME, true));
        assertNull("the game was removed again", PhoneClasses.answers(TOLD_GAME, false));
    }

    @Test public void everyVersionStartsOver() {
        assertEquals(TOLD_NOTHING, PhoneClasses.told("0.4.0-beta.5", null, TOLD_NOTHING));
        assertEquals(TOLD_NOTHING, PhoneClasses.told("0.4.0-beta.6", "0.4.0-beta.5", TOLD_GAME));
        assertEquals(TOLD_NO_GAME, PhoneClasses.told("0.4.0-beta.5", "0.4.0-beta.5", TOLD_NO_GAME));
    }
}
