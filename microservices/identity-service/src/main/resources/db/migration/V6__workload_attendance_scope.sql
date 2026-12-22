CREATE TABLE workload_credential_scope (
    certificate_thumbprint varchar(43) NOT NULL REFERENCES workload_credential (certificate_thumbprint),
    scope text NOT NULL CHECK (scope = 'scheduling.attendance.confirm'),
    PRIMARY KEY (certificate_thumbprint, scope)
);
