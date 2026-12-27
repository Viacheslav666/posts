-- Wall audit: optional end date, robot scan-list exclusions, and per-group progress.

ALTER TABLE wall_audit_jobs
    ADD COLUMN IF NOT EXISTS posted_to DATE;

ALTER TABLE wall_audit_jobs
    ADD COLUMN IF NOT EXISTS excluded_channel_ids JSONB NOT NULL DEFAULT '[]'::jsonb;

ALTER TABLE wall_audit_jobs
    ADD COLUMN IF NOT EXISTS run_channel_ids JSONB NOT NULL DEFAULT '[]'::jsonb;

COMMENT ON COLUMN wall_audit_jobs.posted_to IS 'Inclusive end date for wall posts analyzed in the current round';
COMMENT ON COLUMN wall_audit_jobs.excluded_channel_ids IS 'Channel ids removed from this robot scan list without disconnecting VK';
COMMENT ON COLUMN wall_audit_jobs.run_channel_ids IS 'Channel ids selected for the current scan run; empty means the full robot list';

CREATE TABLE IF NOT EXISTS wall_audit_group_progress (
    id              UUID PRIMARY KEY,
    workspace_id    UUID NOT NULL REFERENCES workspaces (id),
    channel_id      UUID NOT NULL REFERENCES channels (id),
    checked_until   DATE,
    wall_complete   BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS wall_audit_group_progress_ws_channel_uidx
    ON wall_audit_group_progress (workspace_id, channel_id);

CREATE INDEX IF NOT EXISTS wall_audit_group_progress_ws_idx
    ON wall_audit_group_progress (workspace_id);

COMMENT ON TABLE wall_audit_group_progress IS 'Per-community wall audit progress: date checked down to and wall-end flag';
