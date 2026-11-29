-- TB private notes: one private note per (turn-based game, seated player).
-- Apply live + replica DBs before deploying classes. Idempotent.
-- updated = epoch milliseconds of last save (wire contract field "updated").
CREATE TABLE IF NOT EXISTS tb_note (
  gid bigint(20) unsigned NOT NULL,
  pid bigint(20) unsigned NOT NULL,
  note text NOT NULL,
  updated bigint(20) NOT NULL,
  PRIMARY KEY (gid, pid),
  KEY pid (pid)
) ENGINE=MyISAM DEFAULT CHARSET=utf8mb4;
