ALTER TABLE social_accounts
    ADD COLUMN IF NOT EXISTS refresh_retry_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS refresh_retry_after TIMESTAMPTZ;
