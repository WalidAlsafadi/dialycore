ALTER TABLE dialysis_sessions
    ADD COLUMN clinical_state VARCHAR(16),
    ADD COLUMN clinical_values JSONB,
    ADD COLUMN termination_reason VARCHAR(500),
    ADD COLUMN revision INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN signed_by UUID,
    ADD COLUMN signer_name VARCHAR(120),
    ADD COLUMN signed_at TIMESTAMPTZ;

ALTER TABLE dialysis_sessions DROP CONSTRAINT session_timing;
ALTER TABLE dialysis_sessions ADD CONSTRAINT session_timing CHECK (COALESCE(
    (kind = 'PLANNED' AND clinical_state IS NULL AND planned_start_at IS NOT NULL
        AND started_at IS NULL AND ended_at IS NULL)
    OR (kind = 'PERFORMED' AND (
        (clinical_state IS NULL AND started_at IS NOT NULL AND ended_at IS NOT NULL AND ended_at > started_at)
        OR (clinical_state = 'DRAFT' AND started_at IS NULL AND ended_at IS NULL)
        OR (clinical_state = 'IN_PROGRESS' AND started_at IS NOT NULL AND ended_at IS NULL)
        OR (clinical_state IN ('COMPLETED', 'TERMINATED_EARLY') AND started_at IS NOT NULL
            AND ended_at IS NOT NULL AND ended_at > started_at)
    ))
, FALSE));
ALTER TABLE dialysis_sessions ADD CONSTRAINT sheet_values_required CHECK (
    (clinical_state IS NULL AND clinical_values IS NULL)
    OR (clinical_state IS NOT NULL AND clinical_values IS NOT NULL)
);
ALTER TABLE dialysis_sessions ADD CONSTRAINT sheet_termination_reason CHECK (
    clinical_state IS DISTINCT FROM 'TERMINATED_EARLY'
    OR (termination_reason IS NOT NULL AND length(trim(termination_reason)) > 0)
);
ALTER TABLE dialysis_sessions ADD CONSTRAINT sheet_signature CHECK (
    (signed_at IS NULL AND signed_by IS NULL AND signer_name IS NULL)
    OR (signed_at IS NOT NULL AND signed_by IS NOT NULL AND signer_name IS NOT NULL
        AND clinical_state IS NOT NULL AND clinical_state IN ('COMPLETED', 'TERMINATED_EARLY'))
);

CREATE TABLE treatment_audit_outbox (
    event_id UUID PRIMARY KEY,
    actor_id UUID NOT NULL,
    actor_label VARCHAR(120) NOT NULL,
    action VARCHAR(60) NOT NULL,
    session_id UUID NOT NULL REFERENCES dialysis_sessions,
    revision INTEGER NOT NULL,
    request_id UUID NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
