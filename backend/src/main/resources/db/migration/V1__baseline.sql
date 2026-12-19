-- V1: baseline.
-- Distributed lock table used by ShedLock so scheduled jobs run on one instance only
-- (architecture.md, scheduler / simulator; task T28).
CREATE TABLE shedlock (
    name       VARCHAR(64)  NOT NULL PRIMARY KEY,
    lock_until TIMESTAMPTZ  NOT NULL,
    locked_at  TIMESTAMPTZ  NOT NULL,
    locked_by  VARCHAR(255) NOT NULL
);
