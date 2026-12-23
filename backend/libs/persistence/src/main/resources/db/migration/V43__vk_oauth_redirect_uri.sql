-- Original VK ID channel-connect redirect_uri, reused by SDK_COMPATIBLE refresh.
-- Existing rows stay NULL; refresh then falls back to POSTS_CHANNELS_VK_REDIRECT_URI.
-- Nullable TEXT: no table rewrite of existing grants, no default that would invent a URI.

ALTER TABLE social_accounts
    ADD COLUMN IF NOT EXISTS oauth_redirect_uri TEXT;
