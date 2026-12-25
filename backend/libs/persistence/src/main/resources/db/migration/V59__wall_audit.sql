-- Community wall audit robot: scan jobs and posts waiting for review.

CREATE TABLE IF NOT EXISTS wall_audit_jobs (
    id                         UUID PRIMARY KEY,
    workspace_id               UUID NOT NULL REFERENCES workspaces (id),
    created_by                 UUID NOT NULL REFERENCES users (id),
    status                     TEXT NOT NULL DEFAULT 'queued',
    scope                      TEXT NOT NULL DEFAULT 'all',
    channel_ids                JSONB NOT NULL DEFAULT '[]'::jsonb,
    trigger_words              JSONB NOT NULL DEFAULT '[]'::jsonb,
    search_ads                 BOOLEAN NOT NULL DEFAULT FALSE,
    daily_limit                INT NOT NULL DEFAULT 100,
    communities_total          INT NOT NULL DEFAULT 0,
    communities_checked        INT NOT NULL DEFAULT 0,
    communities_checked_today  INT NOT NULL DEFAULT 0,
    findings_count             INT NOT NULL DEFAULT 0,
    cursor_channel_index       INT NOT NULL DEFAULT 0,
    cursor_wall_offset         INT NOT NULL DEFAULT 0,
    daily_counter_date         DATE,
    cancel_requested           BOOLEAN NOT NULL DEFAULT FALSE,
    pause_requested            BOOLEAN NOT NULL DEFAULT FALSE,
    delete_requested           BOOLEAN NOT NULL DEFAULT FALSE,
    delete_skip_ads            BOOLEAN NOT NULL DEFAULT FALSE,
    delete_finding_ids         JSONB NOT NULL DEFAULT '[]'::jsonb,
    error_code                 TEXT,
    error_message              TEXT,
    created_at                 TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at                 TIMESTAMPTZ,
    finished_at                TIMESTAMPTZ,
    updated_at                 TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE wall_audit_jobs
    ADD CONSTRAINT wall_audit_jobs_status_check
    CHECK (status IN (
        'queued',
        'running',
        'paused',
        'paused_rate_limit',
        'paused_captcha',
        'paused_daily_limit',
        'succeeded',
        'failed',
        'cancelled'
    )) NOT VALID;
ALTER TABLE wall_audit_jobs VALIDATE CONSTRAINT wall_audit_jobs_status_check;

ALTER TABLE wall_audit_jobs
    ADD CONSTRAINT wall_audit_jobs_scope_check
    CHECK (scope IN ('all', 'selected')) NOT VALID;
ALTER TABLE wall_audit_jobs VALIDATE CONSTRAINT wall_audit_jobs_scope_check;

ALTER TABLE wall_audit_jobs
    ADD CONSTRAINT wall_audit_jobs_daily_limit_check
    CHECK (daily_limit IN (100, 200, 500, 1000, 1500, 2000)) NOT VALID;
ALTER TABLE wall_audit_jobs VALIDATE CONSTRAINT wall_audit_jobs_daily_limit_check;

CREATE INDEX IF NOT EXISTS wall_audit_jobs_ws_created_idx
    ON wall_audit_jobs (workspace_id, created_at DESC);

CREATE INDEX IF NOT EXISTS wall_audit_jobs_status_idx
    ON wall_audit_jobs (status, created_at)
    WHERE status IN ('queued', 'running');

CREATE TABLE IF NOT EXISTS wall_audit_findings (
    id                      UUID PRIMARY KEY,
    workspace_id            UUID NOT NULL REFERENCES workspaces (id),
    job_id                  UUID NOT NULL REFERENCES wall_audit_jobs (id),
    channel_id              UUID REFERENCES channels (id),
    community_external_id   TEXT NOT NULL,
    community_title         TEXT,
    community_url           TEXT NOT NULL,
    owner_id                BIGINT NOT NULL,
    post_id                 BIGINT NOT NULL,
    post_url                TEXT NOT NULL,
    post_text               TEXT,
    trigger_word            TEXT,
    is_ad                   BOOLEAN NOT NULL DEFAULT FALSE,
    erid                    TEXT,
    posted_at               TIMESTAMPTZ NOT NULL,
    status                  TEXT NOT NULL DEFAULT 'pending',
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE wall_audit_findings
    ADD CONSTRAINT wall_audit_findings_status_check
    CHECK (status IN ('pending', 'hidden', 'deleted', 'delete_queued')) NOT VALID;
ALTER TABLE wall_audit_findings VALIDATE CONSTRAINT wall_audit_findings_status_check;

CREATE UNIQUE INDEX IF NOT EXISTS wall_audit_findings_ws_post_uidx
    ON wall_audit_findings (workspace_id, owner_id, post_id);

CREATE INDEX IF NOT EXISTS wall_audit_findings_ws_status_posted_idx
    ON wall_audit_findings (workspace_id, status, posted_at DESC);

CREATE INDEX IF NOT EXISTS wall_audit_findings_delete_queued_idx
    ON wall_audit_findings (status, updated_at)
    WHERE status = 'delete_queued';

COMMENT ON TABLE wall_audit_jobs IS 'Background VK community wall audit jobs with daily limits and resume cursors';
COMMENT ON TABLE wall_audit_findings IS 'Wall posts matching trigger words or advertising markers, waiting for review';
