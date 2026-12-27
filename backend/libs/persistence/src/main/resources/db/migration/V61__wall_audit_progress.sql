-- Wall audit: analysis start date and persisted round progress.

ALTER TABLE wall_audit_jobs
    ADD COLUMN IF NOT EXISTS posted_from DATE;

ALTER TABLE wall_audit_jobs
    ADD COLUMN IF NOT EXISTS checked_channel_ids JSONB NOT NULL DEFAULT '[]'::jsonb;

COMMENT ON COLUMN wall_audit_jobs.posted_from IS 'Inclusive start date for wall posts analyzed in the current round';
COMMENT ON COLUMN wall_audit_jobs.checked_channel_ids IS 'Channel ids already analyzed in the current round';
