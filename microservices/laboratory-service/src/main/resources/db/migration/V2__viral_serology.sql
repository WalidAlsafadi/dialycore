CREATE TABLE viral_serology (
    serology_id uuid PRIMARY KEY,
    patient_id uuid NOT NULL,
    test_marker text NOT NULL CHECK (test_marker IN ('HBsAg', 'anti-HCV', 'HIV')),
    collected_at timestamptz NOT NULL,
    laboratory_name text NOT NULL CHECK (btrim(laboratory_name) <> ''),
    created_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    request_key uuid NOT NULL,
    UNIQUE (created_by_user_id, request_key)
);

CREATE INDEX viral_serology_patient_history ON viral_serology (patient_id, collected_at DESC, serology_id);

CREATE TABLE serology_result_version (
    version_id uuid PRIMARY KEY,
    serology_id uuid NOT NULL REFERENCES viral_serology (serology_id),
    version_number integer NOT NULL CHECK (version_number >= 1),
    result text NOT NULL CHECK (btrim(result) <> ''),
    reported_at timestamptz NOT NULL,
    correction_reason text,
    recorded_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    request_key uuid NOT NULL,
    UNIQUE (serology_id, version_number),
    UNIQUE (serology_id, recorded_by_user_id, request_key),
    CHECK ((version_number = 1 AND correction_reason IS NULL)
        OR (version_number > 1 AND correction_reason IS NOT NULL AND btrim(correction_reason) <> ''))
);

CREATE TRIGGER viral_serology_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON viral_serology
    FOR EACH STATEMENT EXECUTE FUNCTION lab_history_append_only();
CREATE TRIGGER serology_result_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON serology_result_version
    FOR EACH STATEMENT EXECUTE FUNCTION lab_history_append_only();
