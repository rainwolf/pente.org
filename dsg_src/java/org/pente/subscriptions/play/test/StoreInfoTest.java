package org.pente.subscriptions.play.test;

import org.json.JSONObject;
import org.pente.subscriptions.play.AndroidPurchaseRow;
import org.pente.subscriptions.play.PlayProducts;
import org.pente.subscriptions.play.PlayStates;
import org.pente.subscriptions.play.StoreInfo;

/**
 * GET /gameServer/googlePlayPurchase body: accountId, vacationAllowed, subscribedUntil, autoRenewing
 * (spec 2026-10-11 §3.4, §4.4), tiers, subscription, otherStore (spec 2027-01-02).
 *
 * Run: ant test-play-billing
 */
public class StoreInfoTest extends PlayServiceTestCase {

    public StoreInfoTest(String name) {
        super(name);
    }

    public void testNewPlayer() throws Exception {
        StoreInfo info = service.storeInfo(PID);
        assertEquals(accountIds.create(PID), info.accountId);
        assertEquals(service.accountId(PID), info.accountId);
        assertTrue(info.vacationAllowed);
        assertNull(info.subscribedUntilMs);
        assertTrue(!info.autoRenewing);
    }

    public void testActiveYearlyIsAutoRenewing() throws Exception {
        subscription("y", PID, PlayStates.ACTIVE, "GPA.y", now + 300 * DAY);
        service.syncSubscription("y", null);
        StoreInfo info = service.storeInfo(PID);
        assertTrue(info.autoRenewing);
        assertEquals(expiration(PID), info.subscribedUntilMs);
    }

    public void testCanceledYearlyIsNotAutoRenewing() throws Exception {
        subscription("y", PID, PlayStates.CANCELED, "GPA.y", now + 300 * DAY);
        service.syncSubscription("y", null);
        StoreInfo info = service.storeInfo(PID);
        assertTrue(!info.autoRenewing);
        assertNotNull(info.subscribedUntilMs);
    }

    public void testOlderActiveYearlyBesideANewerCanceledOneIsAutoRenewing() throws Exception {
        subscription("old", PID, PlayStates.ACTIVE, "GPA.old", now + 100 * DAY);
        service.syncSubscription("old", null);
        now += DAY;
        subscription("new", PID, PlayStates.CANCELED, "GPA.new", now + 300 * DAY);
        service.syncSubscription("new", null);
        StoreInfo info = service.storeInfo(PID);
        assertEquals(hash("new"), info.subscription.tokenHash);
        assertTrue(info.autoRenewing);
    }

    public void testLapsedEntitlementIsNotShown() throws Exception {
        product("m", PID, PlayProducts.MONTH_PASS, "GPA.m");
        service.syncProduct(PlayProducts.MONTH_PASS, "m", null);
        now += 40 * DAY;
        assertNull(service.storeInfo(PID).subscribedUntilMs);
    }

    public void testVacationNotAllowedInTourney() throws Exception {
        players.inTourney.add(Long.valueOf(PID));
        assertTrue(!service.storeInfo(PID).vacationAllowed);
    }

    public void testPatronMovingDown() throws Exception {
        patron("p", PID, PlayStates.ACTIVE, "GPA.1", now + 300 * DAY).renewsAs = "yearly_subscription";
        service.syncSubscription("p", null);
        otherRenews = true;
        JSONObject json = new JSONObject(service.storeInfo(PID).toJson());
        assertEquals("[\"yearly_subscription\",\"tier2_yearly\"]", json.getJSONArray("tiers").toString());
        assertEquals("app_store", json.getString("otherStore"));
        JSONObject s = json.getJSONObject("subscription");
        assertEquals("tier2_yearly", s.getString("productId"));
        assertEquals(2, s.getInt("rank"));
        assertEquals(now + 300 * DAY, s.getLong("expires"));
        assertEquals("active", s.getString("state"));
        assertTrue(s.getBoolean("willRenew"));
        assertEquals("yearly_subscription", s.getString("renewsAs"));
        assertEquals(hash("p"), s.getString("tokenHash"));
    }

    public void testNobodyHasNoSubscription() throws Exception {
        JSONObject json = new JSONObject(service.storeInfo(PID).toJson());
        assertTrue(json.has("subscription") && json.isNull("subscription"));
        assertTrue(json.has("otherStore") && json.isNull("otherStore"));
    }

    public void testStatesAndOldField() throws Exception {
        Object[][] rows = { // product, state, expiry in days, expected state (null: no subscription), autoRenewing
                {"yearly_subscription", PlayStates.ACTIVE, 300, "active", true},
                {"yearly_subscription", PlayStates.CANCELED, 300, "active", false},
                {"tier2_yearly", PlayStates.CANCELED, 300, "active", true},
                {"tier2_yearly", PlayStates.CANCELED, -3, null, false},
                {"yearly_subscription", PlayStates.IN_GRACE_PERIOD, 3, "active", true},
                {"yearly_subscription", PlayStates.IN_GRACE_PERIOD, -1, "payment_problem", true},
                {"yearly_subscription", PlayStates.ON_HOLD, -3, "payment_problem", true},
                {"yearly_subscription", PlayStates.PAUSED, -3, "paused", true},
                {"tier2_yearly", PlayStates.EXPIRED, -3, null, false},
                {"yearly_subscription", PlayStates.SUPERSEDED, 300, null, false}};
        for (Object[] r : rows) {
            purchases.rows.clear();
            AndroidPurchaseRow row = new AndroidPurchaseRow();
            row.tokenHash = "h";
            row.purchaseToken = "t";
            row.pid = PID;
            row.productId = (String) r[0];
            row.state = (String) r[1];
            row.expiryTimeMs = Long.valueOf(now + ((Integer) r[2]).intValue() * DAY);
            purchases.upsertSubscription(row);
            JSONObject json = new JSONObject(service.storeInfo(PID).toJson());
            assertEquals(r[0] + " " + r[1], r[3],
                    json.isNull("subscription") ? null : json.getJSONObject("subscription").getString("state"));
            assertEquals(r[0] + " " + r[1], r[4], Boolean.valueOf(json.getBoolean("autoRenewing")));
            if (r[3] != null) {
                assertTrue(json.getJSONObject("subscription").isNull("willRenew"));
            }
        }
    }

    public void testJson() throws Exception {
        StoreInfo info = new StoreInfo();
        info.accountId = "1.abc";
        info.vacationAllowed = true;
        info.subscribedUntilMs = null;
        info.autoRenewing = false;
        JSONObject json = new JSONObject(info.toJson());
        assertEquals("1.abc", json.getString("accountId"));
        assertTrue(json.getBoolean("vacationAllowed"));
        assertTrue(json.has("subscribedUntil"));
        assertTrue(json.isNull("subscribedUntil"));
        assertTrue(!json.getBoolean("autoRenewing"));

        info.subscribedUntilMs = Long.valueOf(1790000000000L);
        json = new JSONObject(info.toJson());
        assertEquals(1790000000000L, json.getLong("subscribedUntil"));
    }
}
