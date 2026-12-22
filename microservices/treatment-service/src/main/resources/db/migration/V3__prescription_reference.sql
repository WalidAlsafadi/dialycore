ALTER TABLE dialysis_sessions
    ADD COLUMN prescription_version_id UUID,
    ADD COLUMN prescription_snapshot JSONB,
    ADD CONSTRAINT prescription_snapshot_pair CHECK (
        (prescription_version_id IS NULL AND prescription_snapshot IS NULL)
        OR (prescription_version_id IS NOT NULL AND prescription_snapshot IS NOT NULL AND clinical_state IS NOT NULL)
    );

CREATE TABLE treatment_sheet_request (
    actor_id UUID NOT NULL,
    request_key UUID NOT NULL,
    patient_id UUID NOT NULL,
    planned_start_at TIMESTAMPTZ,
    session_id UUID NOT NULL REFERENCES dialysis_sessions DEFERRABLE INITIALLY DEFERRED,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (actor_id, request_key)
);
