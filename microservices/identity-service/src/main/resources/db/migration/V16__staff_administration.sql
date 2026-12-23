-- No role receives audit.read: the administrator grants it to a named account, and cannot grant it to themselves.
INSERT INTO permissions VALUES ('audit.read');

ALTER TABLE identity_audit_outbox ADD COLUMN reason VARCHAR(200);
