-- No price has been approved. A missing daily rate must never activate a plan.
-- Only newly inserted inactive tiers may be unpriced. Existing rows keep their values.
-- Deploy nullable PlanEntity mapping before enabling the catalog.
-- squawk-ignore ban-drop-not-null
ALTER TABLE plans ALTER COLUMN price_day_kopecks DROP NOT NULL;
ALTER TABLE plans ADD CONSTRAINT plans_active_price_required
    CHECK (NOT active OR price_day_kopecks IS NOT NULL) NOT VALID;
ALTER TABLE plans VALIDATE CONSTRAINT plans_active_price_required;

INSERT INTO plans (id, code, name, billing_model, active, price_day_kopecks, limits)
SELECT gen_random_uuid(), 'daily_' || n, 'До ' || label || ' групп',
       'balance', FALSE, NULL, jsonb_build_object('channels', n)
FROM (VALUES (1250, '1 250'), (1500, '1 500'), (2000, '2 000'),
             (2500, '2 500'), (3000, '3 000')) AS tiers(n, label)
ON CONFLICT (code) DO NOTHING;
