CREATE TABLE treatment_attendance_receipt (
    event_id uuid PRIMARY KEY,
    occurrence_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    treatment_session_id uuid NOT NULL,
    nurse_id uuid NOT NULL,
    workload text NOT NULL,
    outcome text NOT NULL CHECK (outcome IN ('CONFIRMED', 'CONFLICT')),
    reason text,
    recorded_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX treatment_attendance_one_occurrence
    ON treatment_attendance_receipt (occurrence_id) WHERE outcome = 'CONFIRMED';
CREATE UNIQUE INDEX treatment_attendance_one_session
    ON treatment_attendance_receipt (treatment_session_id) WHERE outcome = 'CONFIRMED';
