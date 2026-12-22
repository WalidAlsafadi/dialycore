CREATE TABLE treatment_attendance_delivery (
    event_id uuid PRIMARY KEY,
    occurrence_id uuid NOT NULL UNIQUE,
    patient_id uuid NOT NULL,
    treatment_session_id uuid NOT NULL UNIQUE REFERENCES dialysis_sessions (session_id),
    nurse_id uuid NOT NULL,
    status text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'DELIVERED', 'CONFLICT', 'FAILED')),
    reason text,
    attempts integer NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    lease_until timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX treatment_attendance_due ON treatment_attendance_delivery (next_attempt_at) WHERE status = 'PENDING';
