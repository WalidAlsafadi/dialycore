CREATE TABLE session_complication (
    complication_id uuid PRIMARY KEY,
    session_id uuid NOT NULL REFERENCES dialysis_sessions (session_id),
    complication_type text NOT NULL CHECK (length(btrim(complication_type)) > 0),
    severity text NOT NULL CHECK (length(btrim(severity)) > 0),
    outcome text,
    occurred_at timestamptz NOT NULL,
    recorded_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    request_key uuid NOT NULL,
    UNIQUE (session_id, complication_id),
    UNIQUE (session_id, recorded_by_user_id, request_key)
);

CREATE INDEX session_complication_history
    ON session_complication (session_id, occurred_at DESC, complication_id);

CREATE TABLE session_intervention (
    intervention_id uuid PRIMARY KEY,
    session_id uuid NOT NULL REFERENCES dialysis_sessions (session_id),
    complication_id uuid,
    intervention_type text NOT NULL CHECK (length(btrim(intervention_type)) > 0),
    description text NOT NULL CHECK (length(btrim(description)) > 0),
    patient_response text,
    performed_at timestamptz NOT NULL,
    performed_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    request_key uuid NOT NULL,
    UNIQUE (session_id, intervention_id),
    UNIQUE (session_id, performed_by_user_id, request_key),
    FOREIGN KEY (session_id, complication_id) REFERENCES session_complication (session_id, complication_id)
);

CREATE INDEX session_intervention_history
    ON session_intervention (session_id, performed_at DESC, intervention_id);

ALTER TABLE treatment_audit_outbox
    ADD COLUMN session_complication_id uuid,
    ADD COLUMN session_intervention_id uuid,
    ADD FOREIGN KEY (session_id, session_complication_id)
        REFERENCES session_complication (session_id, complication_id),
    ADD FOREIGN KEY (session_id, session_intervention_id)
        REFERENCES session_intervention (session_id, intervention_id),
    ADD CONSTRAINT treatment_audit_session_event_scope
        CHECK (num_nonnulls(session_complication_id, session_intervention_id) <= 1
           AND (session_id IS NOT NULL OR num_nonnulls(session_complication_id, session_intervention_id) = 0));
