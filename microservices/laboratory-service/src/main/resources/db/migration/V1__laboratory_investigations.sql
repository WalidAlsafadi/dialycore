CREATE TABLE lab_investigation (
    investigation_id uuid PRIMARY KEY,
    patient_id uuid NOT NULL,
    test_code text NOT NULL CHECK (btrim(test_code) <> ''),
    test_name text NOT NULL CHECK (btrim(test_name) <> ''),
    specimen text NOT NULL CHECK (btrim(specimen) <> ''),
    collected_at timestamptz NOT NULL,
    laboratory_name text NOT NULL CHECK (btrim(laboratory_name) <> ''),
    created_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    request_key uuid NOT NULL,
    UNIQUE (created_by_user_id, request_key)
);

CREATE INDEX lab_investigation_patient_history ON lab_investigation (patient_id, collected_at DESC, investigation_id);

CREATE TABLE lab_result_version (
    version_id uuid PRIMARY KEY,
    investigation_id uuid NOT NULL REFERENCES lab_investigation (investigation_id),
    version_number integer NOT NULL CHECK (version_number >= 1),
    numeric_result numeric,
    qualitative_result text CHECK (btrim(qualitative_result) <> ''),
    unit text CHECK (btrim(unit) <> ''),
    result_status text NOT NULL CHECK (result_status IN ('PENDING', 'PRELIMINARY', 'FINAL')),
    reported_at timestamptz NOT NULL,
    correction_reason text,
    recorded_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    request_key uuid NOT NULL,
    UNIQUE (investigation_id, version_number),
    UNIQUE (investigation_id, recorded_by_user_id, request_key),
    CHECK ((version_number = 1 AND correction_reason IS NULL)
        OR (version_number > 1 AND correction_reason IS NOT NULL AND btrim(correction_reason) <> ''))
);

CREATE TABLE outbox_event (
    event_id uuid PRIMARY KEY,
    event_type text NOT NULL,
    payload jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at timestamptz,
    attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0)
);

CREATE FUNCTION lab_history_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Laboratory history is append-only' USING ERRCODE = 'object_not_in_prerequisite_state';
END;
$$;

CREATE TRIGGER lab_investigation_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON lab_investigation
    FOR EACH STATEMENT EXECUTE FUNCTION lab_history_append_only();
CREATE TRIGGER lab_result_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON lab_result_version
    FOR EACH STATEMENT EXECUTE FUNCTION lab_history_append_only();
