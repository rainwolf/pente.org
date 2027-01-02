package org.pente.subscriptions.apple;

import java.util.UUID;

/** The fields of a verified JWSRenewalInfoDecodedPayload the server uses (spec 2026-10-15 §4.5). */
public class AppleRenewal {

    public String originalTransactionId;
    /** set while the subscription is in the Billing Grace Period, epoch ms */
    public Long gracePeriodExpiresDateMs;
    public UUID appAccountToken;
    /** the product the next renewal buys; differs from the current one while a move down is planned */
    public String autoRenewProductId;
    /** auto-renew on or off; null when Apple did not say */
    public Boolean willRenew;

    public AppleRenewal copy() {
        AppleRenewal r = new AppleRenewal();
        r.originalTransactionId = originalTransactionId;
        r.gracePeriodExpiresDateMs = gracePeriodExpiresDateMs;
        r.appAccountToken = appAccountToken;
        r.autoRenewProductId = autoRenewProductId;
        r.willRenew = willRenew;
        return r;
    }
}
