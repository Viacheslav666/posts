-- Safe grabber auto-scheduling: silent fuse pause per VK account (errors 9 / 14). Expand-only.
ALTER TABLE social_accounts
    ADD COLUMN IF NOT EXISTS publish_paused_until TIMESTAMPTZ;

ALTER TABLE social_accounts
    ADD COLUMN IF NOT EXISTS publish_pause_reason TEXT;
