package com.rimdroid.premium;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** When the account's expansions are read again: twice a day, and at once after a look at the shop. */
public class ExpansionShopTest {
    private static final long MIN = 60_000L, HOUR = 60 * MIN, NOW = 1000 * HOUR;

    @Test public void twiceADayWithoutTheShop() {
        assertFalse(ExpansionDownload.Due.due(NOW, NOW - 11 * HOUR, 0));
        assertTrue(ExpansionDownload.Due.due(NOW, NOW - 12 * HOUR, 0));
        assertTrue(ExpansionDownload.Due.due(NOW, 0, 0));
    }

    @Test public void afterTheShopAtOnceForAnHour() {
        assertTrue(ExpansionDownload.Due.due(NOW, NOW - 5 * MIN, NOW - 4 * MIN));
        assertTrue(ExpansionDownload.Due.due(NOW, NOW - MIN, NOW - 59 * MIN));
        assertFalse("not at every tap", ExpansionDownload.Due.due(NOW, NOW - 5_000, NOW - MIN));
        assertFalse("the visit is long over", ExpansionDownload.Due.due(NOW, NOW - 5 * MIN, NOW - 2 * HOUR));
    }

    @Test public void aClockSetBackDoesNotBlockIt() {
        assertTrue(ExpansionDownload.Due.due(NOW, NOW + 5 * HOUR, 0));
        assertFalse(ExpansionDownload.Due.due(NOW, NOW - HOUR, NOW + HOUR));
    }
}
