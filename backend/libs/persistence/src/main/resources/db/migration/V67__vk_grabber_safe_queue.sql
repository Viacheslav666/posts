-- PR-1: VK grabber safe scheduling queue (expand-only, mode OFF by default).
-- Never rewrites publications.run_at (partition key / FK target).

ALTER TABLE social_accounts
    ADD COLUMN IF NOT EXISTS grabber_safe_queue_enabled BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS grabber_daily_limit INTEGER NOT NULL DEFAULT 400,
    ADD COLUMN IF NOT EXISTS timezone TEXT NOT NULL DEFAULT 'Europe/Samara';

ALTER TABLE social_accounts
    ADD CONSTRAINT social_accounts_grabber_daily_limit_check
        CHECK (grabber_daily_limit >= 1 AND grabber_daily_limit <= 2000) NOT VALID;
ALTER TABLE social_accounts VALIDATE CONSTRAINT social_accounts_grabber_daily_limit_check;

ALTER TABLE publications
    ADD COLUMN IF NOT EXISTS safe_queue_slot_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS safe_queue_version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS safe_queue_shift_reason TEXT,
    ADD COLUMN IF NOT EXISTS safe_queue_expired_hidden_at TIMESTAMPTZ;

CREATE TABLE IF NOT EXISTS vk_grabber_slot_reservations (
    id UUID PRIMARY KEY,
    social_account_id UUID NOT NULL REFERENCES social_accounts(id) ON DELETE CASCADE,
    publication_id UUID NOT NULL,
    publication_run_at TIMESTAMPTZ NOT NULL,
    slot_at TIMESTAMPTZ NOT NULL,
    plan_version BIGINT NOT NULL DEFAULT 1,
    shift_reason TEXT,
    state TEXT NOT NULL,
    in_flight_owner TEXT,
    in_flight_until TIMESTAMPTZ,
    actual_sent_at TIMESTAMPTZ,
    remote_post_id TEXT,
    queued_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT vk_grabber_slot_reservations_state_check CHECK (state IN (
        'reserved',
        'in_flight',
        'consumed',
        'unknown_outcome',
        'released',
        'expired',
        'cancelled'
    ))
);

-- At most one active reservation per publication delivery.
CREATE UNIQUE INDEX IF NOT EXISTS uq_vk_grabber_slot_active_pub
    ON vk_grabber_slot_reservations (publication_id)
    WHERE state IN ('reserved', 'in_flight', 'unknown_outcome');

-- Hard DB guarantee: at most one in-flight grabber send per VK social account.
CREATE UNIQUE INDEX IF NOT EXISTS uq_vk_grabber_slot_one_inflight_per_account
    ON vk_grabber_slot_reservations (social_account_id)
    WHERE state = 'in_flight';

-- Fast sliding 24h window and batch slot planning (3,000 recipients / 10,000 tasks).
CREATE INDEX IF NOT EXISTS idx_vk_grabber_slot_account_window
    ON vk_grabber_slot_reservations (social_account_id, COALESCE(actual_sent_at, slot_at) DESC)
    WHERE state IN ('reserved', 'in_flight', 'consumed', 'unknown_outcome');

-- Fast lookup for grabber freshness expiry sweep.
CREATE INDEX IF NOT EXISTS idx_vk_grabber_slot_expires
    ON vk_grabber_slot_reservations (expires_at)
    WHERE state = 'reserved' AND expires_at IS NOT NULL;
