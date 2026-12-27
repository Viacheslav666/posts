-- Persist VK wall.delete outcome so review rows can stay visible after a delete attempt.

ALTER TABLE wall_audit_findings
    ADD COLUMN IF NOT EXISTS delete_error_code INT;

ALTER TABLE wall_audit_findings
    ADD COLUMN IF NOT EXISTS delete_error_message TEXT;

ALTER TABLE wall_audit_findings
    ADD CONSTRAINT wall_audit_findings_status_check_v63
    CHECK (status IN ('pending', 'hidden', 'deleted', 'delete_queued', 'delete_failed')) NOT VALID;
ALTER TABLE wall_audit_findings VALIDATE CONSTRAINT wall_audit_findings_status_check_v63;
-- squawk-ignore ban-drop-constraint
ALTER TABLE wall_audit_findings DROP CONSTRAINT wall_audit_findings_status_check;

-- Rows already marked deleted were previously removed from the review table.
UPDATE wall_audit_findings
SET status = 'hidden'
WHERE status = 'deleted';

COMMENT ON COLUMN wall_audit_findings.delete_error_code IS 'VK API error code from the last wall.delete attempt';
COMMENT ON COLUMN wall_audit_findings.delete_error_message IS 'Human-readable reason when wall.delete did not remove the post';
