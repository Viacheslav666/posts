-- VK ID permission ledger and publication wait state (PR 1 / P0).
-- scopes stays the current grant. last_known_scopes is the last explicit grant.
-- An omitted scope field is unconfirmed, not a revocation. lost_scopes is never invented.

ALTER TABLE social_accounts
    ADD COLUMN IF NOT EXISTS last_known_scopes TEXT[] NOT NULL DEFAULT '{}',
    ADD COLUMN IF NOT EXISTS lost_scopes TEXT[] NOT NULL DEFAULT '{}',
    ADD COLUMN IF NOT EXISTS last_refresh_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS last_scope_change_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS connection_state TEXT NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN IF NOT EXISTS connection_reason TEXT,
    ADD COLUMN IF NOT EXISTS publishing_paused BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS refresh_uncertain BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS blocked_until TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS scope_incident_key TEXT;

UPDATE social_accounts
SET last_known_scopes = scopes
WHERE last_known_scopes = '{}'
  AND scopes <> '{}';

-- squawk-ignore ban-drop-constraint
ALTER TABLE social_accounts DROP CONSTRAINT IF EXISTS social_accounts_connection_state_check;
ALTER TABLE social_accounts
    ADD CONSTRAINT social_accounts_connection_state_check CHECK (connection_state IN (
        'ACTIVE',
        'SCOPES_UNCONFIRMED',
        'PARTIAL_PERMISSIONS',
        'MISSING_REQUIRED_SCOPES',
        'REAUTH_REQUIRED',
        'TEMPORARILY_BLOCKED'
    )) NOT VALID;
ALTER TABLE social_accounts VALIDATE CONSTRAINT social_accounts_connection_state_check;

-- publications: waiting_permissions (queue kept until scopes return)
ALTER TABLE publications
    ADD CONSTRAINT publications_state_check_v42 CHECK (state IN (
        'pending', 'queued', 'in_progress', 'succeeded',
        'failed_retryable', 'failed_permanent', 'cancelled',
        'waiting_for_channel', 'waiting_permissions'
    )) NOT VALID;
ALTER TABLE publications VALIDATE CONSTRAINT publications_state_check_v42;
-- squawk-ignore ban-drop-constraint
ALTER TABLE publications DROP CONSTRAINT publications_state_check_v9;
