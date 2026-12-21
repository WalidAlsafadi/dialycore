CREATE TABLE staff_accounts (
    staff_id UUID PRIMARY KEY,
    username VARCHAR(80) NOT NULL UNIQUE CHECK (username = lower(username)),
    password_hash TEXT NOT NULL,
    display_name VARCHAR(120) NOT NULL,
    email VARCHAR(254),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE staff_roles (
    role_code VARCHAR(60) PRIMARY KEY
);

CREATE TABLE permissions (
    permission_code VARCHAR(80) PRIMARY KEY
);

CREATE TABLE staff_account_roles (
    staff_id UUID REFERENCES staff_accounts,
    role_code VARCHAR(60) REFERENCES staff_roles,
    PRIMARY KEY (staff_id, role_code)
);

CREATE TABLE role_permissions (
    role_code VARCHAR(60) REFERENCES staff_roles,
    permission_code VARCHAR(80) REFERENCES permissions,
    PRIMARY KEY (role_code, permission_code)
);

CREATE TABLE staff_permission_overrides (
    staff_id UUID REFERENCES staff_accounts,
    permission_code VARCHAR(80) REFERENCES permissions,
    allowed BOOLEAN NOT NULL,
    PRIMARY KEY (staff_id, permission_code)
);

CREATE TABLE device_sessions (
    session_id UUID PRIMARY KEY,
    staff_id UUID NOT NULL REFERENCES staff_accounts,
    device_label VARCHAR(80) NOT NULL,
    refresh_digest CHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CHECK (expires_at > created_at)
);
CREATE INDEX device_sessions_staff ON device_sessions (staff_id, created_at DESC);

CREATE TABLE identity_audit_outbox (
    event_id UUID PRIMARY KEY,
    actor_id UUID,
    actor_label VARCHAR(120),
    action VARCHAR(60) NOT NULL,
    outcome VARCHAR(30) NOT NULL,
    entity_id UUID,
    request_id UUID NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO staff_roles VALUES ('NURSE'), ('PHYSICIAN'), ('SYSTEM_ADMIN');

INSERT INTO permissions VALUES
    ('patient.read'), ('patient.create'), ('treatment.read'), ('treatment.write'), ('treatment.sign'),
    ('orders.issue'), ('identity.staff.manage');

INSERT INTO role_permissions VALUES
    ('NURSE', 'patient.read'), ('NURSE', 'patient.create'),
    ('NURSE', 'treatment.read'), ('NURSE', 'treatment.write'), ('NURSE', 'treatment.sign'),
    ('PHYSICIAN', 'patient.read'), ('PHYSICIAN', 'treatment.read'), ('PHYSICIAN', 'orders.issue'),
    ('SYSTEM_ADMIN', 'identity.staff.manage');
