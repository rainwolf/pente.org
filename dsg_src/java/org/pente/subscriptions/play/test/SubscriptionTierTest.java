package org.pente.subscriptions.play.test;

import java.util.Arrays;

import junit.framework.TestCase;

import org.pente.subscriptions.play.PlayProducts;
import org.pente.subscriptions.play.SubscriptionTier;

/**
 * The subscription tiers, their product ids per store and their level bits (spec 2027-01-02).
 *
 * Run: ant test-play-billing
 */
public class SubscriptionTierTest extends TestCase {

    public SubscriptionTierTest(String name) {
        super(name);
    }

    public void testTiersInOrder() {
        assertEquals(1, SubscriptionTier.SUPPORTER.rank);
        assertEquals(2, SubscriptionTier.PATRON.rank);
        assertEquals("Supporter", SubscriptionTier.SUPPORTER.title);
        assertEquals("Patron", SubscriptionTier.PATRON.title);
        assertEquals(PlayProducts.YEARLY_LEVEL, SubscriptionTier.SUPPORTER.level);
        assertEquals(512, SubscriptionTier.PATRON.level & ~SubscriptionTier.SUPPORTER.level);
        assertEquals(SubscriptionTier.SUPPORTER.level, SubscriptionTier.PATRON.level & SubscriptionTier.SUPPORTER.level);
        int before = 0;
        for (SubscriptionTier t : SubscriptionTier.values()) {
            assertTrue(t.rank > before);
            before = t.rank;
        }
    }

    public void testIdsPerStore() {
        assertEquals(Arrays.asList("yearly_subscription", "tier2_yearly"), SubscriptionTier.playProductIds());
        assertEquals(Arrays.asList("1YRNOADSORLIMITS", "tier2_yearly"), SubscriptionTier.appleProductIds());
        assertEquals(SubscriptionTier.PATRON, SubscriptionTier.ofPlay("tier2_yearly"));
        assertEquals(SubscriptionTier.PATRON, SubscriptionTier.ofApple("tier2_yearly"));
        assertNull(SubscriptionTier.ofPlay("1YRNOADSORLIMITS"));
        assertNull(SubscriptionTier.ofApple("yearly_subscription"));
        assertNull(SubscriptionTier.ofPlay(null));
        assertNull(SubscriptionTier.ofApple(null));
        assertNull(SubscriptionTier.ofApple("TIER2_YEARLY"));
        assertEquals("?, ?", SubscriptionTier.marks(2));
    }

    public void testPlayProductsFollowTheList() {
        assertTrue(PlayProducts.isSubscription("tier2_yearly"));
        assertEquals(SubscriptionTier.PATRON.level, PlayProducts.level("tier2_yearly"));
        assertEquals(PlayProducts.MONTH_LEVEL, PlayProducts.level("month_pass"));
        assertEquals(0, PlayProducts.level("vacation_10"));
        assertEquals(0, PlayProducts.rank("month_pass"));
        assertEquals(2, PlayProducts.rank("tier2_yearly"));
    }
}
