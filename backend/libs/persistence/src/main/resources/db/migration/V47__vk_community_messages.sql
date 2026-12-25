-- Dedicated VK community-message connections. Publishing channel tokens stay untouched.
-- Expand-only: new tables, unique constraint, indexes.

CREATE TABLE vk_community_message_connections (
    id              UUID PRIMARY KEY,
    workspace_id    UUID NOT NULL REFERENCES workspaces (id),
    vk_group_id     BIGINT NOT NULL,
    title           TEXT NOT NULL,
    screen_name     TEXT,
    avatar_url      TEXT,
    token_enc       BYTEA NOT NULL,
    status          TEXT NOT NULL DEFAULT 'active',
    connected_by    UUID REFERENCES users (id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT vk_community_message_connections_status_check
        CHECK (status IN ('active', 'reauth_required', 'disabled')),
    CONSTRAINT vk_community_message_connections_workspace_group_uq
        UNIQUE (workspace_id, vk_group_id)
);

CREATE INDEX vk_community_message_connections_workspace_idx
    ON vk_community_message_connections (workspace_id, status);

CREATE TABLE vk_community_message_oauth_states (
    state         TEXT PRIMARY KEY,
    workspace_id  UUID NOT NULL REFERENCES workspaces (id),
    user_id       UUID NOT NULL REFERENCES users (id),
    redirect_uri  TEXT NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at    TIMESTAMPTZ NOT NULL
);

CREATE INDEX vk_community_message_oauth_states_expires_idx
    ON vk_community_message_oauth_states (expires_at);
