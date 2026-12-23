-- Local demonstration tooling only. All three additions are empty or NULL on an ordinary deployment.
CREATE TABLE synthetic_deployment_marker (
    singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    deployment_id UUID NOT NULL,
    compose_project VARCHAR(80) NOT NULL,
    disposable BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE demo_grant_receipt (
    run_id UUID NOT NULL,
    staff_id UUID NOT NULL REFERENCES staff_accounts,
    permission_code VARCHAR(80) NOT NULL REFERENCES permissions,
    temporary BOOLEAN NOT NULL,
    granted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    revoked_at TIMESTAMPTZ,
    PRIMARY KEY (run_id, staff_id, permission_code)
);

ALTER TABLE identity_audit_outbox ADD COLUMN detail VARCHAR(120);
