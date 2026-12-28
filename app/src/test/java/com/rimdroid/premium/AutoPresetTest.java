package com.rimdroid.premium;

import static com.rimdroid.premium.AutoPreset.DOWN;
import static com.rimdroid.premium.AutoPreset.LIST;
import static com.rimdroid.premium.AutoPreset.UP;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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

    private static int mid(int step, AutoPreset.Game g) { return AutoPreset.next(false, step, g); }

    private static boolean suggests(int gb, long askedAt, AutoPreset.Game g) { return AutoPreset.easy(false, gb, LIST, askedAt, NOW, g); }

    private static boolean suggests(AutoPreset.Game g) { return suggests(8, 0, g); }

    @Test public void easyBatteryGameSuggestsBalancedAndNeverMovesUpItself() {
        AutoPreset.Game g = game("Battery", 5, 29.6, 5);
        assertTrue(suggests(g));
        assertEquals(LIST, mid(LIST, g));
        assertEquals("balanced", AutoPreset.preset(false, UP));   // after a yes
        assertFalse("on Balanced already", AutoPreset.easy(false, 8, UP, 0, NOW, g));
    }

    @Test public void silentWhenShortSlowHeavyHotOrUnknown() {
        assertFalse(suggests(game("Battery", 4, 29.6, 5)));
        assertFalse(suggests(game("Battery", 9, 28, 5)));
        assertFalse(suggests(game("Battery", 9, 29.6, 8.5)));
        assertFalse(suggests(game("Battery", 9, 29.6, -1)));
        AutoPreset.Game hot = game("Battery", 9, 29.6, 5);
        hot.hotPercent = 3;
        assertFalse(suggests(hot));
    }

    @Test public void neverWith4GbOrUnknownMemory() {
        for (int gb : new int[] { -1, 3, 4 }) assertFalse(suggests(gb, 0, game("Battery", 9, 29.6, 5)));
        assertTrue(suggests(6, 0, game("Battery", 9, 29.6, 5)));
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
        assertEquals(LIST, AutoPreset.next(true, LIST, g));
    }

    @Test public void aCrashedBatteryGameSuggestsNothing() {
        AutoPreset.Game g = game("Battery", 9, 29.6, 5);
        g.crashed = true;
        assertEquals(LIST, mid(LIST, g));
        assertFalse(suggests(g));
    }

    @Test public void silentFor30DaysAfterGivingUpOrANo() {
        AutoPreset.Game g = game("Battery", 9, 29.6, 5);
        assertFalse(suggests(8, NOW - 29 * DAY, g));
        assertTrue(suggests(8, NOW - 30 * DAY, g));
    }

    @Test public void flagshipThatRanSlowGoesDownAndIsAskedLater() {
        assertEquals("balanced", AutoPreset.preset(true, LIST));
        assertEquals("battery", AutoPreset.preset(true, DOWN));
        assertEquals(DOWN, AutoPreset.next(true, LIST, game("Balanced", 9, 27, 20)));
        assertEquals(LIST, AutoPreset.next(true, LIST, game("Balanced", 9, 48, 14)));
        AutoPreset.Game easy = game("Battery", 9, 29.7, 5);
        assertEquals(DOWN, AutoPreset.next(true, DOWN, easy));
        assertFalse(AutoPreset.easy(true, 12, DOWN, NOW - DAY, NOW, easy));
        assertTrue(AutoPreset.easy(true, 12, DOWN, NOW - 31 * DAY, NOW, easy));
    }

    @Test public void easedOffOrPausedGameSaysNothing() {
        assertEquals(LIST, AutoPreset.next(true, LIST, game("Battery", 9, 20, 5)));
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

    @Test public void aSharperPictureNeverTakesThePresetDown() {
        AutoPreset.Game slow = game("Balanced", 10, 24, 20);
        assertEquals(DOWN, AutoPreset.next(true, LIST, slow));
        assertEquals(LIST, mid(UP, slow));
        slow.bigger = true;
        assertEquals(LIST, AutoPreset.next(true, LIST, slow));
        assertEquals(UP, mid(UP, slow));
        slow.hotPercent = 80;
        assertEquals(UP, mid(UP, slow));
        slow.crashed = true;
        assertEquals("a crash still does", LIST, mid(UP, slow));
    }

    @Test public void automaticsFinerPictureGoesBeforeThePreset() {
        AutoPreset.Game g = game("Balanced", 10, 40, 8);
        assertFalse("not drawn finer", AutoPreset.tooFine(g));
        g.finer = true;
        assertTrue(AutoPreset.tooFine(g));
        g.preset = "Smooth";   // picked by the player: the size is still ours
        assertTrue(AutoPreset.tooFine(g));
        g.preset = "Battery";  // 30 fps is what it should be
        assertFalse(AutoPreset.tooFine(g));
        g.hotPercent = 40;     // eased off for heat most of the time
        assertTrue(AutoPreset.tooFine(g));
        g.crashed = true;
        assertFalse("says nothing about the size", AutoPreset.tooFine(g));

        AutoPreset.Game fine = game("Balanced", 10, 58, 5), brief = game("Balanced", 4, 20, 20), unknown = game("Balanced", 10, -1, -1);
        fine.finer = brief.finer = unknown.finer = true;
        assertFalse(AutoPreset.tooFine(fine));
        assertFalse(AutoPreset.tooFine(brief));
        assertFalse(AutoPreset.tooFine(unknown));
    }

    @Test public void theFinerPictureIsTriedAgainAfterAWhile() {
        assertFalse("never given up", AutoPreset.coarser(0, NOW));
        assertTrue(AutoPreset.coarser(NOW - AutoPreset.WAIT_MS + 1, NOW));
        assertFalse(AutoPreset.coarser(NOW - AutoPreset.WAIT_MS, NOW));
        assertFalse("the phone's clock was set back", AutoPreset.coarser(NOW + 1, NOW));
    }
}
