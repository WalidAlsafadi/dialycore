CREATE TABLE IF NOT EXISTS dialysis_sessions (
    session_id UUID PRIMARY KEY,
    patient_id UUID NOT NULL,
    kind VARCHAR(9) NOT NULL,
    planned_start_at TIMESTAMPTZ,
    started_at TIMESTAMPTZ,
    ended_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT session_timing CHECK (
        (kind = 'PLANNED' AND planned_start_at IS NOT NULL AND started_at IS NULL AND ended_at IS NULL)
        OR (kind = 'PERFORMED' AND started_at IS NOT NULL AND ended_at IS NOT NULL AND ended_at > started_at)
    )
);

CREATE INDEX IF NOT EXISTS sessions_by_patient
    ON dialysis_sessions (patient_id, created_at DESC, session_id);
