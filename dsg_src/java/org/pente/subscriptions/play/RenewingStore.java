package org.pente.subscriptions.play;

/** the other app store, asked only whether a subscription there still renews or has a payment problem */
public interface RenewingStore {

    boolean hasRenewingSubscription(long pid, long nowMs) throws PlayStoreException;
}
