package org.pente.subscriptions.apple.test;

import org.json.JSONObject;

import org.pente.subscriptions.apple.AppleEnvironment;
import org.pente.subscriptions.apple.AppleRow;
import org.pente.subscriptions.apple.AppleStates;
import org.pente.subscriptions.apple.AppleStoreInfo;
import org.pente.subscriptions.play.PlayProducts;
import org.pente.subscriptions.play.SubscriberRow;

/**
 * GET /gameServer/appStorePurchase JSON (spec 2026-10-15 §4.4).
 *
 * Run: ant test-apple-billing
 */
public class AppleStoreInfoTest extends AppleServiceTestCase {

    public AppleStoreInfoTest(String name) {
        super(name);
    }

    public void testNewPlayer() throws Exception {
        JSONObject json = new JSONObject(service.storeInfo(PID).toJson());
        assertEquals(Long.valueOf(PID), tokens.parse(json.getString("appAccountToken")));
        assertTrue(json.isNull("subscribedUntil"));
        assertTrue(!json.getBoolean("hasActiveAppleSubscription"));
        assertTrue(json.getBoolean("vacationAllowed"));
        assertEquals(0, json.getInt("vacationDaysLeft"));
        assertEquals("[\"1YRNOADSORLIMITS\",\"tier2_yearly\",\"month_pass\",\"vacation_10\",\"vacation_30\",\"vacation_60\"]",
                json.getJSONArray("products").toString());
    }

    public void testSubscriber() throws Exception {
        status(1, yearly(OTID, Long.valueOf(PID), now + 300 * DAY), null);
        service.syncSubscription(OTID, AppleEnvironment.PRODUCTION, null);
        players.daysLeft.put(Long.valueOf(PID), Integer.valueOf(12));
        AppleStoreInfo info = service.storeInfo(PID);
        assertEquals(expiration(PID), info.subscribedUntilMs);
        assertTrue(info.hasActiveAppleSubscription);
        assertEquals(12, info.vacationDaysLeft);
    }

    public void testPatronAndOtherStore() throws Exception {
        status(1, patron(OTID, Long.valueOf(PID), now + 300 * DAY), null).renewal.willRenew = Boolean.FALSE;
        service.syncSubscription(OTID, AppleEnvironment.PRODUCTION, null);
        otherRenews = true;
        JSONObject json = new JSONObject(service.storeInfo(PID).toJson());
        assertEquals("[\"1YRNOADSORLIMITS\",\"tier2_yearly\"]", json.getJSONArray("tiers").toString());
        assertTrue(json.getBoolean("hasActiveAppleSubscription"));
        assertEquals("google_play", json.getString("otherStore"));
        JSONObject s = json.getJSONObject("subscription");
        assertEquals("tier2_yearly", s.getString("productId"));
        assertTrue(!s.getBoolean("willRenew") && s.isNull("renewsAs") && !s.has("tokenHash"));
        assertTrue("cancelled: no warning in the other app", !store.hasRenewingSubscription(PID, now));

        status(3, patron(OTID, Long.valueOf(PID), now - DAY), null);
        service.syncSubscription(OTID, AppleEnvironment.PRODUCTION, null);
        assertEquals("payment_problem", service.storeInfo(PID).subscription.state);
        assertTrue(store.hasRenewingSubscription(PID, now));
    }

    public void testPatronMovingDown() throws Exception {
        status(1, patron(OTID, Long.valueOf(PID), now + 300 * DAY), null).renewal.autoRenewProductId = "1YRNOADSORLIMITS";
        service.syncSubscription(OTID, AppleEnvironment.PRODUCTION, null);
        JSONObject s = new JSONObject(service.storeInfo(PID).toJson()).getJSONObject("subscription");
        assertEquals("tier2_yearly", s.getString("productId"));
        assertEquals(2, s.getInt("rank"));
        assertEquals("active", s.getString("state"));
        assertTrue(s.getBoolean("willRenew"));
        assertEquals("1YRNOADSORLIMITS", s.getString("renewsAs"));
        assertEquals(now + 300 * DAY, s.getLong("expires"));
    }

    public void testGraceAndUnknownRenewal() throws Exception {
        status(1, yearly(OTID, Long.valueOf(PID), now + 3 * DAY), null);
        service.syncSubscription(OTID, AppleEnvironment.PRODUCTION, null);
        AppleRow row = apple(OTID);
        row.willRenew = null;
        store.upsert(row);
        assertTrue("unknown counts as renewing", store.hasRenewingSubscription(PID, now));
        row.state = AppleStates.GRACE;
        store.upsert(row);
        assertEquals("active", service.storeInfo(PID).subscription.state);
        assertTrue(store.hasRenewingSubscription(PID, now));
        now += 4 * DAY;
        assertEquals("payment_problem", service.storeInfo(PID).subscription.state);
    }

    public void testNobodyHasNoSubscription() throws Exception {
        JSONObject json = new JSONObject(service.storeInfo(PID).toJson());
        assertTrue(json.has("subscription") && json.isNull("subscription"));
        assertTrue(json.has("otherStore") && json.isNull("otherStore"));
    }

    public void testExpiredAccessIsNull() throws Exception {
        subscribers.insert(new SubscriberRow(PID, "old", PlayProducts.YEARLY_LEVEL, now - 400 * DAY));
        assertNull(service.storeInfo(PID).subscribedUntilMs);
    }

    public void testLastRoundDisablesVacation() throws Exception {
        players.inTourney.add(Long.valueOf(PID));
        assertTrue(!new JSONObject(service.storeInfo(PID).toJson()).getBoolean("vacationAllowed"));
    }
}
