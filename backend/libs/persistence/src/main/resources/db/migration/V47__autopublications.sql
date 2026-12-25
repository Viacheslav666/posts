-- Autopublications: scheduled VK community modules (weather, RSS, facts, ...).
-- Expand-only; CHECKs via NOT VALID + VALIDATE (squawk-safe).

CREATE TABLE IF NOT EXISTS autopub_rules (
    id                  UUID PRIMARY KEY,
    workspace_id        UUID NOT NULL REFERENCES workspaces (id),
    channel_id          UUID NOT NULL REFERENCES channels (id),
    module_type         TEXT NOT NULL,
    enabled             BOOLEAN NOT NULL DEFAULT true,
    schedule_type       TEXT NOT NULL DEFAULT 'daily',
    schedule_time       TEXT,
    schedule_timezone   TEXT NOT NULL DEFAULT 'Europe/Moscow',
    interval_minutes    INT,
    config_json         JSONB NOT NULL DEFAULT '{}'::jsonb,
    next_run_at         TIMESTAMPTZ,
    last_run_at         TIMESTAMPTZ,
    last_status         TEXT,
    last_error          TEXT,
    created_by          UUID REFERENCES users (id),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE autopub_rules
    ADD CONSTRAINT autopub_rules_module_type_check
    CHECK (module_type IN (
        'weather', 'birthdays', 'rss', 'facts', 'holidays', 'horoscope',
        'movies', 'wisdom', 'questions', 'memes', 'omens', 'stats',
        'random_album_photo', 'json'
    )) NOT VALID;
ALTER TABLE autopub_rules VALIDATE CONSTRAINT autopub_rules_module_type_check;

ALTER TABLE autopub_rules
    ADD CONSTRAINT autopub_rules_schedule_type_check
    CHECK (schedule_type IN ('daily', 'interval', 'cron')) NOT VALID;
ALTER TABLE autopub_rules VALIDATE CONSTRAINT autopub_rules_schedule_type_check;

ALTER TABLE autopub_rules
    ADD CONSTRAINT autopub_rules_last_status_check
    CHECK (last_status IS NULL OR last_status IN ('ok', 'error', 'skipped', 'running')) NOT VALID;
ALTER TABLE autopub_rules VALIDATE CONSTRAINT autopub_rules_last_status_check;

ALTER TABLE autopub_rules
    ADD CONSTRAINT autopub_rules_interval_check
    CHECK (interval_minutes IS NULL OR interval_minutes BETWEEN 5 AND 10080) NOT VALID;
ALTER TABLE autopub_rules VALIDATE CONSTRAINT autopub_rules_interval_check;

CREATE INDEX IF NOT EXISTS autopub_rules_workspace_idx
    ON autopub_rules (workspace_id, module_type, enabled);

CREATE INDEX IF NOT EXISTS autopub_rules_channel_idx
    ON autopub_rules (channel_id);

CREATE INDEX IF NOT EXISTS autopub_rules_due_idx
    ON autopub_rules (enabled, next_run_at)
    WHERE enabled = true;

CREATE TABLE IF NOT EXISTS autopub_history (
    id                  UUID PRIMARY KEY,
    rule_id             UUID NOT NULL REFERENCES autopub_rules (id) ON DELETE CASCADE,
    item_dedup_key      TEXT,
    status              TEXT NOT NULL,
    external_post_id    TEXT,
    error_message       TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE autopub_history
    ADD CONSTRAINT autopub_history_status_check
    CHECK (status IN ('ok', 'error', 'skipped', 'deduped')) NOT VALID;
ALTER TABLE autopub_history VALIDATE CONSTRAINT autopub_history_status_check;

CREATE INDEX IF NOT EXISTS autopub_history_rule_created_idx
    ON autopub_history (rule_id, created_at DESC);

CREATE UNIQUE INDEX IF NOT EXISTS autopub_history_rule_dedup_uq
    ON autopub_history (rule_id, item_dedup_key)
    WHERE item_dedup_key IS NOT NULL AND status IN ('ok', 'deduped');

-- posts.source_type: allow autopub attribution
ALTER TABLE posts
    ADD CONSTRAINT posts_source_type_check_v47
    CHECK (source_type IN (
        'manual', 'grabber', 'rss', 'import', 'api', 'suggest', 'crosspost', 'autopub'
    )) NOT VALID;
ALTER TABLE posts VALIDATE CONSTRAINT posts_source_type_check_v47;
-- squawk-ignore ban-drop-constraint
ALTER TABLE posts DROP CONSTRAINT posts_source_type_check_v26;

COMMENT ON TABLE autopub_rules IS 'Scheduled autopublication rules bound to a VK channel';
COMMENT ON TABLE autopub_history IS 'Autopublication run log and item deduplication keys';
