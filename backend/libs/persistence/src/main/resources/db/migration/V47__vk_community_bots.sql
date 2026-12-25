-- VK community bots: configs, anonymous chat sessions, event log.
-- Unique (channel_id, bot_type) keeps combinable bots independent on one community.

CREATE TABLE vk_bot_configs (
    id                          UUID PRIMARY KEY,
    workspace_id                UUID NOT NULL REFERENCES workspaces (id),
    channel_id                  UUID NOT NULL REFERENCES channels (id),
    bot_type                    TEXT NOT NULL,
    enabled                     BOOLEAN NOT NULL DEFAULT true,
    config_json                 JSONB NOT NULL DEFAULT '{}'::jsonb,
    community_token_encrypted   BYTEA,
    callback_secret             TEXT,
    confirmation_code           TEXT,
    last_event_at               TIMESTAMPTZ,
    last_error                  TEXT,
    created_at                  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT vk_bot_configs_channel_type_uq UNIQUE (channel_id, bot_type)
);

ALTER TABLE vk_bot_configs
    ADD CONSTRAINT vk_bot_configs_bot_type_check
    CHECK (bot_type IN (
        'first_comment',
        'vk_stories',
        'ai_assistant',
        'commentator',
        'chatbot',
        'anon_chat',
        'wikipedia',
        'weather_bot',
        'voice_bot',
        'fact_bot',
        'meme_bot'
    )) NOT VALID;
ALTER TABLE vk_bot_configs VALIDATE CONSTRAINT vk_bot_configs_bot_type_check;

CREATE INDEX vk_bot_configs_workspace_idx
    ON vk_bot_configs (workspace_id, created_at DESC);

CREATE INDEX vk_bot_configs_channel_enabled_idx
    ON vk_bot_configs (channel_id, enabled);

COMMENT ON TABLE vk_bot_configs IS 'VK community bot configurations; several bot types may share one channel';

CREATE TABLE vk_bot_anon_sessions (
    id                  UUID PRIMARY KEY,
    workspace_id        UUID NOT NULL REFERENCES workspaces (id),
    channel_id          UUID NOT NULL REFERENCES channels (id),
    config_id           UUID NOT NULL REFERENCES vk_bot_configs (id) ON DELETE CASCADE,
    user_id             BIGINT NOT NULL,
    peer_user_id        BIGINT,
    gender              TEXT,
    preferred_gender    TEXT,
    status              TEXT NOT NULL DEFAULT 'idle',
    keyboard_hidden     BOOLEAN NOT NULL DEFAULT false,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT vk_bot_anon_sessions_channel_user_uq UNIQUE (channel_id, user_id)
);

ALTER TABLE vk_bot_anon_sessions
    ADD CONSTRAINT vk_bot_anon_sessions_status_check
    CHECK (status IN ('idle', 'queued', 'active', 'ended')) NOT VALID;
ALTER TABLE vk_bot_anon_sessions VALIDATE CONSTRAINT vk_bot_anon_sessions_status_check;

ALTER TABLE vk_bot_anon_sessions
    ADD CONSTRAINT vk_bot_anon_sessions_gender_check
    CHECK (gender IS NULL OR gender IN ('male', 'female', 'any')) NOT VALID;
ALTER TABLE vk_bot_anon_sessions VALIDATE CONSTRAINT vk_bot_anon_sessions_gender_check;

ALTER TABLE vk_bot_anon_sessions
    ADD CONSTRAINT vk_bot_anon_sessions_preferred_gender_check
    CHECK (preferred_gender IS NULL OR preferred_gender IN ('male', 'female', 'any')) NOT VALID;
ALTER TABLE vk_bot_anon_sessions VALIDATE CONSTRAINT vk_bot_anon_sessions_preferred_gender_check;

CREATE INDEX vk_bot_anon_sessions_queue_idx
    ON vk_bot_anon_sessions (channel_id, status, preferred_gender, created_at);

COMMENT ON TABLE vk_bot_anon_sessions IS 'Anonymous chat matchmaking queue and active pairs';

CREATE TABLE vk_bot_events_log (
    id              UUID PRIMARY KEY,
    workspace_id    UUID NOT NULL REFERENCES workspaces (id),
    channel_id      UUID NOT NULL REFERENCES channels (id),
    config_id       UUID REFERENCES vk_bot_configs (id) ON DELETE SET NULL,
    event_id        TEXT,
    event_type      TEXT NOT NULL,
    bot_type        TEXT,
    status          TEXT NOT NULL,
    message         TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE vk_bot_events_log
    ADD CONSTRAINT vk_bot_events_log_status_check
    CHECK (status IN ('processed', 'skipped', 'error', 'duplicate')) NOT VALID;
ALTER TABLE vk_bot_events_log VALIDATE CONSTRAINT vk_bot_events_log_status_check;

CREATE UNIQUE INDEX vk_bot_events_log_channel_event_uq
    ON vk_bot_events_log (channel_id, event_id)
    WHERE event_id IS NOT NULL AND event_id <> '' AND bot_type IS NULL;

CREATE INDEX vk_bot_events_log_config_created_idx
    ON vk_bot_events_log (config_id, created_at DESC);

CREATE INDEX vk_bot_events_log_workspace_created_idx
    ON vk_bot_events_log (workspace_id, created_at DESC);

COMMENT ON TABLE vk_bot_events_log IS 'Recent VK community bot events, duplicates and errors';
