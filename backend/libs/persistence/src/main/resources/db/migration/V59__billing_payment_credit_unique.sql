-- One wallet credit per YooKassa payment. Complements ledger_entries.idempotency_key.
CREATE UNIQUE INDEX IF NOT EXISTS ledger_entries_payment_credit_ref_uq
    ON ledger_entries (ref_id)
    WHERE kind = 'payment' AND ref_id IS NOT NULL;
