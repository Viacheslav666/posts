-- Token version and scope provenance for VK ID user tokens.
-- scopes stays the last known set. scopes_confirmed is false when the latest token
-- response omitted scope: that is "not confirmed", not a revocation.
-- requested_scopes is what the connect URL asked for, which is not the same as a grant.

ALTER TABLE social_accounts
    ADD COLUMN IF NOT EXISTS token_version INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS scopes_confirmed BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS requested_scopes TEXT[] NOT NULL DEFAULT '{}';
