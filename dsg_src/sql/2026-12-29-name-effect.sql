-- Name effect: the animated name a subscriber picked (org.pente.gameServer.core.NameEffect)
-- Apply to live + replica DBs before deploying the classes. Idempotent. 0 = nothing picked.

ALTER TABLE dsg_player ADD COLUMN IF NOT EXISTS name_effect tinyint(3) unsigned NOT NULL DEFAULT 0;
