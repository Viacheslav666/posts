-- Unlimited trial: no channel/grabber/feature caps and no expiry.
-- ORD marking memory keyed by workspace + INN so later markings can prefill.

INSERT INTO plans (id, code, name, price_month, price_year, price_day_kopecks, billing_model, active, limits)
VALUES (
    '019a0000-0001-7000-8000-000000000110',
    'trial',
    'Пробный',
    0,
    0,
    0,
    'balance',
    FALSE,
    '{"channels": null, "seats": null, "posts_month": null, "ai_credits": null, "grabber_rules": null, "stories_month": null, "antispam_rules": null, "crosspost_rules": null}'::jsonb
)
ON CONFLICT (code) DO UPDATE
SET name = EXCLUDED.name,
    limits = EXCLUDED.limits,
    price_day_kopecks = 0,
    billing_model = 'balance',
    active = FALSE;

UPDATE workspaces w
SET plan_id = p.id,
    trial_ends_at = NULL,
    updated_at = now()
FROM plans p
WHERE p.code = 'trial'
  AND w.billing_status = 'trial'
  AND w.deleted_at IS NULL;

UPDATE subscriptions s
SET plan_id = p.id,
    period_end = TIMESTAMPTZ '9999-12-31 00:00:00+00',
    updated_at = now()
FROM workspaces w, plans p
WHERE s.workspace_id = w.id
  AND p.code = 'trial'
  AND w.billing_status = 'trial'
  AND s.status = 'trialing';

CREATE TABLE IF NOT EXISTS ord_inn_memory (
    workspace_id     UUID NOT NULL REFERENCES workspaces (id),
    inn              TEXT NOT NULL,
    advertiser_name  TEXT,
    org_type         TEXT,
    kktu_codes       TEXT[] NOT NULL DEFAULT '{}',
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (workspace_id, inn),
    CONSTRAINT ord_inn_memory_inn_check CHECK (inn ~ '^[0-9]{10}([0-9]{2})?$'),
    CONSTRAINT ord_inn_memory_org_type_check CHECK (
        org_type IS NULL
        OR org_type IN (
            'physical', 'ip', 'juridical', 'self_employed',
            'foreign_physical', 'foreign_juridical'
        )
    )
);

CREATE INDEX IF NOT EXISTS ord_inn_memory_workspace_updated_idx
    ON ord_inn_memory (workspace_id, updated_at DESC);
