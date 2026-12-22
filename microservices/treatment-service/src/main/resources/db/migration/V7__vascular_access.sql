CREATE TABLE vascular_access (
    access_id uuid PRIMARY KEY,
    patient_id uuid NOT NULL,
    access_type varchar(100) NOT NULL CHECK (length(btrim(access_type)) > 0),
    site varchar(120) NOT NULL CHECK (length(btrim(site)) > 0),
    side varchar(80) NOT NULL CHECK (length(btrim(side)) > 0),
    is_primary boolean NOT NULL DEFAULT false,
    established_date date NOT NULL,
    ended_date date,
    approved_by_user_id uuid NOT NULL,
    created_by_user_id uuid NOT NULL,
    updated_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (access_id, patient_id),
    CHECK (ended_date IS NULL OR ended_date >= established_date)
);

CREATE UNIQUE INDEX vascular_access_one_current_primary
    ON vascular_access (patient_id) WHERE is_primary AND ended_date IS NULL;
CREATE INDEX vascular_access_patient_history
    ON vascular_access (patient_id, established_date DESC, access_id);

CREATE TABLE vascular_access_registration (
    actor_id uuid NOT NULL,
    request_key uuid NOT NULL,
    access_id uuid NOT NULL REFERENCES vascular_access (access_id) DEFERRABLE INITIALLY DEFERRED,
    requested_primary boolean NOT NULL,
    PRIMARY KEY (actor_id, request_key)
);

ALTER TABLE dialysis_sessions ADD COLUMN vascular_access_id uuid;
ALTER TABLE dialysis_sessions ADD COLUMN vascular_access_snapshot jsonb;
ALTER TABLE dialysis_sessions ADD CONSTRAINT dialysis_session_vascular_access_patient
    FOREIGN KEY (vascular_access_id, patient_id) REFERENCES vascular_access (access_id, patient_id);
ALTER TABLE dialysis_sessions ADD CONSTRAINT dialysis_session_vascular_access_sheet
    CHECK (vascular_access_id IS NULL OR (kind = 'PERFORMED' AND clinical_state IS NOT NULL));
ALTER TABLE dialysis_sessions ADD CONSTRAINT dialysis_session_vascular_access_snapshot
    CHECK ((vascular_access_snapshot IS NOT NULL) =
           (vascular_access_id IS NOT NULL AND clinical_state IS DISTINCT FROM 'DRAFT'));
CREATE INDEX dialysis_session_vascular_access ON dialysis_sessions (vascular_access_id)
    WHERE vascular_access_id IS NOT NULL;

ALTER TABLE treatment_sheet_request ADD COLUMN vascular_access_id uuid;

ALTER TABLE treatment_audit_outbox ALTER COLUMN session_id DROP NOT NULL;
ALTER TABLE treatment_audit_outbox ALTER COLUMN revision DROP NOT NULL;
ALTER TABLE treatment_audit_outbox ADD COLUMN vascular_access_id uuid;
ALTER TABLE treatment_audit_outbox ADD COLUMN vascular_patient_id uuid;
ALTER TABLE treatment_audit_outbox ADD CONSTRAINT treatment_audit_vascular_access_patient
    FOREIGN KEY (vascular_access_id, vascular_patient_id) REFERENCES vascular_access (access_id, patient_id);
ALTER TABLE treatment_audit_outbox ADD CONSTRAINT treatment_audit_resource
    CHECK ((session_id IS NOT NULL AND revision IS NOT NULL AND vascular_patient_id IS NULL AND vascular_access_id IS NULL)
        OR (session_id IS NULL AND revision IS NULL AND vascular_patient_id IS NOT NULL));
