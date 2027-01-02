package org.pente.subscriptions.play;

import org.json.JSONObject;

/** "subscription" in the GET body of both purchase servlets: the player's newest live one in that store (spec 2027-01-02). */
public final class SubscriptionInfo {

    public static final String ACTIVE = "active";
    public static final String PAYMENT_PROBLEM = "payment_problem";
    public static final String PAUSED = "paused";

    public String productId;
    public int rank;
    public Long expiresMs;
    /** ACTIVE, PAYMENT_PROBLEM (access has stopped) or PAUSED */
    public String state;
    /** null = unknown */
    public Boolean willRenew;
    /** the product it renews as, only when that differs from productId */
    public String renewsAs;
    /** Google only; the key is left out when null */
    public String tokenHash;

    public JSONObject toJson() {
        JSONObject json = new JSONObject();
        json.put("productId", orNull(productId));
        json.put("rank", rank);
        json.put("expires", orNull(expiresMs));
        json.put("state", orNull(state));
        json.put("willRenew", orNull(willRenew));
        json.put("renewsAs", orNull(renewsAs));
        if (tokenHash != null) {
            json.put("tokenHash", tokenHash);
        }
        return json;
    }

    private static Object orNull(Object value) {
        return value == null ? JSONObject.NULL : value;
    }
}
