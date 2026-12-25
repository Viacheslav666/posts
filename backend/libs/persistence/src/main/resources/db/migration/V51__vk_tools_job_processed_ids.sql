-- Persist processed VK tool item ids so pause/resume continues from the last completed item.

ALTER TABLE vk_tool_jobs
    ADD COLUMN IF NOT EXISTS processed_ids JSONB NOT NULL DEFAULT '[]'::jsonb;

COMMENT ON COLUMN vk_tool_jobs.processed_ids IS 'VK item ids already processed by a tool job';
