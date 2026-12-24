-- Client feedback: ORD org types include self_employed; registry lookups for marked posts.
-- Expand-only / Squawk-safe: drop+recreate CHECK, add indexes.

-- squawk-ignore ban-drop-constraint
ALTER TABLE ord_connections DROP CONSTRAINT IF EXISTS ord_connections_org_type_check;
ALTER TABLE ord_connections
    ADD CONSTRAINT ord_connections_org_type_check
    CHECK (
        org_type IS NULL
        OR org_type IN (
            'physical', 'ip', 'juridical', 'self_employed',
            'foreign_physical', 'foreign_juridical'
        )
    ) NOT VALID;
ALTER TABLE ord_connections VALIDATE CONSTRAINT ord_connections_org_type_check;

-- squawk-ignore ban-drop-constraint
ALTER TABLE ord_contractors DROP CONSTRAINT IF EXISTS ord_contractors_org_type_check;
ALTER TABLE ord_contractors
    ADD CONSTRAINT ord_contractors_org_type_check
    CHECK (org_type IN (
        'physical', 'ip', 'juridical', 'self_employed',
        'foreign_physical', 'foreign_juridical'
    )) NOT VALID;
ALTER TABLE ord_contractors VALIDATE CONSTRAINT ord_contractors_org_type_check;

CREATE INDEX IF NOT EXISTS ord_creatives_workspace_display_started_idx
    ON ord_creatives (workspace_id, display_started_at DESC)
    WHERE display_started_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS ord_creatives_autodelete_due_idx
    ON ord_creatives (auto_delete_after_period, display_started_at)
    WHERE auto_delete_after_period = TRUE
      AND display_ended_at IS NULL
      AND display_started_at IS NOT NULL;
