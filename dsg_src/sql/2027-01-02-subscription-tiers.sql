-- Renewal facts the store pages show. Additive. Apply to the live DB before deploying the classes; the replica follows.
-- renewal_product_id: the product it renews as, only when that differs from product_id. will_renew: NULL = unknown.
ALTER TABLE dsg_subscribers_android
  ADD COLUMN IF NOT EXISTS renewal_product_id VARCHAR(64) DEFAULT NULL,
  ADD COLUMN IF NOT EXISTS will_renew TINYINT(1) DEFAULT NULL;
ALTER TABLE dsg_subscribers_apple
  ADD COLUMN IF NOT EXISTS renewal_product_id VARCHAR(64) DEFAULT NULL,
  ADD COLUMN IF NOT EXISTS will_renew TINYINT(1) DEFAULT NULL;
