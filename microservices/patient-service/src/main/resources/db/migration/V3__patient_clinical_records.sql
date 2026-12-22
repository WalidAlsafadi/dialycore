ALTER TABLE patients ADD COLUMN created_by_user_id uuid;
ALTER TABLE patients ADD COLUMN updated_by_user_id uuid;
ALTER TABLE patients ADD COLUMN allergy_status varchar(24) NOT NULL DEFAULT 'UNKNOWN'
    CHECK (allergy_status IN ('UNKNOWN', 'NO_KNOWN_ALLERGIES', 'KNOWN_ALLERGIES'));

CREATE TABLE patient_status_history (
    id uuid PRIMARY KEY,
    patient_id uuid NOT NULL REFERENCES patients (patient_id),
    previous_status varchar(24) CHECK (previous_status IN
        ('ACTIVE', 'TEMPORARILY_INACTIVE', 'TRANSFERRED', 'DIALYSIS_DISCONTINUED', 'DECEASED')),
    new_status varchar(24) NOT NULL CHECK (new_status IN
        ('ACTIVE', 'TEMPORARILY_INACTIVE', 'TRANSFERRED', 'DIALYSIS_DISCONTINUED', 'DECEASED')),
    reason varchar(1000) NOT NULL CHECK (length(btrim(reason)) > 0),
    discontinuation_reason varchar(30) CHECK (discontinuation_reason IN
        ('KIDNEY_TRANSPLANTATION', 'RECOVERY', 'ANOTHER_MODALITY', 'OTHER')),
    changed_by_user_id uuid NOT NULL,
    changed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK (previous_status IS DISTINCT FROM new_status),
    CHECK ((new_status = 'DIALYSIS_DISCONTINUED') = (discontinuation_reason IS NOT NULL))
);
CREATE INDEX patient_status_history_patient ON patient_status_history (patient_id, changed_at DESC, id);

CREATE FUNCTION protect_patient_status_history() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Patient status history is append-only' USING ERRCODE = '55000';
END;
$$;
CREATE TRIGGER no_patient_status_history_mutation BEFORE UPDATE OR DELETE ON patient_status_history
    FOR EACH ROW EXECUTE FUNCTION protect_patient_status_history();
CREATE TRIGGER no_patient_status_history_truncate BEFORE TRUNCATE ON patient_status_history
    FOR EACH STATEMENT EXECUTE FUNCTION protect_patient_status_history();

CREATE TABLE medical_condition (
    id uuid PRIMARY KEY,
    patient_id uuid NOT NULL REFERENCES patients (patient_id),
    condition_name varchar(160) NOT NULL CHECK (length(btrim(condition_name)) > 0),
    diagnosis_date date,
    status varchar(80) NOT NULL CHECK (length(btrim(status)) > 0),
    notes varchar(2000),
    created_by_user_id uuid NOT NULL,
    updated_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX medical_condition_patient ON medical_condition (patient_id, created_at DESC, id);

CREATE TABLE allergy (
    id uuid PRIMARY KEY,
    patient_id uuid NOT NULL REFERENCES patients (patient_id),
    substance varchar(160) NOT NULL CHECK (length(btrim(substance)) > 0),
    reaction varchar(160) NOT NULL CHECK (length(btrim(reaction)) > 0),
    severity varchar(80) NOT NULL CHECK (length(btrim(severity)) > 0),
    notes varchar(2000),
    created_by_user_id uuid NOT NULL,
    updated_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX allergy_patient ON allergy (patient_id, created_at DESC, id);

CREATE TABLE surgery_history (
    id uuid PRIMARY KEY,
    patient_id uuid NOT NULL REFERENCES patients (patient_id),
    procedure_name varchar(160) NOT NULL CHECK (length(btrim(procedure_name)) > 0),
    procedure_date date NOT NULL,
    hospital varchar(160),
    notes varchar(2000),
    created_by_user_id uuid NOT NULL,
    updated_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX surgery_history_patient ON surgery_history (patient_id, created_at DESC, id);

CREATE TABLE emergency_contact (
    id uuid PRIMARY KEY,
    patient_id uuid NOT NULL UNIQUE REFERENCES patients (patient_id),
    contact_name varchar(160) NOT NULL CHECK (length(btrim(contact_name)) > 0),
    relationship varchar(80) NOT NULL CHECK (length(btrim(relationship)) > 0),
    phone_number varchar(40) NOT NULL CHECK (length(btrim(phone_number)) > 0),
    created_by_user_id uuid NOT NULL,
    updated_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE outbox_event (
    event_id uuid PRIMARY KEY,
    event_type text NOT NULL,
    payload jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at timestamptz,
    attempt_count integer NOT NULL DEFAULT 0
);

CREATE TABLE patient_clinical_request (
    actor_id uuid NOT NULL,
    operation text NOT NULL,
    request_key uuid NOT NULL,
    patient_id uuid NOT NULL REFERENCES patients (patient_id),
    request_digest bytea NOT NULL,
    result_id uuid NOT NULL,
    PRIMARY KEY (actor_id, operation, request_key)
);
