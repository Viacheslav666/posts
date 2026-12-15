-- One open grabber run per rule, queued until the ingest worker claims it.
-- Every legacy "running" row predates leases. Keeping even the newest one would leave
-- lease_until NULL, which claim and republish skip, while the partial unique index
-- then blocks every new run for that rule.

UPDATE grabber_runs
SET status = 'failed',
    error_code = 'grabber_superseded',
    error_message = 'Запуск закрыт при переходе на общую очередь',
    finished_at = COALESCE(finished_at, now())
WHERE status = 'running';

ALTER TABLE grabber_runs
    ADD COLUMN IF NOT EXISTS attempt_no INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS lease_until TIMESTAMPTZ;

ALTER TABLE grabber_runs
    ADD CONSTRAINT grabber_runs_status_check_v38
    CHECK (status IN ('queued', 'running', 'succeeded', 'succeeded_partial', 'failed'))
    NOT VALID;
ALTER TABLE grabber_runs VALIDATE CONSTRAINT grabber_runs_status_check_v38;
-- squawk-ignore ban-drop-constraint
ALTER TABLE grabber_runs DROP CONSTRAINT grabber_runs_status_check;

CREATE UNIQUE INDEX IF NOT EXISTS grabber_runs_one_open_per_rule
    ON grabber_runs (rule_id)
    WHERE status IN ('queued', 'running');

ALTER TABLE grabber_run_sources
    ADD CONSTRAINT grabber_run_sources_status_check_v38
    CHECK (status IN (
        'ok',
        'no_new',
        'not_checked',
        'key_invalid',
        'wall_unavailable',
        'rate_limited',
        'malformed',
        'lagging',
        'transient',
        'anchored'
    )) NOT VALID;
ALTER TABLE grabber_run_sources VALIDATE CONSTRAINT grabber_run_sources_status_check_v38;
-- squawk-ignore ban-drop-constraint
ALTER TABLE grabber_run_sources DROP CONSTRAINT grabber_run_sources_status_check;

ALTER TABLE outbox
    ADD COLUMN IF NOT EXISTS publish_attempts INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS abandoned_at TIMESTAMPTZ;
