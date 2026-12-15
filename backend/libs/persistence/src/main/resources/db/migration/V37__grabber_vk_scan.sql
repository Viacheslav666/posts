-- VK grabber: per-owner checkpoints, per-run source status, item statuses for
-- limit wait and channel reconnect. Expand-only.

CREATE TABLE IF NOT EXISTS grabber_source_checkpoints (
    id                      UUID PRIMARY KEY,
    rule_id                 UUID NOT NULL REFERENCES automation_rules (id) ON DELETE CASCADE,
    workspace_id            UUID NOT NULL REFERENCES workspaces (id),
    owner_id                TEXT NOT NULL,
    head_post_id            BIGINT,
    head_post_date          TIMESTAMPTZ,
    synced_through_post_id  BIGINT,
    covered_from_post_id    BIGINT,
    anchored                BOOLEAN NOT NULL DEFAULT FALSE,
    lagging                 BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT grabber_source_checkpoints_owner_uq UNIQUE (rule_id, owner_id)
);

CREATE INDEX IF NOT EXISTS grabber_source_checkpoints_rule_idx
    ON grabber_source_checkpoints (rule_id);

CREATE TABLE IF NOT EXISTS grabber_run_sources (
    id              UUID PRIMARY KEY,
    run_id          UUID NOT NULL REFERENCES grabber_runs (id) ON DELETE CASCADE,
    rule_id         UUID NOT NULL REFERENCES automation_rules (id) ON DELETE CASCADE,
    source_key      TEXT NOT NULL,
    owner_id        TEXT,
    status          TEXT NOT NULL,
    reason          TEXT,
    vk_error_code   INT,
    vk_error_msg    TEXT,
    items_found     INT NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE grabber_run_sources
    ADD CONSTRAINT grabber_run_sources_status_check
    CHECK (status IN (
        'ok',
        'no_new',
        'not_checked',
        'key_invalid',
        'wall_unavailable',
        'rate_limited',
        'malformed',
        'lagging',
        'transient'
    )) NOT VALID;
ALTER TABLE grabber_run_sources VALIDATE CONSTRAINT grabber_run_sources_status_check;

CREATE INDEX IF NOT EXISTS grabber_run_sources_run_idx
    ON grabber_run_sources (run_id);

ALTER TABLE grabber_items
    ADD CONSTRAINT grabber_items_status_check_v37
    CHECK (status IN (
        'discovered',
        'filtered_out',
        'suppressed_dedup',
        'pending_moderation',
        'rejected',
        'approved',
        'scheduled',
        'published',
        'publish_failed',
        'failed_validation',
        'failed_ingest',
        'awaiting_limit',
        'channel_reconnect'
    )) NOT VALID;
ALTER TABLE grabber_items VALIDATE CONSTRAINT grabber_items_status_check_v37;
-- squawk-ignore ban-drop-constraint
ALTER TABLE grabber_items DROP CONSTRAINT grabber_items_status_check;
