-- Account-level cache of media uploaded with a user token.
-- channel_media_cache stays as the per-group fallback when VK rejects a reused attachment.
-- Expand-only: new table + constraints via NOT VALID + VALIDATE.

CREATE TABLE account_media_cache (
    id                 UUID PRIMARY KEY,
    social_account_id  UUID NOT NULL REFERENCES social_accounts (id),
    media_asset_id     UUID NOT NULL REFERENCES media_assets (id),
    remote_ref         TEXT NOT NULL,
    remote_kind        TEXT NOT NULL DEFAULT 'photo',
    expires_at         TIMESTAMPTZ,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX account_media_cache_account_asset_uq
    ON account_media_cache (social_account_id, media_asset_id);

CREATE INDEX account_media_cache_expires_at_idx
    ON account_media_cache (expires_at)
    WHERE expires_at IS NOT NULL;

ALTER TABLE account_media_cache
    ADD CONSTRAINT account_media_cache_remote_ref_not_blank
    CHECK (char_length(btrim(remote_ref)) > 0)
    NOT VALID;
ALTER TABLE account_media_cache VALIDATE CONSTRAINT account_media_cache_remote_ref_not_blank;

ALTER TABLE account_media_cache
    ADD CONSTRAINT account_media_cache_remote_kind_check
    CHECK (remote_kind IN ('photo', 'video', 'doc', 'audio', 'clip', 'other'))
    NOT VALID;
ALTER TABLE account_media_cache VALIDATE CONSTRAINT account_media_cache_remote_kind_check;
