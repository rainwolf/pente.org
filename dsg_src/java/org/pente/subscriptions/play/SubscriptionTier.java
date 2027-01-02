package org.pente.subscriptions.play;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.pente.gameServer.core.MySQLDSGPlayerStorer;

/**
 * The yearly subscription tiers, low to high: what each grants and its product id per store (spec 2027-01-02).
 */
public enum SubscriptionTier {

    SUPPORTER(1, "Supporter", PlayProducts.YEARLY_LEVEL, "yearly_subscription", "1YRNOADSORLIMITS"),
    PATRON(2, "Patron", PlayProducts.YEARLY_LEVEL | MySQLDSGPlayerStorer.NAMEEFFECTS, "tier2_yearly", "tier2_yearly");

    public final int rank;
    public final String title;
    /** the dsg_subscribers level bits */
    public final int level;
    /** null when the tier is not sold in that store */
    public final String playProductId;
    public final String appleProductId;

    SubscriptionTier(int rank, String title, int level, String playProductId, String appleProductId) {
        this.rank = rank;
        this.title = title;
        this.level = level;
        this.playProductId = playProductId;
        this.appleProductId = appleProductId;
    }

    /** null for anything that is not a tier on Google Play, also for null */
    public static SubscriptionTier ofPlay(String productId) {
        for (SubscriptionTier tier : values()) {
            if (tier.playProductId != null && tier.playProductId.equals(productId)) {
                return tier;
            }
        }
        return null;
    }

    /** null for anything that is not a tier in the App Store, also for null */
    public static SubscriptionTier ofApple(String productId) {
        for (SubscriptionTier tier : values()) {
            if (tier.appleProductId != null && tier.appleProductId.equals(productId)) {
                return tier;
            }
        }
        return null;
    }

    /** low to high, tiers not sold on Google Play left out */
    public static List<String> playProductIds() {
        List<String> ids = new ArrayList<String>();
        for (SubscriptionTier tier : values()) {
            if (tier.playProductId != null) {
                ids.add(tier.playProductId);
            }
        }
        return Collections.unmodifiableList(ids);
    }

    /** low to high, tiers not sold in the App Store left out */
    public static List<String> appleProductIds() {
        List<String> ids = new ArrayList<String>();
        for (SubscriptionTier tier : values()) {
            if (tier.appleProductId != null) {
                ids.add(tier.appleProductId);
            }
        }
        return Collections.unmodifiableList(ids);
    }

    /** "?, ?" for an SQL IN list of n values */
    public static String marks(int n) {
        return String.join(", ", Collections.nCopies(n, "?"));
    }
}
