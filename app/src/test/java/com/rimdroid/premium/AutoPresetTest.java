package com.rimdroid.premium;

import static com.rimdroid.premium.AutoPreset.DOWN;
import static com.rimdroid.premium.AutoPreset.LIST;
import static com.rimdroid.premium.AutoPreset.UP;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import com.google.gson.JsonObject;

import org.junit.Test;

/** The preset the phone picks, after how its games ran. */
public class AutoPresetTest {
    private static final long NOW = 1_800_000_000_000L, DAY = 24 * 3600_000L;

    private static AutoPreset.Game game(String preset, int minutes, double fps, double workMs) {
        AutoPreset.Game g = new AutoPreset.Game();
        g.preset = preset;
        g.minutes = g.played = minutes;
        g.fps = fps;
        g.low = fps - 5;
        g.workMs = workMs;
        return g;
    }

    private static int mid(int step, AutoPreset.Game g) { return AutoPreset.next(false, 8, step, 0, NOW, g); }

    @Test public void easyBatteryGameMovesUp() {
        assertEquals("balanced", AutoPreset.preset(false, UP));
        assertEquals(UP, mid(LIST, game("Battery", 5, 29.6, 5)));
    }

    @Test public void staysWhenShortSlowHeavyHotOrUnknown() {
        assertEquals(LIST, mid(LIST, game("Battery", 4, 29.6, 5)));
        assertEquals(LIST, mid(LIST, game("Battery", 9, 28, 5)));
        assertEquals(LIST, mid(LIST, game("Battery", 9, 29.6, 8.5)));
        assertEquals(LIST, mid(LIST, game("Battery", 9, 29.6, -1)));
        AutoPreset.Game hot = game("Battery", 9, 29.6, 5);
        hot.hotPercent = 3;
        assertEquals(LIST, mid(LIST, hot));
    }

    @Test public void neverUpWith4GbOrUnknownMemory() {
        for (int gb : new int[] { -1, 3, 4 })
            assertEquals(LIST, AutoPreset.next(false, gb, LIST, 0, NOW, game("Battery", 9, 29.6, 5)));
        assertEquals(UP, AutoPreset.next(false, 6, LIST, 0, NOW, game("Battery", 9, 29.6, 5)));
    }

    @Test public void backWhenItCantKeepUp() {
        assertEquals(LIST, mid(UP, game("Balanced", 2, 44, 12)));
        assertEquals(UP, mid(UP, game("Balanced", 1, 44, 12)));
        assertEquals(UP, mid(UP, game("Balanced", 9, 57, 9)));
    }

    @Test public void backWhenItRunsHot() {
        AutoPreset.Game g = game("Balanced", 6, 58, 7);
        g.played = 10;
        g.hotPercent = 40;
        assertEquals(LIST, mid(UP, g));
        // Hot from the start: the record says Battery then.
        g = game("Battery", 0, 29.8, -1);
        g.played = 10;
        g.hotPercent = 99;
        assertEquals(LIST, mid(UP, g));
    }

    @Test public void anyCrashGoesBack() {
        AutoPreset.Game g = new AutoPreset.Game();   // in the menu: no frame rate, no minutes
        g.preset = "Balanced";
        g.crashed = true;
        assertEquals(LIST, mid(UP, g));
        assertEquals(LIST, mid(LIST, g));
        assertEquals(LIST, AutoPreset.next(true, 12, LIST, 0, NOW, g));
    }

    @Test public void aCrashedBatteryGameDoesntMoveUp() {
        AutoPreset.Game g = game("Battery", 9, 29.6, 5);
        g.crashed = true;
        assertEquals(LIST, mid(LIST, g));
    }

    @Test public void waits30DaysAfterGivingUp() {
        AutoPreset.Game g = game("Battery", 9, 29.6, 5);
        assertEquals(LIST, AutoPreset.next(false, 8, LIST, NOW - 29 * DAY, NOW, g));
        assertEquals(UP, AutoPreset.next(false, 8, LIST, NOW - 30 * DAY, NOW, g));
    }

    @Test public void flagshipThatRanSlowGoesDownAndComesBack() {
        assertEquals("balanced", AutoPreset.preset(true, LIST));
        assertEquals("battery", AutoPreset.preset(true, DOWN));
        assertEquals(DOWN, AutoPreset.next(true, 12, LIST, 0, NOW, game("Balanced", 9, 27, 20)));
        assertEquals(LIST, AutoPreset.next(true, 12, LIST, 0, NOW, game("Balanced", 9, 48, 14)));
        assertEquals(DOWN, AutoPreset.next(true, 12, DOWN, NOW - DAY, NOW, game("Battery", 9, 29.7, 5)));
        assertEquals(LIST, AutoPreset.next(true, 12, DOWN, NOW - 31 * DAY, NOW, game("Battery", 9, 29.7, 5)));
    }

    @Test public void easedOffOrPausedGameSaysNothing() {
        assertEquals(LIST, AutoPreset.next(true, 12, LIST, 0, NOW, game("Battery", 9, 20, 5)));
        AutoPreset.Game paused = game("Battery", 0, -1, -1);
        assertEquals(LIST, mid(LIST, paused));
    }

    @Test public void readsTheSessionRecord() {
        DeviceResults.Session s = new DeviceResults.Session();
        for (int i = 0; i < 400; i++) s.count(30, 30, DeviceResults.Session.OWN);
        JsonObject o = new JsonObject();
        s.rates(o, "battery");
        s.forAutoPreset(o);
        assertFalse("no work was measured", o.has("workMs"));
        AutoPreset.Game g = AutoPreset.Game.of(o);
        assertEquals("Battery", g.preset);
        assertEquals(6, g.minutes);
        assertEquals(30, g.fps, 0.01);
        assertEquals(-1, g.workMs, 0);
        assertEquals(0, g.hotPercent);
    }

    @Test public void workIsWhat9Of10SecondsStayUnder() {
        DeviceResults.Session s = new DeviceResults.Session();
        for (int i = 0; i < 100; i++) {
            s.drawn(30);
            s.work((i < 91 ? 4_200_000L : 20_000_000L) * 30, true, DeviceResults.Session.OWN, false);
            s.work(90_000_000L * 30, true, DeviceResults.Session.PAUSED, true);
            s.work(90_000_000L * 30, false, DeviceResults.Session.OWN, true);
        }
        JsonObject o = new JsonObject();
        s.forAutoPreset(o);
        assertEquals(4.5, o.get("workMs").getAsDouble(), 0);
    }
}
