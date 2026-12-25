-- Useful VK tools: tracked background jobs with progress and cancel.

CREATE TABLE IF NOT EXISTS vk_tool_jobs (
    id                 UUID PRIMARY KEY,
    workspace_id       UUID NOT NULL REFERENCES workspaces (id),
    channel_id         UUID REFERENCES channels (id),
    created_by         UUID NOT NULL REFERENCES users (id),
    tool               TEXT NOT NULL,
    status             TEXT NOT NULL DEFAULT 'queued',
    filters            JSONB NOT NULL DEFAULT '{}'::jsonb,
    matched_count      INT NOT NULL DEFAULT 0,
    processed_count    INT NOT NULL DEFAULT 0,
    deleted_count      INT NOT NULL DEFAULT 0,
    failed_count       INT NOT NULL DEFAULT 0,
    cancel_requested   BOOLEAN NOT NULL DEFAULT FALSE,
    error_code         TEXT,
    error_message      TEXT,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at         TIMESTAMPTZ,
    finished_at        TIMESTAMPTZ,
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE vk_tool_jobs
    ADD CONSTRAINT vk_tool_jobs_tool_check
    CHECK (tool IN ('wall_delete', 'photos_delete', 'videos_delete', 'members_cleanup')) NOT VALID;
ALTER TABLE vk_tool_jobs VALIDATE CONSTRAINT vk_tool_jobs_tool_check;

ALTER TABLE vk_tool_jobs
    ADD CONSTRAINT vk_tool_jobs_status_check
    CHECK (status IN (
        'queued',
        'running',
        'paused_rate_limit',
        'paused_captcha',
        'succeeded',
        'failed',
        'cancelled'
    )) NOT VALID;
ALTER TABLE vk_tool_jobs VALIDATE CONSTRAINT vk_tool_jobs_status_check;

CREATE INDEX IF NOT EXISTS vk_tool_jobs_ws_created_idx
    ON vk_tool_jobs (workspace_id, created_at DESC);

CREATE INDEX IF NOT EXISTS vk_tool_jobs_status_idx
    ON vk_tool_jobs (status, created_at)
    WHERE status IN ('queued', 'running');

COMMENT ON TABLE vk_tool_jobs IS 'Background VK admin tool jobs with rate-limit and captcha pauses';
