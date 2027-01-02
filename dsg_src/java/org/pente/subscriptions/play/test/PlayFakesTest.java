package org.pente.subscriptions.play.test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.LongSupplier;

import junit.framework.TestCase;

import org.pente.subscriptions.play.AndroidPurchaseRow;
import org.pente.subscriptions.play.PlayProducts;
import org.pente.subscriptions.play.PlayStates;
import org.pente.subscriptions.play.SubscriberRow;
import org.pente.subscriptions.play.SubscriberRule;
import org.pente.subscriptions.play.SubscriptionTier;

/**
 * The store contract every later test relies on (and MySQLPlayStore's SQL implements):
 * upsert keeps pid/created, never loses an order id or an acknowledgement, duplicate inserts are
 * refused, and the poller windows of spec §4.7.
 *
 * Run: ant test-play-billing
 */
public class PlayFakesTest extends TestCase {

    private static final long DAY = PlayProducts.DAY_MS;
    private static final long T0 = 1_790_000_000_000L;

    private long now;
    private FakeAndroidPurchaseStore purchases;
    private FakeSubscriberStore subscribers;

    public PlayFakesTest(String name) {
        super(name);
    }

    protected void setUp() {
        now = T0;
        purchases = new FakeAndroidPurchaseStore(new LongSupplier() {
            public long getAsLong() {
                return now;
            }
        });
        subscribers = new FakeSubscriberStore();
    }

    private AndroidPurchaseRow sub(String hash, long pid, String state, Long expiry, boolean acked) {
        AndroidPurchaseRow r = new AndroidPurchaseRow();
        r.tokenHash = hash;
        r.purchaseToken = "token-" + hash;
        r.pid = pid;
        r.productId = PlayProducts.YEARLY;
        r.latestSuccessfulOrderId = "GPA." + hash;
        r.expiryTimeMs = expiry;
        r.state = state;
        r.acknowledged = acked;
        r.willRenew = Boolean.TRUE;
        return r;
    }

    public void testUpsertKeepsPidCreatedOrderAndAck() {
        purchases.upsertSubscription(sub("h1", 1L, PlayStates.ACTIVE, Long.valueOf(T0 + DAY), true));
        now = T0 + 1000;
        AndroidPurchaseRow update = sub("h1", 2L, PlayStates.CANCELED, null, false);
        update.latestSuccessfulOrderId = null;
        purchases.upsertSubscription(update);
        AndroidPurchaseRow r = purchases.find("h1");
        assertEquals(1L, r.pid);
        assertEquals(T0, r.createdMs);
        assertEquals(T0 + 1000, r.updatedMs);
        assertEquals("GPA.h1", r.latestSuccessfulOrderId);
        assertEquals(Long.valueOf(T0 + DAY), r.expiryTimeMs);
        assertEquals(PlayStates.CANCELED, r.state);
        assertTrue(r.acknowledged);
    }

    public void testFindReturnsCopies() {
        purchases.upsertSubscription(sub("h1", 1L, PlayStates.ACTIVE, null, false));
        purchases.find("h1").state = "CHANGED";
        assertEquals(PlayStates.ACTIVE, purchases.find("h1").state);
    }

    public void testInsertProductIfAbsentDoesNotOverwrite() {
        AndroidPurchaseRow r = sub("p1", 1L, PlayStates.PURCHASED, null, false);
        r.productId = PlayProducts.MONTH_PASS;
        purchases.insertProductIfAbsent(r);
        purchases.setState("p1", PlayStates.GRANTED);
        purchases.insertProductIfAbsent(r);
        assertEquals(PlayStates.GRANTED, purchases.find("p1").state);
    }

    public void testSubscriberInsertRefusesDuplicate() throws Exception {
        assertTrue(subscribers.insert(new SubscriberRow(1L, "GPA.1", 5, T0)));
        assertTrue(!subscribers.insert(new SubscriberRow(2L, "GPA.1", 7, T0 + DAY)));
        assertEquals(1L, subscribers.findByTransactionId("GPA.1").pid);
    }

    public void testSubscriptionPollWindows() {
        purchases.upsertSubscription(sub("live", 1L, PlayStates.ACTIVE, Long.valueOf(T0 + DAY), true));
        purchases.upsertSubscription(sub("far", 1L, PlayStates.ACTIVE, Long.valueOf(T0 + 300 * DAY), true));
        purchases.upsertSubscription(sub("old", 1L, PlayStates.ON_HOLD, Long.valueOf(T0 - 61 * DAY), true));
        purchases.upsertSubscription(sub("expired", 1L, PlayStates.EXPIRED, Long.valueOf(T0 - DAY), true));
        purchases.upsertSubscription(sub("revoked", 1L, PlayStates.REVOKED, Long.valueOf(T0 - DAY), true));
        purchases.upsertSubscription(sub("superseded", 1L, PlayStates.SUPERSEDED, Long.valueOf(T0 - DAY), true));
        purchases.upsertSubscription(sub("unacked", 1L, PlayStates.ACTIVE, Long.valueOf(T0 + 300 * DAY), false));
        purchases.upsertSubscription(sub("unackedGrace", 1L, PlayStates.IN_GRACE_PERIOD, Long.valueOf(T0 + 300 * DAY), false));
        purchases.upsertSubscription(sub("unackedCanceled", 1L, PlayStates.CANCELED, Long.valueOf(T0 + 300 * DAY), false));
        purchases.upsertSubscription(sub("unackedPending", 1L, PlayStates.PENDING, Long.valueOf(T0 + 300 * DAY), false));
        purchases.upsertSubscription(sub("unackedOnHold", 1L, PlayStates.ON_HOLD, Long.valueOf(T0 + 300 * DAY), false));
        List<AndroidPurchaseRow> polled = purchases.subscriptionsToPoll(T0);
        assertEquals(4, polled.size());
        assertEquals("live", polled.get(0).tokenHash);
        assertEquals("unacked", polled.get(1).tokenHash);
        assertEquals("unackedGrace", polled.get(2).tokenHash);
        assertEquals("unackedCanceled", polled.get(3).tokenHash);
        // an unacknowledged grantable row is polled however old it is (it may have been PENDING for days)
        polled = purchases.subscriptionsToPoll(T0 + 10 * DAY);
        assertEquals(4, polled.size());
        assertEquals("live", polled.get(0).tokenHash);
        assertEquals("unacked", polled.get(1).tokenHash);
    }

    public void testProductPollAndStaleGranting() {
        AndroidPurchaseRow purchased = sub("p1", 1L, PlayStates.PURCHASED, null, false);
        purchased.productId = PlayProducts.MONTH_PASS;
        purchases.insertProductIfAbsent(purchased);
        AndroidPurchaseRow consumed = sub("p2", 1L, PlayStates.CONSUMED, null, true);
        consumed.productId = PlayProducts.VACATION_10;
        purchases.insertProductIfAbsent(consumed);
        AndroidPurchaseRow granting = sub("p3", 1L, PlayStates.GRANTING, null, false);
        granting.productId = PlayProducts.VACATION_30;
        purchases.insertProductIfAbsent(granting);
        assertEquals(1, purchases.productsToPoll(T0).size());
        assertEquals("p1", purchases.productsToPoll(T0).get(0).tokenHash);
        assertEquals(0, purchases.productsToPoll(T0 + 3 * DAY + 1).size());
        assertEquals(0, purchases.staleGranting(T0).size());
        assertEquals(1, purchases.staleGranting(T0 + 1).size());
    }

    public void testRenewingUnlessCanceled() throws Exception {
        purchases.upsertSubscription(sub("c", 1L, PlayStates.CANCELED, Long.valueOf(T0 + DAY), true));
        assertTrue(!purchases.hasRenewingSubscription(1L, T0));
        purchases.upsertSubscription(sub("h", 1L, PlayStates.ON_HOLD, Long.valueOf(T0 - DAY), true));
        assertTrue(purchases.hasRenewingSubscription(1L, T0));
        assertTrue(!purchases.hasRenewingSubscription(2L, T0));
    }

    public void testPatronRowsAreSeenByEveryQuery() throws Exception {
        AndroidPurchaseRow p = sub("p", 1L, PlayStates.ACTIVE, Long.valueOf(now + DAY), false);
        p.productId = "tier2_yearly";
        p.renewalProductId = "yearly_subscription";
        purchases.upsertSubscription(p);
        assertEquals("yearly_subscription", purchases.find("p").renewalProductId);
        assertEquals(Boolean.TRUE, purchases.find("p").willRenew);
        assertEquals(1, purchases.subscriptionsToPoll(now).size());
        assertEquals(0, purchases.productsToPoll(now).size());
        assertEquals("p", purchases.liveSubscriptions(1L, now).get(0).tokenHash);
        p.renewalProductId = null;
        p.willRenew = null;
        purchases.upsertSubscription(p);
        assertNull(purchases.find("p").renewalProductId);
        assertNull(purchases.find("p").willRenew);
    }

    public void testUnknownRenewalIsPolledOnceAndLiveStates() throws Exception {
        String[] ids = {"a", "g", "h", "pa", "c", "cOld", "e", "s", "aOld", "hOld", "paOld"};
        String[] states = {PlayStates.ACTIVE, PlayStates.IN_GRACE_PERIOD, PlayStates.ON_HOLD, PlayStates.PAUSED,
                PlayStates.CANCELED, PlayStates.CANCELED, PlayStates.EXPIRED, PlayStates.SUPERSEDED, PlayStates.ACTIVE,
                PlayStates.ON_HOLD, PlayStates.PAUSED};
        long[] days = {300, 300, -5, -5, 300, -5, 300, 300, -61, -61, -101};
        for (int i = 0; i < ids.length; i++) {
            AndroidPurchaseRow r = sub(ids[i], 1L, states[i], Long.valueOf(now + days[i] * DAY), true);
            r.willRenew = null;
            purchases.upsertSubscription(r);
        }
        assertEquals("a c g h pa", hashes(purchases.liveSubscriptions(1L, now)));
        assertEquals("a c cOld g h pa", hashes(purchases.subscriptionsToPoll(now)));
        purchases.upsertSubscription(sub("a", 1L, PlayStates.ACTIVE, Long.valueOf(now + 300 * DAY), true));
        assertEquals("c cOld g h pa", hashes(purchases.subscriptionsToPoll(now)));
    }

    public void testPausedRowIsLiveUpToHundredDays() throws Exception {
        purchases.upsertSubscription(sub("pa", 1L, PlayStates.PAUSED, Long.valueOf(now - 99 * DAY), true));
        assertEquals("pa", hashes(purchases.liveSubscriptions(1L, now)));
        assertEquals("pa", hashes(purchases.subscriptionsToPoll(now)));
    }

    public void testLiveSubscriptionsNewestFirst() throws Exception {
        purchases.upsertSubscription(sub("old", 1L, PlayStates.ACTIVE, Long.valueOf(now + 300 * DAY), true));
        now += DAY;
        // stored at the same time: the later expiry comes first
        purchases.upsertSubscription(sub("short", 1L, PlayStates.ACTIVE, Long.valueOf(now + DAY), true));
        purchases.upsertSubscription(sub("long", 1L, PlayStates.ACTIVE, Long.valueOf(now + 100 * DAY), true));
        List<AndroidPurchaseRow> live = purchases.liveSubscriptions(1L, now);
        assertEquals(3, live.size());
        assertEquals("long", live.get(0).tokenHash);
        assertEquals("short", live.get(1).tokenHash);
        assertEquals("old", live.get(2).tokenHash);
    }

    /** the token hashes, sorted, joined by a blank */
    private static String hashes(List<AndroidPurchaseRow> rows) {
        List<String> hashes = new ArrayList<String>();
        for (AndroidPurchaseRow r : rows) {
            hashes.add(r.tokenHash);
        }
        Collections.sort(hashes);
        return String.join(" ", hashes);
    }

    public void testLongestCountingRow() {
        SubscriberRow a = new SubscriberRow(1L, "a", PlayProducts.YEARLY_LEVEL, T0 - 100 * DAY);
        SubscriberRow b = new SubscriberRow(1L, "b", SubscriptionTier.PATRON.level, T0 - 10 * DAY);
        SubscriberRow c = new SubscriberRow(1L, "c", PlayProducts.MONTH_LEVEL, T0 - 40 * DAY);
        SubscriberRow z = new SubscriberRow(1L, "z", 0, T0);
        List<SubscriberRow> rows = new ArrayList<SubscriberRow>();
        Collections.addAll(rows, a, b, c, z);

        assertSame(b, SubscriberRule.longest(rows, T0));
        rows.remove(b);
        assertSame(a, SubscriberRule.longest(rows, T0));
        rows.remove(a);
        assertNull(SubscriberRule.longest(rows, T0));
    }
}
