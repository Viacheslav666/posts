-- Scheduled task auto-delete timestamp (expand-only).
ALTER TABLE posts
    ADD COLUMN IF NOT EXISTS delete_task_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS posts_delete_task_at_idx
    ON posts (delete_task_at)
    WHERE deleted_at IS NULL AND delete_task_at IS NOT NULL;
