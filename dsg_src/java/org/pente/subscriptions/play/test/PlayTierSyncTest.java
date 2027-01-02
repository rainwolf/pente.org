package org.pente.subscriptions.play.test;

import java.util.Arrays;

import org.pente.subscriptions.play.PlayClassification;
import org.pente.subscriptions.play.PlayProducts;
import org.pente.subscriptions.play.PlayStates;
import org.pente.subscriptions.play.PlaySubscription;
import org.pente.subscriptions.play.SubscriberRule;
import org.pente.subscriptions.play.SubscriptionTier;

/**
 * syncSubscription and revoke with two tiers: the level granted, moves up and down in either message
 * order, refund and hold (spec 2027-01-02 D2).
 *
 * Run: ant test-play-billing
 */
public class PlayTierSyncTest extends PlayServiceTestCase {

    public PlayTierSyncTest(String name) {
        super(name);
    }

    private int level() {
        return SubscriberRule.level(subscribers.rowsOf(PID), now);
    }

    /** Supporter "s" replaced by Patron "p", its unused value added as time; returns the Supporter row's paymentdate */
    private long moveUp() throws Exception {
        subscription("s", PID, PlayStates.ACTIVE, "GPA.1", now + 180 * DAY);
        service.syncSubscription("s", null);
        long paid = row("GPA.1").paymentDateMs;
        patron("p", PID, PlayStates.ACTIVE, "GPA.2", now + 455 * DAY).linkedPurchaseToken = "s";
        assertEquals(PlayClassification.RENEWAL, service.syncSubscription("p", null));
        return paid;
    }

    public void testTheLevelIsThatOfGooglesProduct() throws Exception {
        patron("p", PID, PlayStates.ACTIVE, "GPA.1", now + 365 * DAY);
        assertEquals(PlayClassification.NEW, service.syncFromClient("yearly_subscription", "p", PID));
        assertEquals(SubscriptionTier.PATRON.level, row("GPA.1").level);
        assertEquals(Arrays.asList("tier2_yearly"), api.acknowledgedProducts);
        assertEquals(Boolean.TRUE, android("p").willRenew);
    }

    public void testMoveUpOldTokenExpiresAfterwards() throws Exception {
        long paid = moveUp();
        subscription("s", PID, PlayStates.EXPIRED, "GPA.1", now - 1000);
        assertEquals(PlayClassification.INACTIVE, service.syncSubscription("s", null));
        assertEquals(paid, row("GPA.1").paymentDateMs);
        assertEquals(PlayProducts.YEARLY_LEVEL, row("GPA.1").level);
        assertEquals(PlayStates.SUPERSEDED, android("s").state);
        assertEquals(SubscriptionTier.PATRON.level, level());
    }

    public void testMoveUpOldTokenAnswersFirst() throws Exception {
        subscription("s", PID, PlayStates.ACTIVE, "GPA.1", now + 180 * DAY);
        service.syncSubscription("s", null);
        long paid = row("GPA.1").paymentDateMs;
        subscription("s", PID, PlayStates.EXPIRED, "GPA.1", now - 1000).replaced = true;
        assertEquals(PlayClassification.INACTIVE, service.syncSubscription("s", null));
        assertEquals(paid, row("GPA.1").paymentDateMs);
        assertEquals(PlayStates.SUPERSEDED, android("s").state);
    }

    public void testMovingUpSendsItsOwnMessageOnce() throws Exception {
        moveUp();
        service.syncSubscription("p", null);
        assertEquals(Arrays.asList(PID + ":yearly_subscription:NEW", PID + ":tier2_yearly:MOVED_UP"), players.grants);
    }

    public void testMovingUpIsSeenWhenTheOldTokenAnsweredFirst() throws Exception {
        subscription("s", PID, PlayStates.ACTIVE, "GPA.1", now + 180 * DAY);
        service.syncSubscription("s", null);
        subscription("s", PID, PlayStates.EXPIRED, "GPA.1", now - 1000).replaced = true;
        service.syncSubscription("s", null);
        patron("p", PID, PlayStates.ACTIVE, "GPA.2", now + 455 * DAY).linkedPurchaseToken = "s";
        assertEquals(PlayClassification.RENEWAL, service.syncSubscription("p", null));
        assertEquals(PID + ":tier2_yearly:MOVED_UP", players.grants.get(1));
    }

    /** the token keeps naming the Supporter token it replaced, also when Patron renews a year later */
    public void testThePatronRenewalIsNotAnotherMoveUp() throws Exception {
        moveUp();
        now += 455 * DAY;
        patron("p", PID, PlayStates.ACTIVE, "GPA.3", now + 365 * DAY).linkedPurchaseToken = "s";
        assertEquals(PlayClassification.RENEWAL, service.syncSubscription("p", null));
        assertEquals(PID + ":tier2_yearly:RENEWAL", players.grants.get(2));
    }

    public void testPatronAfterSupporterRanOutIsNotAMoveUp() throws Exception {
        subscription("s", PID, PlayStates.ACTIVE, "GPA.1", now + 180 * DAY);
        service.syncSubscription("s", null);
        now += 181 * DAY;
        patron("p", PID, PlayStates.ACTIVE, "GPA.2", now + 365 * DAY).linkedPurchaseToken = "s";
        service.syncSubscription("p", null);
        assertEquals(PID + ":tier2_yearly:RENEWAL", players.grants.get(1));
    }

    public void testReplacingAnotherPlayersSupporterIsNotAMoveUp() throws Exception {
        subscription("s", OTHER_PID, PlayStates.ACTIVE, "GPA.1", now + 180 * DAY);
        service.syncSubscription("s", null);
        patron("p", PID, PlayStates.ACTIVE, "GPA.2", now + 365 * DAY).linkedPurchaseToken = "s";
        assertEquals(PlayClassification.NEW, service.syncSubscription("p", null));
        assertEquals(PID + ":tier2_yearly:NEW", players.grants.get(1));
    }

    public void testTwoLiveSubscriptionsAlertOncePerOrder() throws Exception {
        patron("p", PID, PlayStates.ACTIVE, "GPA.2", now + 365 * DAY);
        service.syncSubscription("p", null);
        subscription("s", PID, PlayStates.ACTIVE, "GPA.9", now + 364 * DAY); // no linked token
        service.syncSubscription("s", null);
        service.syncSubscription("s", null);
        assertEquals(1, players.alerts.size());
        String alert = players.alerts.get(0);
        assertTrue(alert, alert.contains("pid " + PID) && alert.contains("tier2_yearly")
                && alert.contains("yearly_subscription"));
    }

    public void testFailingDoubleSubscriptionAlertDoesNotFailThePurchase() throws Exception {
        players.alertFails = true;
        patron("p", PID, PlayStates.ACTIVE, "GPA.2", now + 365 * DAY);
        assertEquals(PlayClassification.NEW, service.syncSubscription("p", Long.valueOf(PID)));
        subscription("s", PID, PlayStates.ACTIVE, "GPA.9", now + 364 * DAY);
        assertEquals(PlayClassification.NEW, service.syncSubscription("s", Long.valueOf(PID)));
        assertTrue(android("s").acknowledged);
    }

    public void testFailingLiveReadDoesNotFailThePurchase() throws Exception {
        purchases.liveFails = true;
        patron("p", PID, PlayStates.ACTIVE, "GPA.2", now + 365 * DAY);
        assertEquals(PlayClassification.NEW, service.syncSubscription("p", Long.valueOf(PID)));
        assertTrue(android("p").acknowledged);
    }

    public void testMovingUpOrACancelledPlanIsNoDoubleSubscription() throws Exception {
        moveUp();
        subscription("c", PID, PlayStates.CANCELED, "GPA.7", now + 20 * DAY);
        service.syncSubscription("c", null);
        assertEquals(players.alerts.toString(), 0, players.alerts.size());
    }

    public void testRefundedPatronFallsBackToSupporter() throws Exception {
        moveUp();
        Long supporterEnd = SubscriberRule.impliedExpiryMs(row("GPA.1").level, row("GPA.1").paymentDateMs);
        service.revoke("GPA.2");
        assertEquals(0, row("GPA.2").level);
        assertEquals(supporterEnd, expiration(PID));
        assertEquals(PlayProducts.YEARLY_LEVEL, level());
        assertEquals("the token is still followed", PlayStates.ACTIVE, android("p").state);
    }

    public void testAPendingReplacementFreezesNothing() throws Exception {
        subscription("s", PID, PlayStates.ACTIVE, "GPA.1", now + 180 * DAY);
        service.syncSubscription("s", null);
        PlaySubscription p = patron("p", PID, PlayStates.PENDING, null, now + 365 * DAY);
        p.expiryTimeMs = null;
        p.linkedPurchaseToken = "s";
        service.syncSubscription("p", null);
        assertEquals(PlayStates.ACTIVE, android("s").state);
    }

    public void testPlannedMoveDownWithTheSameOrderId() throws Exception {
        plannedMoveDown("GPA.1", PlayClassification.KNOWN);
    }

    public void testPlannedMoveDownWithANewOrderId() throws Exception {
        plannedMoveDown("GPA.1b", PlayClassification.RENEWAL);
    }

    public void testPlannedMoveDownWithoutAnOrderId() throws Exception {
        plannedMoveDown(null, PlayClassification.KNOWN);
    }

    private void plannedMoveDown(String orderId, PlayClassification first) throws Exception {
        patron("p1", PID, PlayStates.ACTIVE, "GPA.1", now + 200 * DAY);
        service.syncSubscription("p1", null);
        PlaySubscription s = patron("p2", PID, PlayStates.ACTIVE, orderId, now + 200 * DAY);
        s.linkedPurchaseToken = "p1";
        s.renewsAs = "yearly_subscription";
        assertEquals(first, service.syncSubscription("p2", Long.valueOf(PID)));
        assertTrue("acknowledged at once, or Google refunds", android("p2").acknowledged);
        assertEquals("yearly_subscription", android("p2").renewalProductId);

        patron("p1", PID, PlayStates.EXPIRED, "GPA.1", now - 1000);
        service.syncSubscription("p1", null);
        assertTrue(expiration(PID).longValue() >= now + 200 * DAY);
        assertEquals(SubscriptionTier.PATRON.level, level());

        // the renewal
        now += 200 * DAY;
        s.productId = "yearly_subscription";
        s.latestSuccessfulOrderId = "GPA.3";
        s.renewsAs = null;
        s.expiryTimeMs = Long.valueOf(now + 365 * DAY);
        assertEquals(PlayClassification.RENEWAL, service.syncSubscription("p2", null));
        assertEquals(PlayProducts.YEARLY_LEVEL, row("GPA.3").level);
        now += 3 * DAY;
        assertEquals(PlayProducts.YEARLY_LEVEL, level());
        for (String grant : players.grants) {
            assertTrue(grant, !grant.endsWith("MOVED_UP"));
        }
    }

    /** "Stay on Patron" after a planned move down: a third token, and none but the first names the order */
    public void testUndoneMoveDownWithoutOrderIdsIsAcknowledged() throws Exception {
        patron("p1", PID, PlayStates.ACTIVE, "GPA.1", now + 200 * DAY);
        service.syncSubscription("p1", null);
        patron("p2", PID, PlayStates.ACTIVE, null, now + 200 * DAY).linkedPurchaseToken = "p1";
        service.syncSubscription("p2", null);
        patron("p3", PID, PlayStates.ACTIVE, null, now + 200 * DAY).linkedPurchaseToken = "p2";
        assertEquals(PlayClassification.KNOWN, service.syncSubscription("p3", null));
        assertTrue(android("p3").acknowledged);
        assertEquals(1, subscribers.rows.size());
    }

    public void testAMissingOrderIdIsNotTakenFromAnotherProductOrPlayer() throws Exception {
        subscription("s", PID, PlayStates.ACTIVE, "GPA.1", now + 180 * DAY);
        service.syncSubscription("s", null);
        patron("p", PID, PlayStates.ACTIVE, null, now + 365 * DAY).linkedPurchaseToken = "s";
        assertEquals(PlayClassification.INACTIVE, service.syncSubscription("p", null));
        subscription("o", OTHER_PID, PlayStates.ACTIVE, null, now + 365 * DAY).linkedPurchaseToken = "s";
        assertEquals(PlayClassification.INACTIVE, service.syncSubscription("o", null));
        assertEquals(PlayStates.ACTIVE, android("s").state);
        assertEquals(1, api.acknowledged.size());
    }

    public void testAHoldWithoutAnOrderIdEndsTheOrderTakenFromTheLinkedRow() throws Exception {
        lapseWithoutAnOrderId(PlayStates.ON_HOLD);
    }

    public void testAnExpiryWithoutAnOrderIdEndsTheOrderTakenFromTheLinkedRow() throws Exception {
        lapseWithoutAnOrderId(PlayStates.EXPIRED);
    }

    private void lapseWithoutAnOrderId(String state) throws Exception {
        patron("p1", PID, PlayStates.ACTIVE, "GPA.1", now + 200 * DAY);
        service.syncSubscription("p1", null);
        PlaySubscription s = patron("p2", PID, PlayStates.ACTIVE, null, now + 200 * DAY);
        s.linkedPurchaseToken = "p1";
        assertEquals(PlayClassification.KNOWN, service.syncSubscription("p2", null));
        assertEquals(SubscriptionTier.PATRON.level, level());
        s.subscriptionState = state;
        s.expiryTimeMs = Long.valueOf(now - 3 * DAY);
        service.syncSubscription("p2", null);
        assertEquals(0, level());
    }

    /** after the planned move down the linked row is of another tier, so only the token's own row knows the order */
    public void testACancelledPlanWithoutAnOrderIdKeepsItsOwnOrder() throws Exception {
        patron("p1", PID, PlayStates.ACTIVE, "GPA.1", now + 200 * DAY);
        service.syncSubscription("p1", null);
        PlaySubscription s = subscription("s", PID, PlayStates.ACTIVE, "GPA.3", now + 365 * DAY);
        s.linkedPurchaseToken = "p1";
        service.syncSubscription("s", null);
        s.subscriptionState = PlayStates.CANCELED;
        s.latestSuccessfulOrderId = null;
        assertEquals(PlayClassification.KNOWN, service.syncSubscription("s", null));
        assertEquals("GPA.3", android("s").latestSuccessfulOrderId);
    }

    public void testPatronHoldEndsAccessAndRecoveryBringsItBack() throws Exception {
        PlaySubscription s = patron("p", PID, PlayStates.ACTIVE, "GPA.1", now + 200 * DAY);
        service.syncSubscription("p", null);
        s.subscriptionState = PlayStates.ON_HOLD;
        s.expiryTimeMs = Long.valueOf(now - 3 * DAY);
        service.syncSubscription("p", null);
        assertEquals(0, level());
        s.subscriptionState = PlayStates.ACTIVE;
        s.expiryTimeMs = Long.valueOf(now + 360 * DAY);
        service.syncSubscription("p", null);
        assertEquals(SubscriptionTier.PATRON.level, level());
    }
}
