-- Cache live impressions for marked posts and keep a final snapshot taken before wall.delete.
-- Monthly ORD reports fall back to these values when VK returns unavailable or 0.

ALTER TABLE ord_creatives
    ADD COLUMN IF NOT EXISTS cached_impressions BIGINT NOT NULL DEFAULT 0;

ALTER TABLE ord_creatives
    ADD COLUMN IF NOT EXISTS cached_impressions_at TIMESTAMPTZ;

ALTER TABLE ord_creatives
    ADD COLUMN IF NOT EXISTS final_impressions BIGINT;

ALTER TABLE ord_creatives
    ADD COLUMN IF NOT EXISTS final_impressions_at TIMESTAMPTZ;

ALTER TABLE ord_creatives
    ADD COLUMN IF NOT EXISTS final_impressions_source TEXT;

CREATE INDEX IF NOT EXISTS ord_creatives_active_erid_idx
    ON ord_creatives (workspace_id, status)
    WHERE status = 'registered' AND erid IS NOT NULL AND display_ended_at IS NULL;

-- squawk-ignore ban-drop-constraint
ALTER TABLE ord_statistics DROP CONSTRAINT IF EXISTS ord_statistics_views_source_check;
ALTER TABLE ord_statistics
    ADD CONSTRAINT ord_statistics_views_source_check
    CHECK (
        views_source IS NULL
        OR views_source IN (
            'vk_api', 'ok_api', 'story_api', 'override', 'unavailable', 'manual', 'cached', 'snapshot'
        )
    ) NOT VALID;
ALTER TABLE ord_statistics VALIDATE CONSTRAINT ord_statistics_views_source_check;
