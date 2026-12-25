-- VK interactive contests and giveaway attempts.
-- Expand-only: new tables + constraints via NOT VALID + VALIDATE.

CREATE TABLE vk_contests (
    id                      UUID PRIMARY KEY,
    workspace_id            UUID NOT NULL REFERENCES workspaces (id),
    channel_id              UUID NOT NULL REFERENCES channels (id),
    contest_type            TEXT NOT NULL,
    theme_preset            TEXT,
    title                   TEXT NOT NULL,
    post_id                 TEXT,
    enabled                 BOOLEAN NOT NULL DEFAULT TRUE,
    config_json             JSONB NOT NULL DEFAULT '{}'::jsonb,
    prizes_json             JSONB NOT NULL DEFAULT '[]'::jsonb,
    max_attempts_per_user   INT NOT NULL DEFAULT 1,
    require_subscription    BOOLEAN NOT NULL DEFAULT FALSE,
    require_repost          BOOLEAN NOT NULL DEFAULT FALSE,
    starts_at               TIMESTAMPTZ,
    ends_at                 TIMESTAMPTZ,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX vk_contests_workspace_id_idx ON vk_contests (workspace_id);
CREATE INDEX vk_contests_channel_post_idx ON vk_contests (channel_id, post_id);
CREATE INDEX vk_contests_workspace_enabled_idx ON vk_contests (workspace_id, enabled);

ALTER TABLE vk_contests
    ADD CONSTRAINT vk_contests_type_check
    CHECK (contest_type IN (
        'roulette',
        'guess_number',
        'rps',
        'battleship',
        'mystery_box',
        'safe',
        'puzzle',
        'find_prize',
        'predictions',
        'winner_picker'
    ))
    NOT VALID;
ALTER TABLE vk_contests VALIDATE CONSTRAINT vk_contests_type_check;

ALTER TABLE vk_contests
    ADD CONSTRAINT vk_contests_title_not_blank
    CHECK (char_length(btrim(title)) > 0)
    NOT VALID;
ALTER TABLE vk_contests VALIDATE CONSTRAINT vk_contests_title_not_blank;

ALTER TABLE vk_contests
    ADD CONSTRAINT vk_contests_max_attempts_positive
    CHECK (max_attempts_per_user >= 1)
    NOT VALID;
ALTER TABLE vk_contests VALIDATE CONSTRAINT vk_contests_max_attempts_positive;

CREATE TABLE vk_contest_attempts (
    id              UUID PRIMARY KEY,
    contest_id      UUID NOT NULL REFERENCES vk_contests (id) ON DELETE CASCADE,
    vk_user_id      TEXT NOT NULL,
    comment_id      TEXT,
    move_text       TEXT,
    result_status   TEXT NOT NULL,
    prize_won       TEXT,
    reply_text      TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX vk_contest_attempts_contest_id_idx ON vk_contest_attempts (contest_id, created_at DESC);
CREATE INDEX vk_contest_attempts_user_idx ON vk_contest_attempts (contest_id, vk_user_id);

CREATE UNIQUE INDEX vk_contest_attempts_comment_uq
    ON vk_contest_attempts (contest_id, comment_id)
    WHERE comment_id IS NOT NULL;

ALTER TABLE vk_contest_attempts
    ADD CONSTRAINT vk_contest_attempts_user_not_blank
    CHECK (char_length(btrim(vk_user_id)) > 0)
    NOT VALID;
ALTER TABLE vk_contest_attempts VALIDATE CONSTRAINT vk_contest_attempts_user_not_blank;

ALTER TABLE vk_contest_attempts
    ADD CONSTRAINT vk_contest_attempts_status_not_blank
    CHECK (char_length(btrim(result_status)) > 0)
    NOT VALID;
ALTER TABLE vk_contest_attempts VALIDATE CONSTRAINT vk_contest_attempts_status_not_blank;
