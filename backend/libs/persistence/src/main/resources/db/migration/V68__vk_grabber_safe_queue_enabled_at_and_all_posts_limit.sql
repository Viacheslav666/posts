-- PR-2 (02.01 decisions):
-- 1. Track grabber_safe_queue_enabled_at so enabling the mode never touches pre-existing deliveries;
--    only grabber VK wall deliveries created at/after grabber_safe_queue_enabled_at enter the queue
--    and freshness scope.
-- 2. Partial index on publications for fast dual-window (sliding 24h + calendar day in account TZ)
--    counting across ALL successful VK wall publications of an account regardless of source_type.

ALTER TABLE social_accounts
    ADD COLUMN IF NOT EXISTS grabber_safe_queue_enabled_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS idx_publications_vk_succeeded_sent_at
    ON publications (COALESCE(published_at, run_at) DESC, channel_id)
    WHERE network = 'vk' AND state = 'succeeded';
