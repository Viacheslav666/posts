-- Personal cabinet: numeric cabinet id, referral code, last activity, paid-access flag, activity log.

CREATE SEQUENCE IF NOT EXISTS users_cabinet_id_seq;

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS cabinet_id BIGINT,
    ADD COLUMN IF NOT EXISTS referral_code VARCHAR(32),
    ADD COLUMN IF NOT EXISTS last_activity_at TIMESTAMPTZ;

UPDATE users
SET cabinet_id = nextval('users_cabinet_id_seq')
WHERE cabinet_id IS NULL;

UPDATE users
SET referral_code = 'LK' || cabinet_id::text
WHERE referral_code IS NULL;

ALTER TABLE users
    ALTER COLUMN cabinet_id SET DEFAULT nextval('users_cabinet_id_seq'),
    ALTER COLUMN cabinet_id SET NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS users_cabinet_id_uq ON users (cabinet_id);
CREATE UNIQUE INDEX IF NOT EXISTS users_referral_code_uq ON users (referral_code);

ALTER TABLE workspaces
    ADD COLUMN IF NOT EXISTS paid_access_enabled BOOLEAN NOT NULL DEFAULT TRUE;

CREATE TABLE IF NOT EXISTS user_activity_log (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users (id),
    workspace_id UUID REFERENCES workspaces (id),
    action VARCHAR(80) NOT NULL,
    detail TEXT,
    ip VARCHAR(64),
    user_agent TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS user_activity_log_user_created_idx
    ON user_activity_log (user_id, created_at DESC);
