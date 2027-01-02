package org.pente.subscriptions.play.test;

import java.util.Arrays;
import java.util.List;

import junit.framework.TestCase;

import com.google.api.services.androidpublisher.model.AutoRenewingPlan;
import com.google.api.services.androidpublisher.model.CanceledStateContext;
import com.google.api.services.androidpublisher.model.DeferredItemReplacement;
import com.google.api.services.androidpublisher.model.ExternalAccountIdentifiers;
import com.google.api.services.androidpublisher.model.OutOfAppPurchaseContext;
import com.google.api.services.androidpublisher.model.ProductPurchase;
import com.google.api.services.androidpublisher.model.ReplacementCancellation;
import com.google.api.services.androidpublisher.model.SubscriptionPurchaseLineItem;
import com.google.api.services.androidpublisher.model.SubscriptionPurchaseV2;
import com.google.api.services.androidpublisher.model.TokenPagination;
import com.google.api.services.androidpublisher.model.VoidedPurchase;
import com.google.api.services.androidpublisher.model.VoidedPurchasesListResponse;

import org.pente.subscriptions.play.GooglePlayApiMapping;
import org.pente.subscriptions.play.PlayProduct;
import org.pente.subscriptions.play.PlaySubscription;
import org.pente.subscriptions.play.VoidedPage;

/**
 * Mapping from androidpublisher v3 model objects to the PlayApi DTOs: latestSuccessfulOrderId
 * (not the removed latestOrderId), expiredPurchaseToken, RFC 3339 expiry, not-found statuses.
 *
 * Run: ant test-play-billing
 */
public class GooglePlayApiMappingTest extends TestCase {

    public GooglePlayApiMappingTest(String name) {
        super(name);
    }

    public void testSubscriptionMapping() {
        SubscriptionPurchaseV2 v2 = new SubscriptionPurchaseV2()
                .setSubscriptionState("SUBSCRIPTION_STATE_ACTIVE")
                .setAcknowledgementState("ACKNOWLEDGEMENT_STATE_PENDING")
                .setLinkedPurchaseToken("old-token")
                .setExternalAccountIdentifiers(new ExternalAccountIdentifiers().setObfuscatedExternalAccountId("42.abc"))
                .setOutOfAppPurchaseContext(new OutOfAppPurchaseContext().setExpiredPurchaseToken("expired-token"))
                .setLineItems(Arrays.asList(
                        new SubscriptionPurchaseLineItem().setProductId("other_product").setLatestSuccessfulOrderId("GPA.x"),
                        new SubscriptionPurchaseLineItem().setProductId("yearly_subscription")
                                .setExpiryTime("2027-10-11T09:30:00.123Z")
                                .setLatestSuccessfulOrderId("GPA.3345-1234-5678-12345..0")));
        PlaySubscription s = GooglePlayApiMapping.toSubscription(v2);
        assertEquals("SUBSCRIPTION_STATE_ACTIVE", s.subscriptionState);
        assertEquals("ACKNOWLEDGEMENT_STATE_PENDING", s.acknowledgementState);
        assertEquals("old-token", s.linkedPurchaseToken);
        assertEquals("42.abc", s.obfuscatedAccountId);
        assertEquals("expired-token", s.expiredPurchaseToken);
        assertEquals("yearly_subscription", s.productId);
        assertEquals("GPA.3345-1234-5678-12345..0", s.latestSuccessfulOrderId);
        assertEquals(Long.valueOf(1823247000123L), s.expiryTimeMs);
    }

    public void testSparseSubscription() {
        PlaySubscription s = GooglePlayApiMapping.toSubscription(new SubscriptionPurchaseV2()
                .setSubscriptionState("SUBSCRIPTION_STATE_PENDING"));
        assertNull(s.productId);
        assertNull(s.expiryTimeMs);
        assertNull(s.obfuscatedAccountId);
        assertNull(s.expiredPurchaseToken);
    }

    public void testPlannedMoveDownReadsTheOwnedItem() {
        SubscriptionPurchaseLineItem next = item("yearly_subscription", null, null);
        SubscriptionPurchaseLineItem owned = item("tier2_yearly", "GPA.1", "2027-10-11T09:30:00Z")
                .setAutoRenewingPlan(new AutoRenewingPlan())
                .setDeferredItemReplacement(new DeferredItemReplacement().setProductId("yearly_subscription"));
        for (List<SubscriptionPurchaseLineItem> items : Arrays.asList(Arrays.asList(next, owned), Arrays.asList(owned, next))) {
            PlaySubscription s = map("SUBSCRIPTION_STATE_ACTIVE", items);
            assertEquals("tier2_yearly", s.productId);
            assertEquals("GPA.1", s.latestSuccessfulOrderId);
            assertEquals("yearly_subscription", s.renewsAs);
            assertEquals(Boolean.TRUE, s.willRenew);
        }
    }

    public void testAfterThePlannedMoveTheNewItemIsOwned() {
        PlaySubscription s = map("SUBSCRIPTION_STATE_ACTIVE", Arrays.asList(
                item("tier2_yearly", "GPA.1", "2027-10-11T09:30:00Z"),
                item("yearly_subscription", "GPA.2", "2028-10-11T09:30:00Z")
                        .setAutoRenewingPlan(new AutoRenewingPlan().setAutoRenewEnabled(Boolean.TRUE))));
        assertEquals("yearly_subscription", s.productId);
        assertEquals("GPA.2", s.latestSuccessfulOrderId);
        assertNull(s.renewsAs);
        assertEquals(Boolean.TRUE, s.willRenew);
    }

    public void testRenewalIsKnownOnlyWhenGoogleSaysSo() {
        SubscriptionPurchaseLineItem bare = item("tier2_yearly", "GPA.1", "2027-10-11T09:30:00Z");
        assertNull(map("SUBSCRIPTION_STATE_ACTIVE", Arrays.asList(bare)).willRenew);
        assertEquals(Boolean.FALSE, map("SUBSCRIPTION_STATE_CANCELED", Arrays.asList(bare)).willRenew);
        bare.setDeferredItemReplacement(new DeferredItemReplacement().setProductId("yearly_subscription"));
        PlaySubscription cancelled = map("SUBSCRIPTION_STATE_CANCELED", Arrays.asList(bare));
        assertEquals(Boolean.FALSE, cancelled.willRenew);
        assertNull(cancelled.renewsAs);
    }

    /** the API leaves autoRenewEnabled out when it is false */
    public void testAnAutoRenewingPlanWithoutTheFlagWillNotRenew() {
        SubscriptionPurchaseLineItem off = item("tier2_yearly", "GPA.1", "2027-10-11T09:30:00Z")
                .setAutoRenewingPlan(new AutoRenewingPlan());
        assertEquals(Boolean.FALSE, map("SUBSCRIPTION_STATE_ACTIVE", Arrays.asList(off)).willRenew);
    }

    public void testReplacedAndPending() {
        SubscriptionPurchaseV2 v2 = new SubscriptionPurchaseV2().setSubscriptionState("SUBSCRIPTION_STATE_EXPIRED")
                .setCanceledStateContext(new CanceledStateContext().setReplacementCancellation(new ReplacementCancellation()))
                .setLineItems(Arrays.asList(item("yearly_subscription", "GPA.1", "2027-10-11T09:30:00Z")));
        assertTrue(GooglePlayApiMapping.toSubscription(v2).replaced);
        PlaySubscription pending = map("SUBSCRIPTION_STATE_PENDING", Arrays.asList(item("tier2_yearly", null, null)));
        assertEquals("tier2_yearly", pending.productId);
        assertNull(pending.latestSuccessfulOrderId);
        assertTrue(!pending.replaced);
    }

    public void testWithoutAnOwnedItemTheLatestExpiryThenTheFirstItemIsRead() {
        assertEquals("tier2_yearly", map("SUBSCRIPTION_STATE_ACTIVE", Arrays.asList(
                item("other_product", "GPA.1", "yesterday"),
                item("yearly_subscription", null, "2027-10-11T09:30:00Z"),
                item("tier2_yearly", null, "2028-10-11T09:30:00Z"))).productId);
        assertEquals("tier2_yearly", map("SUBSCRIPTION_STATE_PENDING", Arrays.asList(
                item("tier2_yearly", null, null), item("yearly_subscription", null, null))).productId);
    }

    public void testAnItemWithoutAnOrderNeverWinsFromThePaidItem() {
        SubscriptionPurchaseLineItem owned = item("tier2_yearly", "GPA.1", "2027-10-11T09:30:00Z");
        SubscriptionPurchaseLineItem unpaid = item("yearly_subscription", null, "2028-10-11T09:30:00Z");
        for (List<SubscriptionPurchaseLineItem> items : Arrays.asList(Arrays.asList(unpaid, owned), Arrays.asList(owned, unpaid))) {
            PlaySubscription s = map("SUBSCRIPTION_STATE_ACTIVE", items);
            assertEquals("tier2_yearly", s.productId);
            assertEquals("GPA.1", s.latestSuccessfulOrderId);
        }
    }

    public void testAReplacementByTheOwnedProductIsNoChange() {
        PlaySubscription s = map("SUBSCRIPTION_STATE_ACTIVE", Arrays.asList(
                item("tier2_yearly", "GPA.1", "2027-10-11T09:30:00Z")
                        .setDeferredItemReplacement(new DeferredItemReplacement().setProductId("tier2_yearly"))));
        assertEquals(Boolean.TRUE, s.willRenew);
        assertNull(s.renewsAs);
    }

    private static SubscriptionPurchaseLineItem item(String product, String order, String expiry) {
        return new SubscriptionPurchaseLineItem().setProductId(product).setLatestSuccessfulOrderId(order).setExpiryTime(expiry);
    }

    private static PlaySubscription map(String state, List<SubscriptionPurchaseLineItem> items) {
        return GooglePlayApiMapping.toSubscription(new SubscriptionPurchaseV2().setSubscriptionState(state).setLineItems(items));
    }

    public void testParseTime() {
        assertEquals(Long.valueOf(0L), GooglePlayApiMapping.parseTime("1970-01-01T00:00:00Z"));
        assertEquals(Long.valueOf(1000L), GooglePlayApiMapping.parseTime("1970-01-01T01:00:01+01:00"));
        assertNull(GooglePlayApiMapping.parseTime(null));
        assertNull(GooglePlayApiMapping.parseTime("yesterday"));
    }

    public void testProductMapping() {
        ProductPurchase p = new ProductPurchase()
                .setProductId("month_pass")
                .setPurchaseState(Integer.valueOf(0))
                .setQuantity(Integer.valueOf(1))
                .setConsumptionState(Integer.valueOf(0))
                .setAcknowledgementState(Integer.valueOf(0))
                .setOrderId("GPA.7")
                .setObfuscatedExternalAccountId("42.abc");
        PlayProduct r = GooglePlayApiMapping.toProduct(p);
        assertEquals("month_pass", r.productId);
        assertEquals(Integer.valueOf(0), r.purchaseState);
        assertEquals(Integer.valueOf(1), r.quantity);
        assertEquals(Integer.valueOf(0), r.consumptionState);
        assertEquals(Integer.valueOf(0), r.acknowledgementState);
        assertEquals("GPA.7", r.orderId);
        assertEquals("42.abc", r.obfuscatedAccountId);
    }

    public void testVoidedMapping() {
        VoidedPurchasesListResponse response = new VoidedPurchasesListResponse()
                .setVoidedPurchases(Arrays.asList(new VoidedPurchase().setOrderId("GPA.1"),
                        new VoidedPurchase().setPurchaseToken("no-order"), new VoidedPurchase().setOrderId("GPA.2")))
                .setTokenPagination(new TokenPagination().setNextPageToken("next"));
        VoidedPage page = GooglePlayApiMapping.toVoidedPage(response);
        assertEquals(Arrays.asList("GPA.1", "GPA.2"), page.orderIds);
        assertEquals("next", page.nextPageToken);
        VoidedPage empty = GooglePlayApiMapping.toVoidedPage(new VoidedPurchasesListResponse());
        assertEquals(0, empty.orderIds.size());
        assertNull(empty.nextPageToken);
    }

    public void testNotFoundStatuses() {
        assertTrue(GooglePlayApiMapping.isNotFound(400));
        assertTrue(GooglePlayApiMapping.isNotFound(404));
        assertTrue(GooglePlayApiMapping.isNotFound(410));
        assertTrue(!GooglePlayApiMapping.isNotFound(401));
        assertTrue(!GooglePlayApiMapping.isNotFound(403));
        assertTrue(!GooglePlayApiMapping.isNotFound(500));
        assertTrue(!GooglePlayApiMapping.isNotFound(503));
    }
}
