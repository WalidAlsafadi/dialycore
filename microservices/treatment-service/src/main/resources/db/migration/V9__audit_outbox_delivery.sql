ALTER TABLE treatment_audit_outbox
    ADD COLUMN published_at timestamptz,
    ADD COLUMN attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    ADD COLUMN next_attempt_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN lease_until timestamptz,
    ADD COLUMN lease_id uuid,
    ADD COLUMN failed_at timestamptz,
    ADD COLUMN last_error text,
    ADD CONSTRAINT audit_delivery_lease CHECK ((lease_id IS NULL) = (lease_until IS NULL)),
    ADD CONSTRAINT audit_delivery_state CHECK (published_at IS NULL OR failed_at IS NULL);

CREATE INDEX treatment_audit_due ON treatment_audit_outbox (next_attempt_at, occurred_at, event_id)
    WHERE published_at IS NULL AND failed_at IS NULL;
