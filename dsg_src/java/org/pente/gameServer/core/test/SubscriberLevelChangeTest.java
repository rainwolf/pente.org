package org.pente.gameServer.core.test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

import junit.framework.TestCase;

import org.pente.gameServer.core.DSGPlayerData;
import org.pente.gameServer.core.MySQLDSGPlayerStorer;
import org.pente.gameServer.core.SimpleDSGPlayerData;
import org.pente.subscriptions.play.SubscriberRow;
import org.pente.subscriptions.play.SubscriberRule;
import org.pente.subscriptions.play.SubscriptionTier;

/** A cached player is refreshed when the first of several paid rows ends, not only when the last one does. */
public class SubscriberLevelChangeTest extends TestCase {

    private static final long DAY = 24L * 3600 * 1000;
    private static final int YEARLY = SubscriptionTier.SUPPORTER.level;
    private static final int PATRON = SubscriptionTier.PATRON.level;

    private DSGPlayerData data;
    private long today;

    public SubscriberLevelChangeTest(String name) {
        super(name);
    }

    protected void setUp() {
        data = new SimpleDSGPlayerData();
        Calendar midnight = Calendar.getInstance();
        midnight.set(Calendar.HOUR_OF_DAY, 0);
        midnight.set(Calendar.MINUTE, 0);
        midnight.set(Calendar.SECOND, 0);
        midnight.set(Calendar.MILLISECOND, 0);
        today = midnight.getTimeInMillis();
    }

    public void testLevelChangesWhenTheShorterRowEnds() {
        List<SubscriberRow> rows = Arrays.asList(
                new SubscriberRow(1L, "patron", PATRON, today - 364 * DAY),        // ends within 2 days
                new SubscriberRow(1L, "supporter", YEARLY, today - 10 * DAY),
                new SubscriberRow(1L, "old", YEARLY, today - 800 * DAY));
        MySQLDSGPlayerStorer.applySubscriberRows(data, rows, today);
        assertEquals(PATRON | YEARLY, data.getSubscriberLevel());
        Long patronEnd = SubscriberRule.impliedExpiryMs(PATRON, today - 364 * DAY);
        assertEquals(patronEnd.longValue(), data.getNextLevelChange().getTime());
        assertEquals(SubscriberRule.expirationMs(rows, today).longValue(), data.getSubscriptionExpiration().getTime());
        assertTrue(!MySQLDSGPlayerStorer.levelIsStale(data, new Date(patronEnd.longValue() - 1)));
        assertTrue(MySQLDSGPlayerStorer.levelIsStale(data, new Date(patronEnd.longValue())));

        MySQLDSGPlayerStorer.applySubscriberRows(data, rows, patronEnd.longValue());
        assertEquals(0, data.getSubscriberLevel() & MySQLDSGPlayerStorer.NAMEEFFECTS);
        assertTrue(!MySQLDSGPlayerStorer.levelIsStale(data, new Date(patronEnd.longValue())));
    }

    public void testFreePlayerAndOldCachedObject() {
        MySQLDSGPlayerStorer.applySubscriberRows(data, new ArrayList<SubscriberRow>(), today);
        assertNull(data.getNextLevelChange());
        assertTrue(!MySQLDSGPlayerStorer.levelIsStale(data, new Date(today)));
        assertTrue(data.showAds());

        data.setSubscriptionExpiration(new Date(today - 1));
        assertTrue(MySQLDSGPlayerStorer.levelIsStale(data, new Date(today)));
    }
}
