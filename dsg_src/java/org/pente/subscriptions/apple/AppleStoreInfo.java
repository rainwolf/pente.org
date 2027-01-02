package org.pente.subscriptions.apple;

import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import org.pente.subscriptions.play.SubscriptionInfo;

/** Body of GET /gameServer/appStorePurchase (spec 2026-10-15 §4.4; tiers: spec 2027-01-02). */
public class AppleStoreInfo {

    public String appAccountToken;
    /** getSubscriptionExpiration() when in the future, else null */
    public Long subscribedUntilMs;
    /** a dsg_subscribers_apple row of any tier in ACTIVE or GRACE that has not expired */
    public boolean hasActiveAppleSubscription;
    /** false during a turn-based tourney's last round */
    public boolean vacationAllowed;
    public int vacationDaysLeft;
    public List<String> products;
    /** the subscription product ids on sale, low to high */
    public List<String> tiers;
    /** null when none is live */
    public SubscriptionInfo subscription;
    /** "google_play" when a subscription there still renews or has a payment problem, else null */
    public String otherStore;

    /**
     * {"appAccountToken", "subscribedUntil" (epoch ms or null), "hasActiveAppleSubscription", "vacationAllowed",
     * "vacationDaysLeft", "products", "tiers", "subscription" (or null), "otherStore" (or null)}
     */
    public String toJson() {
        JSONObject json = new JSONObject();
        json.put("appAccountToken", appAccountToken);
        json.put("subscribedUntil", subscribedUntilMs == null ? JSONObject.NULL : (Object) subscribedUntilMs);
        json.put("hasActiveAppleSubscription", hasActiveAppleSubscription);
        json.put("vacationAllowed", vacationAllowed);
        json.put("vacationDaysLeft", vacationDaysLeft);
        json.put("products", new JSONArray(products));
        json.put("tiers", new JSONArray(tiers));
        json.put("subscription", subscription == null ? JSONObject.NULL : subscription.toJson());
        json.put("otherStore", otherStore == null ? JSONObject.NULL : otherStore);
        return json.toString();
    }
}
