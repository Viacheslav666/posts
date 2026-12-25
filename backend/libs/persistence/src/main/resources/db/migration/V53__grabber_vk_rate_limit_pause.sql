-- Grabber VK API #29 / #9 cooldown pause. Expand-only.
ALTER TABLE automation_rules
    ADD COLUMN IF NOT EXISTS rate_limit_paused_until TIMESTAMPTZ;

ALTER TABLE automation_rules
    ADD COLUMN IF NOT EXISTS rate_limit_pause_reason TEXT;

ALTER TABLE automation_rules
    ADD COLUMN IF NOT EXISTS rate_limit_consecutive_hits INT NOT NULL DEFAULT 0;

ALTER TABLE automation_rules
    ADD COLUMN IF NOT EXISTS rate_limit_last_code INT;

CREATE INDEX IF NOT EXISTS automation_rules_rate_limit_pause_idx
    ON automation_rules (rate_limit_paused_until)
    WHERE rate_limit_paused_until IS NOT NULL;
