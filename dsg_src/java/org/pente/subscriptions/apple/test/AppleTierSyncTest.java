package org.pente.subscriptions.apple.test;

import java.util.Arrays;

import org.pente.subscriptions.apple.AppleEnvironment;
import org.pente.subscriptions.apple.AppleSubscriptionStatus;
import org.pente.subscriptions.apple.AppleTransaction;
import org.pente.subscriptions.play.PlayClassification;
import org.pente.subscriptions.play.PlayProducts;
import org.pente.subscriptions.play.SubscriberRow;
import org.pente.subscriptions.play.SubscriberRule;
import org.pente.subscriptions.play.SubscriptionTier;

/**
 * syncSubscription across the tiers (spec 2027-01-02): moving up ends the Supporter time it replaced, also on
 * another account, a planned move down is only recorded, and the renewal after it grants the lower tier.
 *
 * Run: ant test-apple-billing
 */
public class AppleTierSyncTest extends AppleServiceTestCase {

    private static final String T2 = "2000000100000002";
    private static final String T3 = "2000000100000003";

    public AppleTierSyncTest(String name) {
        super(name);
    }

    private PlayClassification sync() throws Exception {
        return service.syncSubscription(OTID, AppleEnvironment.PRODUCTION, null);
    }

    /** the Supporter year of PID, 180 days left, as Apple shows it once a move up replaced it */
    private AppleTransaction replacedSupporter() {
        AppleTransaction old = yearly(OTID, Long.valueOf(PID), now + 180 * DAY);
        old.upgraded = true;
        return old;
    }

    /** Apple's answers after newPid bought Patron just now, on top of that Supporter year */
    private AppleTransaction upgradeAnswer(long newPid) {
        AppleTransaction t2 = patron(T2, Long.valueOf(newPid), now + 365 * DAY);
        api.histories.put(OTID, Arrays.asList(replacedSupporter(), t2));
        status(1, t2, null);
        return t2;
    }

    private AppleTransaction moveUp(long newPid) throws Exception {
        status(1, yearly(OTID, Long.valueOf(PID), now + 180 * DAY), null);
        sync();
        return upgradeAnswer(newPid);
    }

    private void shortened(long pid) {
        Long end = expiration(pid);
        assertTrue("access until " + end, end.longValue() <= now + 2 * DAY);
    }

    private long impliedEnd(String transactionId) {
        return SubscriberRule.impliedExpiryMs(row(transactionId).level, row(transactionId).paymentDateMs).longValue();
    }

    public void testMoveUpGrantsPatronAndShortensSupporter() throws Exception {
        moveUp(PID);
        assertEquals(PlayClassification.RENEWAL, sync());
        assertEquals(SubscriptionTier.PATRON.level, row(T2).level);
        assertEquals("shortened, not zeroed", PlayProducts.YEARLY_LEVEL, row(OTID).level);
        assertTrue(impliedEnd(OTID) <= now + 2 * DAY);
        assertEquals(Arrays.asList(PID + ":1YRNOADSORLIMITS:NEW", PID + ":tier2_yearly:MOVED_UP"), players.grants);
        long paid = row(OTID).paymentDateMs;
        assertEquals(PlayClassification.KNOWN, sync());
        assertEquals(paid, row(OTID).paymentDateMs);
    }

    public void testMoveUpFromAnotherAccountShortensThatAccountsRow() throws Exception {
        moveUp(OTHER_PID);
        sync();
        assertEquals(OTHER_PID, row(T2).pid);
        shortened(PID);
    }

    /** OTHER_PID never had a lower tier: the Supporter year the upgrade replaced was PID's */
    public void testOnlyTheHolderOfTheLowerTierIsToldOfAMoveUp() throws Exception {
        moveUp(OTHER_PID);
        assertEquals(PlayClassification.RENEWAL, sync());
        assertEquals(Arrays.asList(PID + ":1YRNOADSORLIMITS:NEW", OTHER_PID + ":tier2_yearly:RENEWAL"), players.grants);
    }

    public void testOnlyTheHolderIsToldWithoutTheHistory() throws Exception {
        moveUp(OTHER_PID);
        api.failHistory = 1;
        assertEquals(PlayClassification.RENEWAL, sync());
        assertEquals(OTHER_PID + ":tier2_yearly:RENEWAL", players.grants.get(1));
    }

    public void testOnlyTheHolderIsToldWithoutAnAppleRow() throws Exception {
        subscribers.insert(new SubscriberRow(PID, OTID, PlayProducts.YEARLY_LEVEL,
                now + 180 * DAY - PlayProducts.PAYMENTDATE_OFFSET_MS));
        upgradeAnswer(OTHER_PID);
        assertEquals(PlayClassification.RENEWAL, sync());
        assertEquals(Arrays.asList(OTHER_PID + ":tier2_yearly:RENEWAL"), players.grants);
    }

    public void testMoveUpFromAnUnknownRowIsStillAMoveUp() throws Exception {
        upgradeAnswer(PID);
        assertEquals(PlayClassification.RENEWAL, sync());
        assertEquals(Arrays.asList(PID + ":tier2_yearly:MOVED_UP"), players.grants);
    }

    public void testFailedHistoryHealsAtTheNextSync() throws Exception {
        moveUp(OTHER_PID);
        api.failHistory = 1;
        assertEquals(PlayClassification.RENEWAL, sync());
        assertEquals(SubscriptionTier.PATRON.level, row(T2).level);
        assertTrue(expiration(PID).longValue() > now + 170 * DAY);
        sync();
        shortened(PID);
    }

    public void testLegacyPlayerWithoutAnAppleRow() throws Exception {
        subscribers.insert(new SubscriberRow(PID, OTID, PlayProducts.YEARLY_LEVEL,
                now + 180 * DAY - PlayProducts.PAYMENTDATE_OFFSET_MS));
        upgradeAnswer(PID);
        sync();
        assertTrue(impliedEnd(OTID) <= now + 2 * DAY);
        assertEquals(Arrays.asList(PID + ":tier2_yearly:MOVED_UP"), players.grants);
    }

    /** every later answer still lists the replaced Supporter year */
    public void testThePatronRenewalIsNotAnotherMoveUp() throws Exception {
        AppleTransaction t2 = moveUp(PID);
        sync();
        AppleTransaction old = replacedSupporter();
        now += 364 * DAY;
        AppleTransaction t3 = patron(T3, Long.valueOf(PID), now + 366 * DAY);
        t3.purchaseDateMs = t2.expiresDateMs;
        api.histories.put(OTID, Arrays.asList(t3, t2, old));
        status(1, t3, null);
        assertEquals(PlayClassification.RENEWAL, sync());
        assertEquals(SubscriptionTier.PATRON.level, row(T3).level);
        assertEquals(PID + ":tier2_yearly:RENEWAL", players.grants.get(2));
    }

    public void testPatronAfterSupporterRanOutIsNotAMoveUp() throws Exception {
        AppleTransaction old = yearly(OTID, Long.valueOf(PID), now + 180 * DAY);
        status(1, old, null);
        sync();
        now += 181 * DAY;
        AppleTransaction t2 = patron(T2, Long.valueOf(PID), now + 365 * DAY);
        api.histories.put(OTID, Arrays.asList(old, t2));
        status(1, t2, null);
        assertEquals(PlayClassification.RENEWAL, sync());
        assertEquals(PID + ":tier2_yearly:RENEWAL", players.grants.get(1));
    }

    public void testReplacedTimeEndsWhereTheNextTransactionOfTheChainStarts() throws Exception {
        AppleTransaction t2 = moveUp(PID);
        long upgradedAt = now;
        AppleTransaction old = replacedSupporter();
        now += 60 * DAY;
        AppleTransaction t3 = patron(T3, Long.valueOf(PID), now + 365 * DAY);
        AppleTransaction otherChain = patron("2000000900000009", Long.valueOf(PID), upgradedAt + 360 * DAY);
        otherChain.originalTransactionId = "2000000900000009";
        api.histories.put(OTID, Arrays.asList(t3, t2, otherChain, old));
        status(1, t3, null);
        sync();
        assertEquals(upgradedAt - YEAR_OFFSET, row(OTID).paymentDateMs);
    }

    public void testAnUpgradedTransactionWithoutASuccessorIsLeft() throws Exception {
        moveUp(PID);
        api.histories.put(OTID, Arrays.asList(replacedSupporter()));
        long paid = row(OTID).paymentDateMs;
        sync();
        assertEquals(paid, row(OTID).paymentDateMs);
    }

    public void testRefundedPatronLeavesNothing() throws Exception {
        AppleTransaction t2 = moveUp(PID);
        t2.revocationDateMs = Long.valueOf(now);
        status(5, t2, null); // the first message we ever get about T2
        sync();
        assertEquals(0, row(T2).level);
        shortened(PID);
    }

    public void testReversedRefundNeverRestoresAnUpgradedTransaction() throws Exception {
        moveUp(PID);
        sync();
        subscribers.setLevelZero(OTID);
        api.transactions.put(OTID, replacedSupporter());
        service.refreshRefundState(OTID, AppleEnvironment.PRODUCTION);
        assertEquals(0, row(OTID).level);
    }

    public void testALateSupporterTransactionDoesNotTakePatronFromAnotherAccount() throws Exception {
        moveUp(OTHER_PID);
        AppleTransaction old = replacedSupporter();
        api.transactions.put(OTID, old);
        verifier.transactions.put("jws-old", old);
        assertEquals(PlayClassification.SHARED, service.purchase("jws-old", PID));
        assertEquals(OTHER_PID, row(T2).pid);
        assertEquals(OTHER_PID, apple(OTID).pid);
        assertEquals(1, subscribers.rowsOf(PID).size());
        shortened(PID);
    }

    public void testPlannedMoveDownUndoAndRenewal() throws Exception {
        AppleTransaction t2 = patron(OTID, Long.valueOf(PID), now + 200 * DAY);
        AppleSubscriptionStatus s = status(1, t2, null);
        s.renewal.autoRenewProductId = "1YRNOADSORLIMITS";
        sync();
        assertEquals("1YRNOADSORLIMITS", apple(OTID).renewalProductId);
        assertEquals(Boolean.TRUE, apple(OTID).willRenew);
        assertEquals(SubscriptionTier.PATRON.level, row(OTID).level);
        s.renewal.autoRenewProductId = "tier2_yearly"; // undone
        sync();
        assertNull(apple(OTID).renewalProductId);
        s.renewal.autoRenewProductId = "1YRNOADSORLIMITS";
        s.renewal.willRenew = Boolean.FALSE;
        sync();
        assertEquals(Boolean.FALSE, apple(OTID).willRenew);
        assertNull("nothing follows a cancelled subscription", apple(OTID).renewalProductId);
        now += 200 * DAY;
        status(1, yearly(T2, Long.valueOf(PID), now + 365 * DAY), null);
        assertEquals(PlayClassification.RENEWAL, sync());
        assertEquals(PlayProducts.YEARLY_LEVEL, row(T2).level);
        assertEquals(PID + ":1YRNOADSORLIMITS:RENEWAL", players.grants.get(1));
    }

    public void testStatusWithoutRenewalInfo() throws Exception {
        AppleSubscriptionStatus s = status(1, patron(OTID, Long.valueOf(PID), now + 200 * DAY), null);
        s.renewal.autoRenewProductId = "1YRNOADSORLIMITS";
        sync();
        s.renewal = null;
        assertEquals(PlayClassification.KNOWN, sync());
        assertNull(apple(OTID).willRenew);
        assertNull(apple(OTID).renewalProductId);
    }
}
