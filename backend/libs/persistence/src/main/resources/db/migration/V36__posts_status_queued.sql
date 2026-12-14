-- Add posts.status = queued (publication is due and waiting for a worker).
ALTER TABLE posts
    ADD CONSTRAINT posts_status_check_v36 CHECK (status IN (
        'draft', 'pending_approval', 'approved', 'scheduled', 'queued', 'publishing',
        'published', 'partially_published', 'failed', 'paused', 'archived',
        'deleted_from_network'
    )) NOT VALID;
ALTER TABLE posts VALIDATE CONSTRAINT posts_status_check_v36;
-- squawk-ignore ban-drop-constraint
ALTER TABLE posts DROP CONSTRAINT posts_status_check_v9;
