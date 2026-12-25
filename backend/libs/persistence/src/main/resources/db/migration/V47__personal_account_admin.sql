-- Personal cabinet: numeric cabinet id, referral code, last activity, paid-access flag, activity log.

CREATE SEQUENCE IF NOT EXISTS users_cabinet_id_seq;

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS cabinet_id BIGINT,
    ADD COLUMN IF NOT EXISTS referral_code TEXT,
    ADD COLUMN IF NOT EXISTS last_activity_at TIMESTAMPTZ;

UPDATE users
SET cabinet_id = nextval('users_cabinet_id_seq')
WHERE cabinet_id IS NULL;

UPDATE users
SET referral_code = 'LK' || cabinet_id::text
WHERE referral_code IS NULL;

ALTER TABLE users
    ALTER COLUMN cabinet_id SET DEFAULT nextval('users_cabinet_id_seq');

ALTER TABLE users
    ADD CONSTRAINT users_cabinet_id_not_null
    CHECK (cabinet_id IS NOT NULL)
    NOT VALID;
ALTER TABLE users VALIDATE CONSTRAINT users_cabinet_id_not_null;

ALTER TABLE users
    ADD CONSTRAINT users_referral_code_len
    CHECK (referral_code IS NULL OR char_length(referral_code) <= 32)
    NOT VALID;
ALTER TABLE users VALIDATE CONSTRAINT users_referral_code_len;

CREATE UNIQUE INDEX IF NOT EXISTS users_cabinet_id_uq ON users (cabinet_id);
CREATE UNIQUE INDEX IF NOT EXISTS users_referral_code_uq ON users (referral_code);

ALTER TABLE workspaces
    ADD COLUMN IF NOT EXISTS paid_access_enabled BOOLEAN NOT NULL DEFAULT TRUE;

CREATE TABLE IF NOT EXISTS user_activity_log (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users (id),
    workspace_id UUID REFERENCES workspaces (id),
    action TEXT NOT NULL,
    detail TEXT,
    ip TEXT,
    user_agent TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE user_activity_log
    ADD CONSTRAINT user_activity_log_action_len
    CHECK (char_length(action) <= 80)
    NOT VALID;
ALTER TABLE user_activity_log VALIDATE CONSTRAINT user_activity_log_action_len;

ALTER TABLE user_activity_log
    ADD CONSTRAINT user_activity_log_ip_len
    CHECK (ip IS NULL OR char_length(ip) <= 64)
    NOT VALID;
ALTER TABLE user_activity_log VALIDATE CONSTRAINT user_activity_log_ip_len;

CREATE INDEX IF NOT EXISTS user_activity_log_user_created_idx
    ON user_activity_log (user_id, created_at DESC);
