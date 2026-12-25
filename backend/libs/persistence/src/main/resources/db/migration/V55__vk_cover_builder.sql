-- VK community cover builder: scheduled 1920x768 covers per channel.

CREATE TABLE vk_cover_configs (
    id                       UUID PRIMARY KEY,
    workspace_id             UUID NOT NULL REFERENCES workspaces (id),
    channel_id               UUID NOT NULL REFERENCES channels (id),
    name                     TEXT NOT NULL,
    enabled                  BOOLEAN NOT NULL DEFAULT false,
    update_interval_minutes  INT NOT NULL DEFAULT 15,
    background_url           TEXT,
    widgets_json             JSONB NOT NULL DEFAULT '{"gridEnabled":false,"widgets":[]}'::jsonb,
    next_run_at              TIMESTAMPTZ,
    last_rendered_at         TIMESTAMPTZ,
    last_status              TEXT,
    last_error               TEXT,
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE vk_cover_configs
    ADD CONSTRAINT vk_cover_configs_interval_check
    CHECK (update_interval_minutes IN (1, 5, 15, 30, 60)) NOT VALID;
ALTER TABLE vk_cover_configs VALIDATE CONSTRAINT vk_cover_configs_interval_check;

CREATE INDEX vk_cover_configs_workspace_idx
    ON vk_cover_configs (workspace_id, updated_at DESC);

CREATE INDEX vk_cover_configs_channel_idx
    ON vk_cover_configs (channel_id);

CREATE INDEX vk_cover_configs_due_idx
    ON vk_cover_configs (enabled, next_run_at)
    WHERE enabled = true;
