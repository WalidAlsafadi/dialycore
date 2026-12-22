CREATE TABLE workload_principal (
    workload_id text PRIMARY KEY,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE workload_credential (
    certificate_thumbprint varchar(43) PRIMARY KEY CHECK (certificate_thumbprint ~ '^[A-Za-z0-9_-]{43}$'),
    workload_id text NOT NULL REFERENCES workload_principal (workload_id),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    revoked_at timestamptz
);

INSERT INTO workload_principal (workload_id) VALUES ('treatment-service');
