-- NULL preserves legacy rows. An empty snapshot means all recipients were removed.
ALTER TABLE automation_rules ADD COLUMN target_channel_ids uuid[];
ALTER TABLE grabber_items ADD COLUMN target_channel_ids uuid[];
ALTER TABLE grabber_items ADD COLUMN target_config_version integer;

CREATE TABLE grabber_item_targets (
    item_id uuid NOT NULL REFERENCES grabber_items(id) ON DELETE CASCADE,
    workspace_id uuid NOT NULL,
    target_channel_id uuid NOT NULL REFERENCES channels(id),
    content_hash text NOT NULL,
    PRIMARY KEY (workspace_id, target_channel_id, content_hash)
);
CREATE INDEX grabber_item_targets_item_idx ON grabber_item_targets (item_id);

-- Keep a destination claim for every non-rejected item, including old singletons.
CREATE FUNCTION sync_grabber_targets() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF NEW.status IS NOT DISTINCT FROM OLD.status AND
           NEW.target_channel_ids IS NOT DISTINCT FROM OLD.target_channel_ids THEN
            RETURN NEW;
        END IF;
        DELETE FROM grabber_item_targets WHERE item_id = NEW.id;
    END IF;
    IF NEW.status NOT IN ('rejected', 'suppressed_dedup', 'filtered_out') THEN
        INSERT INTO grabber_item_targets (item_id, workspace_id, target_channel_id, content_hash)
        SELECT NEW.id, NEW.workspace_id, t, NEW.content_hash
        FROM unnest(coalesce(NEW.target_channel_ids, ARRAY[NEW.target_channel_id])) t ORDER BY t;
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER grabber_targets_sync AFTER INSERT OR UPDATE OF status, target_channel_ids ON grabber_items
FOR EACH ROW EXECUTE FUNCTION sync_grabber_targets();

INSERT INTO grabber_item_targets (item_id, workspace_id, target_channel_id, content_hash)
SELECT id, workspace_id, target_channel_id, content_hash FROM grabber_items
WHERE status NOT IN ('rejected', 'suppressed_dedup', 'filtered_out');

-- Recipients can only shrink while a moderator is deciding. Do not edit scheduled posts.
CREATE FUNCTION prune_grabber_targets() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE grabber_items i SET target_channel_ids = ARRAY(
        SELECT t FROM unnest(coalesce(i.target_channel_ids, ARRAY[i.target_channel_id])) t
        WHERE t = ANY(coalesce(NEW.target_channel_ids, ARRAY[NEW.target_channel_id]))
    ) WHERE i.rule_id = NEW.id AND i.post_id IS NULL
        AND i.status IN ('pending_moderation', 'awaiting_limit', 'channel_reconnect', 'approved');
    RETURN NEW;
END $$;

CREATE TRIGGER grabber_targets_prune AFTER UPDATE OF target_channel_ids, target_channel_id ON automation_rules
FOR EACH ROW WHEN (OLD.target_channel_ids IS DISTINCT FROM NEW.target_channel_ids
    OR OLD.target_channel_id IS DISTINCT FROM NEW.target_channel_id)
EXECUTE FUNCTION prune_grabber_targets();
