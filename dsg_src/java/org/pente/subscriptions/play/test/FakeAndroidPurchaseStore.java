package org.pente.subscriptions.play.test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

import org.pente.subscriptions.play.AndroidPurchaseRow;
import org.pente.subscriptions.play.AndroidPurchaseStore;
import org.pente.subscriptions.play.PlayProducts;
import org.pente.subscriptions.play.PlayStates;
import org.pente.subscriptions.play.PlayStoreException;
import org.pente.subscriptions.play.SubscriptionTier;

/** In-memory dsg_subscribers_android with the same semantics as MySQLPlayStore's SQL. Thread-safe. */
public class FakeAndroidPurchaseStore implements AndroidPurchaseStore {

    private static final long DAY = PlayProducts.DAY_MS;

    public final Map<String, AndroidPurchaseRow> rows = new LinkedHashMap<String, AndroidPurchaseRow>();
    private final LongSupplier clock;
    /** liveSubscriptions fails as it does when the database is away */
    public boolean liveFails;

    public FakeAndroidPurchaseStore(LongSupplier clock) {
        this.clock = clock;
    }

    public synchronized AndroidPurchaseRow find(String tokenHash) {
        AndroidPurchaseRow r = rows.get(tokenHash);
        return r == null ? null : r.copy();
    }

    public synchronized void upsertSubscription(AndroidPurchaseRow row) {
        long now = clock.getAsLong();
        AndroidPurchaseRow existing = rows.get(row.tokenHash);
        if (existing == null) {
            AndroidPurchaseRow r = row.copy();
            r.createdMs = now;
            r.updatedMs = now;
            rows.put(r.tokenHash, r);
            return;
        }
        existing.purchaseToken = row.purchaseToken;
        existing.productId = row.productId;
        if (row.latestSuccessfulOrderId != null) {
            existing.latestSuccessfulOrderId = row.latestSuccessfulOrderId;
        }
        existing.linkedPurchaseTokenHash = row.linkedPurchaseTokenHash;
        if (row.expiryTimeMs != null) {
            existing.expiryTimeMs = row.expiryTimeMs;
        }
        existing.state = row.state;
        existing.acknowledged = existing.acknowledged || row.acknowledged;
        existing.updatedMs = now;
        existing.renewalProductId = row.renewalProductId;
        existing.willRenew = row.willRenew;
    }

    public synchronized void insertProductIfAbsent(AndroidPurchaseRow row) {
        if (rows.containsKey(row.tokenHash)) {
            return;
        }
        long now = clock.getAsLong();
        AndroidPurchaseRow r = row.copy();
        r.createdMs = now;
        r.updatedMs = now;
        rows.put(r.tokenHash, r);
    }

    public synchronized void setState(String tokenHash, String state) {
        AndroidPurchaseRow r = rows.get(tokenHash);
        if (r != null) {
            r.state = state;
            r.updatedMs = clock.getAsLong();
        }
    }

    public synchronized void setAcknowledged(String tokenHash) {
        AndroidPurchaseRow r = rows.get(tokenHash);
        if (r != null) {
            r.acknowledged = true;
            r.updatedMs = clock.getAsLong();
        }
    }

    public synchronized List<AndroidPurchaseRow> findByOrderId(String orderId) {
        List<AndroidPurchaseRow> result = new ArrayList<AndroidPurchaseRow>();
        for (AndroidPurchaseRow r : rows.values()) {
            if (orderId.equals(r.latestSuccessfulOrderId)) {
                result.add(r.copy());
            }
        }
        return result;
    }

    private static boolean isTier(AndroidPurchaseRow r) {
        return SubscriptionTier.ofPlay(r.productId) != null;
    }

    /** SQL's expiry_time > ms, false for NULL */
    private static boolean expiresAfter(AndroidPurchaseRow r, long ms) {
        return r.expiryTimeMs != null && r.expiryTimeMs.longValue() > ms;
    }

    public synchronized boolean hasAutoRenewingSubscription(long pid) {
        for (AndroidPurchaseRow r : rows.values()) {
            if (r.pid == pid && isTier(r)
                    && (PlayStates.ACTIVE.equals(r.state) || PlayStates.IN_GRACE_PERIOD.equals(r.state))) {
                return true;
            }
        }
        return false;
    }

    public synchronized List<AndroidPurchaseRow> liveSubscriptions(long pid, long nowMs) throws PlayStoreException {
        if (liveFails) {
            throw new PlayStoreException("list live subscriptions failed");
        }
        List<AndroidPurchaseRow> result = new ArrayList<AndroidPurchaseRow>();
        for (AndroidPurchaseRow r : rows.values()) {
            if (r.pid != pid || !isTier(r)) {
                continue;
            }
            boolean runs = (PlayStates.ACTIVE.equals(r.state) || PlayStates.IN_GRACE_PERIOD.equals(r.state)
                    || PlayStates.ON_HOLD.equals(r.state)) && expiresAfter(r, nowMs - 60 * DAY);
            boolean paused = PlayStates.PAUSED.equals(r.state) && expiresAfter(r, nowMs - 100 * DAY);
            boolean canceled = PlayStates.CANCELED.equals(r.state) && expiresAfter(r, nowMs);
            if (runs || paused || canceled) {
                result.add(r.copy());
            }
        }
        // every row here has an expiry time
        result.sort((a, b) -> a.createdMs != b.createdMs
                ? Long.compare(b.createdMs, a.createdMs)
                : b.expiryTimeMs.compareTo(a.expiryTimeMs));
        return result;
    }

    public synchronized List<AndroidPurchaseRow> subscriptionsToPoll(long nowMs) {
        List<AndroidPurchaseRow> result = new ArrayList<AndroidPurchaseRow>();
        for (AndroidPurchaseRow r : rows.values()) {
            if (!isTier(r)) {
                continue;
            }
            long oldest = nowMs - (PlayStates.PAUSED.equals(r.state) ? 100 : 60) * DAY;
            boolean live = !PlayStates.EXPIRED.equals(r.state) && !PlayStates.REVOKED.equals(r.state)
                    && !PlayStates.SUPERSEDED.equals(r.state)
                    && r.expiryTimeMs != null
                    && r.expiryTimeMs.longValue() >= oldest
                    && r.expiryTimeMs.longValue() <= nowMs + 2 * DAY;
            boolean unknownRenewal = r.willRenew == null && expiresAfter(r, nowMs - 60 * DAY)
                    && (PlayStates.isGrantable(r.state) || PlayStates.ON_HOLD.equals(r.state)
                    || PlayStates.PAUSED.equals(r.state));
            boolean unacknowledged = !r.acknowledged && PlayStates.isGrantable(r.state);
            if (live || unknownRenewal || unacknowledged) {
                result.add(r.copy());
            }
        }
        return result;
    }

    public synchronized List<AndroidPurchaseRow> productsToPoll(long nowMs) {
        List<AndroidPurchaseRow> result = new ArrayList<AndroidPurchaseRow>();
        for (AndroidPurchaseRow r : rows.values()) {
            if (!isTier(r)
                    && (PlayStates.PURCHASED.equals(r.state) || PlayStates.GRANTED.equals(r.state))
                    && r.createdMs > nowMs - 3 * DAY) {
                result.add(r.copy());
            }
        }
        return result;
    }

    public synchronized List<AndroidPurchaseRow> staleGranting(long olderThanMs) {
        List<AndroidPurchaseRow> result = new ArrayList<AndroidPurchaseRow>();
        for (AndroidPurchaseRow r : rows.values()) {
            if (PlayStates.GRANTING.equals(r.state) && r.updatedMs < olderThanMs) {
                result.add(r.copy());
            }
        }
        return result;
    }

    /** test helper: the stored row (not a copy), or null */
    public synchronized AndroidPurchaseRow row(String tokenHash) {
        return rows.get(tokenHash);
    }
}
