-- Track the last successful ORD creative payload sync (expand-only).

ALTER TABLE ord_creatives
    ADD COLUMN IF NOT EXISTS last_synced_at TIMESTAMPTZ;
