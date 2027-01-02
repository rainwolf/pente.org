package org.pente.subscriptions.play;

import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

/** Body of GET /gameServer/googlePlayPurchase (spec 2026-10-11 §3.4, §4.4; tiers: spec 2027-01-02). */
public class StoreInfo {

    public String accountId;
    public boolean vacationAllowed;
    /** getSubscriptionExpiration() when in the future, else null */
    public Long subscribedUntilMs;
    /**
     * for apps that know one tier only: also true for a payment problem and for a cancelled Patron with time left,
     * because such an app would sell Supporter on top of it
     */
    public boolean autoRenewing;
    /** the product ids on sale, low to high */
    public List<String> tiers;
    /** null when none is live */
    public SubscriptionInfo subscription;
    /** "app_store" when a subscription there still renews or has a payment problem, else null */
    public String otherStore;

    /**
     * {"accountId", "vacationAllowed", "subscribedUntil" (epoch ms or null), "autoRenewing", "tiers",
     * "subscription" (or null), "otherStore" (or null)}
     */
    public String toJson() {
        JSONObject json = new JSONObject();
        json.put("accountId", accountId);
        json.put("vacationAllowed", vacationAllowed);
        json.put("subscribedUntil", subscribedUntilMs == null ? JSONObject.NULL : (Object) subscribedUntilMs);
        json.put("autoRenewing", autoRenewing);
        json.put("tiers", new JSONArray(tiers));
        json.put("subscription", subscription == null ? JSONObject.NULL : subscription.toJson());
        json.put("otherStore", otherStore == null ? JSONObject.NULL : otherStore);
        return json.toString();
    }
}
