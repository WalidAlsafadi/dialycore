CREATE TABLE dialysis_prescription (
    prescription_id UUID PRIMARY KEY,
    patient_id UUID NOT NULL,
    created_by_user_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX prescription_by_patient ON dialysis_prescription (patient_id, prescription_id);

CREATE TABLE prescription_version (
    version_id UUID PRIMARY KEY,
    prescription_id UUID NOT NULL REFERENCES dialysis_prescription,
    version_number INTEGER NOT NULL CHECK (version_number > 0),
    status VARCHAR(14) NOT NULL CHECK (status IN ('DRAFT', 'ISSUED', 'SUPERSEDED', 'DISCONTINUED')),
    dry_weight_kg NUMERIC CHECK (dry_weight_kg > 0),
    ordered_duration_hours NUMERIC CHECK (ordered_duration_hours > 0),
    frequency_per_week INTEGER CHECK (frequency_per_week > 0),
    blood_flow_ml_min INTEGER CHECK (blood_flow_ml_min > 0),
    dialysate_flow_ml_min INTEGER CHECK (dialysate_flow_ml_min > 0),
    dialyzer_type VARCHAR(120),
    anticoagulation_plan VARCHAR(1000),
    notes VARCHAR(4000),
    issued_by_user_id UUID,
    issued_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (prescription_id, version_number),
    CHECK ((status = 'DRAFT' AND issued_at IS NULL AND issued_by_user_id IS NULL)
        OR (status <> 'DRAFT' AND issued_at IS NOT NULL AND issued_by_user_id IS NOT NULL))
);
CREATE UNIQUE INDEX one_issued_version ON prescription_version (prescription_id) WHERE status = 'ISSUED';

CREATE TABLE prescription_acknowledgment (
    acknowledgment_id UUID PRIMARY KEY,
    version_id UUID NOT NULL REFERENCES prescription_version,
    nurse_user_id UUID NOT NULL,
    acknowledged_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (version_id, nurse_user_id)
);

CREATE TABLE order_request (
    actor_id UUID NOT NULL,
    operation VARCHAR(60) NOT NULL,
    request_key UUID NOT NULL,
    request_body JSONB NOT NULL,
    result_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (actor_id, operation, request_key)
);

CREATE TABLE outbox_event (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(80) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMPTZ,
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0)
);
