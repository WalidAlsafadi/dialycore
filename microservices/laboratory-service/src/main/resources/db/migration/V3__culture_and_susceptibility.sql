CREATE TABLE culture (
    culture_id uuid PRIMARY KEY,
    patient_id uuid NOT NULL,
    session_id uuid,
    specimen text NOT NULL CHECK (btrim(specimen) <> ''),
    collected_at timestamptz NOT NULL,
    laboratory_name text NOT NULL CHECK (btrim(laboratory_name) <> ''),
    created_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    request_key uuid NOT NULL,
    UNIQUE (created_by_user_id, request_key)
);
CREATE INDEX culture_patient_history ON culture (patient_id, collected_at DESC, culture_id);

CREATE TABLE culture_report_version (
    version_id uuid PRIMARY KEY,
    culture_id uuid NOT NULL REFERENCES culture (culture_id),
    version_number integer NOT NULL CHECK (version_number >= 1),
    report_status text NOT NULL CHECK (report_status IN ('PENDING', 'PRELIMINARY', 'FINAL')),
    culture_result text NOT NULL CHECK (btrim(culture_result) <> ''),
    organism text CHECK (btrim(organism) <> ''),
    reported_at timestamptz NOT NULL,
    correction_reason text,
    recorded_by_user_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    request_key uuid NOT NULL,
    UNIQUE (culture_id, version_number),
    UNIQUE (culture_id, recorded_by_user_id, request_key),
    CHECK ((version_number = 1 AND correction_reason IS NULL)
        OR (version_number > 1 AND correction_reason IS NOT NULL AND btrim(correction_reason) <> ''))
);

CREATE TABLE culture_susceptibility (
    susceptibility_id uuid PRIMARY KEY,
    report_version_id uuid NOT NULL REFERENCES culture_report_version (version_id),
    antimicrobial_name text NOT NULL CHECK (btrim(antimicrobial_name) <> ''),
    interpretation text NOT NULL CHECK (interpretation IN ('S', 'I', 'R')),
    mic_value numeric,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    entry_index integer NOT NULL CHECK (entry_index >= 0),
    UNIQUE (report_version_id, entry_index)
);

CREATE TRIGGER culture_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON culture
    FOR EACH STATEMENT EXECUTE FUNCTION lab_history_append_only();
CREATE TRIGGER culture_report_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON culture_report_version
    FOR EACH STATEMENT EXECUTE FUNCTION lab_history_append_only();
CREATE TRIGGER culture_susceptibility_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON culture_susceptibility
    FOR EACH STATEMENT EXECUTE FUNCTION lab_history_append_only();
